package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.vdfrunrender.runtime.TransformAssembler;
import dev.vdfrunrender.runtime.VdfInstance;
import com.mojang.blaze3d.pipeline.RenderTarget;
import org.joml.Matrix4fc;

import java.util.List;

/** Backend-owned bridge from sampled Core component rows to one prepared volume batch. */
public final class VolumeRenderPipeline implements RenderQuality.VolumeBatchProvider, AutoCloseable {
    private VolumeSliceBatch batch;
    private VolumeSliceGlPass glPass;
    private VolumeSliceInput[] rows;
    private VolumeSliceInput classifierInput;
    private final VolumeSliceInput.CameraSnapshot camera = new VolumeSliceInput.CameraSnapshot();
    private final double[] basis = new double[9];
    private int visibleRows;
    private int omittedRows;
    private int lastIssuedVertices;
    private long lastPreparedIssuedVertices;
    private String lastDiagnostic = "";
    private boolean framePrepared;
    private boolean closed;

    /** Starts a frame and makes a previous payload unavailable even if this frame skips volumes. */
    public void beginFrame() {
        if (closed) throw new IllegalStateException("Volume render pipeline is closed");
        clearCapturedInputs();
        framePrepared = false;
        visibleRows = 0;
        omittedRows = 0;
        lastIssuedVertices = 0;
        lastPreparedIssuedVertices = 0L;
        lastDiagnostic = "";
        if (batch != null) batch.payload().invalidate(VolumeSlicePayload.Diagnostic.NOT_PREPARED,
                "No volume payload prepared for the current frame");
        if (glPass != null) glPass.reset();
    }

    /**
     * Samples only volume components in the already visibility-filtered effects list. Inputs are
     * copied immediately because each effect reuses one ComponentSample for every row.
     */
    public VolumeSlicePayload prepare(
            List<VdfInstance> visibleEffects, float fraction,
            Matrix4fc view, Matrix4fc projection,
            double cameraX, double cameraY, double cameraZ,
            int viewportWidth, int viewportHeight
    ) {
        if (closed) throw new IllegalStateException("Volume render pipeline is closed");
        if (visibleEffects == null) return invalidate(VolumeSlicePayload.Diagnostic.INVALID_INPUT,
                "Visible effect list is required");
        omittedRows = 0;
        if (!hasVolumeCandidate(visibleEffects)) {
            invalidatePreviousPayload();
            return null;
        }
        ensureCpuStorage();
        camera.capture(view, projection, cameraX, cameraY, cameraZ, viewportWidth, viewportHeight);
        int count = 0;
        for (int effectIndex = 0; effectIndex < visibleEffects.size(); effectIndex++) {
            VdfInstance effect = visibleEffects.get(effectIndex);
            if (effect == null || !effect.isPresentationReady()) continue;
            Model.Definition definition = effect.definition();
            float sampleFraction = effect.renderFraction(fraction);
            for (int row = 0; row < effect.current.count; row++) {
                String componentId = effect.current.ids[row];
                Model.Component component = definition.components().get(componentId);
                if (component == null || effect.current.states[row] != Model.ComponentStatus.ACTIVE
                        || effect.current.emitted[row] == 0) continue;
                Model.Geometry geometryEntry = definition.geometries().get(component.geometry());
                if (geometryEntry == null || !(geometryEntry.spec() instanceof Model.VolumeFieldGeometry geometry)) continue;

                effect.sampleComponent(row, sampleFraction);
                var sample = effect.sample;
                if (sample.opacity == 0.0 || sample.scaleX == 0.0 || sample.scaleY == 0.0 || sample.scaleZ == 0.0) continue;
                TransformAssembler.into(sample, effect.pose.basis,
                        effect.core().orientationSpace(component) != Model.Space.WORLD, basis);
                effect.transformAttachmentBasis(basis, sampleFraction);
                capture(classifierInput, effect, componentId, geometry, sample, basis);

                VolumeSliceBatch.Visibility visibility = batch.classify(classifierInput, camera);
                if (visibility == VolumeSliceBatch.Visibility.INVALID) {
                    if (count == VolumeSliceBatch.MAX_ROWS) {
                        omittedRows++;
                        clearCapturedInput(classifierInput);
                        continue;
                    }
                    return invalidate(batch.classificationDiagnosticCode(), batch.classificationDiagnostic());
                }
                if (visibility == VolumeSliceBatch.Visibility.OUTSIDE_VIEW) {
                    clearCapturedInput(classifierInput);
                    continue;
                }
                int slot = count;
                if (count == VolumeSliceBatch.MAX_ROWS) {
                    omittedRows++;
                    slot = 0;
                    for (int i = 1; i < count; i++) if (compare(rows[i], rows[slot]) > 0) slot = i;
                    if (compare(classifierInput, rows[slot]) >= 0) {
                        clearCapturedInput(classifierInput);
                        continue;
                    }
                } else {
                    count++;
                }
                capture(rows[slot], effect, componentId, geometry, sample, basis);
                clearCapturedInput(classifierInput);
            }
        }
        visibleRows = count;
        VolumeSlicePayload payload = batch.prepareAdaptive(rows, count, camera);
        clearCapturedInputs();
        framePrepared = true;
        lastPreparedIssuedVertices = payload.valid() ? payload.actualIssuedVertices() : 0L;
        lastDiagnostic = !payload.valid() ? payload.diagnostic() : omittedRows == 0 ? ""
                : "Volume row capacity reached; additional rows omitted";
        return payload;
    }

    private static int compare(VolumeSliceInput a, VolumeSliceInput b) {
        int sequence = Long.compare(a.instanceSequence(), b.instanceSequence());
        return sequence == 0 ? a.componentId().compareTo(b.componentId()) : sequence;
    }

