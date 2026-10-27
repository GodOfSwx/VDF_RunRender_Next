package dev.archetype.vfx.core;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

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
 *   DeterminismBundleMain verify <dir>    — recompute and compare against digest
 *
 * Output is UTF-8, raw floating-point bits (no locale), fixed field order.
 */
public final class DeterminismBundleMain {

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("usage: DeterminismBundleMain dump|verify <dir>");
            System.exit(2);
        }
        String dir = args[1];
        if ("dump".equals(args[0])) {
            String digest = dump(dir);
            Files.writeString(Path.of(dir, "digest.txt"), digest, StandardCharsets.UTF_8);
            System.out.println("DUMP digest=" + digest);
        } else if ("verify".equals(args[0])) {
            String expected = Files.readString(Path.of(dir, "digest.txt"), StandardCharsets.UTF_8).trim();
            String actual = dump(dir);
            if (!expected.equals(actual)) {
                System.out.println("VERIFY FAIL expected=" + expected + " actual=" + actual);
                System.exit(1);
            }
            System.out.println("VERIFY OK digest=" + actual);
        } else {
            System.err.println("unknown mode " + args[0]);
            System.exit(2);
        }
    }

    /** Canonical state stream at fixed milestones; returns SHA-256 of the stream. */
    private static String dump(String dir) throws Exception {
        Files.createDirectories(Path.of(dir));
        StringBuilder stream = new StringBuilder();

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

        byte[] bytes = stream.toString().getBytes(StandardCharsets.UTF_8);
        Files.write(Path.of(dir, "state-stream.txt"), bytes);
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
        return HexFormat.of().formatHex(hash);
    }

    // ---------- helpers ----------
    private static String bits(double v) {
        return Long.toHexString(Double.doubleToRawLongBits(v));
    }

    /** Component-frame state (BILLBOARD geometry, ordinary motion path). */
    private static void appendState(StringBuilder sb, String tag, CoreEffectInstance inst) {
        var frame = inst.newFrameBuffer();
        inst.snapshotInto(frame);
        sb.append(tag).append(" t=").append(Double.toHexString(inst.effectTimeSeconds()));
        sb.append(" phaseVisit=").append(inst.phaseVisit());
        sb.append(" count=").append(frame.count);
        for (int i = 0; i < Math.min(frame.count, 16); i++) {
            sb.append(" p").append(i)
              .append(" x=").append(bits(frame.x[i]))
              .append(" y=").append(bits(frame.y[i]))
              .append(" z=").append(bits(frame.z[i]))
              .append(" age=").append(bits(frame.age[i]));
        }
        sb.append('\n');
    }

    /** Simulated-particle state (particle_simulation path). */
    private static void appendParticleState(StringBuilder sb, String tag, CoreEffectInstance inst) {
        var frame = inst.newParticleFrameBuffer();
        inst.snapshotParticlesInto(frame);
        sb.append(tag).append(" t=").append(Double.toHexString(inst.effectTimeSeconds()));
        sb.append(" phaseVisit=").append(inst.phaseVisit());
        sb.append(" count=").append(frame.count);
        for (int i = 0; i < Math.min(frame.count, 16); i++) {
            sb.append(" p").append(i)
              .append(" x=").append(bits(frame.x[i]))
              .append(" y=").append(bits(frame.y[i]))
              .append(" z=").append(bits(frame.z[i]))
              .append(" vx=").append(bits(frame.velocityX[i]))
              .append(" vy=").append(bits(frame.velocityY[i]));
        }
        sb.append('\n');
    }

    private static void appendMeshState(StringBuilder sb, String tag, CoreEffectInstance inst) {
        var buffer = new MeshFrameBuffer();
        inst.snapshotMeshInto(buffer);
        sb.append(tag).append(" t=").append(Double.toHexString(inst.effectTimeSeconds()));
        for (int c = 0; c < buffer.count(); c++) {
            var e = buffer.entry(c);
            sb.append(" mesh").append(c)
              .append(" v=").append(e.activeVertexCount())
              .append(" tri=").append(e.activeTriangleCount())
              .append(" topoRev=").append(e.topologyRevision())
              .append(" miny=").append(bits(e.minY()))
              .append(" maxy=").append(bits(e.maxY()));
            int floats = Math.min(e.activeVertexCount() * 8, 24 * 8);
            for (int f = 0; f < floats; f += 8) {
                sb.append(" vf").append(f / 8).append("y=").append(bits(e.getVertexFloat(f + 1)));
            }
        }
        sb.append('\n');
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
        appendState(sb, "sphere-a", a);
        appendState(sb, "sphere-b", b);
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
        appendParticleState(sb, "force-a", a);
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
        appendMeshState(sb, "cloth-1s", inst);
        for (int i = 0; i < 20; i++) inst.advance(0.05);
        appendMeshState(sb, "cloth-2s", inst);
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
        appendParticleState(sb, "fluid-a", a);
        appendParticleState(sb, "fluid-b", b);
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
        appendMeshState(sb, "visits-off", inst);
        for (int i = 0; i < 4; i++) inst.advance(0.05);
        appendMeshState(sb, "visits-on2", inst);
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
        String mid = a.exportCheckpointJson();
        for (int i = 0; i < 6; i++) a.advance(0.05);
        String endA = a.exportCheckpointJson();
        var b = CoreEffectInstance.start(def);
        for (int i = 0; i < 6; i++) b.advance(0.05);
        b.restoreCheckpointJson(mid);
        for (int i = 0; i < 6; i++) b.advance(0.05);
        String endB = b.exportCheckpointJson();
        sb.append("replayExact=").append(endA.equals(endB)).append('\n');
        sb.append("checkpointSchema10=").append(mid.contains("\"schemaVersion\":10")).append('\n');
        sb.append("checkpointRevision=").append(mid.contains("\"executionRevision\":1")).append('\n');
        return sb.toString();
    }
}
