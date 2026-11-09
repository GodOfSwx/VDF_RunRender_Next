package dev.archetype.vfx.core;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

/**
 * K3 (plan §15.7): portable determinism verification runner — pure Java 21,
 * no Minecraft/LWJGL. Runs the frozen dataset (literal fixtures, fixed seeds,
 * fixed timelines, frozen input facts) against the REAL Core build and writes
 * a canonical state stream + SHA-256 digest. Run on each matrix cell with the
 * SAME bundle (runner jar + core jar + gson + this fixture set), then compare
 * digests across machines; any mismatch prints the first differing field.
 *
 * Usage:
 *   DeterminismBundleMain dump <outdir>   — write per-milestone states + digest
 *   DeterminismBundleMain verify <reference> <candidate> — validate and compare
 *
 * Frame values use raw bits; portable checkpoint values follow the Core codec,
 * which normalizes signed zero and may include inactive backing-array slots.
 */
public final class DeterminismBundleMain {
    /**
     * Schema 3: authoritative continuation state now comes from the typed raw capture
     * ({@code Checkpoint.writeRawState}), not from the normalized durable checkpoint codec.
     * Reference streams written by schema 2 are rejected rather than silently regenerated.
     */
    private static final String STREAM_HEADER =
            "determinism-stream schema=3 capture=raw-typed segments=continuation+observables\n";
    private static final String RAW_SECTION = "continuation";

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && "dump".equals(args[0])) {
            System.out.println("DUMP digest=" + dump(Path.of(args[1])));
        } else if (args.length == 3 && "verify".equals(args[0])) {
            String failure = verify(Path.of(args[1]), Path.of(args[2]));
            if (failure != null) {
                System.err.println("VERIFY FAIL " + failure);
                System.exit(1);
            }
            System.out.println("VERIFY OK");
        } else {
            System.err.println("usage: DeterminismBundleMain dump <output> | verify <reference> <candidate>");
            System.exit(2);
        }
    }

    static String hash(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    static String verify(Path reference, Path candidate) throws Exception {
        Path ref = reference.toRealPath();
        Path target = candidate.toAbsolutePath().normalize();
        if (Files.exists(target)) target = target.toRealPath();
        else {
            Path parent = target.getParent();
            while (parent != null && !Files.exists(parent)) parent = parent.getParent();
            if (parent != null) target = parent.toRealPath().resolve(parent.relativize(target)).normalize();
        }
        if (target.startsWith(ref) || ref.startsWith(target))
            throw new IllegalArgumentException("reference and candidate directories must be separate");
        String expected = Files.readString(ref.resolve("digest.txt"), StandardCharsets.UTF_8).trim();
        byte[] referenceBytes = Files.readAllBytes(ref.resolve("state-stream.txt"));
        String text = new String(referenceBytes, StandardCharsets.UTF_8);
        if (!expected.matches("[0-9a-f]{64}") || !expected.equals(hash(referenceBytes)))
            return "reference digest invalid or state stream corrupt";
        if (!text.startsWith(STREAM_HEADER)) return "reference schema unsupported";
        // A stream that declares an unsupported route cannot prove continuation equivalence: two
        // different states would both collapse to the same marker and compare equal. Refuse rather
        // than report VERIFY OK on an incomplete capture.
        String unsupportedReference = unsupportedCaptureMarker(text);
        if (unsupportedReference != null) return unsupportedReference;
        dump(target);
        String actual = Files.readString(target.resolve("state-stream.txt"), StandardCharsets.UTF_8);
        String unsupportedCandidate = unsupportedCaptureMarker(actual);
        if (unsupportedCandidate != null) return unsupportedCandidate;
        return firstDifference(text, actual);
    }

    /**
     * Reports the first field the capture declared it could not represent, or null when the whole
     * chosen subset was captured.
     *
     * <p>Without this, a writer that marked a route {@code type=unsupported} would still be
     * compared line by line and could report success: both sides carry the same placeholder, so
     * two genuinely different states look equal. An incomplete capture must be a loud failure.
     */
    static String unsupportedCaptureMarker(String stream) {
        for (String line : stream.split("\n")) {
            if (line.contains("type=unsupported")) {
                return "capture incomplete: " + line.trim();
            }
        }
        return null;
    }

    static String firstDifference(String expected, String actual) {
        String[] left = expected.split("\n", -1), right = actual.split("\n", -1);
        String caseName = "case=<unknown>";
        for (int i = 0; i < Math.max(left.length, right.length); i++) {
            String l = i < left.length ? left[i] : "<missing>";
            String r = i < right.length ? right[i] : "<missing>";
            if (l.startsWith("case=")) caseName = l;
            if (!l.equals(r)) {
                String[] a = l.split(" "), b = r.split(" ");
                int j = 0;
                while (j < a.length && j < b.length && a[j].equals(b[j])) j++;
                String x = j < a.length ? a[j] : "<missing>";
                String y = j < b.length ? b[j] : "<missing>";
                return caseName + " line=" + (i + 1) + " context=" + l + " expected=" + x + " actual=" + y;
            }
        }
        return null;
    }

    /** Canonical state stream at fixed milestones; returns SHA-256 of the stream. */
    static String dump(Path dir) throws Exception {
        Files.createDirectories(dir);
        StringBuilder stream = new StringBuilder(STREAM_HEADER);

        // ---------- Dataset case 1: particle SPHERE spawn, seed 47001 ----------
        stream.append(caseParticleSphere());
        // ---------- Dataset case 2: expression fold-vs-runtime (sin/cos/pow) ----------
        stream.append(caseExpressionMath());
        // ---------- Dataset case 3: stochastic force field particle ----------
        stream.append(caseStochasticForceField());
        // ---------- Dataset case 4: cloth shear/tear physics, phase cycle ----------
        stream.append(caseClothPhysics());
        // ---------- Dataset case 5: fluid WCSPH 16 particles seed 47001 ----------
        stream.append(caseFluid(true));
        // ---------- Dataset case 6: fluid PBF 16 particles seed 47001 ----------
        stream.append(caseFluid(false));
        // ---------- Dataset case 7: on-off-on phase visits (mesh re-init) ----------
        stream.append(casePhaseVisits());
        // ---------- Dataset case 8: checkpoint replay continuation ----------
        stream.append(caseCheckpointReplay());
        // ---------- Dataset case 9: pending particle events (queue payload, not just count) ----------
        stream.append(caseParticleEventQueue());

        byte[] bytes = stream.toString().getBytes(StandardCharsets.UTF_8);
        writeReplacement(dir, "state-stream.txt", bytes);
        String digest = hash(bytes);
        writeReplacement(dir, "digest.txt", digest.getBytes(StandardCharsets.UTF_8));
        return digest;
    }

    private static void writeReplacement(Path dir, String name, byte[] bytes) throws Exception {
        Path temporary = Files.createTempFile(dir, ".determinism-", ".tmp");
        try {
            Files.write(temporary, bytes);
            Files.move(temporary, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    // ---------- helpers ----------
    private static String bits(double v) {
        return Long.toHexString(Double.doubleToRawLongBits(v));
    }

    /**
     * Authoritative continuation state, captured through the typed raw gateway.
     *
     * <p>This deliberately does not go through {@code exportCheckpointJson()}: that durable codec
     * normalizes signed zero and serializes numbers as text, which would hide exactly the bit
     * differences this comparator exists to detect. The frame/observable sections below stay as a
     * separate concern and keep using their own accessors.
     */
    private static void appendCheckpoint(StringBuilder sb, String tag, CoreEffectInstance inst) {
        sb.append(tag).append(" section=").append(RAW_SECTION).append('\n');
        var raw = new StringBuilder();
        inst.checkpoint().writeRawState(raw);
        // Prefix every line with the case tag so one stream stays greppable per case.
        for (String line : raw.toString().split("\n")) {
            if (!line.isEmpty()) sb.append(tag).append(' ').append(line).append('\n');
        }
    }

    private static void flatten(StringBuilder sb, String tag, String path, JsonElement value) {
        if (value.isJsonObject()) {
            for (var entry : value.getAsJsonObject().entrySet())
                flatten(sb, tag, path + "." + entry.getKey(), entry.getValue());
        } else if (value.isJsonArray()) {
            var array = value.getAsJsonArray();
            sb.append(tag).append(" ").append(path).append(".length=").append(array.size()).append('\n');
            for (int i = 0; i < array.size(); i++) flatten(sb, tag, path + "[" + i + "]", array.get(i));
        } else {
            String raw = value.toString();
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                    && (raw.contains(".") || raw.contains("e") || raw.contains("E")))
                raw = bits(value.getAsDouble());
            sb.append(tag).append(" ").append(path).append("=").append(raw).append('\n');
        }
    }

    private static void appendState(StringBuilder sb, String tag, CoreEffectInstance inst) {
        var frame = inst.newFrameBuffer();
        inst.snapshotInto(frame);
        sb.append(tag).append(" tickTime=").append(bits(inst.effectTimeSeconds()))
          .append(" phaseVisit=").append(inst.phaseVisit()).append(" count=").append(frame.count).append('\n');
        for (int i = 0; i < frame.count; i++) {
            sb.append(tag).append(" component=").append(frame.ids[i]).append(" row=").append(i)
              .append(" x=").append(bits(frame.x[i])).append(" y=").append(bits(frame.y[i]))
              .append(" z=").append(bits(frame.z[i])).append(" age=").append(bits(frame.age[i])).append('\n');
        }
        appendCheckpoint(sb, tag, inst);
    }

    private static void appendParticleState(StringBuilder sb, String tag, CoreEffectInstance inst) {
        var frame = inst.newParticleFrameBuffer();
        inst.snapshotParticlesInto(frame);
        appendParticleFrame(sb, tag, frame);
        appendCheckpoint(sb, tag, inst);
    }

    static void appendParticleFrame(StringBuilder sb, String tag, CoreEffectInstance.ParticleFrameBuffer frame) {
        sb.append(tag).append(" tickTime=").append(bits(frame.effectTime)).append(" count=").append(frame.count).append('\n');
        for (int i = 0; i < frame.count; i++) {
            String row = " p" + i + ".";
            sb.append(tag).append(" tickTime=").append(bits(frame.effectTime))
              .append(" component=").append(frame.componentIds[i]).append(row).append("component=").append(frame.componentIds[i])
              .append(row).append("type=").append(frame.particleTypes[i])
              .append(row).append("spawn=").append(frame.spawnIndices[i])
              .append(row).append("phase=").append(frame.phaseVisits[i])
              .append(row).append("x=").append(bits(frame.x[i])).append(row).append("y=").append(bits(frame.y[i]))
              .append(row).append("z=").append(bits(frame.z[i])).append(row).append("vx=").append(bits(frame.velocityX[i]))
              .append(row).append("vy=").append(bits(frame.velocityY[i])).append(row).append("vz=").append(bits(frame.velocityZ[i]))
              .append(row).append("age=").append(bits(frame.age[i])).append(row).append("lifetime=").append(bits(frame.lifetime[i])).append('\n');
        }
    }

    private static void appendMeshState(StringBuilder sb, String tag, CoreEffectInstance inst) {
        var buffer = new MeshFrameBuffer();
        inst.snapshotMeshInto(buffer);
        appendMeshFrame(sb, tag + " tickTime=" + bits(inst.effectTimeSeconds()), buffer);
        appendCheckpoint(sb, tag, inst);
    }

    static void appendMeshFrame(StringBuilder sb, String tag, MeshFrameBuffer buffer) {
        sb.append(tag).append(" count=").append(buffer.count()).append('\n');
        String[] channels = {"x", "y", "z", "nx", "ny", "nz", "u", "v"};
        for (int c = 0; c < buffer.count(); c++) {
            var e = buffer.entry(c);
            String context = tag + " component=" + e.componentId();
            sb.append(context).append(" vertices=").append(e.activeVertexCount()).append(" triangles=")
              .append(e.activeTriangleCount()).append(" phaseVisit=").append(e.phaseVisit())
              .append(" topoRev=").append(e.topologyRevision()).append('\n');
            for (int v = 0; v < e.activeVertexCount(); v++) {
                sb.append(context);
                for (int k = 0; k < channels.length; k++)
                    sb.append(" v").append(v).append('.').append(channels[k]).append('=')
                      .append(Integer.toHexString(Float.floatToRawIntBits(e.getVertexFloat(v * 8 + k))));
                sb.append('\n');
            }
            for (int i = 0; i < e.activeTriangleCount() * 3; i++)
                sb.append(context).append(" index").append(i).append('=').append(e.getIndex(i)).append('\n');
        }
    }

    // ---------- dataset cases ----------

    private static String caseParticleSphere() {
        StringBuilder sb = new StringBuilder("case=particle-sphere\n");
        var def = VdfLoader.load("""
                {"vdf_version":1,"id":"k3_sphere","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":16,"rate_per_second":0,"element_lifetime_seconds":5.0,
                     "motion":{"spawn_shape":"SPHERE","dimensions":[0.4,0.4,0.4],"velocity":[0,-1,0],
                       "velocity_variation":[0.5,0.2,0.5],"acceleration":[0,-4,0],"drag":0.05,"seed":47001}},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);
        var a = CoreEffectInstance.start(def);
        var b = CoreEffectInstance.start(def);
        for (int i = 0; i < 40; i++) { a.advance(0.05); b.advance(0.05); }
        appendState(sb, "sphere-a tick=40", a);
        appendState(sb, "sphere-b tick=40", b);
        sb.append("identical=").append(a.exportCheckpointJson().equals(b.exportCheckpointJson())).append('\n');
        return sb.toString();
    }

    private static String caseExpressionMath() {
        StringBuilder sb = new StringBuilder("case=expression-math\n");
        for (double x : new double[]{0.7, 1.3, 2.9, -0.4, 5.5}) {
            sb.append("sin ").append(bits(Math.sin(x)))
              .append(" cos ").append(bits(Math.cos(x)))
              .append(" pow ").append(bits(StrictMath.pow(2.0, x))).append('\n');
        }
        return sb.toString();
    }

    private static String caseStochasticForceField() {
        StringBuilder sb = new StringBuilder("case=stochastic-force\n");
        var def = VdfLoader.load("""
                {"vdf_version":1,"id":"k3_force","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":8,"rate_per_second":0,"element_lifetime_seconds":5.0,
                     "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[0.5,0,0],
                       "velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0.1,"seed":424242},
                     "particle_simulation":{"capacity":8,"particle_lifetime_seconds":5,
                       "force_fields":[{"type":"TURBULENCE","position":[0,0,0],"axis":[0,1,0],
                         "radius":8,"strength":3,"frequency":1.5,"temporal_speed":0.8,"seed":1234567}]}},
                   "drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);
        var a = CoreEffectInstance.start(def);
        for (int i = 0; i < 40; i++) a.advance(0.05);
        appendParticleState(sb, "force-a tick=40", a);
        return sb.toString();
    }

    private static String caseClothPhysics() {
        StringBuilder sb = new StringBuilder("case=cloth-physics\n");
        var def = VdfLoader.load("""
                {"vdf_version":1,"id":"k3_cloth","parameters":{},"paths":[],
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
                """);
        var inst = CoreEffectInstance.start(def);
        for (int i = 0; i < 20; i++) inst.advance(0.05);
        appendMeshState(sb, "cloth-1s tick=20", inst);
        for (int i = 0; i < 20; i++) inst.advance(0.05);
        appendMeshState(sb, "cloth-2s tick=40", inst);
        return sb.toString();
    }

    private static String caseFluid(boolean wcsph) {
        StringBuilder sb = new StringBuilder("case=fluid-").append(wcsph ? "wcsph" : "pbf").append('\n');
        var def = VdfLoader.load("""
                {"vdf_version":1,"id":"k3_fluid","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":16,"rate_per_second":0,"element_lifetime_seconds":5,
                     "motion":{"spawn_shape":"SPHERE","dimensions":[0.4,0.4,0.4],"velocity":[0,-1,0],
                       "velocity_variation":[0.5,0.2,0.5],"acceleration":[0,-4,0],"drag":0.05,"seed":47001},
                     "particle_simulation":{"capacity":16,"particle_lifetime_seconds":5,
                       "fluid":{"solver":"%s","smoothing_radius":0.35,"particle_mass":0.02,
                         "rest_density":100,"max_step_seconds":0.005,"iterations":2,
                         "viscosity":2,"surface_tension":0.05}}},
                   "drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(wcsph ? "WCSPH" : "PBF"));
        var a = CoreEffectInstance.start(def);
        var b = CoreEffectInstance.start(def);
        for (int i = 0; i < 30; i++) { a.advance(0.05); b.advance(0.05); }
        appendParticleState(sb, "fluid-a tick=30", a);
        appendParticleState(sb, "fluid-b tick=30", b);
        sb.append("identical=").append(a.exportCheckpointJson().equals(b.exportCheckpointJson())).append('\n');
        return sb.toString();
    }

    private static String casePhaseVisits() {
        StringBuilder sb = new StringBuilder("case=phase-visits\n");
        var def = VdfLoader.load("""
                {"vdf_version":1,"id":"k3_visits","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"CLOTH","cloth":{
                   "v2":true,"grid_width":4,"grid_height":4,"width":1.0,"height":1.0,
                   "mass":0.5,"iterations":4,"pin":"TOP_EDGE","direction":[0,0,1],
                   "acceleration":[0,-9.81,0]}}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
                   "activation_seconds":0,"emission":{"burst_count":1,"rate_per_second":0,
                   "element_lifetime_seconds":5.0},"drivers":[]}],
                 "composition":{"initial_phase":"on",
                   "phases":[{"id":"on","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}},
                     {"id":"off","components":[],"completion":{"kind":"ALL_COMPONENTS"}}],
                   "transitions":[{"id":"t1","from":"on","to":"off","trigger":{"kind":"TIME_REACHED","seconds":0.3}},
                     {"id":"t2","from":"off","to":"on","trigger":{"kind":"TIME_REACHED","seconds":0.2}}]}}
                """);
        var inst = CoreEffectInstance.start(def);
        for (int i = 0; i < 12; i++) inst.advance(0.05);
        appendMeshState(sb, "visits-off tick=12", inst);
        for (int i = 0; i < 4; i++) inst.advance(0.05);
        appendMeshState(sb, "visits-on2 tick=16", inst);
        sb.append("phaseVisit=").append(inst.phaseVisit()).append('\n');
        return sb.toString();
    }

    private static String caseCheckpointReplay() {
        StringBuilder sb = new StringBuilder("case=checkpoint-replay\n");
        var def = VdfLoader.load("""
                {"vdf_version":1,"id":"k3_replay","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":16,"rate_per_second":0,"element_lifetime_seconds":5.0,
                     "motion":{"spawn_shape":"SPHERE","dimensions":[0.4,0.4,0.4],"velocity":[0,-1,0],
                       "velocity_variation":[0.5,0.2,0.5],"acceleration":[0,-4,0],"drag":0.05,"seed":47001}},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);
        var a = CoreEffectInstance.start(def);
        for (int i = 0; i < 6; i++) a.advance(0.05);
        appendState(sb, "replay-mid tick=6", a);
        String mid = a.exportCheckpointJson();
        for (int i = 0; i < 6; i++) a.advance(0.05);
        appendState(sb, "replay-end-a tick=12", a);
        String endA = a.exportCheckpointJson();
        var b = CoreEffectInstance.start(def);
        for (int i = 0; i < 6; i++) b.advance(0.05);
        b.restoreCheckpointJson(mid);
        for (int i = 0; i < 6; i++) b.advance(0.05);
        appendState(sb, "replay-end-b tick=12", b);
        String endB = b.exportCheckpointJson();
        sb.append("replayExact=").append(endA.equals(endB)).append('\n');
        sb.append("checkpointSchema10=").append(mid.contains("\"schemaVersion\":10")).append('\n');
        sb.append("checkpointRevision=").append(mid.contains("\"executionRevision\":1")).append('\n');
        return sb.toString();
    }

    /**
     * Dataset case 9: a component that queues particle sub-emitter events.
     *
     * <p>The ring is only allocated once event capture is requested, so this case calls
     * {@code newParticleEventBuffer()} first. Without that call the checkpoint holds no queue and
     * the stream would say nothing about pending events while still looking complete.
     */
    private static String caseParticleEventQueue() {
        StringBuilder sb = new StringBuilder("case=particle-event-queue\n");
        var def = VdfLoader.load("""
                {"vdf_version":1,"id":"k3_events","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":8,"rate_per_second":20,"element_lifetime_seconds":1.0,
                     "motion":{"spawn_shape":"SPHERE","dimensions":[0.2,0.2,0.2],"velocity":[0,0.5,0],
                       "velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0,"seed":47001},
                     "particle_simulation":{"capacity":64,"particle_lifetime_seconds":0.4,
                       "simulation_space":"WORLD",
                       "sub_emitters":{"on_death":"death_event"}}},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);
        var a = CoreEffectInstance.start(def);
        a.newParticleEventBuffer();
        for (int i = 0; i < 6; i++) a.advance(0.05);
        var checkpoint = a.checkpoint();
        sb.append("pendingParticleEvents=").append(checkpoint.pendingParticleEventCount()).append('\n');
        appendState(sb, "events tick=6", a);
        return sb.toString();
    }
}
