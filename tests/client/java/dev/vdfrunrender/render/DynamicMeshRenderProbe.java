package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sun.management.ThreadMXBean;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfMeshDebugOverlay;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import dev.vdfrunrender.VdfRunRenderMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Matrix4f;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/**
 * Real-client probe for dynamic meshes (continuous tubular rods and fixed-grid cloth).
 * Verifies topology caching, smooth camera-relative interpolation, double-sided rendering,
 * monotonic UVs, conservative bounds enclosure, wireframe rasterization, pause/resume determinism,
 * zero steady-state heap allocations, and Section 6.1 performance workload targets.
 */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class DynamicMeshRenderProbe {
    private static final Path OUT = Path.of(System.getProperty(
            "vdfrunrender.dynamicMeshProbe.output", "../runtime/build/reports/dynamic-mesh-probe"));
    /**
     * A host-precommitted run id makes the report identity unambiguous, so a stale receipt can
     * never be accepted as this attempt.
     */
    static String expectedRunId(String property, String fallbackPrefix) {
        var expected = System.getProperty(property);
        return expected != null && !expected.isBlank()
                ? expected : fallbackPrefix + java.util.UUID.randomUUID();
    }
    /** Fault mode writes here only; other modes' outputs are never overwritten. */
    static Path FAULT_OUT = Path.of(System.getProperty("vdfrunrender.dynamicMeshProbe.faultOutput",
            "../runtime/build/reports/dynamic-mesh-probe/backend-fault"));
    private static final ResourceLocation WHIP_ASSET = ResourceLocation.parse("vdfrunrender:test/mesh_whip");    private static final ResourceLocation CLOTH_ASSET = ResourceLocation.parse("vdfrunrender:test/mesh_cloth");
    private static final Vec3 WHIP_EYE = new Vec3(0.0, -1.5, 4.0);
    private static final Vec3 WHIP_TARGET = new Vec3(0.0, -1.5, 0.0);
    private static final Vec3 CLOTH_EYE = new Vec3(0.0, -1.0, 3.5);
    private static final Vec3 CLOTH_TARGET = new Vec3(0.0, -1.0, 0.0);
    private static boolean done;

    private DynamicMeshRenderProbe() {}
    // ==================== C2 RENDER-FAULT MODE ====================
    // Opt-in via -Dvdfrunrender.dynamicMeshProbe.backendFaultOnly=true. Title screen, no world.
    // Proves that an exception thrown AFTER one complete quad is queued but BEFORE the next
    // getBuffer reaches the real vanilla flush: it escapes the backend, the profiler records a
    // FAILED frame with the queued vertices, and the SAME backend + SAME BufferSource recover to
    // a healthy image afterwards.
    //
    // Test seams, stated precisely: the default case arms a test-owned BufferSource and needs no
    // production seam. The opt-in finally case passes an optional setup-owned after-operation
    // observer through a package-private BasicRenderBackend constructor; that observer runs AFTER
    // each real cleanup action, and production constructs the backend with a null observer. There
    // is no global hot-path fault switch and no public fault API.

    private static final String BF_DEF_ID = "vdfrunrender:c2/fault_billboard";
    private static final int BF_FROZEN_TICKS = 20;
    private static final double BF_FROZEN_AGE = BF_FROZEN_TICKS * 0.05;

    /** Exact sentinel thrown by the test-only source; identity is the proof it is the one caught. */
    static final class InjectedRenderFault extends RuntimeException {
        private static final long serialVersionUID = 1L;
        InjectedRenderFault(String message) { super(message); }
    }

    /**
     * Opt-in forwarding consumer for the INCOMPLETE-VERTEX case. It is bound to the REAL vanilla
     * builder returned by {@code super.getBuffer}: that builder accepts the position, and the first
     * required {@code setColor} throws ONE stable sentinel BEFORE the color reaches the builder. The
     * real builder is therefore genuinely left with a position and no Color, which the later vanilla
     * build reports as a missing-element failure.
     *
     * <p>Every other element delegates to the same real consumer and returns this wrapper. The
     * injection consumes itself; {@link #disarm()} makes recovery frames pass through untouched.
     * Nothing here inspects, resets or mutates builder/ByteBufferBuilder internals.
     */
    static final class IncompleteVertexConsumer implements VertexConsumer {
        private final FaultBufferSource owner;
        private VertexConsumer delegate;
        private boolean armed;
        private int vertexCalls, colorCalls, injections;
        private boolean positionWritten, colorWritten;

        IncompleteVertexConsumer(FaultBufferSource owner) { this.owner = owner; }

        IncompleteVertexConsumer bind(VertexConsumer target) { delegate = target; return this; }

        /** Arms ONE injection and clears this frame's counters. Never touches native state. */
        void arm() {
            armed = true;
            vertexCalls = 0;
            colorCalls = 0;
            injections = 0;
            positionWritten = false;
            colorWritten = false;
        }

        void disarm() { armed = false; }

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            delegate.addVertex(x, y, z);
            vertexCalls++;
            positionWritten = true;
            return this;
        }

        @Override public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            colorCalls++;
            if (armed) {
                armed = false;
                injections++;
                throw owner.incompleteVertexSentinel();
            }
            delegate.setColor(red, green, blue, alpha);
            colorWritten = true;
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) { delegate.setUv(u, v); return this; }
        @Override public VertexConsumer setUv1(int u, int v) { delegate.setUv1(u, v); return this; }
        @Override public VertexConsumer setUv2(int u, int v) { delegate.setUv2(u, v); return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) {
            delegate.setNormal(x, y, z);
            return this;
        }

        boolean armed() { return armed; }
        boolean positionWritten() { return positionWritten; }
        boolean colorWritten() { return colorWritten; }
        int injections() { return injections; }
        int vertexCalls() { return vertexCalls; }
        int colorCalls() { return colorCalls; }
    }

    /**
     * Pure arming/counting gate. The REAL {@link FaultBufferSource#getBuffer} and the headless test
     * both call {@link #beforeGetBuffer()}, so there is exactly one implementation of the decision.
     * It allocates no native resource, so JUnit can exercise it without a GL context.
     */
    static final class FaultGate {
        private int calls;
        private int throwAtCall = -1;
        private boolean fired;

        /** Arm so that the NEXT n-th getBuffer throws exactly once. */
        void armOnCall(int n) {
            calls = 0;
            throwAtCall = n;
            fired = false;
        }

        /** Legacy default case: fail on the second getBuffer. */
        void armOnSecondCall() {
            armOnCall(2);
        }

        /**
         * Counts one getBuffer and reports whether THIS call must fail. Consumes the arming, so a
         * later healthy/recovery frame is untouched.
         */
        boolean beforeGetBuffer() {
            calls++;
            if (throwAtCall > 0 && calls == throwAtCall) {
                throwAtCall = -1;
                fired = true;
                return true;
            }
            return false;
        }

        boolean fired() { return fired; }
        int calls() { return calls; }
    }

    /**
     * Test-only {@code BufferSource}: it IS the production {@link VfxBufferSource} owner, so the
     * abort the backend actually invokes is the production one. Every non-fault call goes through
     * the real parent vanilla path (actual native GL). It owns the {@link FaultGate} decision and
     * exactly ONE native buffer, inherited from the production owner — there is no second native
     * allocation and no separate close.
     */
    static final class FaultBufferSource extends VfxBufferSource {
        private final InjectedRenderFault sentinel = new InjectedRenderFault(
                "C2 injected render fault after one complete quad");
        private final InjectedRenderFault secondarySentinel = new InjectedRenderFault(
                "C2 injected cleanup endBatch fault");
        private final InjectedRenderFault incompleteVertexSentinel = new InjectedRenderFault(
                "C2 injected incomplete-vertex fault before Color");
        private final FaultGate gate = new FaultGate();
        private final IncompleteVertexConsumer incompletes = new IncompleteVertexConsumer(this);
        // Abort observation ONLY: counted around the REAL production super call. This override
        // never peeks at raw bytes, never builds, never resets the fixture and never drains.
        private int discardAttempts;
        private int discardCompletions;

        // ---- incomplete-vertex opt-in ----
        // Inert unless this case enables it: no other case wraps getBuffer, so their behavior and
        // their receipts keep their exact old shape.
        private boolean incompleteVertexPolicyEnabled;

        // ---- secondary-cleanup observation ----
        // OPT-IN: both the injection and the observation are inert unless the secondary case
        // enables them, so the original getBufferAfterOneQuad case keeps its exact old behavior.
        private boolean secondaryPolicyEnabled;
        private boolean cleanupPhase;
        private boolean cleanupSecondaryPending;
        private int cleanupAttempts;
        private final List<RenderType> cleanupAttemptTypes = new ArrayList<>();
        private final List<RenderType> armedGetBufferTypes = new ArrayList<>();

        FaultBufferSource() {
            super(786432);
        }

        void armOnSecondCall() { armOnCall(2); }

        /**
         * The single ARM boundary. Resets the gate AND this frame's observation lists, so types
         * recorded by earlier healthy frames (baseline A/B) can never be mistaken for the armed
         * frame's. Native builders are deliberately NOT reset or drained here.
         */
        void armOnCall(int n) {
            gate.armOnCall(n);
            armedGetBufferTypes.clear();
            cleanupAttemptTypes.clear();
            cleanupAttempts = 0;
            cleanupPhase = false;
            cleanupSecondaryPending = false;
        }

        /** Enables the secondary-cleanup injection/observation for this source (opt-in only). */
        void enableSecondaryCleanup() {
            secondaryPolicyEnabled = true;
        }

        /** Enables the incomplete-vertex forwarding consumer for this source (opt-in only). */
        void enableIncompleteVertexFault() {
            incompleteVertexPolicyEnabled = true;
        }

        /** The single reusable forwarding consumer; bound per getBuffer, never recreated. */
        IncompleteVertexConsumer incompletes() { return incompletes; }

        InjectedRenderFault incompleteVertexSentinel() { return incompleteVertexSentinel; }

        boolean incompleteVertexPolicyEnabled() { return incompleteVertexPolicyEnabled; }

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            // Same decision function the headless test exercises — no second implementation.
            if (gate.beforeGetBuffer()) {
                // Only the armed frame reaches here.
                if (secondaryPolicyEnabled) {
                    cleanupPhase = true;
                    cleanupSecondaryPending = true;
                }
                throw sentinel;
            }
            // Record successful getBuffer calls. Healthy frames before arming also append here,
            // but armOnCall() CLEARS the list, so only the armed failure frame's types are read.
            if (gate.calls() > 0 && !gate.fired()) armedGetBufferTypes.add(type);
            var real = super.getBuffer(type);
            // Incomplete-vertex case ONLY: hand the production emitter the forwarding wrapper so a
            // real position is accepted by the real builder before the injected Color failure.
            return incompleteVertexPolicyEnabled ? incompletes.bind(real) : real;
        }

        @Override
        public void endBatch(RenderType type) {
            if (cleanupPhase) {
                cleanupAttempts++;
                cleanupAttemptTypes.add(type);
                if (cleanupSecondaryPending) {
                    cleanupSecondaryPending = false;  // consume once
                    throw secondarySentinel;
                }
            }
            super.endBatch(type);
        }

        /** Stops observing cleanup after the backend returned, so recovery flushes are untouched. */
        void endCleanupObservation() {
            cleanupPhase = false;
        }

        /**
         * Counts the REAL production abort: it delegates the entire body to
         * {@link VfxBufferSource#discardPending()} and records only attempt/completion. It never
         * inspects or resets native state, so it cannot heal the failure it is observing.
         */
        @Override
        public void discardPending() {
            discardAttempts++;
            super.discardPending();
            discardCompletions++;
        }

        int discardAttempts() { return discardAttempts; }
        int discardCompletions() { return discardCompletions; }

        List<RenderType> observedGetBufferTypes() { return List.copyOf(armedGetBufferTypes); }
        List<RenderType> cleanupAttemptTypes() { return List.copyOf(cleanupAttemptTypes); }
        int cleanupAttempts() { return cleanupAttempts; }
        boolean cleanupSecondaryPending() { return cleanupSecondaryPending; }
        boolean secondaryPolicyEnabled() { return secondaryPolicyEnabled; }

        /** Closes the ONE production-owned native buffer. Idempotent; never touches MC's source. */
        void closeOwned() {
            close();
        }
        boolean ownedNativeClosed() { return isClosed(); }

        InjectedRenderFault sentinel() { return sentinel; }
        InjectedRenderFault secondarySentinel() { return secondarySentinel; }
        boolean fired() { return gate.fired(); }
        int getBufferCalls() { return gate.calls(); }
        FaultGate gate() { return gate; }
        /** Observed through the PROTECTED vanilla field on our own instance: no reflection. */
        int pendingBuilderCount() { return startedBuilders.size(); }
        boolean lastSharedTypePresent() { return lastSharedType != null; }
    }

    /**
     * Test-owned cleanup observer for the finally-case. It NEVER performs or replaces a cleanup
     * action: the backend runs each real action first, then calls {@link #afterStep}. It records
     * which real steps completed and, while armed, throws two stable distinct exceptions once each
     * AFTER a real early action and once AFTER a real late action.
     *
     * <p>Injected contract coverage: the throw happens at an injected boundary after a successful
     * real operation. It does not prove that the operation itself failed, nor recovery from a
     * fatal VM error.
     */
    static final class CleanupFaultObserver implements RenderCleanupRunner.Observer {
        /** Injected after this many completed steps: an early RuntimeException boundary. */
        static final int EARLY_AFTER_STEP = 3;   // gpuTimer.endFrame completed
        /** Injected after this many completed steps: a late Error boundary. */
        static final int LATE_AFTER_STEP = 8;    // quality.release completed

        private final RuntimeException early = new IllegalStateException("injected early cleanup fault");
        private final Error late = new InjectedCleanupError("injected late cleanup fault");
        private final List<Integer> completed = new ArrayList<>();
        private boolean armed;
        private boolean earlyFired;
        private boolean lateFired;

        void arm() {
            armed = true;
            earlyFired = false;
            lateFired = false;
            completed.clear();
        }

        /** Stops injecting, so the healthy recovery frame runs a normal sequence. */
        void disarm() { armed = false; }

        @Override public void afterStep(int index) {
            // Disarmed: do nothing at all, so baseline/recovery frames neither observe nor inject.
            if (!armed) return;
            completed.add(index);          // recorded BEFORE any throw for this boundary
            if (index == EARLY_AFTER_STEP && !earlyFired) {
                earlyFired = true;
                throw early;
            }
            if (index == LATE_AFTER_STEP && !lateFired) {
                lateFired = true;
                throw late;
            }
        }

        RuntimeException early() { return early; }
        Error late() { return late; }
        List<Integer> completed() { return List.copyOf(completed); }
        boolean earlyFired() { return earlyFired; }
        boolean lateFired() { return lateFired; }
    }

    /** Non-fatal Error subclass used only for the injected late cleanup fault. */
    static final class InjectedCleanupError extends Error {
        private static final long serialVersionUID = 1L;
        InjectedCleanupError(String message) { super(message); }
    }

    /**
     * Borrowed-source canary for the incomplete case ONLY. It holds REAL facts read from the live
     * Minecraft-global source and the actual returned consumer; it never flushes, builds, drains or
     * resets the VFX owner. A standalone buffer canary, not a stand-in VFX renderer.
     */
    static final class Canary {
        /** Literal vertices authored by the helper; the contract, not a measured count. */
        static final int LITERAL_VERTEX_COUNT = SceneRenderProbe.AllocationSession.VERTICES_PER_CONTROL_QUAD;

        final MultiBufferSource.BufferSource source;
        final RenderType type;
        final VfxBufferSource vfxOwner;
        /** Reused diagnostic counter: measures the ACTUAL calls that reached the real consumer. */
        final CountingVertexConsumer counter = new CountingVertexConsumer();
        com.mojang.blaze3d.vertex.VertexConsumer queuedConsumer;
        int baseline, after = -1, queuedVertices = -1, baselineQueuedVertices = -1, recoveredGl = -1;
        String baselineSha, afterSha;
        boolean consumerSame;

        Canary(MultiBufferSource.BufferSource source, RenderType type, VfxBufferSource vfxOwner) {
            this.source = source;
            this.type = type;
            this.vfxOwner = vfxOwner;
        }

        /** True when the real type consolidates, so a second getBuffer must reuse the builder. */
        boolean consumesExistingBuilder() {
            return type.canConsolidateConsecutiveGeometry();
        }

        /**
         * Actual facts, not report literals. Identity is by reference: the global source is the
         * live one from {@code Minecraft.renderBuffers()}, and it is distinct from the VFX owner.
         */
        Map<String, Object> facts() {
            var map = new LinkedHashMap<String, Object>();
            map.put("sourceIsMcGlobal", source == Minecraft.getInstance().renderBuffers().bufferSource());
            map.put("sourceIsNotVfxOwner", source != vfxOwner);
            map.put("sourceClass", source.getClass().getName());
            map.put("queuedVertices", queuedVertices);
            map.put("baselineQueuedVertices", baselineQueuedVertices);
            map.put("literalVerticesPerQuad", LITERAL_VERTEX_COUNT);
            map.put("canConsolidateConsecutiveGeometry", consumesExistingBuilder());
            map.put("stableConsumer", consumerSame);
            map.put("baselinePixels", baseline);
            map.put("afterPixels", after);
            map.put("baselinePngSha256", baselineSha);
            map.put("afterPngSha256", afterSha);
            map.put("pngExact", baselineSha != null && baselineSha.equals(afterSha));
            map.put("glErrorAfterCanary", recoveredGl);
            return map;
        }
    }

    private static String faultBillboardVdf() {
        return """
                {"vdf_version":1,"id":"%s","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":0.5,"height":0.5}],
                 "materials":[{"id":"m","color":[0.25,0.85,0.35,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(BF_DEF_ID);
    }

    /**
     * Shared fixture producer: one particle-free billboard definition, a real manager, and three
     * frozen instances whose POSITIONS differ so a stale overdraw cannot pass as a correct image.
     */
    static final class FaultFixtures {
        /** Existing bundled PNG used by the textured variant; no new asset is authored. */
        static final String TEXTURE_ASSET = "vdfrunrender:textures/vfx/ring_soft.png";

        /** Default case fixture: OPAQUE plain color, getBuffer #2 after one complete quad. */
        static Model.Definition definition() {
            return dev.archetype.vfx.core.VdfLoader.load(faultBillboardVdf());
        }

        /**
         * Secondary-case plain fixture: same billboard in the ALPHA pass. Both actors in the
         * secondary case must share ONE pass, and the registry only allows an OPAQUE PNG on
         * non-billboard geometry, so the whole secondary fixture lives in ALPHA.
         */
        static Model.Definition secondaryDefinition() {
            return dev.archetype.vfx.core.VdfLoader.load(faultBillboardVdf().replace(
                    "\"blend\":\"OPAQUE\"", "\"blend\":\"ALPHA\""));
        }

        /**
         * Secondary-case textured fixture: same ALPHA billboard with the bundled PNG. Its vanilla
         * RenderType differs from the plain-color ALPHA one while staying in the SAME ALPHA pass.
         */
        static Model.Definition texturedDefinition() {
            return dev.archetype.vfx.core.VdfLoader.load(faultBillboardVdf().replace(
                    "\"materials\":[{\"id\":\"m\",\"color\":[0.25,0.85,0.35,1],\"blend\":\"OPAQUE\",\"lighting\":\"FULLBRIGHT\"}]",
                    "\"materials\":[{\"id\":\"m\",\"color\":[0.25,0.85,0.35,1],\"blend\":\"ALPHA\",\"lighting\":\"FULLBRIGHT\",\"texture\":\""
                            + TEXTURE_ASSET + "\"}]"));
        }

        /** capacity 3 / budget 8192, particle-free: no repeat of the old capacity-2 bug. */
        static VdfRuntimeManager manager() { return new VdfRuntimeManager(3, 8192); }

        static VdfInstance spawn(VdfRuntimeManager manager, Model.Definition definition,
                                 double x, double y, long seed) {
            var effect = manager.playDefinition(definition, new Vec3(x, y, 0), new Vec3(0, 0, 1),
                    Map.of(), seed);
            for (int i = 0; i < BF_FROZEN_TICKS; i++) effect.tick(0.05);
            if (manager.failureCount() != 0) throw new IllegalStateException(
                    "Fault fixture tick failure: " + manager.lastFailure());
            return effect;
        }

        /** Named actors with their ACTUAL positions/age/component counts — no pass flags. */
        static Map<String, Object> facts(VdfInstance healthy, VdfInstance faultFirst, VdfInstance faultSecond) {
            var map = new LinkedHashMap<String, Object>();
            map.put("healthy", actor(healthy));
            map.put("faultFirst", actor(faultFirst));
            map.put("faultSecond", actor(faultSecond));
            return map;
        }

        private static Map<String, Object> actor(VdfInstance effect) {
            var map = new LinkedHashMap<String, Object>();
            map.put("x", effect.pose.x);
            map.put("y", effect.pose.y);
            map.put("z", effect.pose.z);
            map.put("age", effect.current.effectTime);
            map.put("liveComponents", effect.current.count);
            return map;
        }

        private FaultFixtures() {}
    }

    private static void frameBackendFaultOnly() {
        var mc = Minecraft.getInstance();
        var registry = VdfDefinitionRegistry.INSTANCE.snapshot();
        if (mc.getOverlay() != null || registry.revision() == 0 || done) return;
        done = true;
        // Three ORIGINAL fault cases share one title screen. The default stays getBuffer #2 after
        // one complete quad; the opt-in secondary case fails getBuffer #3 after two distinct
        // RenderTypes are tracked; the opt-in finally case keeps the plain one-quad primary fault
        // and additionally injects cleanup failures AFTER real cleanup actions completed.
        boolean secondaryCase = Boolean.getBoolean(
                "vdfrunrender.dynamicMeshProbe.secondaryCleanupFault");
        boolean finallyCase = Boolean.getBoolean(
                "vdfrunrender.dynamicMeshProbe.finallyCleanupFault");
        boolean incompleteCase = Boolean.getBoolean(
                "vdfrunrender.dynamicMeshProbe.incompleteVertexFault");
        // The opt-ins are mutually exclusive; a conflicting pair fails closed rather than
        // silently picking one, so a report can never carry an ambiguous case label.
        int optIns = (finallyCase ? 1 : 0) + (secondaryCase ? 1 : 0) + (incompleteCase ? 1 : 0);
        if (optIns > 1) {
            throw new IllegalStateException("secondaryCleanupFault, finallyCleanupFault and "
                    + "incompleteVertexFault are mutually exclusive; enable at most one");
        }
        String faultCase = incompleteCase ? "incompleteVertexMissingColor"
                : finallyCase ? "finallyCleanupAfterRenderFault"
                : secondaryCase ? "secondaryCleanupAfterTwoTypes" : "getBufferAfterOneQuad";
        // No world is opened in this title mode, so the window-focus option is left alone.
        var report = new LinkedHashMap<String, Object>();
        report.put("probe", "dynamic-mesh-backend-fault");
        report.put("mode", "backendFaultOnly");
        report.put("faultCase", faultCase);
        report.put("scope", incompleteCase
                ? "One real ALPHA billboard vertex: the real vanilla builder accepts the position, "
                  + "then the FIRST setColor is interrupted before Color reaches the builder, so the "
                  + "backend's real cleanup drain hits vanilla build's missing-element failure. "
                  + "Interrupted-injection coverage only; not a general builder/GL-fault matrix."
                : finallyCase
                ? "getBuffer #2 primary fault on the plain billboard, PLUS two injected cleanup "
                  + "failures thrown AFTER real cleanup actions completed (early after gpuTimer.end, "
                  + "late custom Error after quality.release). Injected contract coverage: no natural "
                  + "driver/profiler fault and no fatal VM error is claimed."
                : secondaryCase
                ? "getBuffer #3 after two distinct ALPHA RenderTypes, then the FIRST cleanup "
                  + "endBatch throws; proves original identity + one suppressed secondary + the "
                  + "remaining textured type still drains. Not a general GL-fault matrix."
                : "getBuffer #2 fails after one complete quad; not a general GL-fault matrix");
        report.put("runId", expectedRunId("vdfrunrender.dynamicMeshProbe.expectedRunId", "fault-"));
        report.put("success", false);
        report.put("phase", "render-running");
        report.put("environment", environment());
        VdfRuntimeManager manager = null;
        SceneRenderProbe.AllocationSession session = null;
        BasicRenderBackend backendA = null;
        BasicRenderBackend backendB = null;
        FaultBufferSource source = null;
        var cleanupFailures = new ArrayList<String>();
        boolean aDoubleCloseOk = false;
        boolean bClosedOk = false;
        boolean sourceNativeClosed = false;
        try {
            // The finally case installs a test-owned observer that records which REAL cleanup
            // actions completed and throws once after an early and once after a late one.
            var cleanupProbe = finallyCase ? new CleanupFaultObserver() : null;
            backendA = cleanupProbe == null
                    ? new BasicRenderBackend()
                    : new BasicRenderBackend(new dev.vdfrunrender.diagnostics.VfxProfiler(), cleanupProbe);
            backendB = new BasicRenderBackend();
            // The secondary case puts ALL THREE actors in the SAME ALPHA pass: the registry only
            // permits an OPAQUE PNG on non-billboard geometry, and both tracked RenderTypes must
            // share one blend pass for the drain proof. The default case keeps OPAQUE untouched.
            // The incomplete-vertex case also uses the ALPHA plain fixture so its tracked attempt is
            // the real ctx type the production emitter asked for.
            var definition = (secondaryCase || incompleteCase)
                    ? FaultFixtures.secondaryDefinition() : FaultFixtures.definition();
            manager = FaultFixtures.manager();
            var healthy = FaultFixtures.spawn(manager, definition, 0.75, 0.75, 24901L);
            var faultFirst = FaultFixtures.spawn(manager, definition, -0.75, 0.75, 24902L);
            // The second faulting actor uses the textured variant so the two ALPHA RenderTypes differ.
            Model.Definition faultSecondDefinition = secondaryCase
                    ? FaultFixtures.texturedDefinition() : definition;
            var faultSecond = FaultFixtures.spawn(manager, faultSecondDefinition, -0.75, 1.5, 24903L);

            for (var backend : List.of(backendA, backendB)) {
                backend.profiler().setEnabled(true);
                backend.visibility().setEnabled(true);
                backend.quality().setEnabled(true);
            }
            var faultList = secondaryCase
                    ? List.of(faultFirst, faultSecond, healthy) // 3rd getBuffer = healthy, never reached
                    : incompleteCase ? List.of(faultFirst) // exactly one vertex/buffer, no 2nd actor
                    : List.of(faultFirst, faultSecond);
            var healthyList = List.of(healthy);

            session = SceneRenderProbe.AllocationSession.open(healthyList, new Vec3(0, 1, 5),
                    new Vec3(0, 1, 0), 2);
            source = new FaultBufferSource();
            // Opt-in only: the default one-quad case must keep its exact old behavior.
            if (secondaryCase) source.enableSecondaryCleanup();
            if (incompleteCase) source.enableIncompleteVertexFault();
            report.put("a", captureFaultPhase(session, backendA, healthyList, source, "fault-a1.png"));
            report.put("b1", captureFaultPhase(session, backendB, List.of(faultSecond),
                    session.buffersForCapture(), "fault-b1.png"));

            // ---- borrowed Minecraft-global buffer canary (incomplete case ONLY) ----
            // Resolved HERE, inside the Native method: a static field would initialise the vanilla
            // RenderType class during headless JUnit. The session now owns its source, so nothing in
            // this mode flushes Minecraft's global source except the two canary captures below.
            Canary canary = null;
            if (incompleteCase) {
                canary = new Canary(mc.renderBuffers().bufferSource(), PlaybackRenderTypes.OPAQUE,
                        source);
                // Drain ONLY this type first, so the borrowed baseline contains exactly the literal
                // quad. This is the single MC-global draw before the post-fault observation.
                canary.source.endBatch(canary.type);
                SceneRenderProbe.AllocationSession.queueControlQuad(canary.source, canary.type,
                        canary.counter);
                canary.baselineQueuedVertices = (int) canary.counter.vertices();
                canary.baseline = session.captureQueuedControlQuad(canary.source, canary.type,
                        "canary-a1.png", FAULT_OUT);
                canary.baselineSha = faultSha(Files.readAllBytes(FAULT_OUT.resolve("canary-a1.png")));
                // Requeue the SAME literal quad BEFORE the armed VFX fault: nothing may flush it
                // between here and the post-recovery capture.
                canary.queuedConsumer = SceneRenderProbe.AllocationSession.queueControlQuad(
                        canary.source, canary.type, canary.counter);
                // MEASURED by the counter that received the four real calls, not a literal.
                canary.queuedVertices = (int) canary.counter.vertices();
            }

            // ---- armed failure ----
            if (incompleteCase) {
                // No gate fault: the real getBuffer succeeds and the wrapper interrupts the vertex.
                source.armOnCall(-1);
                source.incompletes().arm();
            } else if (secondaryCase) source.armOnCall(3); else source.armOnSecondCall();
            // Arm the cleanup observer ONLY for the fault frame.
            if (cleanupProbe != null) cleanupProbe.arm();
            var faultVerdict = new LinkedHashMap<String, Object>();
            Throwable observed = null;
            try {
                session.renderUsing(backendA, faultList, source, 0.5F);
            } catch (Throwable failure) {
                observed = failure;
            }
            var profilerAfterFault = backendA.profiler().snapshot();
            Throwable expectedPrimary = incompleteCase
                    ? source.incompleteVertexSentinel() : source.sentinel();
            faultVerdict.put("threw", observed != null);
            faultVerdict.put("identityPreserved", observed == expectedPrimary);
            faultVerdict.put("observedType", observed == null ? null : observed.getClass().getName());
            faultVerdict.put("fired", incompleteCase
                    ? source.incompletes().injections() == 1 : source.fired());
            faultVerdict.put("getBufferCalls", source.getBufferCalls());
            faultVerdict.put("failedFrameFlag", profilerAfterFault.frame().failed());
            faultVerdict.put("verticesAfterFault", profilerAfterFault.frame().vertices());
            faultVerdict.put("pendingBuildersAfterFault", source.pendingBuilderCount());
            faultVerdict.put("lastSharedTypeAfterFault", source.lastSharedTypePresent());
            if (incompleteCase) {
                // Facts read from the wrapper's real call record and the REAL suppressed Throwables.
                var incomplete = source.incompletes();
                var suppressed = observed == null ? new Throwable[0] : observed.getSuppressed();
                String message = suppressed.length == 1 ? suppressed[0].getMessage() : null;
                faultVerdict.put("incompleteVertexCalls", incomplete.vertexCalls());
                faultVerdict.put("incompleteColorCalls", incomplete.colorCalls());
                faultVerdict.put("incompleteInjections", incomplete.injections());
                faultVerdict.put("positionWritten", incomplete.positionWritten());
                faultVerdict.put("colorWritten", incomplete.colorWritten());
                faultVerdict.put("consumerDisarmed", !incomplete.armed());
                faultVerdict.put("suppressedCount", suppressed.length);
                faultVerdict.put("suppressedClass", suppressed.length == 1
                        ? suppressed[0].getClass().getName() : null);
                faultVerdict.put("suppressedMessage", message);
                faultVerdict.put("suppressedIsMissingElements", message != null
                        && message.startsWith("Missing elements in vertex"));
                faultVerdict.put("suppressedMentionsColorElement", message != null
                        && message.contains("Color"));
                faultVerdict.put("suppressedIsNotPrimary",
                        suppressed.length == 1 && suppressed[0] != observed);
                // Identity of the ACTUAL supplied owner: the production type, not a look-alike.
                faultVerdict.put("sourceIsProductionOwner", source instanceof VfxBufferSource);
                faultVerdict.put("sourceClass", source.getClass().getName());
                // Counted around the real production abort; a borrowed source would show 0.
                faultVerdict.put("abortAttempted", source.discardAttempts());
                faultVerdict.put("abortCompleted", source.discardCompletions());
            }
            if (secondaryCase) {
                // Facts read from the REAL thrown object and the REAL observed types.
                var suppressed = observed == null ? new Throwable[0] : observed.getSuppressed();
                faultVerdict.put("suppressedCount", suppressed.length);
                faultVerdict.put("suppressedIsSecondary", suppressed.length == 1
                        && suppressed[0] == source.secondarySentinel());
                var observedTypes = source.observedGetBufferTypes();
                var attemptTypes = source.cleanupAttemptTypes();
                faultVerdict.put("getBufferTypeDistinct", observedTypes.size() >= 2
                        && observedTypes.get(0) != observedTypes.get(1));
                faultVerdict.put("cleanupAttemptCount", source.cleanupAttempts());
                faultVerdict.put("cleanupAttemptsMatchGetBufferOrder", attemptTypes.size() >= 2
                        && observedTypes.size() >= 2
                        && attemptTypes.get(0) == observedTypes.get(0)
                        && attemptTypes.get(1) == observedTypes.get(1));
                faultVerdict.put("cleanupSecondaryConsumed", !source.cleanupSecondaryPending());
            }
            report.put("fault", faultVerdict);
            if (finallyCase) {
                // All facts below come from the REAL thrown object and the REAL observed steps.
                var suppressed = observed == null ? new Throwable[0] : observed.getSuppressed();
                var completed = cleanupProbe.completed();
                faultVerdict.put("cleanupEarlyFired", cleanupProbe.earlyFired());
                faultVerdict.put("cleanupLateFired", cleanupProbe.lateFired());
                faultVerdict.put("cleanupCompletedStepCount", completed.size());
                faultVerdict.put("cleanupCompletedSteps", completed);
                faultVerdict.put("cleanupCompletedAll", completed.size() == RenderCleanupRunner.STEP_COUNT);
                faultVerdict.put("suppressedCount", suppressed.length);
                faultVerdict.put("suppressedEarlyIsSame", suppressed.length >= 1
                        && suppressed[0] == cleanupProbe.early());
                faultVerdict.put("suppressedLateIsSame", suppressed.length >= 2
                        && suppressed[1] == cleanupProbe.late());
                faultVerdict.put("suppressedEarlyType", suppressed.length >= 1
                        ? suppressed[0].getClass().getName() : null);
                faultVerdict.put("suppressedLateType", suppressed.length >= 2
                        ? suppressed[1].getClass().getName() : null);
                faultVerdict.put("suppressedLateIsError", suppressed.length >= 2
                        && suppressed[1] instanceof Error);
                // The original render fault is the getBuffer sentinel, not either cleanup object.
                faultVerdict.put("originalIsRenderSentinel", observed == source.sentinel());
                faultVerdict.put("originalIsNotCleanupObject",
                        observed != cleanupProbe.early() && observed != cleanupProbe.late());
            }
            // An UNEXPECTED exception is a real failure: record it and stop rather than continue.
            if (observed != null && observed != expectedPrimary) {
                cleanupFailures.add("unexpected exception escaped the render: " + observed);
                report.put("unexpectedFailure", observed.toString());
            }
            if (observed == null) cleanupFailures.add("the armed source did not throw");
            // Stop cleanup observation BEFORE recovery so a normal flush cannot extend the attempt
            // counter and the recovery frame stays untouched.
            source.endCleanupObservation();
            // Disarm the cleanup observer BEFORE the healthy recovery frame.
            if (cleanupProbe != null) cleanupProbe.disarm();

            if (cleanupFailures.isEmpty()) {
                // ---- recovery: SAME backend, SAME source, no flush/reset/recreate in between ----
                if (incompleteCase) {
                    // The injection is already consumed AND explicitly disarmed; recovery frames
                    // must pass through the same wrapper without touching native source state.
                    source.incompletes().disarm();
                }
                var a2 = captureFaultPhase(session, backendA, healthyList, source, "fault-a2-recovery.png");
                a2.put("sourcePendingBuilders", source.pendingBuilderCount());
                a2.put("sourceLastSharedType", source.lastSharedTypePresent());
                if (incompleteCase) {
                    // Observations taken IMMEDIATELY after the recovery render on the SAME source.
                    // The map observation and the shared-type observation are reported separately;
                    // neither is treated as proof that native bytes are clean.
                    a2.put("pendingBuildersAfterRecovery", source.pendingBuilderCount());
                    a2.put("lastSharedTypeAfterRecovery", source.lastSharedTypePresent());
                }
                report.put("a2", a2);
                report.put("b2", captureFaultPhase(session, backendB, List.of(faultSecond),
                        session.buffersForCapture(), "fault-b2.png"));
                if (incompleteCase) {
                    // Identity is read while the quad is still queued: QUADS consolidation returns
                    // the SAME builder, so this read cannot flush or heal the borrowed source.
                    canary.consumerSame = canary.consumesExistingBuilder()
                            && canary.source.getBuffer(canary.type) == canary.queuedConsumer;
                    // Post-recovery canary: the borrowed quad must still be in its OWN source,
                    // untouched by A's abort. endBatch is called ONLY for the canary type, so the
                    // VFX-owner bytes are neither flushed nor built here.
                    canary.after = session.captureQueuedControlQuad(canary.source, canary.type,
                            "canary-a3-recovery.png", FAULT_OUT);
                    canary.afterSha = faultSha(Files.readAllBytes(
                            FAULT_OUT.resolve("canary-a3-recovery.png")));
                    canary.recoveredGl = org.lwjgl.opengl.GL11.glGetError();
                    report.put("canary", canary.facts());
                }
            }
            report.put("fixture", FaultFixtures.facts(healthy, faultFirst, faultSecond));
            // ---- owner lifecycle, strictly OUTSIDE the A / fault / A2 window ----
            // Every value below is read from the live objects after the captures above; none of
            // these calls touches the supplied fault source's native bytes.
            var ownerLifecycle = new LinkedHashMap<String, Object>();
            try {
                VfxBufferSource ownedA = backendA.ownedBuffers();
                boolean stableGetter = ownedA == backendA.ownedBuffers();
                VfxBufferSource ownedB = backendB.ownedBuffers();
                ownerLifecycle.put("getterStableForA", stableGetter);
                ownerLifecycle.put("aAndBDistinct", ownedA != ownedB);
                ownerLifecycle.put("bOwnedOpenBeforeClose", !ownedB.isClosed());

                backendB.close();
                ownerLifecycle.put("bOwnedClosedByBClose", ownedB.isClosed());
                ownerLifecycle.put("aOwnedStillOpenAfterBClose", !ownedA.isClosed());
                ownerLifecycle.put("providedSourceOpenAfterBClose", !source.ownedNativeClosed());

                backendA.resetWorld();
                ownerLifecycle.put("oldOwnedClosedByResetWorld", ownedA.isClosed());
                VfxBufferSource recreated = backendA.ownedBuffers();
                ownerLifecycle.put("resetCreatedNewSource", recreated != ownedA);
                ownerLifecycle.put("recreatedOpen", !recreated.isClosed());

                backendA.close();
                ownerLifecycle.put("terminalCloseClosedRecreated", recreated.isClosed());
                boolean doubleCloseSafe;
                try {
                    backendA.close();
                    doubleCloseSafe = recreated.isClosed();
                } catch (Throwable secondCloseFailure) {
                    doubleCloseSafe = false;
                    cleanupFailures.add("second terminal close: " + secondCloseFailure);
                }
                ownerLifecycle.put("terminalDoubleCloseSafe", doubleCloseSafe);
                boolean getterRefused;
                try {
                    backendA.ownedBuffers();
                    getterRefused = false;
                } catch (IllegalStateException expected) {
                    getterRefused = true;
                }
                ownerLifecycle.put("getterRefusesResurrection", getterRefused);
                ownerLifecycle.put("providedSourceOpenUntilFixtureClose", !source.ownedNativeClosed());
            } catch (Throwable lifecycleFailure) {
                cleanupFailures.add("owner lifecycle observation: " + lifecycleFailure);
            }
            report.put("ownerLifecycle", ownerLifecycle);
        } catch (Throwable failure) {
            report.put("failure", failure.toString());
            report.put("phase", "render-failed");
            VdfRunRenderMod.LOGGER.error("[C2-fault] probe failed", failure);
            failure.printStackTrace();
        } finally {
            // Cleanup on ALL paths; each failure is collected, never overwriting the original one.
            // Each flag is set ONLY after the call actually returns; never from a non-null check.
            if (backendA != null) {
                try { backendA.close(); backendA.close(); aDoubleCloseOk = true; }
                catch (Throwable closeFailure) { cleanupFailures.add("backendA close: " + closeFailure); }
            }
            if (backendB != null) {
                try { backendB.close(); bClosedOk = true; } catch (Throwable closeFailure) {
                    cleanupFailures.add("backendB close: " + closeFailure); }
            }
            if (source != null) {
                try { source.closeOwned(); sourceNativeClosed = true; } catch (Throwable closeFailure) {
                    cleanupFailures.add("fault source native close: " + closeFailure); }
            }
            if (manager != null) {
                try { manager.stopAll(); } catch (Throwable stopFailure) {
                    cleanupFailures.add("manager stopAll: " + stopFailure); }
            }
            var gl = new LinkedHashMap<String, Object>();
            if (session != null) {
                try { session.close(); } catch (Throwable closeFailure) {
                    cleanupFailures.add("session close: " + closeFailure); }
                // FBO/viewport restoration belongs to the SESSION (fixture), not the backend.
                try {
                    gl.put("drawBindingRestored", session.drawFramebufferBinding() == session.initialDrawBinding());
                    gl.put("readBindingRestored", session.readFramebufferBinding() == session.initialReadBinding());
                    gl.put("viewportRestored", session.viewportRestored());
                    gl.put("glErrorAfterSessionClose", org.lwjgl.opengl.GL11.glGetError());
                } catch (Throwable probeFailure) {
                    cleanupFailures.add("GL observation after session close: " + probeFailure);
                }
            }
            report.put("glAfterSessionClose", gl);
            var closes = new LinkedHashMap<String, Object>();
            closes.put("aDoubleClose", aDoubleCloseOk);
            closes.put("bClosed", bClosedOk);
            closes.put("sourceNativeClosed", sourceNativeClosed);
            report.put("closes", closes);
            report.put("cleanupFailures", cleanupFailures);
            // FINAL verdict AFTER all cleanup and GL observations: success cannot be self-declared.
            BackendFaultEvidence.complete(report);
        }
        report.put("finishedUtc", java.time.Instant.now().toString());
        writeFaultReport(report);
        mc.execute(mc::stop);
    }

    private static Map<String, Object> captureFaultPhase(SceneRenderProbe.AllocationSession session,
                                                         BasicRenderBackend backend,
                                                         List<VdfInstance> effects,
                                                         MultiBufferSource.BufferSource source,
                                                         String filename) throws Exception {
        var map = new LinkedHashMap<String, Object>();
        map.put("pixels", session.captureUsing(backend, effects, source, filename,
                FAULT_OUT, 0.5F));
        var frame = backend.profiler().snapshot().frame();
        var quality = backend.quality().stats();
        map.put("submittedVertices", frame.vertices());
        map.put("reservedVertices", quality.reservedVertices());
        map.put("droppedCommands", quality.droppedCommands());
        map.put("failedFrame", frame.failed());
        map.put("glError", org.lwjgl.opengl.GL11.glGetError());
        map.put("pngSha256", faultSha(Files.readAllBytes(FAULT_OUT.resolve(filename))));
        return map;
    }

    private static String faultSha(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception failure) {
            return null;
        }
    }

    private static void writeFaultReport(Map<String, Object> report) {
        try {
            Files.createDirectories(FAULT_OUT);
            Files.writeString(FAULT_OUT.resolve("backend-fault.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(report));
            System.out.println("[C2-fault] phase=" + report.get("phase"));
        } catch (Exception failure) {
            VdfRunRenderMod.LOGGER.error("Cannot write backend fault report", failure);
        }
    }

    /**
     * Report validator shared with the headless test. Judges recorded evidence only; it cannot
     * itself prove that a real GL frame happened.
     */
    static final class BackendFaultEvidence {
        /**
         * The ONE final verdict, shared by the real mode and the headless test. It runs after all
         * cleanup and GL observations, so success can never be self-declared by the mode body.
         */
        static void complete(Map<String, Object> report) {
            var failures = new ArrayList<String>(validate(report));
            if (report.get("failure") != null) failures.add("original render failure: " + report.get("failure"));
            if (report.get("unexpectedFailure") != null) {
                failures.add("unexpected exception: " + report.get("unexpectedFailure"));
            }
            // A missing or wrongly-typed cleanup list is a FAILURE, not "no cleanup problems".
            if (!(report.get("cleanupFailures") instanceof List<?> list)) {
                failures.add("cleanupFailures missing or not a list");
            } else {
                for (var entry : list) failures.add("cleanup: " + entry);
            }
            report.put("validationFailures", failures);
            report.put("success", failures.isEmpty());
            report.put("phase", failures.isEmpty() ? "terminal-pass" : "terminal-fail");
        }

        static List<String> validate(Map<String, Object> report) {
            var failures = new ArrayList<String>();
            if (report == null) return List.of("missing fault report");
            if (report.get("runId") == null) failures.add("missing runId");
            var a = map(report, "a");
            var a2 = map(report, "a2");
            var b1 = map(report, "b1");
            var b2 = map(report, "b2");
            var fault = map(report, "fault");
            if (a == null || a2 == null || b1 == null || b2 == null || fault == null) {
                failures.add("missing phase evidence");
                return failures;
            }
            // All four healthy captures use the SAME checks: 4 vertices, honest reservation,
            // positive pixels, no drops, explicitly not failed, clean GL, well-formed digest.
            capture(failures, "baseline A", a);
            capture(failures, "post-failure backend B", b1);
            capture(failures, "recovery A", a2);
            capture(failures, "backend B after A's failure", b2);

            // The fault case is explicit and must be one we know. Unknown or missing is a failure;
            // each case has its OWN expectations rather than accepting either shape silently.
            String faultCase = report.get("faultCase") instanceof String text ? text : null;
            if (faultCase == null) {
                failures.add("missing or unrecognised faultCase");
            } else if (!faultCase.equals("getBufferAfterOneQuad")
                    && !faultCase.equals("secondaryCleanupAfterTwoTypes")
                    && !faultCase.equals("finallyCleanupAfterRenderFault")
                    && !faultCase.equals("incompleteVertexMissingColor")) {
                failures.add("unknown faultCase: " + faultCase);
            }
            boolean finallyCase = "finallyCleanupAfterRenderFault".equals(faultCase);
            boolean secondary = "secondaryCleanupAfterTwoTypes".equals(faultCase);
            boolean incomplete = "incompleteVertexMissingColor".equals(faultCase);
            // The finally case reuses the DEFAULT plain one-quad primary fault.
            int expectedCalls = secondary ? 3 : incomplete ? 1 : 2;
            long expectedVertices = secondary ? 8 : incomplete ? 1 : 4;

            // The injected fault must be exactly our sentinel, at the case's arming point.
            if (!Boolean.TRUE.equals(fault.get("threw"))) failures.add("no exception escaped the render");
            if (!Boolean.TRUE.equals(fault.get("identityPreserved"))) {
                failures.add("escaped exception is not the injected sentinel instance");
            }
            if (!Boolean.TRUE.equals(fault.get("fired"))) failures.add("sentinel never fired");
            if (num(fault, "getBufferCalls") != expectedCalls) {
                failures.add("sentinel did not fire on getBuffer #" + expectedCalls);
            }
            if (!Boolean.TRUE.equals(fault.get("failedFrameFlag"))) {
                failures.add("the failing frame was not marked failed in telemetry");
            }
            if (num(fault, "verticesAfterFault") != expectedVertices) {
                failures.add("failed frame recorded " + num(fault, "verticesAfterFault")
                        + " vertices, expected " + expectedVertices);
            }
            // Facts about the observed pending builders; the >=0 presence check is the contract
            // for the default case. The secondary/incomplete cases have STRONGER contracts below.
            if (num(fault, "pendingBuildersAfterFault") < 0) failures.add("pending builder count unobserved");

            if (incomplete) {
                // The interruption must land INSIDE a real vertex: one position accepted by the real
                // builder, then one required Color failing before it is forwarded.
                if (num(fault, "incompleteVertexCalls") != 1) {
                    failures.add("incomplete case accepted " + num(fault, "incompleteVertexCalls")
                            + " position(s), expected exactly 1");
                }
                if (num(fault, "incompleteColorCalls") != 1) {
                    failures.add("incomplete case attempted " + num(fault, "incompleteColorCalls")
                            + " Color call(s), expected exactly 1");
                }
                if (num(fault, "incompleteInjections") != 1) {
                    failures.add("incomplete case injected " + num(fault, "incompleteInjections")
                            + " time(s), expected exactly 1");
                }
                if (!Boolean.TRUE.equals(fault.get("positionWritten"))) {
                    failures.add("the real builder never accepted the position");
                }
                if (!Boolean.FALSE.equals(fault.get("colorWritten"))) {
                    failures.add("Color reached the real builder, so the vertex was not incomplete");
                }
                if (!Boolean.TRUE.equals(fault.get("consumerDisarmed"))) {
                    failures.add("the forwarding consumer was still armed after the failure");
                }
                // Genuine vanilla build failure reached through the backend's real cleanup drain.
                if (num(fault, "suppressedCount") != 1) {
                    failures.add("expected exactly one suppressed vanilla build failure, got "
                            + num(fault, "suppressedCount"));
                }
                if (!(fault.get("suppressedClass") instanceof String suppressedClass)
                        || !suppressedClass.equals("java.lang.IllegalStateException")) {
                    failures.add("the cleanup failure was not a vanilla IllegalStateException");
                }
                if (!(fault.get("suppressedMessage") instanceof String message)) {
                    failures.add("suppressed message missing or not a string");
                } else {
                    if (!message.startsWith("Missing elements in vertex")) {
                        failures.add("cleanup failure is not a missing-element build failure: " + message);
                    }
                    if (!message.contains("Color")) {
                        failures.add("missing element was not Color: " + message);
                    }
                }
                if (!Boolean.TRUE.equals(fault.get("suppressedIsMissingElements"))) {
                    failures.add("suppressedIsMissingElements is not reported true");
                }
                if (!Boolean.TRUE.equals(fault.get("suppressedMentionsColorElement"))) {
                    failures.add("suppressedMentionsColorElement is not reported true");
                }
                if (!Boolean.TRUE.equals(fault.get("suppressedIsNotPrimary"))) {
                    failures.add("the vanilla cleanup failure must not be the escaped primary");
                }
                // The supplied source must be the PRODUCTION owner, and the production abort must
                // have run exactly once and completed. A borrowed/vanilla source would show 0,
                // which must never be accepted as recovery evidence.
                if (!Boolean.TRUE.equals(fault.get("sourceIsProductionOwner"))) {
                    failures.add("the supplied source is not the production VfxBufferSource owner");
                }
                if (!(fault.get("sourceClass") instanceof String sourceClass)
                        || sourceClass.isBlank()) {
                    failures.add("supplied source class missing or not a string");
                }
                if (num(fault, "abortAttempted") != 1) {
                    failures.add("the production abort was not attempted exactly once (was "
                            + num(fault, "abortAttempted") + ")");
                }
                if (num(fault, "abortCompleted") != 1) {
                    failures.add("the production abort did not complete exactly once (was "
                            + num(fault, "abortCompleted") + ")");
                }
                // The exit observation is a fact record, not a requirement: either observed value is
                // honest. Missing or non-boolean is a failure because it means it was not observed.
                if (!(fault.get("lastSharedTypeAfterFault") instanceof Boolean)) {
                    failures.add("lastSharedTypeAfterFault missing or not a boolean observation");
                }
                if (num(fault, "pendingBuildersAfterFault") != 0) {
                    failures.add("incomplete case left " + num(fault, "pendingBuildersAfterFault")
                            + " builder(s) in the map after the cleanup drain");
                }
                // Recovery observations taken on the SAME source after the recovery render.
                if (!Boolean.FALSE.equals(a2.get("lastSharedTypeAfterRecovery"))) {
                    failures.add("recovery still holds a last shared type (missing counts as bad)");
                }
                if (num(a2, "pendingBuildersAfterRecovery") != 0) {
                    failures.add("recovery left " + num(a2, "pendingBuildersAfterRecovery")
                            + " pending builder(s) in the fault source");
                }
                // Borrowed-canary contract: a real Minecraft-global quad and its actual consumer
                // survive the VFX abort byte-identically. Missing or wrong-typed entries fail.
                var canary = map(report, "canary");
                if (canary == null) {
                    failures.add("missing borrowed Minecraft-global canary facts");
                } else {
                    if (!Boolean.TRUE.equals(canary.get("sourceIsMcGlobal"))) {
                        failures.add("canary source is not the live Minecraft global buffer source");
                    }
                    if (!Boolean.TRUE.equals(canary.get("sourceIsNotVfxOwner"))) {
                        failures.add("canary source is the VFX owner, so it is not borrowed");
                    }
                    if (!(canary.get("sourceClass") instanceof String canaryClass)
                            || canaryClass.isBlank()) {
                        failures.add("canary source class missing or not a string");
                    }
                    if (num(canary, "queuedVertices") != Canary.LITERAL_VERTEX_COUNT) {
                        failures.add("canary queued " + num(canary, "queuedVertices")
                                + " vertices, expected " + Canary.LITERAL_VERTEX_COUNT);
                    }
                    // The baseline used the same helper, so its MEASURED count must agree too.
                    if (num(canary, "baselineQueuedVertices") != num(canary, "queuedVertices")) {
                        failures.add("canary baseline queued "
                                + num(canary, "baselineQueuedVertices") + " vertices but the "
                                + "post-fault quad queued " + num(canary, "queuedVertices"));
                    }
                    if (num(canary, "literalVerticesPerQuad") != Canary.LITERAL_VERTEX_COUNT) {
                        failures.add("canary literal vertex count is not " + Canary.LITERAL_VERTEX_COUNT);
                    }
                    if (!Boolean.TRUE.equals(canary.get("canConsolidateConsecutiveGeometry"))) {
                        failures.add("canary type does not consolidate; the handle cannot persist");
                    }
                    if (!Boolean.TRUE.equals(canary.get("stableConsumer"))) {
                        failures.add("the canary builder handle changed, so pending data was flushed");
                    }
                    if (num(canary, "baselinePixels") <= 0) failures.add("canary baseline has no pixels");
                    if (num(canary, "afterPixels") <= 0) failures.add("post-fault canary has no pixels");
                    if (!hex(canary.get("baselinePngSha256"))) {
                        failures.add("canary baseline png hash missing or malformed");
                    }
                    if (!hex(canary.get("afterPngSha256"))) {
                        failures.add("post-fault canary png hash missing or malformed");
                    }
                    if (!java.util.Objects.equals(canary.get("baselinePngSha256"),
                            canary.get("afterPngSha256"))) {
                        failures.add("the borrowed canary image changed across the VFX abort");
                    }
                    if (num(canary, "glErrorAfterCanary") != 0) {
                        failures.add("the canary left a GL error");
                    }
                }
            }

            if (finallyCase) {
                // Injected cleanup contract: original identity preserved, both injected objects
                // suppressed in encounter order with their real types, every real step completed.
                if (!Boolean.TRUE.equals(fault.get("originalIsRenderSentinel"))) {
                    failures.add("the escaped exception is not the original render sentinel");
                }
                if (!Boolean.TRUE.equals(fault.get("originalIsNotCleanupObject"))) {
                    failures.add("a cleanup object escaped as the primary exception");
                }
                if (!Boolean.TRUE.equals(fault.get("cleanupEarlyFired"))) {
                    failures.add("the early injected cleanup fault never fired");
                }
                if (!Boolean.TRUE.equals(fault.get("cleanupLateFired"))) {
                    failures.add("the late injected cleanup fault never fired");
                }
                if (num(fault, "suppressedCount") != 2) {
                    failures.add("expected exactly two suppressed cleanup faults, got "
                            + num(fault, "suppressedCount"));
                }
                if (!Boolean.TRUE.equals(fault.get("suppressedEarlyIsSame"))) {
                    failures.add("first suppressed exception is not the injected early object");
                }
                if (!Boolean.TRUE.equals(fault.get("suppressedLateIsSame"))) {
                    failures.add("second suppressed exception is not the injected late object");
                }
                if (!Boolean.TRUE.equals(fault.get("suppressedLateIsError"))) {
                    failures.add("the late injected fault did not keep its Error type");
                }
                if (!Boolean.TRUE.equals(fault.get("cleanupCompletedAll"))) {
                    failures.add("only " + num(fault, "cleanupCompletedStepCount") + " of "
                            + RenderCleanupRunner.STEP_COUNT + " real cleanup steps completed");
                }
                // The step LIST must be exactly [0..10]: no duplicates, gaps or reordering, and
                // the reported count must agree with the list's actual size.
                if (!(fault.get("cleanupCompletedSteps") instanceof List<?> steps)) {
                    failures.add("cleanupCompletedSteps missing or not a list");
                } else if (steps.size() != RenderCleanupRunner.STEP_COUNT) {
                    failures.add("cleanupCompletedSteps has " + steps.size() + " entries, expected "
                            + RenderCleanupRunner.STEP_COUNT);
                } else if (num(fault, "cleanupCompletedStepCount") != steps.size()) {
                    failures.add("cleanupCompletedStepCount=" + num(fault, "cleanupCompletedStepCount")
                            + " disagrees with the " + steps.size() + " recorded steps");
                } else {
                    for (int i = 0; i < RenderCleanupRunner.STEP_COUNT; i++) {
                        if (!(steps.get(i) instanceof Number value) || value.intValue() != i) {
                            failures.add("cleanupCompletedSteps[" + i + "] is " + steps.get(i)
                                    + ", expected " + i);
                            break;
                        }
                    }
                }
            }

            if (secondary) {
                // Remaining-texture-drains proof: nothing may stay pending, no shared type held.
                if (num(fault, "pendingBuildersAfterFault") != 0) {
                    failures.add("secondary case left " + num(fault, "pendingBuildersAfterFault")
                            + " pending builder(s), expected 0 after the drain");
                }
                if (!Boolean.FALSE.equals(fault.get("lastSharedTypeAfterFault"))) {
                    failures.add("secondary case still holds a last shared type"
                            + " (missing counts as bad)");
                }
                // Original identity + exactly one SAME suppressed secondary + ordered attempts,
                // all read from the real thrown object and real RenderType references.
                if (num(fault, "suppressedCount") != 1) {
                    failures.add("expected exactly one suppressed cleanup exception, got "
                            + num(fault, "suppressedCount"));
                }
                if (!Boolean.TRUE.equals(fault.get("suppressedIsSecondary"))) {
                    failures.add("the suppressed exception is not the injected cleanup sentinel");
                }
                if (!Boolean.TRUE.equals(fault.get("getBufferTypeDistinct"))) {
                    failures.add("the first two getBuffer calls did not yield distinct RenderTypes");
                }
                if (num(fault, "cleanupAttemptCount") != 2) {
                    failures.add("cleanup attempted " + num(fault, "cleanupAttemptCount")
                            + " type(s), expected 2 (throwing first, draining second)");
                }
                if (!Boolean.TRUE.equals(fault.get("cleanupAttemptsMatchGetBufferOrder"))) {
                    failures.add("cleanup attempts did not follow the first-two getBuffer type order");
                }
                if (!Boolean.TRUE.equals(fault.get("cleanupSecondaryConsumed"))) {
                    failures.add("the cleanup secondary was not consumed exactly once");
                }
            }

            // Recovery must leave no builder pending and no shared type held by our own source.
            if (num(a2, "sourcePendingBuilders") != 0) {
                failures.add("recovery left a pending builder in the fault source");
            }
            if (!Boolean.FALSE.equals(a2.get("sourceLastSharedType"))) {
                failures.add("recovery still holds a last shared type (missing counts as bad)");
            }
            if (!java.util.Objects.equals(a2.get("pngSha256"), a.get("pngSha256"))) {
                failures.add("recovery image differs from the healthy baseline (stale batch?)");
            }
            // Backend B must be unaffected by A's failure, and visibly distinct from A.
            if (!java.util.Objects.equals(b1.get("pngSha256"), b2.get("pngSha256"))) {
                failures.add("backend B image changed across A's failure");
            }
            if (java.util.Objects.equals(b1.get("pngSha256"), a.get("pngSha256"))) {
                failures.add("backend B image is identical to A; fixture positions did not differ");
            }

            // Cited fixture facts: three NAMED actors at finite, exact, distinct positions.
            var fixture = map(report, "fixture");
            if (fixture == null) {
                failures.add("missing fixture facts");
            } else {
                var healthy = map(fixture, "healthy");
                var first = map(fixture, "faultFirst");
                var second = map(fixture, "faultSecond");
                if (healthy == null || first == null || second == null) {
                    failures.add("fixture facts do not name all three actors");
                } else {
                    for (var actor : List.of(healthy, first, second)) {
                        // Finite first: NaN would slip past Math.abs(...) > eps silently.
                        for (String axis : List.of("x", "y", "z", "age")) {
                            if (!Double.isFinite(dbl(actor, axis))) {
                                failures.add("an actor has a non-finite " + axis);
                            }
                        }
                        if (num(actor, "liveComponents") <= 0) failures.add("an actor has no live component");
                        if (Math.abs(dbl(actor, "age") - 1.0) > 1e-6) failures.add("an actor is not at 1.0 s");
                    }
                    expectPosition(failures, "healthy", healthy, 0.75, 0.75);
                    expectPosition(failures, "faultFirst", first, -0.75, 0.75);
                    expectPosition(failures, "faultSecond", second, -0.75, 1.5);
                    if (dbl(healthy, "x") <= dbl(first, "x")) {
                        failures.add("the faulting actor is not left of the baseline");
                    }
                }
            }
            // Session-owned GL restoration is required, not credited to the backend.
            var gl = map(report, "glAfterSessionClose");
            if (gl == null) {
                failures.add("missing post-session GL observations");
            } else {
                if (!Boolean.TRUE.equals(gl.get("drawBindingRestored"))) failures.add("draw binding not restored");
                if (!Boolean.TRUE.equals(gl.get("readBindingRestored"))) failures.add("read binding not restored");
                if (!Boolean.TRUE.equals(gl.get("viewportRestored"))) failures.add("viewport not restored");
                if (num(gl, "glErrorAfterSessionClose") != 0) failures.add("GL error after session close");
            }
            var closes = map(report, "closes");
            if (closes == null || !Boolean.TRUE.equals(closes.get("aDoubleClose"))) {
                failures.add("backend A double-close was not observed to succeed");
            }
            if (closes == null || !Boolean.TRUE.equals(closes.get("bClosed"))) {
                failures.add("backend B close did not complete");
            }
            if (closes == null || !Boolean.TRUE.equals(closes.get("sourceNativeClosed"))) {
                failures.add("the fault source's native buffer was not closed");
            }
            // Owner lifecycle is a REAL observation set recorded after the A/fault/A2 window. It is
            // required for the incomplete case on the final code; a missing or non-boolean entry is
            // a failure rather than an assumed pass.
            if (incomplete) {
                var lifecycle = map(report, "ownerLifecycle");
                if (lifecycle == null) {
                    failures.add("missing owner lifecycle observations");
                } else {
                    for (String field : List.of("getterStableForA", "aAndBDistinct",
                            "bOwnedOpenBeforeClose", "bOwnedClosedByBClose",
                            "aOwnedStillOpenAfterBClose", "providedSourceOpenAfterBClose",
                            "oldOwnedClosedByResetWorld", "resetCreatedNewSource", "recreatedOpen",
                            "terminalCloseClosedRecreated", "terminalDoubleCloseSafe",
                            "getterRefusesResurrection", "providedSourceOpenUntilFixtureClose")) {
                        if (!Boolean.TRUE.equals(lifecycle.get(field))) {
                            failures.add("owner lifecycle " + field + " is not true");
                        }
                    }
                }
            }
            return failures;
        }

        private static void expectPosition(List<String> failures, String id,
                                           Map<String, Object> actor, double x, double y) {
            if (Math.abs(dbl(actor, "x") - x) > 1e-6) failures.add(id + " has an unexpected X position");
            if (Math.abs(dbl(actor, "y") - y) > 1e-6) failures.add(id + " has an unexpected Y position");
            if (Math.abs(dbl(actor, "z")) > 1e-6) failures.add(id + " has an unexpected Z position");
        }

        /** Uniform per-capture contract for every healthy frame in this scenario. */
        private static void capture(List<String> failures, String id, Map<String, Object> phase) {
            if (num(phase, "submittedVertices") != 4) failures.add(id + " is not the 4-vertex quad");
            if (num(phase, "reservedVertices") != num(phase, "submittedVertices")) {
                failures.add(id + " reserved/actual parity broken");
            }
            if (num(phase, "droppedCommands") != 0) failures.add(id + " dropped commands");
            if (num(phase, "pixels") <= 0) failures.add(id + " has no visible pixels");
            if (!Boolean.FALSE.equals(phase.get("failedFrame"))) {
                failures.add(id + " is not explicitly marked healthy");
            }
            if (num(phase, "glError") != 0) failures.add(id + " left a GL error");
            if (!hex(phase.get("pngSha256"))) failures.add(id + " png hash missing or malformed");
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> map(Map<String, Object> report, String key) {
            return report.get(key) instanceof Map<?, ?> value ? (Map<String, Object>) value : null;
        }

        /**
         * Exact integer extraction for evidence counters. The four integral primitive wrappers are
         * taken directly; every other Number representation (Gson's {@code LazilyParsedNumber},
         * BigInteger, Double/Float) is parsed through its own decimal text and converted with
         * {@code longValueExact}. Fractional, non-finite and out-of-range values therefore yield the
         * "unobserved" sentinel instead of being truncated, wrapped or read as zero. Not a hot path.
         */
        private static long num(Map<String, Object> map, String key) {
            if (!(map.get(key) instanceof Number value)) return Long.MIN_VALUE;
            if (value instanceof Byte || value instanceof Short
                    || value instanceof Integer || value instanceof Long) {
                return value.longValue();
            }
            try {
                return new java.math.BigDecimal(value.toString()).longValueExact();
            } catch (NumberFormatException | ArithmeticException notAnInteger) {
                return Long.MIN_VALUE;
            }
        }

        private static double dbl(Map<String, Object> map, String key) {
            return map.get(key) instanceof Number value ? value.doubleValue() : Double.NaN;
        }

        private static boolean hex(Object value) {
            return value instanceof String text && text.matches("[0-9a-f]{64}");
        }

        private BackendFaultEvidence() {}
    }


    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) {
        if (!Boolean.getBoolean("vdfrunrender.dynamicMeshProbe") || done) return;
        if (Boolean.getBoolean("vdfrunrender.dynamicMeshProbe.backendAllocationOnly")) {
            frameBackendAllocationOnly();
            return;
        }
        if (Boolean.getBoolean("vdfrunrender.dynamicMeshProbe.backendIsolationOnly")) {
            frameBackendIsolationOnly();
            return;
        }
        if (Boolean.getBoolean("vdfrunrender.dynamicMeshProbe.backendFaultOnly")) {
            frameBackendFaultOnly();
            return;
        }
        var mc = Minecraft.getInstance();
        var registry = VdfDefinitionRegistry.INSTANCE.snapshot();
        if (mc.level == null || mc.player == null || mc.getOverlay() != null || registry.revision() == 0) return;
        mc.options.pauseOnLostFocus = false;
        done = true;

        var report = new LinkedHashMap<String, Object>();
        var captures = new LinkedHashMap<String, Object>();
        var metrics = new LinkedHashMap<String, Object>();
        var continuity = new LinkedHashMap<String, Object>();
        var originalBackend = ComputeRegistry.activeBackend();
        var profiler = SceneRenderProbe.profiler();
        boolean originalProfiling = profiler.enabled();

        try {
            ComputeRegistry.register(CpuFallbackComputeBackend.INSTANCE);
            profiler.setEnabled(true);
            Files.createDirectories(OUT);

            report.put("backendSelection", "explicit_cpu_for_probe");
            report.put("backend", ComputeRegistry.getActiveBackendType().name());
            report.put("renderPipeline", "vanilla");
            report.put("captures", captures);
            report.put("metrics", metrics);
            report.put("continuity", continuity);

            var whipDef = registry.definitions().get(WHIP_ASSET);
            if (whipDef == null) {
                throw new IllegalStateException("Missing whip asset: " + registry.errors().get(WHIP_ASSET));
            }
            var clothDef = registry.definitions().get(CLOTH_ASSET);
            if (clothDef == null) {
                throw new IllegalStateException("Missing cloth asset: " + registry.errors().get(CLOTH_ASSET));
            }

            VdfRuntimeManager manager = new VdfRuntimeManager(2, 512);

            // ==================== PART 1: CONTINUOUS TUBULAR ROD (WHIP) ====================
            VdfInstance whip = manager.playDefinition(whipDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 12345L);
            tickTo(manager, whip, 0.05);

            var whipStart = capture(whip, "mesh_whip_start.png", 0.05, WHIP_EYE, WHIP_TARGET);
            captures.put("whip_start", whipStart);

            MeshFrameBuffer.Entry whipEntry = whip.currentMesh.entry(0);
            metrics.put("whipVertexCount", whipEntry.activeVertexCount());
            metrics.put("whipTriangleCount", whipEntry.activeTriangleCount());
            metrics.put("whipCull", whipEntry.cull());

            if (whipEntry.activeVertexCount() != 216) {
                throw new IllegalStateException("Expected 216 whip vertices (24 rings * 9), got " + whipEntry.activeVertexCount());
            }
            if (whipEntry.activeTriangleCount() != 368) {
                throw new IllegalStateException("Expected 368 whip triangles (23 * 8 * 2), got " + whipEntry.activeTriangleCount());
            }
            if (!whipEntry.cull()) {
                throw new IllegalStateException("Tubular rod must have cull=true (backface culling)");
            }

            // Verify bounds enclosure
            RenderBounds whipBounds = new RenderBounds();
            whipBounds.sample(whip, 1.0f);
            if (whipBounds.isEmpty() || whipBounds.isUnknown()) {
                throw new IllegalStateException("Whip RenderBounds must be non-empty and known");
            }
            metrics.put("whipBoundsMinY", whipBounds.minY());
            metrics.put("whipBoundsMaxY", whipBounds.maxY());

            // Step whip to curled stage
            tickTo(manager, whip, 0.5);
            var whipCurl = capture(whip, "mesh_whip_curl.png", 0.5, WHIP_EYE, WHIP_TARGET);
            captures.put("whip_curl", whipCurl);

            whipBounds.clear();
            whipBounds.sample(whip, 1.0f);
            if (whipBounds.minY() >= whipBounds.maxY()) {
                throw new IllegalStateException("Curled whip bounds invalid: minY=" + whipBounds.minY() + ", maxY=" + whipBounds.maxY());
            }

            whip.stop();
            while (manager.activeCount() > 0) {
                manager.tick(0.025);
            }

            // ==================== PART 2: FIXED-GRID CLOTH ====================
            VdfInstance cloth = manager.playDefinition(clothDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 54321L);
            tickTo(manager, cloth, 0.05);

            var clothStart = capture(cloth, "mesh_cloth_start.png", 0.05, CLOTH_EYE, CLOTH_TARGET);
            captures.put("cloth_start", clothStart);

            MeshFrameBuffer.Entry clothEntry = cloth.currentMesh.entry(0);
            metrics.put("clothVertexCount", clothEntry.activeVertexCount());
            metrics.put("clothTriangleCount", clothEntry.activeTriangleCount());
            metrics.put("clothCull", clothEntry.cull());

            if (clothEntry.activeVertexCount() != 289) {
                throw new IllegalStateException("Expected 289 cloth vertices (17 * 17), got " + clothEntry.activeVertexCount());
            }
            if (clothEntry.activeTriangleCount() != 512) {
                throw new IllegalStateException("Expected 512 cloth triangles (16 * 16 * 2), got " + clothEntry.activeTriangleCount());
            }
            if (clothEntry.cull()) {
                throw new IllegalStateException("Cloth must have cull=false (double-sided rendering without duplicate geometry)");
            }

            // Verify bounds enclosure
            RenderBounds clothBounds = new RenderBounds();
            clothBounds.sample(cloth, 1.0f);
            if (clothBounds.isEmpty() || clothBounds.isUnknown()) {
                throw new IllegalStateException("Cloth RenderBounds must be non-empty and known");
            }
            metrics.put("clothBoundsMinY", clothBounds.minY());
            metrics.put("clothBoundsMaxY", clothBounds.maxY());

            // Step cloth to billowing stage
            tickTo(manager, cloth, 0.6);
            var clothBillow = capture(cloth, "mesh_cloth_billow.png", 0.6, CLOTH_EYE, CLOTH_TARGET);
            captures.put("cloth_billow", clothBillow);

            // Verify pause stability
            cloth.setPaused(true);
            String pausedJson = cloth.core().exportCheckpointJson();
            String pausedHash = sha256(pausedJson);
            continuity.put("pausedCheckpointHash", pausedHash);

            boolean pauseStable = true;
            for (int p = 0; p < 10; p++) {
                manager.tick(0.025);
                String currentPausedJson = cloth.core().exportCheckpointJson();
                if (!pausedJson.equals(currentPausedJson)) {
                    pauseStable = false;
                    break;
                }
            }
            continuity.put("pauseStable", pauseStable);
            if (!pauseStable) {
                throw new IllegalStateException("Cloth state advanced while paused!");
            }

            var clothPause = capture(cloth, "mesh_cloth_pause.png", 0.6, CLOTH_EYE, CLOTH_TARGET);
            captures.put("cloth_pause", clothPause);
            cloth.setPaused(false);

            // Wireframe rendering test
            VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.WIREFRAME);
            try {
                var clothWire = capture(cloth, "mesh_cloth_wire.png", 0.6, CLOTH_EYE, CLOTH_TARGET);
                captures.put("cloth_wire", clothWire);
                long wireVertices = ((Number) clothWire.get("submittedVertices")).longValue();
                if (wireVertices != 512L * 6L) { // 3072 line vertices
                    throw new IllegalStateException("Expected 3072 wireframe vertices (512 triangles * 6), got " + wireVertices);
                }
            } finally {
                VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
            }

            // Expiration test
            cloth.stop();
            int drainTicks = 0;
            while (manager.activeCount() > 0 && drainTicks < 200) {
                manager.tick(0.025);
                drainTicks++;
            }
            var clothExpired = capture(cloth, "mesh_cloth_expired.png", cloth.current.effectTime, CLOTH_EYE, CLOTH_TARGET, true);
            captures.put("cloth_expired", clothExpired);
            continuity.put("drainTicks", drainTicks);
            continuity.put("managerActiveCountAfterDrain", manager.activeCount());

            long expiredPixels = ((Number) clothExpired.get("visiblePixels")).longValue();
            long expiredVertices = ((Number) clothExpired.get("submittedVertices")).longValue();
            if (manager.activeCount() != 0 || expiredPixels != 0 || expiredVertices != 0) {
                throw new IllegalStateException("Expired cloth effect retained visible geometry or manager slots");
            }

            // ==================== PART 3: ALLOCATION & WORKLOAD BENCHMARKS ====================
            runBenchmarksAndAllocationValidation(whipDef, clothDef, report);

            report.put("success", true);
            writeReport(report);
            System.out.println("[DynamicMeshRenderProbe] PASS: continuous tubular rod and fixed-grid cloth verified on real client");

        } catch (Throwable failure) {
            report.put("success", false);
            report.put("failure", failure.toString());
            try {
                Files.createDirectories(OUT);
                writeReport(report);
            } catch (Exception ignored) {}
            failure.printStackTrace();
        } finally {
            ComputeRegistry.register(originalBackend);
            profiler.setEnabled(originalProfiling);
            mc.execute(mc::stop);
        }
    }

    // ==================== C2 BACKEND-ISOLATION ACCEPTANCE MODE ====================
    // Opt-in via -Dvdfrunrender.dynamicMeshProbe.backendIsolationOnly=true. Title screen, no
    // quickPlay, no world. Correctness-only: proves two concurrently live BasicRenderBackends keep
    // independent visual/quality/visibility state (A -> B -> A, then close B -> A again), and that
    // the terminal shutdown event is really delivered and closes the registry-owned cache.
    // This is NOT a timing or allocation claim and does not touch the allocation protocol.

    private static final Path ISOLATION_OUT = OUT;
    private static final String SPLINE_TEXTURE_ASSET = "vdfrunrender:test/spline_texture";

    /** Observed-only terminal receipt; never triggers cleanup. */
    private static volatile int shutdownEventsSeen;
    private static volatile boolean shutdownCacheClosedObserved;
    private static Map<String, Object> isolationReport = new LinkedHashMap<>();
    private static boolean isolationRenderCompleted;

    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.LOWEST)
    public static void onShutdown(net.neoforged.neoforge.event.GameShuttingDownEvent event) {
        if (!Boolean.getBoolean("vdfrunrender.dynamicMeshProbe.backendIsolationOnly")) return;
        shutdownEventsSeen++;
        // Read-only observation of the production handler's effect; never closes anything itself.
        shutdownCacheClosedObserved = VdfDefinitionRegistry.INSTANCE.proceduralMeshCache().isClosed();
        writeIsolationReceipt();
    }

    private static void frameBackendIsolationOnly() {
        var mc = Minecraft.getInstance();
        var registry = VdfDefinitionRegistry.INSTANCE.snapshot();
        if (mc.getOverlay() != null || registry.revision() == 0) return;
        done = true;
        mc.options.pauseOnLostFocus = false;

        isolationReport = new LinkedHashMap<>();
        isolationReport.put("probe", "dynamic-mesh-backend-isolation");
        isolationReport.put("mode", "backendIsolationOnly");
        isolationReport.put("titleScreen", true);
        isolationReport.put("scope", "correctness-only; no timing or allocation claim");
        isolationReport.put("runId", "isolation-" + java.util.UUID.randomUUID());
        isolationReport.put("renderOraclePassed", false);
        isolationReport.put("success", false);
        isolationReport.put("phase", "render-running");
        isolationReport.put("environment", environment());
        // Observed BEFORE requesting stop: the terminal hook is the only thing allowed to close it.
        boolean cacheClosedBeforeStop = VdfDefinitionRegistry.INSTANCE.proceduralMeshCache().isClosed();
        isolationReport.put("globalCacheClosedBeforeStop", cacheClosedBeforeStop);

        VdfRuntimeManager manager = null;
        BasicRenderBackend backendB = null;
        try {
            if (cacheClosedBeforeStop) throw new IllegalStateException(
                    "registry cache was already closed before the render phase");

            var sourceDef = registry.definitions().get(ResourceLocation.parse(SPLINE_TEXTURE_ASSET));
            if (sourceDef == null) throw new IllegalStateException(
                    "Missing " + SPLINE_TEXTURE_ASSET + ": " + registry.errors().get(ResourceLocation.parse(SPLINE_TEXTURE_ASSET)));
            var shared = isolationDefinition(sourceDef);
            // Single shared setup (capacity/poses/params/seeds/ticks) used by this mode AND the
            // headless preflight, so the preflight cannot drift from what the client really builds.
            manager = prepareIsolationScene(shared);
            var effects = manager.active();
            var effectA = effects.get(0);
            var effectB = effects.get(1);
            // Third effect belongs ONLY to B's input list: out of B's culling range but present, so
            // B's own visibility witness is total=2/drawn=1/distance=1. If B ever wrote into A's
            // counters, A's post-B-1 witness below would already show the contamination.
            var effectBFar = effects.get(2);

            var eye = new Vec3(0, 1, 5);
            var look = new Vec3(0, 1, 0);

            // Pre-session GL state, captured before any session-owned resource exists.
            int restoreDraw = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            int restoreRead = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER_BINDING);
            int[] restoreViewport = new int[4];
            org.lwjgl.opengl.GL11.glGetIntegerv(org.lwjgl.opengl.GL11.GL_VIEWPORT, restoreViewport);

            backendB = new BasicRenderBackend();
            var bEffects = List.of(effectB, effectBFar);

            var a1 = new LinkedHashMap<String, Object>();
            var b1 = new LinkedHashMap<String, Object>();
            var a2 = new LinkedHashMap<String, Object>();
            var a3 = new LinkedHashMap<String, Object>();
            var aAfterBWitness = new LinkedHashMap<String, Object>();
            long expectedABudget = 8192L, expectedBBudget = 4096L;
            BasicRenderBackend backendA;
            try (var session = SceneRenderProbe.AllocationSession.open(
                    List.of(effectA), eye, look, 8)) {
                backendA = session.backend();
                configureIsolationBackends(backendA, backendB);

                a1.putAll(isolationCapture(session, backendA, List.of(effectA), "c2-a1.png", -0.75));
                b1.putAll(isolationCapture(session, backendB, bEffects, "c2-b1.png", 0.75));
                // Witness taken IMMEDIATELY after B rendered and BEFORE A renders again, so an
                // accidental A-state write by B cannot be masked by A1/A2-looking-identical.
                aAfterBWitness.putAll(isolationBackendWitness(backendA));
                a2.putAll(isolationCapture(session, backendA, List.of(effectA), "c2-a2.png", -0.75));

                backendB.close();
                backendB = null;
                a3.putAll(isolationCapture(session, backendA, List.of(effectA), "c2-a3.png", -0.75));
            }

            // Restore checks happen only AFTER the sole session is closed and the target destroyed.
            int[] afterViewport = new int[4];
            org.lwjgl.opengl.GL11.glGetIntegerv(org.lwjgl.opengl.GL11.GL_VIEWPORT, afterViewport);
            int glErrorAfterTeardown = org.lwjgl.opengl.GL11.glGetError();

            isolationReport.put("a1", a1);
            isolationReport.put("b1", b1);
            isolationReport.put("a2", a2);
            isolationReport.put("a3", a3);
            isolationReport.put("aAfterBWitness", aAfterBWitness);
            isolationReport.put("expectedABudgetVertices", expectedABudget);
            isolationReport.put("expectedBBudgetVertices", expectedBBudget);
            isolationReport.put("bClosedBeforeA3", true);
            isolationReport.put("aBackendStillUsableAfterBClose",
                    a3.get("submittedVertices") instanceof Number n && n.longValue() > 0);
            isolationReport.put("glErrorAfterTeardown", glErrorAfterTeardown);
            isolationReport.put("drawBindingRestored",
                    org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING) == restoreDraw);
            isolationReport.put("readBindingRestored",
                    org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER_BINDING) == restoreRead);
            isolationReport.put("viewportRestored", java.util.Arrays.equals(restoreViewport, afterViewport));
            isolationReport.put("viewportBefore", java.util.Arrays.toString(restoreViewport));
            isolationReport.put("viewportAfter", java.util.Arrays.toString(afterViewport));

            // Render-only verdict; terminal facts are validated separately in the shutdown listener.
            var renderFailures = BackendIsolationEvidence.validateRendering(isolationReport);
            isolationReport.put("renderFailures", renderFailures);
            isolationReport.put("renderOraclePassed", renderFailures.isEmpty());
            isolationRenderCompleted = true;
            isolationReport.put("phase", "awaiting-shutdown");
            writeIsolationReceipt();
            System.out.println("[C2] render oracle passed=" + isolationReport.get("renderOraclePassed")
                    + "; awaiting shutdown event");
        } catch (Throwable failure) {
            isolationReport.put("phase", "render-failed");
            isolationReport.put("renderFailure", failure.toString());
            isolationReport.put("renderOraclePassed", false);
            isolationReport.put("success", false);
            failure.printStackTrace();
            if (backendB != null) {
                try { backendB.close(); } catch (Throwable closeFailure) {
                    isolationReport.put("bCloseFailure", closeFailure.toString());
                }
            }
            writeIsolationReceipt();
        } finally {
            if (manager != null) {
                try { manager.stopAll(); } catch (Throwable stopFailure) {
                    isolationReport.put("managerStopFailure", stopFailure.toString());
                }
            }
            System.out.println("[C2] phase=" + isolationReport.get("phase"));
            mc.execute(mc::stop);
        }
    }

    /**
     * The single isolation-scene setup shared by the real client mode and the headless preflight:
     * capacity 3 / particle budget 8192, A at px=-0.75, B at px=+0.75, and a third out-of-range
     * effect belonging only to B's input list. Creation order is the stable
     * {@code manager.active()} order [A, B, farB] because all three stay alive.
     * On setup failure the partially built manager is stopped and the failure rethrown; the caller
     * owns the returned manager and must stop it exactly once in a finally block.
     */
    static VdfRuntimeManager prepareIsolationScene(Model.Definition sharedDefinition) {
        var manager = new VdfRuntimeManager(3, 8192);
        try {
            manager.playDefinition(sharedDefinition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("px", -0.75), 24601L);
            manager.playDefinition(sharedDefinition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("px", 0.75), 24602L);
            manager.playDefinition(sharedDefinition, new Vec3(0, 0, -1000), new Vec3(0, 0, 1),
                    Map.of("px", 0.75), 24603L);
            for (int i = 0; i < 20; i++) manager.tick(0.05);
            if (manager.failureCount() != 0) {
                throw new IllegalStateException("Isolation scene effect failure: " + manager.lastFailure());
            }
            if (manager.activeCount() != 3) {
                throw new IllegalStateException("Expected 3 live isolation effects, got " + manager.activeCount());
            }
            return manager;
        } catch (Throwable failure) {
            manager.stopAll();
            throw failure;
        }
    }

    /** Renders one live backend on the shared session target and records stable evidence. */
    private static Map<String, Object> isolationCapture(SceneRenderProbe.AllocationSession session,
                                                        BasicRenderBackend chosen,
                                                        List<VdfInstance> effects,
                                                        String filename,
                                                        double declaredPx) throws Exception {
        int pixels = session.captureUsing(chosen, effects, filename, ISOLATION_OUT, 0.5F);
        var quality = chosen.quality().stats();
        var visibility = chosen.visibility().stats();
        long submitted = chosen.profiler().snapshot().frame().vertices();
        var map = new LinkedHashMap<String, Object>();
        map.put("id", filename.substring(3, filename.length() - 4).toUpperCase(java.util.Locale.ROOT));
        map.put("visiblePixels", pixels);
        map.put("submittedVertices", submitted);
        map.put("profilerVertexCount", submitted);
        map.put("qualityReservedVertices", quality.reservedVertices());
        map.put("qualityMaxVertices", quality.maxVertices());
        map.put("qualityMaxTransparent", quality.maxTransparent());
        map.put("qualityDroppedCommands", quality.droppedCommands());
        map.put("qualityDroppedParticles", quality.droppedParticles());
        map.put("qualityLodScenes", quality.lodScenes());
        map.put("visibilityDrawn", visibility.drawn());
        map.put("visibilityTotal", visibility.total());
        map.put("visibilityDistance", visibility.distance());
        map.put("visibilityFrustum", visibility.frustum());
        map.put("visibilityEmpty", visibility.empty());
        map.put("visibilityPending", visibility.pending());
        map.put("profilerEnabled", chosen.profiler().enabled());
        map.put("visibilityEnabled", chosen.visibility().enabled());
        map.put("qualityEnabled", chosen.quality().enabled());
        map.put("activeComponents", effects.getFirst().current.count);
        map.put("activeVertices", effects.getFirst().currentMesh.count() > 0
                ? effects.getFirst().currentMesh.entry(0).activeVertexCount() : 0);
        // Declared input (the parameter actually fed to the runtime), not a measured value.
        map.put("inputPx", declaredPx);
        map.put("pngSha256", sha256File(ISOLATION_OUT.resolve(filename)));
        return map;
    }

    /** Stable visibility/quality state of a backend, sampled without rendering anything. */
    private static Map<String, Object> isolationBackendWitness(BasicRenderBackend backend) {
        var visibility = backend.visibility().stats();
        var quality = backend.quality().stats();
        var map = new LinkedHashMap<String, Object>();
        map.put("visibilityTotal", visibility.total());
        map.put("visibilityDrawn", visibility.drawn());
        map.put("visibilityDistance", visibility.distance());
        map.put("visibilityFrustum", visibility.frustum());
        map.put("visibilityEmpty", visibility.empty());
        map.put("visibilityPending", visibility.pending());
        map.put("qualityMaxVertices", quality.maxVertices());
        map.put("qualityReservedVertices", quality.reservedVertices());
        map.put("qualityDroppedCommands", quality.droppedCommands());
        return map;
    }

    private static void configureIsolationBackends(BasicRenderBackend a, BasicRenderBackend b) {
        for (var backend : new BasicRenderBackend[]{a, b}) {
            if (backend == null) continue;
            backend.profiler().setEnabled(true);
            backend.visibility().setEnabled(true);
            backend.quality().setEnabled(true);
        }
        if (a != null) a.quality().budgets(8192, 8192);
        b.quality().budgets(4096, 4096);
    }

    /**
     * Derives the isolation fixture from the REAL bundled spline asset (its texture binding,
     * schema and material), replacing only the static control points with runtime-parameter
     * driven ones so the two live instances genuinely differ horizontally while keeping the
     * authored vertical (0,1,2) Y extent that the camera actually frames.
     */
    static Model.Definition isolationDefinition(Model.Definition source) {
        var json = com.google.gson.JsonParser.parseString(source.toVdfJson()).getAsJsonObject();
        var parameters = new com.google.gson.JsonObject();
        var px = new com.google.gson.JsonObject();
        px.addProperty("default", 0.0);
        px.addProperty("min", -8.0);
        px.addProperty("max", 8.0);
        px.addProperty("mutability", "RUNTIME");
        parameters.add("px", px);
        json.add("parameters", parameters);
        var geometry = json.getAsJsonArray("geometries").get(0).getAsJsonObject();
        var points = new com.google.gson.JsonArray();
        for (int i = 0; i < 3; i++) {
            var point = new com.google.gson.JsonObject();
            var vec = new com.google.gson.JsonArray();
            var x = new com.google.gson.JsonObject();
            x.addProperty("parameter", "px");
            vec.add(x);
            vec.add((double) i); // authored vertical extent: Y = i, Z = 0
            vec.add(0);
            point.add("vec3", vec);
            points.add(point);
        }
        geometry.add("control_points", points);
        return dev.archetype.vfx.core.VdfLoader.load(json.toString());
    }

    private static String sha256File(Path path) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }

    /**
     * Receipt writer. Before the terminal event it only records the in-progress phase (never a
     * premature terminal verdict); the LOWEST-priority shutdown observer calls the terminal
     * validator and writes the final receipt.
     */
    private static synchronized void writeIsolationReceipt() {
        try {
            Files.createDirectories(ISOLATION_OUT);
            isolationReport.put("terminalWrittenUtc", java.time.Instant.now().toString());
            isolationReport.put("shutdownEventSeenCount", shutdownEventsSeen);
            isolationReport.put("globalCacheClosed", shutdownCacheClosedObserved);
            if (!isolationRenderCompleted) {
                // Render phase failed or never ran: keep that verdict, never let a later
                // shutdown-looking state overwrite a real failure.
                isolationReport.put("shutdownEventObserved", shutdownEventsSeen > 0);
                if (!"render-failed".equals(isolationReport.get("phase"))) {
                    isolationReport.put("phase", "render-incomplete");
                }
                isolationReport.put("success", false);
            } else {
                var terminalFailures = BackendIsolationEvidence.validateTerminal(isolationReport);
                isolationReport.put("terminalFailures", terminalFailures);
                boolean renderPassed = Boolean.TRUE.equals(isolationReport.get("renderOraclePassed"));
                boolean cleanupClean = !isolationReport.containsKey("managerStopFailure")
                        && !isolationReport.containsKey("bCloseFailure")
                        && !isolationReport.containsKey("renderFailure");
                isolationReport.put("cleanupClean", cleanupClean);
                isolationReport.put("success", renderPassed && cleanupClean && terminalFailures.isEmpty());
                isolationReport.put("phase",
                        shutdownEventsSeen == 0 ? "awaiting-shutdown"
                                : renderPassed && cleanupClean && terminalFailures.isEmpty()
                                        ? "terminal-pass" : "terminal-fail");
            }
            Files.writeString(ISOLATION_OUT.resolve("backend-isolation.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(isolationReport));
        } catch (Exception failure) {
            System.err.println("[C2] could not write isolation receipt: " + failure);
        }
    }

    /**
     * Report/evidence validator shared by the real mode and headless tests. It only checks the
     * shape and consistency of recorded evidence; it cannot prove GL or event delivery.
     *
     * <p>{@link #validateRendering} judges only the render/capture/GL-restore phase and is usable
     * before shutdown. {@link #validateTerminal} adds the observed-event and closed-cache facts and
     * is the only place a whole-run pass can be decided.
     */
    static final class BackendIsolationEvidence {
        static List<String> validateRendering(Map<String, Object> report) {
            var failures = new ArrayList<String>();
            if (report == null) return List.of("missing isolation report");
            if (report.get("runId") == null) failures.add("missing runId");

            var a1 = capture(report, "a1");
            var b1 = capture(report, "b1");
            var a2 = capture(report, "a2");
            var a3 = capture(report, "a3");
            if (a1 == null || b1 == null || a2 == null || a3 == null) {
                failures.add("missing A1/B1/A2/A3 capture evidence");
                return failures;
            }

            long expectedABudget = number(report, "expectedABudgetVertices");
            long expectedBBudget = number(report, "expectedBBudgetVertices");
            if (expectedABudget != 8192L) failures.add("expected A budget must be recorded as exactly 8192");
            if (expectedBBudget != 4096L) failures.add("expected B budget must be recorded as exactly 4096");
            if (expectedABudget == expectedBBudget) {
                failures.add("the two backends do not carry distinct configured quality budgets");
            }

            for (var capture : List.of(a1, a2, a3)) {
                String id = String.valueOf(capture.get("id"));
                if (number(capture, "visiblePixels") <= 0) failures.add(id + " has no visible pixels");
                long submitted = number(capture, "submittedVertices");
                if (submitted <= 0) failures.add(id + " submitted no vertices");
                if (number(capture, "qualityReservedVertices") != submitted) {
                    failures.add(id + " reserved/actual vertex parity broken");
                }
                if (number(capture, "qualityMaxVertices") != expectedABudget) {
                    failures.add(id + " did not use backend A's configured budget " + expectedABudget);
                }
                if (number(capture, "qualityDroppedCommands") != 0) failures.add(id + " dropped render commands");
                if (!enabled(capture)) failures.add(id + " has a disabled subsystem");
                if (!hex(capture.get("pngSha256"))) failures.add(id + " png hash missing or malformed");
            }

            String bId = String.valueOf(b1.get("id"));
            if (number(b1, "visiblePixels") <= 0) failures.add(bId + " has no visible pixels");
            long bSubmitted = number(b1, "submittedVertices");
            if (bSubmitted <= 0) failures.add(bId + " submitted no vertices");
            if (number(b1, "qualityReservedVertices") != bSubmitted) {
                failures.add(bId + " reserved/actual vertex parity broken");
            }
            if (number(b1, "qualityMaxVertices") != expectedBBudget) {
                failures.add(bId + " did not use backend B's configured budget " + expectedBBudget);
            }
            if (number(b1, "qualityDroppedCommands") != 0) failures.add(bId + " dropped render commands");
            if (!enabled(b1)) failures.add(bId + " has a disabled subsystem");
            if (!hex(b1.get("pngSha256"))) failures.add(bId + " png hash missing or malformed");
            // B has one extra out-of-range effect in its own input list, proving its counters are
            // its own rather than A's (A stays total=1/drawn=1/distance=0).
            if (number(b1, "visibilityTotal") != 2 || number(b1, "visibilityDistance") != 1) {
                failures.add(bId + " did not observe its own 2-effect culling state");
            }
            if (number(a1, "visibilityTotal") != 1 || number(a1, "visibilityDistance") != 0) {
                failures.add("A1 did not observe its own 1-effect culling state");
            }

            // Witness sampled after B rendered and before A rendered again: catches B writing into
            // A's state even though A2 would restore A's own counters.
            var witness = report.get("aAfterBWitness") instanceof Map<?, ?> rawWitness
                    ? (Map<String, Object>) rawWitness : null;
            if (witness == null) {
                failures.add("missing A state witness after backend B rendered");
            } else {
                for (String field : List.of("visibilityTotal", "visibilityDrawn", "visibilityDistance",
                        "visibilityFrustum", "visibilityEmpty", "visibilityPending",
                        "qualityMaxVertices", "qualityReservedVertices", "qualityDroppedCommands")) {
                    if (number(witness, field) != number(a1, field)) {
                        failures.add("backend B contaminated backend A state: " + field);
                    }
                }
            }

            long vertices = number(a1, "submittedVertices");
            for (var later : List.of(a2, a3)) {
                if (number(later, "submittedVertices") != vertices) {
                    failures.add("A run vertex count drifted after backend B ran/closed");
                }
                if (number(later, "qualityReservedVertices") != number(a1, "qualityReservedVertices")) {
                    failures.add("A quality reservation drifted across the A -> B -> A sequence");
                }
                if (!java.util.Objects.equals(later.get("pngSha256"), a1.get("pngSha256"))) {
                    failures.add("A image bytes changed across the sequence");
                }
                if (number(later, "visibilityDrawn") != number(a1, "visibilityDrawn")) {
                    failures.add("A visibility draw count drifted");
                }
                if (number(later, "activeVertices") != number(a1, "activeVertices")) {
                    failures.add("A effect geometry population drifted");
                }
            }

            // Topology is identical for both px values, so equal counts are EXPECTED; the visible
            // difference must come from the images and the declared parameter, not vertex counts.
            if (java.util.Objects.equals(a1.get("pngSha256"), b1.get("pngSha256"))) {
                failures.add("A and B rendered identical images; isolation fixture has no signal");
            }
            if (Double.compare(numberD(b1, "inputPx"), numberD(a1, "inputPx")) == 0) {
                failures.add("A and B used the same declared input parameter");
            }
            if (!Boolean.TRUE.equals(report.get("aBackendStillUsableAfterBClose"))) {
                failures.add("backend A was not still usable after backend B closed");
            }
            if (!Boolean.TRUE.equals(report.get("bClosedBeforeA3"))) {
                failures.add("backend B was not closed before the A3 capture");
            }
            if (number(report, "glErrorAfterTeardown") != 0) failures.add("OpenGL error after session teardown");
            if (!Boolean.TRUE.equals(report.get("drawBindingRestored"))) failures.add("draw FBO binding not restored");
            if (!Boolean.TRUE.equals(report.get("readBindingRestored"))) failures.add("read FBO binding not restored");
            if (!Boolean.TRUE.equals(report.get("viewportRestored"))) failures.add("viewport not restored");
            if (Boolean.TRUE.equals(report.get("globalCacheClosedBeforeStop"))) {
                failures.add("registry cache must still be open before shutdown is requested");
            }
            if (!Boolean.FALSE.equals(report.get("globalCacheClosedBeforeStop"))) {
                failures.add("pre-stop cache state was not recorded as an explicit false observation");
            }
            return failures;
        }

        static List<String> validateTerminal(Map<String, Object> report) {
            var failures = new ArrayList<String>(validateRendering(report));
            if (!Boolean.TRUE.equals(report.get("renderOraclePassed"))) {
                failures.add("render oracle did not pass; a terminal observation cannot overwrite that");
            }
            if (number(report, "shutdownEventSeenCount") != 1) {
                failures.add("terminal shutdown event not observed exactly once");
            }
            if (!Boolean.TRUE.equals(report.get("globalCacheClosed"))) {
                failures.add("registry cache not observed closed at terminal observation");
            }
            if (report.containsKey("managerStopFailure")) failures.add("manager stopAll cleanup failed");
            if (report.containsKey("bCloseFailure")) failures.add("backend B close failed");
            if (report.containsKey("renderFailure")) failures.add("render phase reported a failure");
            return failures;
        }

        private static boolean enabled(Map<String, Object> capture) {
            return Boolean.TRUE.equals(capture.get("profilerEnabled"))
                    && Boolean.TRUE.equals(capture.get("visibilityEnabled"))
                    && Boolean.TRUE.equals(capture.get("qualityEnabled"));
        }

        /** Required evidence hashes must be real 64-hex strings; null==null is not a pass. */
        private static boolean hex(Object value) {
            return value instanceof String text && text.matches("[0-9a-f]{64}");
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> capture(Map<String, Object> report, String key) {
            return report.get(key) instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
        }

        private static long number(Map<String, Object> map, String key) {
            return map.get(key) instanceof Number number ? number.longValue() : Long.MIN_VALUE;
        }

        private static double numberD(Map<String, Object> map, String key) {
            return map.get(key) instanceof Number number ? number.doubleValue() : Double.NaN;
        }

        private BackendIsolationEvidence() {}
    }

    // ==================== C2/K4 BACKEND-ALLOCATION-ONLY MODE ====================
    // Opt-in via -Dvdfrunrender.dynamicMeshProbe.backendAllocationOnly=true. Runs on the TITLE
    // SCREEN (before any mc.level/player guard) because the temp launch strips quickPlay: no
    // world is opened, created or written. Scope is the REAL BasicRenderBackend.render call over
    // frozen prepared simulation state (setup/tick/growth excluded), not a whole-tick measurement.

    private static final String SCENE_EMPTY = "empty-control";
    private static final String SCENE_TEXTURED = "textured-particles";
    private static final String SCENE_MESH = "cloth-and-rod";
    private static final String SCENE_AERO = "aerodynamic-air-tunnel";
    // 10k unmeasured warmup frames: the first baseline showed bytes/call still falling at 320
    // (2664 -> 2501 -> 1959), i.e. JIT was not settled. This is the fixed protocol for any future
    // before/after comparison; three 1000-frame measurement runs are unchanged.
    private static final int ALLOCATION_WARMUP_FRAMES = 10000;
    private static final int ALLOCATION_RUNS = 3;
    private static final int ALLOCATION_FRAMES_PER_RUN = 1000;
    private static final int REQUIRED_ALLOCATION_SCENES = 4;

    private static void frameBackendAllocationOnly() {
        var mc = Minecraft.getInstance();
        var registry = VdfDefinitionRegistry.INSTANCE.snapshot();
        if (mc.getOverlay() != null || registry.revision() == 0) return;
        done = true;
        mc.options.pauseOnLostFocus = false;

        var report = new LinkedHashMap<String, Object>();
        var scenes = new ArrayList<Map<String, Object>>();
        var threadBean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().threadId();
        boolean counterAvailable = threadBean.isThreadAllocatedMemorySupported();
        if (counterAvailable) {
            threadBean.setThreadAllocatedMemoryEnabled(true);
            counterAvailable = threadBean.isThreadAllocatedMemoryEnabled();
        }
        try {            Files.createDirectories(OUT);
            report.put("probe", "dynamic-mesh-backend-allocation");
            report.put("k4Scope", "real BasicRenderBackend.render over frozen prepared simulation state");
            report.put("measurementMode", "backendAllocationOnly");
            report.put("titleScreen", true);
            report.put("successScope", "measured-backend-call-path");
            report.put("excludedBoundaries", List.of(
                    "simulation setup/tick/prepare/growth (frame index 0 only, and before session open)",
                    "TextureTarget/FBO creation, framebuffer clear/bind",
                    "screenshots, glFinish, readback, PNG writes",
                    "profiler.snapshot()/vertex-count/health diagnostics",
                    "report construction, logging and file writes"));
            report.put("diagnosticNegativeControlExcludedFromK4", true);
            report.put("allocationCounterAvailable", counterAvailable);
            report.put("allocationCounterEnabled", counterAvailable && threadBean.isThreadAllocatedMemoryEnabled());
            report.put("profilerEnabledDuringMeasurement", true);
            report.put("visibilityEnabledDuringMeasurement", true);
            report.put("qualityEnabledDuringMeasurement", true);
            report.put("renderPipeline", "vanilla");
            report.put("warmupFramesPerScene", ALLOCATION_WARMUP_FRAMES);
            report.put("measurementRunsPerScene", ALLOCATION_RUNS);
            report.put("measurementFramesPerRun", ALLOCATION_FRAMES_PER_RUN);
            report.put("environment", environment());
            report.put("scenes", scenes);
            report.put("rawSamplesNote", "samplesBytes are exact per-call ThreadMXBean deltas on the render thread");

            if (!counterAvailable) {
                report.put("k4Status", "UNAVAILABLE");
                report.put("k4Reason", "ThreadMXBean thread-allocated memory unsupported or not enabled - UNAVAILABLE, not zero");
            }

            // Frozen setup ages: each chosen to be inside the fixture's authored live window so the
            // measured frames really submit vertices (setup/tick excluded from every window).
            scenes.add(runAllocationScene(SCENE_EMPTY, true,
                    List.of(), new Vec3(0, 0, 6), Vec3.ZERO, 0, registry, threadBean, threadId, counterAvailable, scene -> {}));
            scenes.add(runAllocationScene(SCENE_TEXTURED, false,
                    List.of(ResourceLocation.parse("vdfrunrender:audit/texture_sparks"),
                            ResourceLocation.parse("vdfrunrender:audit/texture_halo")),
                    new Vec3(0, 0.4, 5), new Vec3(0, 0.4, 0), 40, registry, threadBean, threadId, counterAvailable, scene -> {}));
            scenes.add(runAllocationScene(SCENE_MESH, false,
                    List.of(WHIP_ASSET, CLOTH_ASSET),
                    new Vec3(0, -1.2, 5), new Vec3(0, -1.2, 0), 40, registry, threadBean, threadId, counterAvailable, scene -> {}));
            // audit/aero_sphere: range 12 / speed 75 => 0.16 s head lifetime; wake_max_lifetime 0.6 s.
            // Freeze at 4 setup ticks (0.1 s) so the authored air-tunnel geometry is live at the
            // measured .5 fraction. Fixture parameters/physics are untouched.
            scenes.add(runAllocationScene(SCENE_AERO, false,
                    List.of(ResourceLocation.parse("vdfrunrender:audit/aero_sphere")),
                    new Vec3(-16, 4, 3), new Vec3(0, 1, 4), 4, registry, threadBean, threadId, counterAvailable,
                    scene -> scene.put("presentationScope",
                            "aerodynamic air-tunnel only; not all wake systems or ground compression")));

            if (counterAvailable) {
                report.put("diagnosticNegativeControl", runNegativeControl(threadBean, threadId));
            }

            var sceneStatuses = scenes.stream().map(s -> (String) s.get("status")).toList();
            String k4Status = aggregateStatus(sceneStatuses, counterAvailable, REQUIRED_ALLOCATION_SCENES);
            boolean allZero = "ZERO".equals(k4Status);
            report.put("sceneStatuses", sceneStatuses);
            report.put("k4Zero", allZero);
            report.put("k4Status", k4Status);
            report.put("k4Open", !allZero);
            if (!allZero) {
                report.put("k4OpenReason", !counterAvailable
                        ? "allocation counter unavailable"
                        : k4Status.equals("INCOMPLETE")
                                ? "at least one required scene is unavailable/incomplete/invalid"
                                : "measured backend call path allocated bytes; keep K4 open for attribution");
            }
            // Report collection can succeed even when K4 stays open; keep those separate.
            report.put("success", true);
            writeAllocationReport(report);
            System.out.printf("[K4] status=%s zero=%s open=%s counter=%s scenes=%d%n",
                    report.get("k4Status"), allZero, report.get("k4Open"), counterAvailable, scenes.size());
        } catch (Throwable failure) {
            report.put("success", false);
            report.put("failure", failure.toString());
            report.put("k4Status", "FAIL");
            report.put("k4Zero", false);
            report.put("k4Open", true);
            failure.printStackTrace();
            try {
                writeAllocationReport(report);
            } catch (Exception writeFailure) {
                System.err.println("[K4] could not write failure report: " + writeFailure);
            }
        } finally {
            System.out.println("[K4] final status=" + report.get("k4Status"));
            mc.execute(mc::stop);
        }
    }

    private static Map<String, Object> runAllocationScene(
            String name, boolean emptyControl, List<ResourceLocation> assets,
            Vec3 eye, Vec3 target, int setupTicks, VdfDefinitionRegistry.Snapshot registry,
            ThreadMXBean threadBean, long threadId, boolean counterAvailable,
            java.util.function.Consumer<Map<String, Object>> extra) {
        var scene = new LinkedHashMap<String, Object>();
        scene.put("name", name);
        scene.put("emptyControl", emptyControl);
        scene.put("assets", assets.stream().map(ResourceLocation::toString).toList());
        scene.put("cameraEye", List.of(eye.x, eye.y, eye.z));
        scene.put("cameraTarget", List.of(target.x, target.y, target.z));
        scene.put("interpolationFraction", 0.5);
        scene.put("setupTicksFrozen", setupTicks);
        scene.put("setupAgeSeconds", setupTicks * 0.025);
        scene.put("resolution", SceneRenderProbe.AllocationSession.WIDTH + "x" + SceneRenderProbe.AllocationSession.HEIGHT);
        scene.put("seed", seedFor(name));
        var assetDigests = new LinkedHashMap<String, Object>();
        for (var id : assets) {
            // Mandatory local fixtures: a missing digest is a setup bug, so it fails loudly
            // instead of being recorded as an "unavailable" placeholder.
            assetDigests.put(id.toString(), assetSha256(id));
        }
        scene.put("assetSha256", assetDigests);
        extra.accept(scene);

        if (!counterAvailable) {
            // Never serialize an unavailable counter as a measured zero, and do not run
            // measurement loops whose deltas would be -1 - -1 == 0.
            scene.put("runs", List.of());
            scene.putAll(BackendAllocationReport.unavailable(name, !emptyControl, 0L,
                    "ThreadMXBean thread-allocated memory unavailable; not measured").toMap(true));
            return scene;
        }

        var instances = new ArrayList<VdfInstance>();
        try {
            for (var id : assets) {
                var definition = registry.definitions().get(id);
                if (definition == null) {
                    var unavailable = BackendAllocationReport.unavailable(name, !emptyControl, 0L,
                            "definition not admitted: " + id + " => " + registry.errors().get(id));
                    scene.put("runs", List.of());
                    scene.putAll(unavailable.toMap(true));
                    return scene;
                }
                var instance = setupFrozenInstance(definition, seedFor(name), setupTicks);
                instances.add(instance);
                scene.computeIfAbsent("instances", unused -> new ArrayList<Map<String, Object>>());
                @SuppressWarnings("unchecked")
                var identity = (List<Map<String, Object>>) scene.get("instances");
                identity.add(FrozenSetup.describe(instance, id.toString(), seedFor(name), setupTicks));
            }

            var runs = new ArrayList<Map<String, Object>>();
            scene.put("runs", runs);
            long submittedTotal = 0L;
            for (int run = 0; run < ALLOCATION_RUNS; run++) {
                long[] samples = new long[ALLOCATION_FRAMES_PER_RUN];
                int recorded = 0;
                Map<String, Object> runReport = new LinkedHashMap<>();
                runReport.put("id", "run-" + (run + 1));
                try (var session = SceneRenderProbe.AllocationSession.open(
                        instances, eye, target, ALLOCATION_WARMUP_FRAMES)) {
                    var profiler = session.backend().profiler();
                    int capturePixels = session.capture(name + "-run" + (run + 1) + ".png", OUT, 0.5F);
                    scene.put("renderSessionSettings", session.settings());
                    runReport.put("capturePixelsOutsideWindow", capturePixels);

                    // Health/population snapshot OUTSIDE the measured window.
                    var before = FrameHealth.capture(profiler);
                    long startSequence = profiler.frameSequence();
                    boolean failed = false;
                    for (int frame = 0; frame < ALLOCATION_FRAMES_PER_RUN; frame++) {
                        session.prepareTarget(); // clear/bind stays outside the heap interval
                        long beforeBytes = threadBean.getThreadAllocatedBytes(threadId);
                        session.renderFrame(0.5F);
                        long afterBytes = threadBean.getThreadAllocatedBytes(threadId);
                        samples[frame] = checkedDelta(beforeBytes, afterBytes);
                        recorded = frame + 1;
                        if (profiler.latestFrameFailed()) failed = true;
                    }
                    var after = FrameHealth.capture(profiler);
                    long frames = profiler.frameSequence() - startSequence;

                    runReport.put("submittedVerticesBefore", before.submittedVertices());
                    runReport.put("submittedVerticesAfter", after.submittedVertices());
                    runReport.put("componentsBefore", before.submittedComponents());
                    runReport.put("componentsAfter", after.submittedComponents());
                    runReport.put("liveParticlesBefore", before.liveParticles());
                    runReport.put("storedRibbonPointsBefore", before.storedRibbonPoints());
                    runReport.put("profilerFrameSequenceDelta", frames);
                    runReport.put("profilerFrameFailedDuringWindow", failed);
                    try {
                        var allocation = BackendAllocationReport.measured(name, !emptyControl,
                                before.submittedVertices(), failed, samples, frames,
                                before.submittedVertices(), after.submittedVertices(),
                                ALLOCATION_FRAMES_PER_RUN, ALLOCATION_FRAMES_PER_RUN);
                        runReport.putAll(allocation.toMap(true));
                        submittedTotal += before.submittedVertices();
                    } catch (BackendAllocationReport.Invalid invalid) {
                        // Preserve the raw prefix and the classification reason; never ZERO.
                        runReport.putAll(BackendAllocationReport.invalidRun(name, samples, recorded,
                                invalid.getMessage()).toMap(true));
                    }
                } catch (Throwable failure) {
                    runReport.putAll(BackendAllocationReport.invalidRun(name, samples, recorded,
                            failure.toString()).toMap(true));
                }
                runs.add(runReport);
            }
            scene.put("submittedVerticesTotal", submittedTotal);
            boolean allValidZero = runs.size() == ALLOCATION_RUNS
                    && runs.stream().allMatch(r -> "ZERO".equals(r.get("status")));
            boolean anyInvalid = runs.stream().anyMatch(r -> "INVALID".equals(r.get("status")));
            scene.put("k4Zero", allValidZero);
            scene.put("status", runs.size() != ALLOCATION_RUNS || anyInvalid ? "INCOMPLETE"
                    : runs.stream().anyMatch(r -> "NONZERO".equals(r.get("status"))) ? "NONZERO" : "ZERO");
            return scene;
        } catch (Throwable failure) {
            scene.put("status", "UNAVAILABLE");
            scene.put("reason", failure.toString());
            scene.put("k4Zero", false);
            return scene;
        } finally {
            for (var instance : instances) instance.stop();
        }
    }

    /** The one shared setup used by the real probe and the headless fixture test. */
    static VdfInstance setupFrozenInstance(Model.Definition definition, long seed, int setupTicks) {
        var instance = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), seed);
        for (int tick = 0; tick < setupTicks; tick++) instance.tick(SETUP_TICK_SECONDS);
        return instance;
    }

    private static final double SETUP_TICK_SECONDS = 0.025;

    /**
     * Engine-folder digest of an admitted fixture. Derives the real classpath location
     * /assets/&lt;namespace&gt;/vdf/&lt;path&gt;.vdf.json and hashes it. A missing fixture resource is a
     * setup bug and throws; it is deliberately not converted into an "unavailable" placeholder.
     */
    static String assetSha256(ResourceLocation id) {
        String resource = "/assets/" + id.getNamespace() + "/vdf/" + id.getPath() + ".vdf.json";
        try {
            return classpathAssetSha256(resource);
        } catch (RuntimeException failure) {
            throw new MissingFixtureAsset("Missing mandatory fixture digest for " + id
                    + " at " + resource + ": " + failure.getMessage());
        }
    }

    /**
     * The effect time the backend actually presents at a render fraction: the same
     * previous+(current-previous)*renderFraction(fraction) formula BasicRenderBackend uses.
     */
    static double renderEffectTime(VdfInstance instance, float fraction) {
        double previousTime = instance.previous.effectTime;
        double currentTime = instance.current.effectTime;
        return previousTime + (currentTime - previousTime) * instance.renderFraction(fraction);
    }

    /**
     * Top-level K4 status over the four required scene statuses. Missing scenes, an unavailable
     * counter, or any UNAVAILABLE/INCOMPLETE/INVALID scene keeps K4 INCOMPLETE; nonzero is a valid
     * measured baseline but never a K4 pass.
     */
    static String aggregateStatus(java.util.List<String> sceneStatuses, boolean counterAvailable,
                                  int requiredScenes) {
        if (!counterAvailable) return "INCOMPLETE";
        if (sceneStatuses == null || sceneStatuses.size() != requiredScenes) return "INCOMPLETE";
        for (String status : sceneStatuses) {
            if (status == null || "UNAVAILABLE".equals(status) || "INCOMPLETE".equals(status)
                    || "INVALID".equals(status)) return "INCOMPLETE";
        }
        for (String status : sceneStatuses) if (!"ZERO".equals(status)) return "NONZERO";
        return "ZERO";
    }

    /** A missing digest is a setup bug, never a silent measurement success. */
    static final class MissingFixtureAsset extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        MissingFixtureAsset(String message) { super(message); }
    }

    /** Frozen setup identity/populations recorded outside any measured window. */
    static final class FrozenSetup {
        static Map<String, Object> describe(VdfInstance instance, String asset, long seed, int setupTicks) {
            var map = new LinkedHashMap<String, Object>();
            map.put("asset", asset);
            map.put("seed", seed);
            map.put("setupTicks", setupTicks);
            map.put("setupTickSeconds", SETUP_TICK_SECONDS);
            map.put("coreEffectTimeSeconds", instance.current.effectTime);
            map.put("activeComponents", instance.current.count);
            map.put("activeParticles", instance.currentParticles.count);
            map.put("storedTrailPoints", instance.trails.pointCount);
            map.put("activeMeshVertices", meshVertices(instance));
            map.put("airTunnelPresent", instance.airTunnelPlayback != null);
            map.put("airTunnelEndTime", instance.airTunnelPlayback == null ? null : instance.airTunnelPlayback.endTime());
            map.put("renderFraction", 0.5);
            map.put("renderEffectTimeSeconds", renderEffectTime(instance, 0.5F));
            map.put("airTunnelVertexCostAtHalf", instance.airTunnelPlayback == null ? null
                    : new AirTunnelRenderer().vertexCost(instance.airTunnelPlayback,
                            renderEffectTime(instance, 0.5F), true, true, AirTunnelRenderer.DEFAULT_WAKE_SECTORS));
            return map;
        }

        private static long meshVertices(VdfInstance instance) {
            // A definition with no cloth/rod component allocates no MeshFrameBuffer at all, so this
            // field is legitimately null. Reporting 0 keeps the metadata meaningful for those
            // effects instead of throwing.
            if (instance.currentMesh == null) return 0L;
            long total = 0L;
            for (int i = 0; i < instance.currentMesh.count(); i++) {
                total += instance.currentMesh.entry(i).activeVertexCount();
            }
            return total;
        }

        private FrozenSetup() {}
    }

    /**
     * Validated raw-counter pair. A negative (unsupported/failed read) or decreasing pair is never
     * accepted as an allocation delta, so -1 - -1 cannot masquerade as zero bytes.
     */
    static long checkedDelta(long beforeBytes, long afterBytes) {
        if (beforeBytes < 0L || afterBytes < 0L) {
            throw new ThreadAllocationUnavailable("negative ThreadMXBean reading: before="
                    + beforeBytes + ", after=" + afterBytes);
        }
        if (afterBytes < beforeBytes) {
            throw new ThreadAllocationUnavailable("decreasing ThreadMXBean reading: before="
                    + beforeBytes + ", after=" + afterBytes);
        }
        return afterBytes - beforeBytes;
    }

    static final class ThreadAllocationUnavailable extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        ThreadAllocationUnavailable(String message) { super(message); }
    }

    private static long seedFor(String name) {
        return switch (name) {
            case SCENE_TEXTURED -> 90210L;
            case SCENE_MESH -> 90310L;
            case SCENE_AERO -> 90410L;
            default -> 90110L;
        };
    }

    private static Map<String, Object> environment() {
        var env = new LinkedHashMap<String, Object>();
        env.put("javaVersion", System.getProperty("java.version"));
        env.put("javaVm", System.getProperty("java.vm.name"));
        env.put("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
        env.put("availableProcessors", Runtime.getRuntime().availableProcessors());
        env.put("glVendor", org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_VENDOR));
        env.put("glRenderer", org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_RENDERER));
        env.put("glVersion", org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_VERSION));
        env.put("executedUtc", java.time.Instant.now().toString());
        return env;
    }

    /** Diagnostic only: a deliberately escaping allocation; never part of K4 numbers. */
    private static Map<String, Object> runNegativeControl(ThreadMXBean bean, long threadId) {
        var control = new LinkedHashMap<String, Object>();
        control.put("label", "diagnostic-negative-control");
        control.put("excludedFromK4", true);
        control.put("knownAllocation", "retains 64 freshly allocated 4 KiB arrays");
        try {
            var leak = new ArrayList<byte[]>(64);
            long[] perCall = new long[ALLOCATION_FRAMES_PER_RUN];
            for (int i = 0; i < ALLOCATION_FRAMES_PER_RUN; i++) {
                long before = bean.getThreadAllocatedBytes(threadId);
                if (i < 64) leak.add(new byte[4096]);
                perCall[i] = checkedDelta(before, bean.getThreadAllocatedBytes(threadId));
            }
            long total = 0L;
            long positive = 0;
            for (long value : perCall) {
                total += value;
                if (value > 0) positive++;
            }
            control.put("totalBytes", total);
            control.put("positiveSamples", positive);
            control.put("sampleCount", perCall.length);
            control.put("detected", total > 0 && positive > 0);
            control.put("samplesBytes", perCall);
        } catch (Throwable failure) {
            control.put("detected", false);
            control.put("failure", failure.toString());
        }
        return control;
    }

    private static void writeAllocationReport(Map<String, Object> report) throws Exception {
        Files.createDirectories(OUT);
        Files.writeString(OUT.resolve("backend-allocation.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(report));
    }

    /** Immutable health/population snapshot taken OUTSIDE measured windows. */
    private record FrameHealth(long submittedVertices, long submittedComponents,
                               long liveParticles, long storedRibbonPoints, boolean failed) {
        static FrameHealth capture(dev.vdfrunrender.diagnostics.VfxProfiler profiler) {
            var frame = profiler.snapshot().frame(); // allocating on-demand diagnostic, never in the window
            return new FrameHealth(frame.vertices(), frame.submittedComponents(), frame.liveParticles(),
                    frame.storedRibbonPoints(), frame.failed());
        }
    }

    /**
     * Validation/classification helper for the K4 baseline. Nested and static so headless tests can
     * exercise it without initializing this probe's client/GL statics. It owns a copy of the raw
     * per-call samples; the probe reuses one measurement array per run.
     */
    static final class BackendAllocationReport {
        static final class Invalid extends IllegalArgumentException {
            private static final long serialVersionUID = 1L;
            Invalid(String message) { super(message); }
        }

        private final String scene;
        private final boolean counterAvailable;
        private final boolean nonEmpty;
        private final long submittedVertices;
        private final long[] samples;
        private final long totalBytes;
        private final long maxBytes;
        private final long minBytes;
        private final String reason;
        private final String status;

        private BackendAllocationReport(String scene, boolean counterAvailable, boolean nonEmpty,
                                        long submittedVertices, long[] samples, long totalBytes,
                                        long maxBytes, long minBytes, String reason, String status) {
            this.scene = scene;
            this.counterAvailable = counterAvailable;
            this.nonEmpty = nonEmpty;
            this.submittedVertices = submittedVertices;
            this.samples = samples;
            this.totalBytes = totalBytes;
            this.maxBytes = maxBytes;
            this.minBytes = minBytes;
            this.reason = reason;
            this.status = status;
        }

        static BackendAllocationReport measured(String scene, boolean nonEmpty, long submittedVertices,
                                                long[] samples, int expectedSamples, long framesObserved,
                                                int expectedFrames) {
            return measured(scene, nonEmpty, submittedVertices, false, samples, framesObserved,
                    0L, submittedVertices, expectedSamples, expectedFrames);
        }

        static BackendAllocationReport measured(String scene, boolean nonEmpty, long submittedVertices,
                                                boolean anyFailedFrame, long[] samples, long framesObserved,
                                                long submittedBefore, long submittedAfter,
                                                int expectedSamples) {
            return measured(scene, nonEmpty, submittedVertices, anyFailedFrame, samples, framesObserved,
                    submittedBefore, submittedAfter, expectedSamples, expectedSamples);
        }

        static BackendAllocationReport measured(String scene, boolean nonEmpty, long submittedVertices,
                                                boolean anyFailedFrame, long[] samples, long framesObserved,
                                                long submittedBefore, long submittedAfter,
                                                int expectedSamples, int expectedFrames) {
            if (samples == null) throw new Invalid("Allocation samples missing for " + scene + " - not zero");
            if (samples.length != expectedSamples) {
                throw new Invalid("Allocation sample count " + samples.length + " != expected "
                        + expectedSamples + " for " + scene + " - not zero");
            }
            if (nonEmpty && submittedVertices <= 0L) {
                throw new Invalid("Scene " + scene + " is non-empty but submitted " + submittedVertices
                        + " vertices; refusing to report a culled/expired scene as measured");
            }
            if (anyFailedFrame) throw new Invalid("Profiler reported a failed frame in " + scene);
            if (framesObserved != expectedFrames) {
                throw new Invalid("Profiler frameSequence advanced by " + framesObserved + " != "
                        + expectedFrames + " in " + scene);
            }
            if (nonEmpty && submittedAfter < submittedBefore) {
                throw new Invalid("Scene " + scene + " submitted vertices dropped from " + submittedBefore
                        + " to " + submittedAfter + " during the measured window");
            }
            long[] retained = samples.clone();
            long total = 0L, max = Long.MIN_VALUE, min = Long.MAX_VALUE;
            for (long value : retained) {
                if (value < 0L) throw new Invalid("Negative allocation sample " + value + " for " + scene);
                total += value;
                max = Math.max(max, value);
                min = Math.min(min, value);
            }
            String status = total == 0L ? "ZERO" : "NONZERO";
            return new BackendAllocationReport(scene, true, nonEmpty, submittedVertices, retained,
                    total, max, min, null, status);
        }

        static BackendAllocationReport unavailable(String scene, boolean nonEmpty, long submittedVertices,
                                                   String reason) {
            return new BackendAllocationReport(scene, false, nonEmpty, submittedVertices, null,
                    0L, 0L, 0L, reason, "UNAVAILABLE");
        }

        /**
         * Invalid/partial run: keeps the recorded raw prefix and the reason. It can never be read as
         * ZERO, and it does not expose a mutable live measurement array.
         */
        static BackendAllocationReport invalidRun(String scene, long[] recordedSamples, int recordedCount,
                                                  String reason) {
            if (recordedCount < 0 || recordedSamples == null || recordedCount > recordedSamples.length) {
                throw new Invalid("Invalid recorded-sample prefix for " + scene);
            }
            long[] retained = Arrays.copyOf(recordedSamples, recordedCount);
            long total = 0L, max = Long.MIN_VALUE, min = Long.MAX_VALUE;
            for (long value : retained) {
                total += value;
                max = Math.max(max, value);
                min = Math.min(min, value);
            }
            return new BackendAllocationReport(scene, true, false, 0L, retained, total,
                    recordedCount == 0 ? 0L : max, recordedCount == 0 ? 0L : min,
                    reason, "INVALID");
        }

        String status() { return status; }

        boolean counterAvailable() { return counterAvailable; }

        boolean k4Zero() { return "ZERO".equals(status); }

        long totalBytes() { return totalBytes; }

        long maxBytes() { return maxBytes; }

        long minBytes() { return minBytes; }

        double bytesPerCall() {
            return samples == null || samples.length == 0 ? Double.NaN : (double) totalBytes / samples.length;
        }

        Map<String, Object> toMap(boolean includeSamples) {
            var map = new LinkedHashMap<String, Object>();
            map.put("scene", scene);
            map.put("status", status);
            map.put("counterAvailable", counterAvailable);
            map.put("emptyControl", !nonEmpty);
            map.put("submittedVertices", submittedVertices);
            if (samples != null) {
                map.put("sampleCount", samples.length);
                map.put("totalBytes", totalBytes);
                map.put("maxBytes", maxBytes);
                map.put("minBytes", minBytes);
                map.put("bytesPerCall", bytesPerCall());
                if (includeSamples) map.put("samplesBytes", samples);
            }
            if (reason != null) map.put("reason", reason);
            return map;
        }
    }

    private static void runBenchmarksAndAllocationValidation(
            Model.Definition whipDef,
            Model.Definition clothDef,
            Map<String, Object> report) {

        var threadBean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().threadId();
        if (threadBean.isThreadAllocatedMemorySupported()) {
            threadBean.setThreadAllocatedMemoryEnabled(true);
        }
        if (!threadBean.isThreadAllocatedMemorySupported()) {
            report.put("allocationCounterAvailable", false);
            report.put("allocationCounterReason", "ThreadMXBean thread-allocated memory unsupported — UNAVAILABLE, not zero");
        } else {
            report.put("allocationCounterAvailable", true);
        }

        DynamicMeshRenderer renderer = new DynamicMeshRenderer();
        BenchmarkConsumer consumer = new BenchmarkConsumer();
        MultiBufferSource bufferSource = type -> consumer;
        Matrix4f view = new Matrix4f();

        // 1. STEADY-STATE ALLOCATION MEASUREMENT (Section 6.1)
        // Warmup: at least 300 ticks and 300 frames (10,000 ticks to reach complete JIT Tier-4 optimization)
        var whipAlloc = new VdfInstance(whipDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 901L);
        var clothAlloc = new VdfInstance(clothDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 902L);

        for (int i = 0; i < 10000; i++) {
            whipAlloc.tick(0.025);
            clothAlloc.tick(0.025);
            renderer.renderDynamicMeshes(whipAlloc, 0.5f, Model.Blend.OPAQUE.ordinal(), WHIP_EYE, view, bufferSource, null, false);
            renderer.renderDynamicMeshes(clothAlloc, 0.5f, Model.Blend.OPAQUE.ordinal(), CLOTH_EYE, view, bufferSource, null, false);
        }

        // Measure over 500 steady-state ticks and frames
        long bWhipTick = 0, bClothTick = 0, bWhipRender = 0, bClothRender = 0;
        int nonZeroTicks = 0;
        int firstBadTick = -1;
        long firstBadAlloc = 0;
        for (int i = 0; i < 500; i++) {
            long t0 = threadBean.getThreadAllocatedBytes(threadId);
            whipAlloc.tick(0.025);
            long t1 = threadBean.getThreadAllocatedBytes(threadId);
            clothAlloc.tick(0.025);
            long t2 = threadBean.getThreadAllocatedBytes(threadId);
            renderer.renderDynamicMeshes(whipAlloc, 0.5f, Model.Blend.OPAQUE.ordinal(), WHIP_EYE, view, bufferSource, null, false);
            long t3 = threadBean.getThreadAllocatedBytes(threadId);
            renderer.renderDynamicMeshes(clothAlloc, 0.5f, Model.Blend.OPAQUE.ordinal(), CLOTH_EYE, view, bufferSource, null, false);
            long t4 = threadBean.getThreadAllocatedBytes(threadId);

            long aWhip = t1 - t0;
            long aCloth = t2 - t1;
            long aWhipR = t3 - t2;
            long aClothR = t4 - t3;

            if (aWhip > 0 || aCloth > 0 || aWhipR > 0 || aClothR > 0) {
                nonZeroTicks++;
                if (firstBadTick < 0) {
                    firstBadTick = i;
                    firstBadAlloc = aWhip + aCloth + aWhipR + aClothR;
                }
            }

            bWhipTick += aWhip;
            bClothTick += aCloth;
            bWhipRender += aWhipR;
            bClothRender += aClothR;
        }
        long steadyStateAllocBytes = bWhipTick + bClothTick + bWhipRender + bClothRender;
        System.out.printf("[PROBE ALLOC BREAKDOWN] total=%d, whipTick=%d, clothTick=%d, whipRender=%d, clothRender=%d, nonZeroTicks=%d (first at %d: %d)%n",
                steadyStateAllocBytes, bWhipTick, bClothTick, bWhipRender, bClothRender, nonZeroTicks, firstBadTick, firstBadAlloc);
        report.put("benchmarkConsumerSteadyStateHeapAllocationsBytes", steadyStateAllocBytes);
        if (steadyStateAllocBytes != 0) {
            throw new IllegalStateException("Steady-state mesh tick/render allocated " + steadyStateAllocBytes + " bytes (expected 0)");
        }

        // 1b. K4 — REAL BACKEND SUBMIT ALLOCATION (plan §15.4)
        // The steady-state loop above measures the FAKE BenchmarkConsumer path.
        // K4 adds the real vanilla MultiBufferSource path (with endBatch) and the
        // capture lifecycle, so allocation claims are scoped per path.
        measureRealBackendAllocation(whipDef, clothDef, renderer, report);

        // 2. WORKLOAD BENCHMARKS (Section 6.1)
        var workloads = new LinkedHashMap<String, Object>();

        // Workload A: "single" (1 cloth 17x17, 1 rod 24 nodes radial 8)
        var singleStats = measureWorkload("single", whipDef, 1, clothDef, 1, renderer, bufferSource, consumer, view);
        workloads.put("single", singleStats);

        // Workload B: "standard_mixed" (10 cloth 17x17 + 20 rod 24 nodes radial 8)
        // Exact geometry from the pinned assets: 12,480 triangles / 37,440 corners
        var mixedStats = measureWorkload("standard_mixed", whipDef, 20, clothDef, 10, renderer, bufferSource, consumer, view);
        workloads.put("standard_mixed", mixedStats);

        report.put("workloads", workloads);
    }

    private static Map<String, Object> measureWorkload(
            String workloadName,
            Model.Definition whipDef, int whipCount,
            Model.Definition clothDef, int clothCount,
            DynamicMeshRenderer renderer, MultiBufferSource bufferSource, BenchmarkConsumer consumer,
            Matrix4f view) {

        int warmupTicks = 300;
        int warmupFrames = 300;
        int totalTicks = 500;
        int totalFrames = 1000;
        int runs = 3;
        Map<String, Object> workloadIdentity = "standard_mixed".equals(workloadName)
                ? mixedWorkloadIdentity() : null;
        String workloadHash = workloadIdentity == null
                ? null : sha256Unchecked(canonicalWorkloadIdentity(workloadIdentity));

        double[] runSolveP95 = new double[runs];
        double[] runSolveP50 = new double[runs];
        double[] runSolveMax = new double[runs];
        double[] runPublishP95 = new double[runs];
        double[] runPublishP50 = new double[runs];
        double[] runPublishMax = new double[runs];
        double[] runSubmitP95 = new double[runs];
        double[] runSubmitP50 = new double[runs];
        double[] runSubmitMax = new double[runs];
        var runReports = new ArrayList<Map<String, Object>>(runs);

        for (int r = 0; r < runs; r++) {
            List<VdfInstance> whips = new ArrayList<>(whipCount);
            for (int i = 0; i < whipCount; i++) {
                whips.add(new VdfInstance(whipDef, new Vec3(i * 0.5, 0, 0), new Vec3(0, 0, 1), Map.of(), 1000L + i));
            }
            List<VdfInstance> cloths = new ArrayList<>(clothCount);
            for (int i = 0; i < clothCount; i++) {
                cloths.add(new VdfInstance(clothDef, new Vec3(i * 2.0, 0, 0), new Vec3(0, 0, 1), Map.of(), 2000L + i));
            }

            // Warmup at least 300 ticks and frames
            for (int w = 0; w < warmupTicks; w++) {
                for (var whip : whips) {
                    whip.core().advance(0.025);
                    whip.core().snapshotMeshInto(whip.currentMesh);
                    renderer.renderDynamicMeshes(whip, 0.5f, Model.Blend.OPAQUE.ordinal(), WHIP_EYE, view, bufferSource, null, false);
                }
                for (var cloth : cloths) {
                    cloth.core().advance(0.025);
                    cloth.core().snapshotMeshInto(cloth.currentMesh);
                    renderer.renderDynamicMeshes(cloth, 0.5f, Model.Blend.OPAQUE.ordinal(), CLOTH_EYE, view, bufferSource, null, false);
                }
            }

            // Measure 500 ticks of solve and publish
            double[] solveTimes = new double[totalTicks];
            double[] publishTimes = new double[totalTicks];

            for (int t = 0; t < totalTicks; t++) {
                long t0 = System.nanoTime();
                for (var whip : whips) whip.core().advance(0.025);
                for (var cloth : cloths) cloth.core().advance(0.025);
                long t1 = System.nanoTime();

                for (var whip : whips) whip.core().snapshotMeshInto(whip.currentMesh);
                for (var cloth : cloths) cloth.core().snapshotMeshInto(cloth.currentMesh);
                long t2 = System.nanoTime();

                solveTimes[t] = (t1 - t0) * 1e-6;
                publishTimes[t] = (t2 - t1) * 1e-6;
            }

            // Measure 1000 frames of prepare + submit
            double[] submitTimes = new double[totalFrames];
            long submittedVerticesBefore = consumer.vertices;
            for (int f = 0; f < totalFrames; f++) {
                float frac = (f % 60) / 60.0f;
                long f0 = System.nanoTime();
                for (var whip : whips) {
                    renderer.renderDynamicMeshes(whip, frac, Model.Blend.OPAQUE.ordinal(), WHIP_EYE, view, bufferSource, null, false);
                }
                for (var cloth : cloths) {
                    renderer.renderDynamicMeshes(cloth, frac, Model.Blend.OPAQUE.ordinal(), CLOTH_EYE, view, bufferSource, null, false);
                }
                long f1 = System.nanoTime();
                submitTimes[f] = (f1 - f0) * 1e-6;
            }

            double[] sortedSolveTimes = solveTimes.clone();
            double[] sortedPublishTimes = publishTimes.clone();
            double[] sortedSubmitTimes = submitTimes.clone();
            Arrays.sort(sortedSolveTimes);
            Arrays.sort(sortedPublishTimes);
            Arrays.sort(sortedSubmitTimes);

            runSolveP95[r] = p95(sortedSolveTimes);
            runSolveP50[r] = median(sortedSolveTimes);
            runSolveMax[r] = sortedSolveTimes[sortedSolveTimes.length - 1];
            runPublishP95[r] = p95(sortedPublishTimes);
            runPublishP50[r] = median(sortedPublishTimes);
            runPublishMax[r] = sortedPublishTimes[sortedPublishTimes.length - 1];
            runSubmitP95[r] = p95(sortedSubmitTimes);
            runSubmitP50[r] = median(sortedSubmitTimes);
            runSubmitMax[r] = sortedSubmitTimes[sortedSubmitTimes.length - 1];
            long submittedVertices = consumer.vertices - submittedVerticesBefore;

            long vertices = 0;
            long triangles = 0;
            for (var whip : whips) {
                MeshFrameBuffer.Entry e = whip.currentMesh.entry(0);
                vertices += e.activeVertexCount();
                triangles += e.activeTriangleCount();
            }
            for (var cloth : cloths) {
                MeshFrameBuffer.Entry e = cloth.currentMesh.entry(0);
                vertices += e.activeVertexCount();
                triangles += e.activeTriangleCount();
            }
            long expectedSubmittedVertices = triangles * 3 * totalFrames;
            if (submittedVertices != expectedSubmittedVertices) {
                throw new IllegalStateException("BenchmarkConsumer submitted " + submittedVertices +
                        " vertices in run " + (r + 1) + "; expected " + expectedSubmittedVertices +
                        " from " + triangles + " active triangles over " + totalFrames + " frames");
            }

            var runReport = new LinkedHashMap<String, Object>();
            runReport.put("id", "run-" + (r + 1));
            runReport.put("backend", "fake_benchmark_consumer");
            runReport.put("renderPipeline", "vanilla");
            if (workloadHash != null) runReport.put("workloadHash", workloadHash);
            runReport.put("warmupTicks", warmupTicks);
            runReport.put("warmupFrames", warmupFrames);
            runReport.put("measuredTicks", totalTicks);
            runReport.put("measuredFrames", totalFrames);
            runReport.put("simulationTicksPerEffect", warmupTicks + totalTicks);
            runReport.put("effectAgeSecondsBeforeMeasurement", warmupTicks * 0.025);
            runReport.put("effectAgeSecondsAfterMeasurement", (warmupTicks + totalTicks) * 0.025);
            runReport.put("sampleCounts", Map.of("solve", solveTimes.length,
                    "publish", publishTimes.length, "submit", submitTimes.length));
            var rawSamples = new LinkedHashMap<String, Object>();
            rawSamples.put("solveMs", solveTimes);
            rawSamples.put("publishMs", publishTimes);
            rawSamples.put("submitMs", submitTimes);
            runReport.put("samples", rawSamples);
            runReport.put("solveMsP50", runSolveP50[r]);
            runReport.put("solveMsP95", runSolveP95[r]);
            runReport.put("solveMsMax", runSolveMax[r]);
            runReport.put("publishMsP50", runPublishP50[r]);
            runReport.put("publishMsP95", runPublishP95[r]);
            runReport.put("publishMsMax", runPublishMax[r]);
            runReport.put("submitMsP50", runSubmitP50[r]);
            runReport.put("submitMsP95", runSubmitP95[r]);
            runReport.put("submitMsMax", runSubmitMax[r]);
            runReport.put("whipCount", whipCount);
            runReport.put("clothCount", clothCount);
            runReport.put("activeVertices", vertices);
            runReport.put("activeTriangles", triangles);
            runReport.put("activeCorners", triangles * 3);
            runReport.put("submittedVertices", submittedVertices);
            runReports.add(runReport);
        }

        Arrays.sort(runSolveP95);
        Arrays.sort(runSolveP50);
        Arrays.sort(runPublishP95);
        Arrays.sort(runPublishP50);
        Arrays.sort(runSubmitP95);
        Arrays.sort(runSubmitP50);

        var result = new LinkedHashMap<String, Object>();
        result.put("name", workloadName);
        result.put("backend", "fake_benchmark_consumer");
        result.put("renderPipeline", "vanilla");
        if (workloadIdentity != null) {
            result.put("workloadIdentity", workloadIdentity);
            result.put("workloadHash", workloadHash);
        }
        result.put("whipCount", whipCount);
        result.put("clothCount", clothCount);
        Map<String, Object> firstRun = runReports.get(0);
        result.put("activeVertices", firstRun.get("activeVertices"));
        result.put("activeTriangles", firstRun.get("activeTriangles"));
        result.put("activeCorners", firstRun.get("activeCorners"));
        result.put("solveMsP95", runSolveP95[1]); // median of 3 runs
        result.put("solveMsMedian", runSolveP50[1]);
        result.put("solveMsMax", max(runSolveMax));
        result.put("publishMsP95", runPublishP95[1]);
        result.put("publishMsMedian", runPublishP50[1]);
        result.put("publishMsMax", max(runPublishMax));
        result.put("submitMsP95", runSubmitP95[1]);
        result.put("submitMsMedian", runSubmitP50[1]);
        result.put("submitMsMax", max(runSubmitMax));
        result.put("solveBudgetTargetMs", 3.0);
        result.put("solveBudgetMet", runSolveP95[0] <= 3.0 && runSolveP95[1] <= 3.0 && runSolveP95[2] <= 3.0);
        result.put("publishBudgetTargetMs", 1.0);
        result.put("publishBudgetMet", runPublishP95[0] <= 1.0 && runPublishP95[1] <= 1.0 && runPublishP95[2] <= 1.0);
        result.put("submitBudgetTargetMs", 2.0);
        result.put("submitBudgetMet", runSubmitP95[0] <= 2.0 && runSubmitP95[1] <= 2.0 && runSubmitP95[2] <= 2.0);
        result.put("runs", runReports);
        result.put("runCount", runs);
        result.put("warmupTicksPerRun", warmupTicks);
        result.put("warmupFramesPerRun", warmupFrames);
        result.put("measuredTicksPerRun", totalTicks);
        result.put("measuredFramesPerRun", totalFrames);
        return result;
    }

    private static Map<String, Object> mixedWorkloadIdentity() {
        var identity = new LinkedHashMap<String, Object>();
        identity.put("name", "standard_mixed");
        identity.put("whipAsset", WHIP_ASSET.toString());
        identity.put("clothAsset", CLOTH_ASSET.toString());
        identity.put("whipAssetSha256", classpathAssetSha256("/assets/vdfrunrender/vdf/test/mesh_whip.vdf.json"));
        identity.put("clothAssetSha256", classpathAssetSha256("/assets/vdfrunrender/vdf/test/mesh_cloth.vdf.json"));
        identity.put("whipCount", 20);
        identity.put("clothCount", 10);
        identity.put("whipSeedBase", 1000);
        identity.put("clothSeedBase", 2000);
        identity.put("seedOrder", "run resets; rods ascending before cloths ascending; seed=base+index");
        identity.put("effectOrder", "advance/publish/submit rods by index, then cloths by index");
        identity.put("rootPlacement", "rod x=index*0.5; cloth x=index*2.0; y=z=0");
        identity.put("effectLifetimeSeconds", 500.0);
        identity.put("initialDirection", "0,0,1");
        identity.put("whipCameraEye", "0.0,-1.5,4.0");
        identity.put("whipCameraTarget", "0.0,-1.5,0.0");
        identity.put("clothCameraEye", "0.0,-1.0,3.5");
        identity.put("clothCameraTarget", "0.0,-1.0,0.0");
        identity.put("viewMatrix", "identity Matrix4f");
        identity.put("warmupInterpolationFraction", 0.5);
        identity.put("measuredInterpolationPattern", "(frameIndex % 60) / 60.0f");
        identity.put("renderCallOptions", "pass=Model.Blend.OPAQUE.ordinal() (2); quality=null; wire=false");
        identity.put("rodNodes", 24);
        identity.put("rodRadialSegments", 8);
        identity.put("clothRows", 17);
        identity.put("clothColumns", 17);
        identity.put("timeStepSeconds", 0.025);
        identity.put("warmupTicks", 300);
        identity.put("warmupFrames", 300);
        identity.put("measuredTicks", 500);
        identity.put("measuredFrames", 1000);
        identity.put("runCount", 3);
        identity.put("backend", "fake_benchmark_consumer");
        identity.put("renderPipeline", "vanilla");
        var boundaries = new LinkedHashMap<String, Object>();
        boundaries.put("solve", "core.advance(dt) for every configured effect");
        boundaries.put("publish", "snapshotMeshInto(currentMesh) for every configured effect");
        boundaries.put("submit", "renderDynamicMeshes with BenchmarkConsumer for every configured effect");
        identity.put("boundaries", boundaries);
        return identity;
    }

    private static String canonicalWorkloadIdentity(Map<String, Object> identity) {
        @SuppressWarnings("unchecked")
        Map<String, Object> boundaries = (Map<String, Object>) identity.get("boundaries");
        return String.join("\n",
                "name=" + identity.get("name"),
                "whipAsset=" + identity.get("whipAsset"),
                "clothAsset=" + identity.get("clothAsset"),
                "whipAssetSha256=" + identity.get("whipAssetSha256"),
                "clothAssetSha256=" + identity.get("clothAssetSha256"),
                "whipCount=" + identity.get("whipCount"),
                "clothCount=" + identity.get("clothCount"),
                "whipSeedBase=" + identity.get("whipSeedBase"),
                "clothSeedBase=" + identity.get("clothSeedBase"),
                "seedOrder=" + identity.get("seedOrder"),
                "effectOrder=" + identity.get("effectOrder"),
                "rootPlacement=" + identity.get("rootPlacement"),
                "effectLifetimeSeconds=" + identity.get("effectLifetimeSeconds"),
                "initialDirection=" + identity.get("initialDirection"),
                "whipCameraEye=" + identity.get("whipCameraEye"),
                "whipCameraTarget=" + identity.get("whipCameraTarget"),
                "clothCameraEye=" + identity.get("clothCameraEye"),
                "clothCameraTarget=" + identity.get("clothCameraTarget"),
                "viewMatrix=" + identity.get("viewMatrix"),
                "warmupInterpolationFraction=" + identity.get("warmupInterpolationFraction"),
                "measuredInterpolationPattern=" + identity.get("measuredInterpolationPattern"),
                "renderCallOptions=" + identity.get("renderCallOptions"),
                "rodNodes=" + identity.get("rodNodes"),
                "rodRadialSegments=" + identity.get("rodRadialSegments"),
                "clothRows=" + identity.get("clothRows"),
                "clothColumns=" + identity.get("clothColumns"),
                "timeStepSeconds=" + identity.get("timeStepSeconds"),
                "warmupTicks=" + identity.get("warmupTicks"),
                "warmupFrames=" + identity.get("warmupFrames"),
                "measuredTicks=" + identity.get("measuredTicks"),
                "measuredFrames=" + identity.get("measuredFrames"),
                "runCount=" + identity.get("runCount"),
                "backend=" + identity.get("backend"),
                "renderPipeline=" + identity.get("renderPipeline"),
                "solveBoundary=" + boundaries.get("solve"),
                "publishBoundary=" + boundaries.get("publish"),
                "submitBoundary=" + boundaries.get("submit"));
    }

    private static String classpathAssetSha256(String resourcePath) {
        try (var resource = DynamicMeshRenderProbe.class.getResourceAsStream(resourcePath)) {
            if (resource == null) throw new IllegalStateException("Missing workload asset resource " + resourcePath);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(resource.readAllBytes());
            return HexFormat.of().formatHex(digest);
        } catch (Exception failure) {
            throw new IllegalStateException("Could not hash workload asset " + resourcePath, failure);
        }
    }

    private static String sha256Unchecked(String data) {
        try {
            return sha256(data);
        } catch (Exception failure) {
            throw new IllegalStateException("Could not hash dynamic mesh workload identity", failure);
        }
    }

    private static double max(double[] values) {
        double result = values[0];
        for (int i = 1; i < values.length; i++) result = Math.max(result, values[i]);
        return result;
    }

    /** K4 (plan §15.4): allocation of the REAL vanilla backend path, split from
     *  capture/PNG. Measures submit+endBatch through mc.renderBuffers().bufferSource()
     *  (BufferSource, not the fake BenchmarkConsumer) and the FBO/texture
     *  lifecycle of the capture utility. Claims stay scoped to the path measured. */
    private static void measureRealBackendAllocation(
            Model.Definition whipDef,
            Model.Definition clothDef,
            DynamicMeshRenderer renderer,
            Map<String, Object> report) {

        var threadBean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!threadBean.isThreadAllocatedMemorySupported()) {
            report.put("k4RealBackend", Map.of("status", "UNAVAILABLE",
                    "reason", "thread-allocated memory counter unsupported"));
            return;
        }
        threadBean.setThreadAllocatedMemoryEnabled(true);
        long threadId = Thread.currentThread().threadId();
        var mc = Minecraft.getInstance();
        var k4 = new LinkedHashMap<String, Object>();
        Matrix4f view = new Matrix4f();

        var whip = new VdfInstance(whipDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 903L);
        var cloth = new VdfInstance(clothDef, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 904L);

        // ---- Path 1: real MultiBufferSource submit + endBatch ----
        MultiBufferSource realBufferSource = mc.renderBuffers().bufferSource();
        boolean isBufferSource = realBufferSource instanceof net.minecraft.client.renderer.MultiBufferSource.BufferSource;
        for (int i = 0; i < 300; i++) { // warmup
            whip.tick(0.025);
            cloth.tick(0.025);
            renderer.renderDynamicMeshes(whip, 0.5f, Model.Blend.OPAQUE.ordinal(), WHIP_EYE, view, realBufferSource, null, false);
            renderer.renderDynamicMeshes(cloth, 0.5f, Model.Blend.OPAQUE.ordinal(), CLOTH_EYE, view, realBufferSource, null, false);
            if (isBufferSource) ((net.minecraft.client.renderer.MultiBufferSource.BufferSource) realBufferSource).endBatch();
        }

        // K4 attribution (§15.4 mục 5): tách submit khỏi endBatch để định vị
        // nguồn của bất kỳ byte nào — không trộn hai pha vào một con số.
        long submitOnlyBytes = 0;
        long endBatchOnlyBytes = 0;
        for (int i = 0; i < 1000; i++) {
            long t0 = threadBean.getThreadAllocatedBytes(threadId);
            renderer.renderDynamicMeshes(whip, 0.5f, Model.Blend.OPAQUE.ordinal(), WHIP_EYE, view, realBufferSource, null, false);
            renderer.renderDynamicMeshes(cloth, 0.5f, Model.Blend.OPAQUE.ordinal(), CLOTH_EYE, view, realBufferSource, null, false);
            long t1 = threadBean.getThreadAllocatedBytes(threadId);
            if (isBufferSource) ((net.minecraft.client.renderer.MultiBufferSource.BufferSource) realBufferSource).endBatch();
            long t2 = threadBean.getThreadAllocatedBytes(threadId);
            submitOnlyBytes += t1 - t0;
            endBatchOnlyBytes += t2 - t1;
        }
        k4.put("realSubmitOnlyBytes1000Frames", submitOnlyBytes);
        k4.put("realEndBatchOnlyBytes1000Frames", endBatchOnlyBytes);
        System.out.printf("[K4 REAL BACKEND] submit-only=%d bytes, endBatch-only=%d bytes / 1000 frames%n",
                submitOnlyBytes, endBatchOnlyBytes);

        long bStart = threadBean.getThreadAllocatedBytes(threadId);
        long submitBytes = 0;
        for (int i = 0; i < 1000; i++) {
            long t0 = threadBean.getThreadAllocatedBytes(threadId);
            renderer.renderDynamicMeshes(whip, 0.5f, Model.Blend.OPAQUE.ordinal(), WHIP_EYE, view, realBufferSource, null, false);
            renderer.renderDynamicMeshes(cloth, 0.5f, Model.Blend.OPAQUE.ordinal(), CLOTH_EYE, view, realBufferSource, null, false);
            if (isBufferSource) ((net.minecraft.client.renderer.MultiBufferSource.BufferSource) realBufferSource).endBatch();
            submitBytes += threadBean.getThreadAllocatedBytes(threadId) - t0;
        }
        k4.put("realBufferSubmitEndBatchBytes1000Frames", submitBytes);
        k4.put("realBufferBytesPerFrame", submitBytes / 1000.0);
        System.out.printf("[K4 REAL BACKEND] submit+endBatch via vanilla BufferSource: %d bytes / 1000 frames%n", submitBytes);

        // ---- Path 2: capture lifecycle (TextureTarget + screenshot + PNG write) ----
        // Measured SEPARATELY so it is never mixed into hot-path numbers.
        try {
            long cStart = threadBean.getThreadAllocatedBytes(threadId);
            for (int i = 0; i < 20; i++) {
                SceneRenderProbe.render(whip, "k4-cycle-" + i + ".png", WHIP_EYE, WHIP_TARGET, 1.0f, OUT);
            }
            long captureBytes = threadBean.getThreadAllocatedBytes(threadId) - cStart;
            k4.put("captureCycleBytes20", captureBytes);
            k4.put("captureBytesPerCycle", captureBytes / 20.0);
            System.out.printf("[K4 CAPTURE LIFECYCLE] 20 TextureTarget+PNG cycles: %d bytes (setup/teardown per call)%n", captureBytes);
        } catch (Exception e) {
            k4.put("captureCycleError", e.toString());
        }

        // ---- Path 3: FBO binding restoration check (20 capture cycles) ----
        // Heap 0 bytes does not prove no native/GPU leaks; verify the shared
        // capture utility restores GL state (draw/read FBO binding) each cycle.
        try {
            int drawBefore = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            int readBefore = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER_BINDING);
            for (int i = 0; i < 20; i++) {
                SceneRenderProbe.render(whip, "k4-fbo-" + i + ".png", WHIP_EYE, WHIP_TARGET, 1.0f, OUT);
                int drawNow = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING);
                int readNow = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER_BINDING);
                if (drawNow != drawBefore || readNow != readBefore) {
                    throw new IllegalStateException("K4 FBO binding leak after cycle " + i +
                            ": draw " + drawNow + " != " + drawBefore + " or read " + readNow + " != " + readBefore);
                }
            }
            k4.put("fboBindingRestoredOver20Cycles", true);
            System.out.println("[K4 FBO LIFECYCLE] draw/read bindings restored across 20 capture cycles");
        } catch (IllegalStateException leak) {
            k4.put("fboBindingRestoredOver20Cycles", false);
            k4.put("fboLeakDetail", leak.toString());
            throw leak;
        } catch (Exception e) {
            k4.put("fboCheckError", e.toString());
        }

        report.put("k4RealBackend", k4);
    }

    private static double p95(double[] sorted) {
        int idx = (int) Math.ceil(0.95 * sorted.length) - 1;
        return sorted[Math.clamp(idx, 0, sorted.length - 1)];
    }

    private static double median(double[] sorted) {
        int idx = sorted.length / 2;
        return sorted[idx];
    }

    private static final class BenchmarkConsumer implements VertexConsumer {
        long vertices = 0;
        public VertexConsumer addVertex(float x, float y, float z) { vertices++; return this; }
        public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        public VertexConsumer setUv(float u, float v) { return this; }
        public VertexConsumer setUv1(int u, int v) { return this; }
        public VertexConsumer setUv2(int u, int v) { return this; }
        public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static Map<String, Object> capture(VdfInstance effect, String filename, double targetTime,
                                                Vec3 eye, Vec3 target) throws Exception {
        return capture(effect, filename, targetTime, eye, target, false);
    }

    private static Map<String, Object> capture(VdfInstance effect, String filename, double targetTime,
                                                Vec3 eye, Vec3 target, boolean allowNaturalCompletion) throws Exception {
        int visiblePixels = SceneRenderProbe.render(effect, filename, eye, target, 1.0f, OUT);
        var frame = SceneRenderProbe.profiler().snapshot().frame();
        var result = new LinkedHashMap<String, Object>();
        result.put("targetEffectTime", targetTime);
        result.put("effectTime", effect.current.effectTime);
        result.put("visiblePixels", visiblePixels);
        result.put("submittedVertices", frame.vertices());
        result.put("submittedComponents", frame.submittedComponents());
        result.put("profilerFrameFailed", frame.failed());
        return result;
    }

    private static void tickTo(VdfRuntimeManager manager, VdfInstance effect, double targetTime) {
        long targetTick = Math.round(targetTime / 0.025);
        long currentTick = Math.round(effect.current.effectTime / 0.025);
        int steps = Math.toIntExact(Math.max(0L, targetTick - currentTick));
        for (int i = 0; i < steps && manager.activeCount() > 0 && !effect.isFinished(); i++) {
            manager.tick(0.025);
        }
    }

    private static String sha256(String data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] hash = md.digest(data.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(hash);
    }

    private static void writeReport(Map<String, Object> report) throws Exception {
        Files.createDirectories(OUT);
        Files.writeString(OUT.resolve("result.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(report));
    }
}