    private static void capture(
            VolumeSliceInput destination, VdfInstance effect, String componentId,
            Model.VolumeFieldGeometry geometry, dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample sample,
            double[] basis
    ) {
        destination.capture(effect.instanceSequence(), componentId, geometry,
                sample.opacity, sample.colorR, sample.colorG, sample.colorB,
                effect.core().particleRandomSeed(), effect.core().phaseVisit(),
                sample.x, sample.y, sample.z, basis, 0, sample.scaleX, sample.scaleY, sample.scaleZ);
    }

    private boolean hasVolumeCandidate(List<VdfInstance> effects) {
        for (int effectIndex = 0; effectIndex < effects.size(); effectIndex++) {
            VdfInstance effect = effects.get(effectIndex);
            if (effect == null || !effect.isPresentationReady()) continue;
            for (int row = 0; row < effect.current.count; row++) {
                Model.Component component = effect.definition().components().get(effect.current.ids[row]);
                if (component == null) continue;
                Model.Geometry geometry = effect.definition().geometries().get(component.geometry());
                if (geometry != null && geometry.spec() instanceof Model.VolumeFieldGeometry
                        && effect.current.states[row] == Model.ComponentStatus.ACTIVE && effect.current.emitted[row] != 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private void ensureCpuStorage() {
        if (batch != null) return;
        batch = new VolumeSliceBatch();
        rows = new VolumeSliceInput[VolumeSliceBatch.MAX_ROWS];
        for (int i = 0; i < rows.length; i++) rows[i] = new VolumeSliceInput();
        classifierInput = new VolumeSliceInput();
    }

    /** Drops component-id references as soon as the batch has copied its scalar input. */
    private void clearCapturedInputs() {
        if (rows != null) for (VolumeSliceInput row : rows) clearCapturedInput(row);
        if (classifierInput != null) clearCapturedInput(classifierInput);
    }

    private static void clearCapturedInput(VolumeSliceInput input) {
        if (input != null) input.capture(0L, null, null,
                0.0, 0.0, 0.0, 0.0, 0L, 0L,
                0.0, 0.0, 0.0, null, 0, 0.0, 0.0, 0.0);
    }

    private VolumeSlicePayload invalidate(VolumeSlicePayload.Diagnostic code, String detail) {
        ensureCpuStorage();
        batch.payload().invalidate(code, detail);
        clearCapturedInputs();
        visibleRows = 0;
        omittedRows = 0;
        framePrepared = true;
        lastPreparedIssuedVertices = 0L;
        lastDiagnostic = detail;
        return batch.payload();
    }

    private void invalidatePreviousPayload() {
        clearCapturedInputs();
        visibleRows = 0;
        omittedRows = 0;
        framePrepared = false;
        lastPreparedIssuedVertices = 0L;
        lastDiagnostic = "";
        if (batch != null) batch.payload().invalidate(VolumeSlicePayload.Diagnostic.NOT_PREPARED,
                "No visible VOLUME_FIELD rows in the current frame");
    }

    @Override public boolean preparedValid() {
        return framePrepared && batch != null && batch.payload().valid();
    }

    @Override public long preparedIssuedVertices() {
        return preparedValid() ? lastPreparedIssuedVertices : 0L;
    }

    public VolumeSlicePayload payload() {
        return framePrepared && batch != null ? batch.payload() : null;
    }

    public long actualDensityEvaluations() { return batch == null ? 0L : batch.actualDensityEvaluations(); }
    public long plannedDensityEvaluations() { return batch == null ? 0L : batch.plannedDensityEvaluations(); }
    public int visibleRowCount() { return visibleRows; }
    public int omittedRowCount() { return omittedRows; }
    public int lastIssuedVertices() { return lastIssuedVertices; }
    public String lastDiagnostic() { return lastDiagnostic; }
    public boolean hasCpuBatch() { return batch != null; }
    public boolean hasGlPass() { return glPass != null; }

    /** Records the same prepared payload without GL for deterministic bridge tests. */
    long submitRecording(VolumeSliceBatch.RecordingSink sink, boolean admitted) {
        lastIssuedVertices = 0;
        if (!admitted || !preparedValid() || preparedIssuedVertices() == 0L) return 0L;
        long issued = batch.submit(sink);
        lastIssuedVertices = Math.toIntExact(issued);
        return issued;
    }

    /** Submits the admitted payload directly before distortion; GL resources are created on demand. */
    public int render(RenderTarget target, boolean admitted) {
        lastIssuedVertices = 0;
        if (!admitted || !preparedValid() || preparedIssuedVertices() == 0L) return 0;
        if (glPass == null) glPass = new VolumeSliceGlPass();
        try {
            return glPass.render(target, batch.payload());
        } finally {
            lastIssuedVertices = glPass.lastIssuedVertices();
            if (!glPass.lastDiagnostic().isEmpty()) lastDiagnostic = glPass.lastDiagnostic();
        }
    }

    /** Clears frame payload and source metadata while preserving bounded CPU capacity. */
    public void finishFrame() {
        invalidatePreviousPayload();
        if (glPass != null) glPass.reset();
    }

    /** World-reset cleanup keeps CPU capacity but invalidates all frame admission. */
    public void reset() {
        beginFrame();
    }

    @Override public void close() {
        if (closed) return;
        if (glPass != null) {
            glPass.close();
            glPass = null;
        }
        if (batch != null) batch.payload().invalidate(VolumeSlicePayload.Diagnostic.NOT_PREPARED,
                "Volume render pipeline is closed");
        rows = null;
        classifierInput = null;
        batch = null;
        framePrepared = false;
        visibleRows = 0;
        omittedRows = 0;
        lastPreparedIssuedVertices = 0L;
        lastIssuedVertices = 0;
        closed = true;
    }
}
