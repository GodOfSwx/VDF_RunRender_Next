package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.AerodynamicMailbox;
import dev.archetype.vfx.core.wake.AerodynamicSnapshot;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Unified, high-performance runtime coordinator for aerodynamic supersonic VFX rendering.
 *
 * Coordinates:
 * 1. Attached supersonic shockwaves (conical and detached bow) via {@link AttachedShockRenderer}.
 * 2. Continuous curved sheath via {@link ContinuousSheathRenderer}.
 * 3. World-anchored wake pulses and broken crescent arcs via {@link CrescentArcRenderer}.
 *
 * Implements:
 * - Lock-free CAS snapshot consumption from {@link AerodynamicMailbox}.
 * - Idempotent reader retention across frames when no new snapshot is published.
 * - Strict 0-byte heap allocation during the render loop (Iron Rule 3).
 * - Vanilla Minecraft shader pipeline compatibility (Iron Rule 2).
 */
public final class AerodynamicVfxRenderer {

    private final AttachedShockRenderer attachedShockRenderer;
    private final ContinuousSheathRenderer sheathRenderer;
    private final CrescentArcRenderer crescentArcRenderer;
    private final FlowCutRenderer flowCutRenderer=new FlowCutRenderer();
    private boolean applyAngularMasking = true;

    public AerodynamicVfxRenderer() {
        this.attachedShockRenderer = new AttachedShockRenderer();
        this.sheathRenderer = new ContinuousSheathRenderer();
        this.crescentArcRenderer = new CrescentArcRenderer();
    }

    public AerodynamicVfxRenderer(AttachedShockRenderer shockRenderer,
                                  ContinuousSheathRenderer sheathRenderer,
                                  CrescentArcRenderer crescentRenderer) {
        this.attachedShockRenderer = shockRenderer;
        this.sheathRenderer = sheathRenderer;
        this.crescentArcRenderer = crescentRenderer;
    }

    public void setApplyAngularMasking(boolean apply) {
        this.applyAngularMasking = apply;
    }

    public boolean isApplyAngularMasking() {
        return applyAngularMasking;
    }

    public AttachedShockRenderer getAttachedShockRenderer() {
        return attachedShockRenderer;
    }

    public ContinuousSheathRenderer getSheathRenderer() {
        return sheathRenderer;
    }

    public CrescentArcRenderer getCrescentArcRenderer() {
        return crescentArcRenderer;
    }

    /**
     * Checks if a definition explicitly enables aerodynamic supersonic VFX presentation.
     */
    public static boolean enabled(dev.archetype.vfx.core.Model.Definition definition) {
        if (definition == null) {
            return false;
        }
        return dev.archetype.vfx.core.wake.LegacyAerodynamicsAdapter.resolveAerodynamics(definition).enabled();
    }

    /**
     * Renders aerodynamic VFX from the provided mailbox into a direct VertexConsumer.
     * Zero allocation in steady state.
     *
     * @param mailbox SPSC lock-free snapshot mailbox
     * @param consumer direct vertex consumer
     * @param camera camera world position for double-precision translation
     * @param view view projection matrix
     * @param alphaScale overall alpha multiplier in [0, 1]
     * @param wire whether to render as wireframe lines
     */
    public void render(AerodynamicMailbox mailbox, VertexConsumer consumer,
                       Vec3 camera, Matrix4f view,
                       float alphaScale, boolean wire) {
        render(mailbox, consumer, camera, view, alphaScale, wire, Double.NaN, Double.NaN, Double.NaN);
    }

    /**
     * Renders aerodynamic VFX from mailbox with subtick interpolated projectile head.
     */
    public void render(AerodynamicMailbox mailbox, VertexConsumer consumer,
                       Vec3 camera, Matrix4f view,
                       float alphaScale, boolean wire,
                       double subtickHeadX, double subtickHeadY, double subtickHeadZ) {
        render(mailbox, consumer, camera, 0.0, 0.0, 1.0, view, alphaScale, wire,
                subtickHeadX, subtickHeadY, subtickHeadZ, true, true, true);
    }

