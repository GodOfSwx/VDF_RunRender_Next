package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.StiffnessTensor;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regressions for the typed raw-state capture used by the determinism comparator.
 *
 * <p>The capture must describe continuation state in original types. It must not pass floats
 * through decimal text, must not collapse signed zero, must not truncate to a sample of rows, and
 * must not change on repeated capture. Because the durable checkpoint codec normalizes these
 * things, these tests cannot use it as their expectation; each value is derived here from the
 * bits that go in.
 *
 * <p>Observing a capture must also not disturb the simulation: the same effect advanced with and
 * without a capture in between has to reach the same state.
 */
class RawStateWriterTest {

    private static final String PARTICLE_DOC = """
            {"vdf_version":1,"id":"raw_state_particle","parameters":{},
             "paths":[{"id":"p0","kind":"LINEAR","space":"WORLD","start":[0,0,0],"end":[0,0,4]}],
             "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","path":"p0",
               "activation_seconds":0,
               "emission":{"burst_count":24,"rate_per_second":40,"element_lifetime_seconds":5.0,
                 "motion":{"spawn_shape":"SPHERE","dimensions":[1,1,1],"velocity":[0,0.4,0],
                           "velocity_variation":[0.3,0.3,0.3],"acceleration":[0,-9.81,0],
                           "drag":0.1,"seed":499},
                 "particle_simulation":{"capacity":64,"particle_lifetime_seconds":2.0,
                   "simulation_space":"WORLD","inherit_emitter_velocity":true}},
               "drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
               "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    private static final String CLOTH_DOC = """
            {"vdf_version":1,"id":"raw_state_cloth","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"CLOTH","cloth":{
               "v2":true,"grid_width":9,"grid_height":9,"width":2.0,"height":2.0,
               "mass":1.0,"iterations":8,"pin":"TOP_EDGE","direction":[0,0,1],
               "stretch_compliance":0.0,"shear_compliance":0.001,"bend_compliance":0.01,
               "damping":0.2,"drag":0.5,"lift":0.2,"acceleration":[0,-9.81,0],
               "soft_body":{"tearing":true,"tear_strain":1.5}}}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
               "activation_seconds":0,"emission":{"burst_count":1,"rate_per_second":0,
               "element_lifetime_seconds":10.0},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
               "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    /** V2 rod with compliant bending and a material frame, which restoreSnapshot reads back. */
    private static final String ROD_DOC = """
            {"vdf_version":1,"id":"raw_state_rod","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"ROD","rod":{
               "v2":true,"nodes":24,"length":3.0,"radius":0.05,"radial_segments":8,
               "pin":true,"direction":[0,-1,0],"acceleration":[0,-9.81,0],
               "stretch_compliance":0.0,"bend_compliance":0.04,"iterations":16}}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
               "activation_seconds":0,"emission":{"burst_count":1,"rate_per_second":0,
               "element_lifetime_seconds":500.0},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
               "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    /** HELIX path with the four shape arguments left to each case: length, radius, height, axis. */
    private static final String HELIX_DOC = """
            {"vdf_version":1,"id":"raw_state_helix","parameters":{},"paths":[
               {"id":"p0","kind":"HELIX","space":"WORLD","center":[0,0,0],
                "radius":%2$s,"turns":%1$s,"height":%3$s,"axis":"%4$s"}],
             "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","path":"p0",
               "activation_seconds":0,"emission":{"burst_count":1,"rate_per_second":0,
               "element_lifetime_seconds":5.0},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
               "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    /**
     * Surface-spawn component. The provider is bound by the test, and the document must declare
     * a surface control block; otherwise load rejects the component with CORE_GEOMETRY_SPAWN.
     */
    private static final String SURFACE_DOC = """
            {"vdf_version":1,"id":"raw_state_surface","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"ANNULUS","plane":"XZ","inner_radius":1,"outer_radius":2}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
               "activation_seconds":0,"emission":{"burst_count":4,"rate_per_second":0,
                 "element_lifetime_seconds":5.0,
                 "motion":{"spawn_shape":"GEOMETRY_SURFACE",
                           "surface":{"region":"OUTER_EDGE","normal_speed":2,"tangent_speed":1}},
                 "particle_simulation":{"capacity":64,"particle_lifetime_seconds":2.0,
                   "simulation_space":"WORLD"}},
               "drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
               "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    /**
     * GPU playback state must be captured, including per-particle identity and rotation.
     *
     * <p>These arrays are restored alongside the other GPU snapshot fields, so a capture that
     * omitted them would let two pools with different spawn identities compare equal.
     */
    @Test
    void gpuParticleStateIsCapturedIncludingIdentityAndRotation() {
        var instance = CoreEffectInstance.start(VdfLoader.load(GPU_DOC));
        for (int i = 0; i < 4; i++) instance.advance(0.05);

        String raw = capture(instance);
        assertTrue(raw.contains("gpu[0]."),
                "Fixture must produce GPU playback state; stream had no gpu[0] section");
        for (String field : new String[]{
                "gpuParticleState.componentCount",
                "gpu[0].componentId", "gpu[0].aliveCount", "gpu[0].spawnSequence",
                "gpu[0].origin", "gpu[0].simTime", "gpu[0].active", "gpu[0].burstEmitted",
                "gpu[0].unprocessedEmission",
                "gpu[0].posX", "gpu[0].velX", "gpu[0].age", "gpu[0].lifetime",
                "gpu[0].seed",
                // identity and rotation: restored with the rest of the snapshot
                "gpu[0].spawnIndices", "gpu[0].phaseVisits", "gpu[0].rotation"}) {
            assertTrue(raw.contains(field), "GPU playback field missing from stream: " + field);
        }
    }

    private static final String GPU_DOC = """
            {"vdf_version":1,"id":"raw_state_gpu","parameters":{},"paths":[],
             "geometries":[{"id":"pg","kind":"GPU_PARTICLE","capacity":10}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"pg","material":"m",
               "activation_seconds":0,"drivers":[],
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5.0,
                 "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[0,0,0],
                   "acceleration":[0,0,0]}}}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
               "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    private static CoreEffectInstance started() {
        return CoreEffectInstance.start(VdfLoader.load(PARTICLE_DOC));
    }

    private static String capture(CoreEffectInstance instance) {
        var out = new StringBuilder();
        instance.checkpoint().writeRawState(out);
        return out.toString();
    }

    // ===== Schema and shape =====

    @Test
    void streamDeclaresItsOwnSchemaDistinctFromTheDurableCheckpoint() {
        var instance = started();
        instance.advance(0.05);
        String raw = capture(instance);
        assertTrue(raw.startsWith("determinism-stream schema=3 "),
                "Raw capture must declare schema 3; got: " + raw.substring(0, Math.min(80, raw.length())));
        assertFalse(raw.contains("\"schemaVersion\":10"),
                "Raw capture must not reuse the durable checkpoint schema");
    }

    @Test
    void everyValueCarriesItsFieldPathAndType() {
        var instance = started();
        instance.advance(0.05);
        String raw = capture(instance);
        assertTrue(raw.contains("type=double"), "Double fields must be typed");
        assertTrue(raw.contains("type=long"), "Long fields must be typed");
        assertTrue(raw.contains("effectTime"), "Lifecycle time must appear with its path");
        assertTrue(raw.contains("particleRandomSeed"), "RNG seed must appear with its path");
    }

    // ===== Raw bit fidelity =====

    @Test
    void signedZeroSurvivesForBothFloatAndDouble() {
        // The durable codec maps both zeros to +0; the raw encoder must not.
        assertEquals("00000000", RawStateWriter.floatHex(0.0f), "Positive float zero");
        assertEquals("80000000", RawStateWriter.floatHex(-0.0f), "Negative float zero must keep its sign bit");
        assertEquals("0000000000000000", RawStateWriter.doubleHex(0.0), "Positive double zero");
        assertEquals("8000000000000000", RawStateWriter.doubleHex(-0.0),
                "Negative double zero must keep its sign bit");
        assertNotEquals(RawStateWriter.doubleHex(0.0), RawStateWriter.doubleHex(-0.0),
                "The two zeros must not compare equal in the capture");
    }

    @Test
    void adjacentFiniteValuesDifferByTheirBits() {
        double below = Math.nextDown(1.0), at = 1.0;
        assertNotEquals(RawStateWriter.doubleHex(below), RawStateWriter.doubleHex(at),
                "Values one ulp apart must produce different raw bits");
        assertEquals("3ff0000000000000", RawStateWriter.doubleHex(at), "1.0 has a fixed bit pattern");

        float fBelow = Math.nextDown(1.0f), fAt = 1.0f;
        assertNotEquals(RawStateWriter.floatHex(fBelow), RawStateWriter.floatHex(fAt));
    }

    @Test
    void longBeyondDoublePrecisionKeepsEveryBit() {
        long big = (1L << 53) + 1;
        assertEquals("0020000000000001", RawStateWriter.longHex(big));
        assertNotEquals(RawStateWriter.longHex(big), RawStateWriter.longHex(big + 1),
                "Two longs that a double could not distinguish must stay distinct");
        assertNotEquals(RawStateWriter.longHex(big), RawStateWriter.longHex(big + 2),
                "Longs must not be routed through double");
    }

    @Test
    void stringsAreEscapedSoOneRecordStaysOneLine() {
        assertEquals("a\\nb", RawStateWriter.escape("a\nb"), "Newline must not break the record");
        assertEquals("a\\tb", RawStateWriter.escape("a\tb"));
        assertEquals("a\\\\b", RawStateWriter.escape("a\\b"));
        String raw = RawStateWriter.escape("dòng chữ");
        assertFalse(raw.contains("\n"));
        assertTrue(raw.contains("dòng chữ"), "Unicode must survive escaping");
    }

    // ===== Completeness: nothing is truncated =====

    @Test
    void particleRowsBeyondTheOldFifteenthSampleAreCaptured() {
        var instance = started();
        // 24 burst + 40/s over two seconds exceeds the old 16-row sample window.
        for (int i = 0; i < 40; i++) instance.advance(0.05);
        var checkpoint = instance.checkpoint();
        String raw = capture(instance);
        assertTrue(checkpoint.particleSlotCapacity() > 16,
                "Fixture must have particle capacity above the old truncation point");
        assertTrue(raw.contains("capacity type=int value=" + checkpoint.particleSlotCapacity()),
                "Capture must state the full configured capacity, not a sample");
    }

    /**
     * Changing the 17th particle's state must change the stream.
     *
     * <p>Capacity appearing in the stream proves nothing about rows: the old runner truncated at
     * 16 rows, and a writer that also stopped early would still print the capacity line. This test
     * advances far enough for row 17 to exist and requires the row's own values to be present.
     */
    @Test
    void theSeventeenthParticleRowIsWrittenNotJustTheCapacity() {
        var instance = started();
        for (int i = 0; i < 40; i++) instance.advance(0.05);
        String raw = capture(instance);

        var frame = instance.newParticleFrameBuffer();
        instance.snapshotParticlesInto(frame);
        assertTrue(frame.count > 16, "Fixture must actually populate more than 16 rows, got " + frame.count);

        // The velocity array is written as one line; its 17th comma-separated group must exist.
        String marker = "particleVx0.bits type=double value=";
        int start = raw.indexOf(marker);
        assertTrue(start >= 0, "Velocity bits must be present");
        int end = raw.indexOf('\n', start);
        String[] values = raw.substring(start + marker.length(), end).split(",");
        assertEquals(frame.count, values.length,
                "Every live row must be written, including row 17 and beyond");
        assertTrue(values.length > 16, "Row 17 must be present, got " + values.length + " rows");
    }

    /**
     * Mesh state must be captured for cloth components.
     *
     * <p>The particle fixture has no mesh at all, so every cloth/rod field in the writer would go
     * untested by the other cases. {@code localX/Y/Z} and {@code u/v} are restored by
     * {@code mesh.restoreSnapshot()}, so a writer that dropped them would leave a restored cloth
     * unable to reproduce its own continuation.
     */
    @Test
    void clothSnapshotFieldsAreCapturedIncludingLocalFramesAndUv() {
        var instance = CoreEffectInstance.start(VdfLoader.load(CLOTH_DOC));
        for (int i = 0; i < 6; i++) instance.advance(0.05);

        var mesh = instance.newMeshFrameBuffer();
        instance.snapshotMeshInto(mesh);
        assertTrue(mesh.count > 0, "Fixture must publish at least one mesh");

        String raw = capture(instance);
        for (String field : new String[]{
                "cloth.vertexCount", "cloth.halfEdgeCount", "cloth.faceCount",
                "cloth.posX", "cloth.posY", "cloth.posZ",
                "cloth.localX", "cloth.localY", "cloth.localZ",
                "cloth.u", "cloth.v",
                "cloth.prevX", "cloth.velX", "cloth.invMass",
                "cloth.edgeOrigin", "cloth.edgeTwin", "cloth.edgeNext",
                "cloth.edgeRestLength", "cloth.edgeActive", "cloth.edgeCutBoundary",
                "cloth.faceHalfEdge", "cloth.faceRestArea", "cloth.isPinned", "cloth.vertexActive"}) {
            assertTrue(raw.contains(field), "Cloth snapshot field missing from stream: " + field);
        }
    }

    @Test
    void clothRowsBeyondTheTwentyFourthVertexAreCaptured() {
        var instance = CoreEffectInstance.start(VdfLoader.load(CLOTH_DOC));
        for (int i = 0; i < 6; i++) instance.advance(0.05);

        var mesh = instance.newMeshFrameBuffer();
        instance.snapshotMeshInto(mesh);
        var entry = mesh.entry(0);
        assertTrue(entry.activeVertexCount() > 24,
                "Fixture must exceed the old 24-vertex truncation, got " + entry.activeVertexCount());

        String raw = capture(instance);
        String marker = "cloth.localX.bits type=double value=";
        int start = raw.indexOf(marker);
        assertTrue(start >= 0, "Cloth local frame must be captured");
        int end = raw.indexOf('\n', start);
        String[] values = raw.substring(start + marker.length(), end).split(",");
        assertTrue(values.length > 24,
                "Vertex 25 must be present, got " + values.length + " entries");
    }

    @Test
    void rodSnapshotFieldsAreCapturedIncludingLocalFramesAndMaterialState() {
        var instance = CoreEffectInstance.start(VdfLoader.load(ROD_DOC));
        for (int i = 0; i < 6; i++) instance.advance(0.05);

        var mesh = instance.newMeshFrameBuffer();
        instance.snapshotMeshInto(mesh);
        assertTrue(mesh.count > 0, "Fixture must publish at least one rod");

        String raw = capture(instance);
        for (String field : new String[]{
                "rod.nodeCount", "rod.segmentCount", "rod.junctionCount",
                "rod.posX", "rod.posY", "rod.posZ",
                "rod.localX", "rod.localY", "rod.localZ",
                "rod.prevX", "rod.velX", "rod.invMass",
                "rod.segNodeA", "rod.segNodeB", "rod.segRestLength", "rod.segRadius", "rod.segLambda",
                "rod.isPinned", "rod.nodeActive", "rod.segActive",
                "rod.junctionActive", "rod.junctionStiffness"}) {
            assertTrue(raw.contains(field), "Rod snapshot field missing from stream: " + field);
        }
    }

    /**
     * Material frames must be captured, and a capture must be able to tell two of them apart.
     *
     * <p>A rod loaded from a VDF never materialises material state: {@code V2RodInstance} calls
     * {@code addJunction(segA, segB)} without a stiffness tensor, and
     * {@code BranchingCosseratRod.addJunction} only registers material frames when a tensor is
     * passed. So this test builds the rod directly, which is the only current route, and first
     * requires the state to be present at all.
     */
    @Test
    void rodMaterialStateIsCapturedAndDistinguishesDifferentFrames() {
        var raw = captureRodWithMaterial(new StiffnessTensor(5000, 500, 200, 6000, 300, 7000));
        var other = captureRodWithMaterial(new StiffnessTensor(1000, 0, 0, 1000, 0, 50000));

        assertTrue(raw.contains("rod.materialState"), "Material state must appear in the stream");
        assertFalse(raw.contains("rod.materialState type=absent"),
                "Material state must not be recorded as absent when a stiffness tensor was given");
        assertTrue(raw.contains("rod.materialState.orientation"),
                "Orientation frames must be captured");
        assertTrue(raw.contains("rod.materialState.bootstrapped"),
                "Bootstrap flag must be captured");

        // Values, not just field names: a writer that emitted a constant for every element would
        // satisfy the presence checks above while telling the comparator nothing.
        String firstOrientation = firstValueOf(raw, "mesh[0].rod.materialState.orientation[0]");
        assertNotNull(firstOrientation, "Orientation element 0 must carry a value");
        assertNotEquals(RawStateWriter.doubleHex(0.0), firstOrientation,
                "A real quaternion component is not zero here; a constant would be caught by this");
        assertTrue(firstOrientation.matches("[0-9a-f]{16}"),
                "Orientation must be raw double bits, got " + firstOrientation);

        assertNotEquals(raw, other,
                "Two rods with different junction stiffness must capture differently");
    }

    /** Returns the value token of the first line whose path equals {@code path}. */
    private static String firstValueOf(String stream, String path) {
        for (String line : stream.split("\n")) {
            if (line.startsWith(path + " ")) {
                int index = line.indexOf("value=");
                return index < 0 ? null : line.substring(index + "value=".length());
            }
        }
        return null;
    }

    /**
     * Builds a rod with a material-carrying junction and captures it through the production writer.
     *
     * <p>No stream is formatted here: the checkpoint is constructed by hand (the constructors are
     * package-visible to this test) and handed to {@link RawStateWriter#write}. That way removing
     * the material call from the writer makes this test fail, instead of passing against a
     * locally-formatted string that the writer never produced.
     */
    private static String captureRodWithMaterial(StiffnessTensor tensor) {
        var rod = new dev.archetype.vfx.core.v2.physics.BranchingCosseratRod(3, 2);
        rod.gravX = rod.gravY = rod.gravZ = 0;
        rod.damping = 2;
        rod.tearStrain = 0;
        int a = rod.addNode(-1, 0, 0, 1, false);
        int b = rod.addNode(0, 0, 0, 1, false);
        int c = rod.addNode(0, 1, 0, 1, false);
        int s = rod.addSegment(a, b, .02);
        int t = rod.addSegment(b, c, .02);
        rod.addJunction(s, t, tensor);
        for (int i = 0; i < 5; i++) rod.step(.01);

        var material = rod.materialFrames.save(rod.segmentCount, rod.junctionCount);
        assertNotNull(material, "Material frames must exist once a junction carries a tensor");

        var rodSnapshot = new dev.archetype.vfx.core.v2.V2RodInstance.Snapshot(rod);
        assertNotNull(rodSnapshot.materialState,
                "Snapshot must carry the material state built above");

        // A minimal but real checkpoint: only the mesh section is populated, which is enough to
        // exercise the writer's rod/cloth/material traversal.
        var meshState = new CoreMeshPlayback.State(1, new String[]{"c"},
                new double[]{0.05}, new long[]{1}, new boolean[]{true},
                new dev.archetype.vfx.core.v2.V2ClothInstance.Snapshot[0],
                new dev.archetype.vfx.core.v2.V2RodInstance.Snapshot[]{rodSnapshot});
        var checkpoint = new PlaybackCheckpoint(meshState);

        var out = new StringBuilder();
        RawStateWriter.write(checkpoint, out);
        return out.toString();
    }

    /**
     * Each helix shape parameter must reach the stream on its own.
     *
     * <p>Comparing two helices that differ in one parameter is not enough: the writer could emit
     * a fixed literal for one field while the documents still differ elsewhere, so the test would
     * pass although that field was never captured. Asserting on the individual fields of one
     * capture catches a hardcoded lane.
     */
    @Test
    void everyHelixShapeFieldIsCapturedFromTheAuthoredValue() {
        var instance = CoreEffectInstance.start(VdfLoader.load(
                HELIX_DOC.formatted("1", "2.5", "9.0", "X")));
        instance.advance(0.1);
        String raw = capture(instance);

        // HELIX maps "radius" to both start and end radius (VdfPathDecoder:71-72).
        String radius = RawStateWriter.doubleHex(2.5);
        String height = RawStateWriter.doubleHex(9.0);
        String turns = RawStateWriter.doubleHex(1.0);

        assertTrue(raw.contains("startRadius=" + radius),
                "Authored radius must appear as startRadius raw bits, expected " + radius);
        assertTrue(raw.contains("endRadius=" + radius),
                "Authored radius must appear as endRadius raw bits");
        assertTrue(raw.contains("height=" + height), "Authored height must be captured");
        assertTrue(raw.contains("turns=" + turns), "Authored turns must be captured");
        assertTrue(raw.contains(".axis type=string value=X"), "Authored axis must be captured");
        assertTrue(raw.contains(".arcLength type=bool"), "Arc-length flag must be captured");
        assertTrue(raw.contains(".retarget type=double"), "Retarget state must be captured");
        assertTrue(raw.contains(".fixedRetargetFrame type=bool"),
                "Fixed retarget frame flag must be captured");
        assertTrue(raw.contains(".rotationMinimizingFrames type=bool"),
                "RMF flag changes evaluation and must be captured");
        assertTrue(raw.contains(".closed type=bool"),
                "Closed flag changes evaluation and must be captured");
        assertTrue(raw.contains(".controlPointProgramCount type=int"),
                "Control-point program count must be captured");
    }

    @Test
    void twoHelicesDifferingOnlyByTurnsDoNotCompareEqual() {
        var one = CoreEffectInstance.start(VdfLoader.load(
                HELIX_DOC.formatted("1", "2.0", "5.0", "Z")));
        var two = CoreEffectInstance.start(VdfLoader.load(
                HELIX_DOC.formatted("3", "2.0", "5.0", "Z")));
        one.advance(0.1);
        two.advance(0.1);
        assertNotEquals(capture(one), capture(two),
                "Helices differing only by turn count must capture differently");
    }

    /**
     * A surface provider must be identified by content, not by its name or its area.
     *
     * <p>Two samplers with the same triangle count and the same weighted area can still spawn
     * particles at different places: translating the whole mesh preserves both numbers. The
     * capture must fold the real mesh data, so swapping the provider changes the stream.
     */
    @Test
    void surfaceProviderIsIdentifiedByContentNotByArea() {
        var first = bindSurface(0.0);
        var translated = bindSurface(10.0);
        String firstRaw = capture(first);
        String translatedRaw = capture(translated);

        assertTrue(firstRaw.contains("surfaceProviders"), "Provider must be captured");
        assertTrue(firstRaw.contains(".contentDigest"), "Provider needs a content digest");
        assertNotEquals(digestOf(firstRaw), digestOf(translatedRaw),
                "Translating every vertex must change the captured surface identity");
    }

    /**
     * Two samplers over the same mesh but different region selections must not share a digest.
     *
     * <p>The CDF is what sampling actually bisects and it is built per selected region, so two
     * regions can share vertices, indices, density and total area while spawning in different
     * places. A digest without the CDF reports them identical.
     */
    @Test
    void surfaceDigestDistinguishesTwoRegionSelections() {
        var outer = bindSurface(0.0, 0);
        var inner = bindSurface(0.0, 1);
        String outerDigest = digestOf(capture(outer));
        String innerDigest = digestOf(capture(inner));
        assertNotEquals(outerDigest, innerDigest,
                "Different region selections over one mesh must have different surface digests");
    }

    private static CoreEffectInstance bindSurface(double translateX) {
        return bindSurface(translateX, 0);
    }

    private static CoreEffectInstance bindSurface(double translateX, int region) {
        var instance = CoreEffectInstance.start(VdfLoader.load(SURFACE_DOC));
        float[] vertices = {
                (float) (0 + translateX), 0, 0, 0, 0, 1, 0, 0,
                (float) (1 + translateX), 0, 0, 0, 0, 1, 1, 0,
                (float) (1 + translateX), 1, 0, 0, 0, 1, 1, 1,
                (float) (0 + translateX), 1, 0, 0, 0, 1, 0, 1,
        };
        int[] indices = {0, 1, 2, 0, 2, 3};
        // Region 0 selects the first triangle, region 1 the second: same mesh, different CDF.
        int[] regions = {0, 1};
        instance.bindSurfaceProvider("c", new dev.archetype.vfx.core.TriangleSurfaceSampler(
                vertices, indices, regions, region, null, 1, 1, 1));
        return instance;
    }

    /** Extracts the surface digest line so the comparison ignores unrelated fields. */
    private static String digestOf(String raw) {
        for (String line : raw.split("\n")) {
            if (line.contains(".contentDigest")) return line;
        }
        return "<missing>";
    }

    /**
     * A diagnostic sink must not be able to mutate the checkpoint it reads.
     *
     * <p>An earlier version handed the private arrays straight to the sink, so a caller could
     * assign {@code orientation[0] = 42} while capturing and change live state through a private
     * field. Values now arrive one element at a time, which leaves the caller nothing to write
     * back into.
     */
    @Test
    void diagnosticSinkCannotMutateCheckpointState() {
        var rod = CoreEffectInstance.start(VdfLoader.load(ROD_DOC));
        for (int i = 0; i < 6; i++) rod.advance(0.05);
        String before = capture(rod);

        // Capturing again must be byte-identical: a read-only path cannot have changed anything.
        assertEquals(before, capture(rod), "Capturing must not modify the checkpoint");

        // Structural guarantee: the sink offers no array parameter, so an implementation has
        // nothing it could write back into the checkpoint's private storage.
        for (var method : dev.archetype.vfx.core.v2.physics.BranchingRodMaterialFrames
                .DiagnosticSink.class.getMethods()) {
            for (var type : method.getParameterTypes()) {
                assertFalse(type.isArray(),
                        "DiagnosticSink must not accept arrays; " + method.getName() + " takes " + type);
            }
        }
    }

    @Test
    void pendingParticleEventsAreCapturedBeyondTheirCount() {
        var instance = started();
        // The ring only exists once event capture is requested; without this the checkpoint holds
        // no queue at all and the test would silently assert nothing.
        instance.newParticleEventBuffer();
        instance.advance(0.2);
        var checkpoint = instance.checkpoint();
        String raw = capture(instance);

        assertTrue(raw.contains("particleEventQueue.head"),
                "Ring head decides which event pops next, so it is continuation state");
        assertTrue(raw.contains("particleEventQueue.droppedCount"),
                "Dropped count is continuation state");
        assertTrue(raw.contains("particleEventQueue.deadSlots"),
                "Dead ring slots must be marked rather than dumped as authoritative");

        int pending = checkpoint.pendingParticleEventCount();
        // Every pending event must appear with its own payload, not only as a count.
        for (int i = 0; i < pending; i++) {
            assertTrue(raw.contains("particleEventQueue[" + i + "].type"),
                    "Pending event " + i + " must be written, not just counted");
        }
    }

    // ===== Semantic changes must be visible =====

    @Test
    void identicalStateProducesIdenticalBytesAcrossCaptures() {
        var instance = started();
        instance.advance(0.3);
        String first = capture(instance);
        String second = capture(instance);
        assertEquals(first, second, "Capturing twice without advancing must be byte-identical");
    }

    @Test
    void restoringReturnsToTheSameBytes() {
        var instance = started();
        instance.advance(0.1);
        String atCheckpoint = capture(instance);
        var checkpoint = instance.checkpoint();

        instance.advance(0.4);
        String later = capture(instance);
        assertNotEquals(atCheckpoint, later, "Advancing must change continuation state");

        instance.restore(checkpoint);
        assertEquals(atCheckpoint, capture(instance),
                "Restoring the checkpoint must reproduce the captured state exactly");
    }

    /**
     * Every field family the writer claims to cover must actually appear in the stream.
     *
     * <p>Without this, dropping a whole array from the writer would leave the suite green: the
     * other tests compare two captures taken from the same writer, so a field missing from both
     * sides still compares equal. The names below are the continuation families from the R0
     * inventory that this fixture exercises.
     */
    @Test
    void everyInventoriedFieldFamilyAppearsInTheStream() {
        var instance = started();
        // Enable the event ring so its fields are part of the captured inventory.
        instance.newParticleEventBuffer();
        instance.advance(0.2);
        String raw = capture(instance);
        String[] required = {
                // lifecycle
                "effectTime", "phaseTime", "phaseId", "status", "phaseVisit", "transitionCount",
                "parameterVersion", "anchors", "instancePaths", "surfaceProviders", "queuedSignals",
                "parameterValues",
                // particle identity and RNG
                "particleRandomSeed", "particleDroppedCount", "capacity", "particleSpawnIndices",
                "particlePhaseVisits", "particlePoolCursors",
                // pending ring: head/count/dropped plus per-entry payload
                "particleEventQueue.head", "particleEventQueue.count",
                "particleEventQueue.droppedCount", "particleEventQueue.deadSlots",
                // particle motion and integration (the family a silent omission would hide)
                "particleVx0", "particleVy0", "particleVz0", "particleX0", "particleY0",
                "particleZ0", "particleAx", "particleAy", "particleAz", "particleDrags",
                "particleBirthTimes", "particleLifetimes", "particleIntegratedTimes",
                "emissionOffsets", "particleProcessedTotals",
                // particle flags and trails
                "particleDeathReported", "particleSpeedBelowReported", "particleTrailHeads",
                "particleTrailCounts", "particleTrailTimes",
                // nested state sections
                "meshState", "gpuParticleState",
        };
        var missing = new StringBuilder();
        for (String name : required) {
            if (!raw.contains(name)) missing.append(' ').append(name);
        }
        assertEquals("", missing.toString().trim(),
                "These inventoried fields are missing from the raw stream:" + missing);
    }

    @Test
    void captureDoesNotDisturbTheSimulation() {
        var withCapture = started();
        var without = started();

        withCapture.advance(0.1);
        without.advance(0.1);
        // Both must already agree before any capture: otherwise a later mismatch says nothing
        // about the capture and only reflects a fixture that is not deterministic.
        assertEquals(capture(without), capture(withCapture),
                "Two fresh instances advanced identically must capture identically");

        // Observe only the first instance.
        capture(withCapture);
        capture(withCapture);
        capture(withCapture);

        for (int i = 0; i < 20; i++) {
            withCapture.advance(0.05);
            without.advance(0.05);
        }
        assertEquals(capture(without), capture(withCapture),
                "Capturing must not advance, restore, or consume RNG state");
    }

    @Test
    void restoreThenContinueMatchesUninterruptedContinuation() {
        var baseline = started();
        baseline.advance(0.2);
        var checkpoint = baseline.checkpoint();
        for (int i = 0; i < 10; i++) baseline.advance(0.05);

        var fromCheckpoint = started();
        fromCheckpoint.restore(checkpoint);
        for (int i = 0; i < 10; i++) fromCheckpoint.advance(0.05);

        assertEquals(capture(baseline), capture(fromCheckpoint),
                "Restored continuation must match uninterrupted continuation");
    }

    /**
     * Restoring and then continuing must reproduce the same future state, not just the same
     * instant.
     *
     * <p>Comparing captures immediately after {@code restore()} only proves the snapshot was
     * copied back. A field that is restored incorrectly but not read until a later step would
     * still pass that check. This test runs both trajectories to the same later tick and compares
     * there, over several horizons, so a wrong local frame, solver lambda, or pending event
     * diverges visibly.
     */
    @Test
    void restoredRunMatchesUninterruptedRunAtEveryLaterHorizon() {
        for (int horizon : new int[]{1, 5, 20, 60}) {
            var baseline = started();
            baseline.advance(0.2);
            var checkpoint = baseline.checkpoint();

            var restored = started();
            restored.restore(checkpoint);

            for (int i = 0; i < horizon; i++) {
                baseline.advance(0.05);
                restored.advance(0.05);
            }
            assertEquals(capture(baseline), capture(restored),
                    "Restored run must match the uninterrupted run " + horizon
                            + " steps after the checkpoint");
        }
    }
}