    /**
     * Renders aerodynamic VFX from mailbox with camera look vector and layer admission controls.
     */
    public void render(AerodynamicMailbox mailbox, VertexConsumer consumer,
                       Vec3 camera, double lookX, double lookY, double lookZ, Matrix4f view,
                       float alphaScale, boolean wire,
                       double subtickHeadX, double subtickHeadY, double subtickHeadZ,
                       boolean allowShock, boolean allowSheath, boolean allowPulses) {
        if (mailbox == null || consumer == null || alphaScale <= 0.0f) {
            return;
        }

        // Poll mailbox for newer snapshot for standalone callers; BasicRenderBackend calls renderSnapshot directly
        mailbox.poll();
        AerodynamicSnapshot snapshot = mailbox.getReaderBuffer();

        renderSnapshot(snapshot, consumer, camera, lookX, lookY, lookZ, view, alphaScale, wire,
                subtickHeadX, subtickHeadY, subtickHeadZ, allowShock, allowSheath, allowPulses);
    }

    /**
     * Renders a direct AerodynamicSnapshot into the VertexConsumer.
     *
     * @param snapshot bitwise snapshot
     * @param consumer target vertex consumer
     * @param camera camera world position
     * @param view view projection matrix
     * @param alphaScale overall alpha multiplier
     * @param wire whether to render as wireframe
     */
    public void renderSnapshot(AerodynamicSnapshot snapshot, VertexConsumer consumer,
                               Vec3 camera, Matrix4f view,
                               float alphaScale, boolean wire) {
        renderSnapshot(snapshot, consumer, camera, 0.0, 0.0, 1.0, view, alphaScale, wire,
                Double.NaN, Double.NaN, Double.NaN, true, true, true);
    }

    /**
     * Renders a direct AerodynamicSnapshot with optional subtick head attachment.
     */
    public void renderSnapshot(AerodynamicSnapshot snapshot, VertexConsumer consumer,
                               Vec3 camera, Matrix4f view,
                               float alphaScale, boolean wire,
                               double subtickHeadX, double subtickHeadY, double subtickHeadZ) {
        renderSnapshot(snapshot, consumer, camera, 0.0, 0.0, 1.0, view, alphaScale, wire,
                subtickHeadX, subtickHeadY, subtickHeadZ, true, true, true);
    }

    /**
     * Renders a direct AerodynamicSnapshot with look-vector depth sorting and independent layer admission.
     */
    public void renderSnapshot(AerodynamicSnapshot snapshot, VertexConsumer consumer,
                               Vec3 camera, double lookX, double lookY, double lookZ, Matrix4f view,
                               float alphaScale, boolean wire,
                               double subtickHeadX, double subtickHeadY, double subtickHeadZ,
                               boolean allowShock, boolean allowSheath, boolean allowPulses) {
        renderSnapshot(snapshot, consumer, camera, lookX, lookY, lookZ, view, alphaScale, wire,
                subtickHeadX, subtickHeadY, subtickHeadZ, allowShock, allowSheath, allowPulses,
                attachedShockRenderer.getSectors(), attachedShockRenderer.getRings(),
                sheathRenderer.getSectors(),
                crescentArcRenderer.getSectors(), crescentArcRenderer.getRings());
    }

    public void renderSnapshot(AerodynamicSnapshot snapshot, VertexConsumer consumer,
                               Vec3 camera, double lookX, double lookY, double lookZ, Matrix4f view,
                               float alphaScale, boolean wire,
                               double subtickHeadX, double subtickHeadY, double subtickHeadZ,
                               boolean allowShock, boolean allowSheath, boolean allowPulses,
                               int shockSectors, int shockRings, int sheathFacets,
                               int pulseSectors, int pulseRings) {
        if (snapshot == null || !snapshot.active || consumer == null || alphaScale <= 0.0f) {
            return;
        }

        if(snapshot.stylePresetOrdinal==FlowCutRenderer.PRESET_ORDINAL){
            flowCutRenderer.render(snapshot,consumer,camera,lookX,lookY,lookZ,view,alphaScale,wire,
                    subtickHeadX,subtickHeadY,subtickHeadZ,allowShock,allowPulses,applyAngularMasking,
                    shockSectors,shockRings,pulseSectors,pulseRings);
            return;
        }

        // 1. Attached supersonic shockwave (only when projectile is alive and M > 1.0)
        if (allowShock && snapshot.projectileAlive && snapshot.mach > 1.0) {
            attachedShockRenderer.renderShock(consumer, snapshot, camera, view, alphaScale, wire,
                    subtickHeadX, subtickHeadY, subtickHeadZ, shockSectors, shockRings);
        }

        // 2. Continuous curved sheath along true trajectory polyline
        if (allowSheath && snapshot.sheathPolyline != null && snapshot.sheathPolyline.getPointCount() >= 2) {
            double sRadius = snapshot.visualScaleRadius > 0.0 ? snapshot.visualScaleRadius : 1.0;
            float rimMul = (Float.isFinite(snapshot.visualRimBrightness) && snapshot.visualRimBrightness >= 0.0f) ? snapshot.visualRimBrightness : 1.0f;
            sheathRenderer.renderSheath(consumer, snapshot.sheathPolyline, snapshot.baseRadius * sRadius,
                    camera, view, Math.clamp(alphaScale * rimMul, 0.0f, 1.0f), wire, subtickHeadX, subtickHeadY, subtickHeadZ, sheathFacets, snapshot.stylePresetOrdinal, snapshot.visualDecayPower);
        }

        // 3. World-anchored wake pulses with broken crescent arcs
        if (allowPulses && snapshot.activePulseCount > 0) {
            crescentArcRenderer.sortBackToFront(snapshot, camera.x, camera.y, camera.z, lookX, lookY, lookZ);
            crescentArcRenderer.renderPulses(consumer, snapshot, camera, view, alphaScale,
                    applyAngularMasking, wire, pulseRings, pulseSectors);
        }
    }

    /**
     * Renders aerodynamic VFX from the provided mailbox into the MultiBufferSource.
     *
     * @param mailbox SPSC lock-free snapshot mailbox
     * @param buffers multi-buffer source for vertex batching
     * @param camera camera world position for double-precision translation
     * @param view view projection matrix
     * @param alphaScale overall alpha multiplier in [0, 1]
     * @param wire whether to render as wireframe lines
     */
    public void render(AerodynamicMailbox mailbox, MultiBufferSource buffers,
                       Vec3 camera, Matrix4f view,
                       float alphaScale, boolean wire) {
        render(mailbox, buffers, camera, view, alphaScale, wire, Double.NaN, Double.NaN, Double.NaN);
    }

    /**
     * Renders aerodynamic VFX from mailbox into MultiBufferSource with subtick head attachment.
     */
    public void render(AerodynamicMailbox mailbox, MultiBufferSource buffers,
                       Vec3 camera, Matrix4f view,
                       float alphaScale, boolean wire,
                       double subtickHeadX, double subtickHeadY, double subtickHeadZ) {
        if (mailbox == null || buffers == null || alphaScale <= 0.0f) {
            return;
        }

        var renderType = wire ? PlaybackRenderTypes.WIRE : PlaybackRenderTypes.WAKE_DOME_ALPHA;
        VertexConsumer consumer = buffers.getBuffer(renderType);
        render(mailbox, consumer, camera, view, alphaScale, wire, subtickHeadX, subtickHeadY, subtickHeadZ);
    }

    /**
     * Renders a direct AerodynamicSnapshot into the MultiBufferSource.
     *
     * @param snapshot bitwise snapshot
     * @param buffers multi-buffer source
     * @param camera camera world position
     * @param view view projection matrix
     * @param alphaScale overall alpha multiplier
     * @param wire whether to render as wireframe
     */
    public void renderSnapshot(AerodynamicSnapshot snapshot, MultiBufferSource buffers,
                               Vec3 camera, Matrix4f view,
                               float alphaScale, boolean wire) {
        if (snapshot == null || !snapshot.active || buffers == null || alphaScale <= 0.0f) {
            return;
        }

        var renderType = wire ? PlaybackRenderTypes.WIRE : PlaybackRenderTypes.WAKE_DOME_ALPHA;
        VertexConsumer consumer = buffers.getBuffer(renderType);
        renderSnapshot(snapshot, consumer, camera, view, alphaScale, wire);
    }
}
