package dev.archetype.vfx.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/**
 * K1 profiling harness (plan §15.5 mục 1): chạy đúng mixed workload của probe
 * (10 cloth 17×17 + 20 rod 24 node radial 8) trên Core thuần, in breakdown
 * theo loại effect để khoanh vùng hotspot trước khi tối ưu. Không thay
 * production; chỉ đo.
 */
public class MixedWorkloadProfileMain {
    public static void main(String[] args) throws Exception {
        // Cloth 17×17 giống mesh_cloth asset chuẩn của probe
        String clothVdf = """
                {"vdf_version":1,"id":"k1_cloth","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"CLOTH","cloth":{
                   "v2":true,"grid_width":17,"grid_height":17,"width":2.0,"height":2.0,
                   "mass":1.0,"iterations":16,"pin":"TOP_EDGE","direction":[0,0,1],
                   "acceleration":[0.5,-9.81,1.0],"drag":0.8,"lift":0.3}}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
                   "activation_seconds":0,"emission":{"burst_count":1,"rate_per_second":0,
                   "element_lifetime_seconds":500.0},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """;
        // Rod/whip 24 node radial 8
        String whipVdf = """
                {"vdf_version":1,"id":"k1_whip","parameters":{},"paths":[],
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

        int CLOTHS = 10, WHIPS = 20;
        var clothDef = VdfLoader.load(clothVdf);
        var whipDef = VdfLoader.load(whipVdf);
        var cloths = new CoreEffectInstance[CLOTHS];
        var whips = new CoreEffectInstance[WHIPS];
        var buffers = new dev.archetype.vfx.core.MeshFrameBuffer[CLOTHS + WHIPS];
        for (int i = 0; i < CLOTHS; i++) cloths[i] = CoreEffectInstance.start(clothDef);
        for (int i = 0; i < WHIPS; i++) whips[i] = CoreEffectInstance.start(whipDef);
        for (int i = 0; i < CLOTHS + WHIPS; i++) buffers[i] = new MeshFrameBuffer();

        // Warmup 300 ticks (kế hoạch H0 mục 4)
        for (int w = 0; w < 300; w++) tick(cloths, whips, buffers);

        // Per-category timing: cloth-only, whip-only, mixed
        for (int rep = 0; rep < 3; rep++) {
            long t0 = System.nanoTime();
            for (int t = 0; t < 500; t++)
                for (var c : cloths) c.advance(0.025);
            long t1 = System.nanoTime();
            for (int t = 0; t < 500; t++)
                for (var w : whips) w.advance(0.025);
            long t2 = System.nanoTime();
            for (int t = 0; t < 500; t++) {
                for (var w : whips) w.advance(0.025);
                for (var c : cloths) c.advance(0.025);
            }
            long t3 = System.nanoTime();
            double clothMs = (t1 - t0) * 1e-6 / 500;
            double whipMs = (t2 - t1) * 1e-6 / 500;
            double mixedMs = (t3 - t2) * 1e-6 / 500;
            System.out.printf("[K1-PROFILE rep=%d] cloth10=%.3fms whip20=%.3fms mixed30=%.3fms perTick%n",
                    rep, clothMs, whipMs, mixedMs);
        }
    }

    private static void tick(CoreEffectInstance[] cloths, CoreEffectInstance[] whips, MeshFrameBuffer[] buffers) {
        int i = 0;
        for (var w : whips) { w.advance(0.025); w.snapshotMeshInto(buffers[i++]); }
        for (var c : cloths) { c.advance(0.025); c.snapshotMeshInto(buffers[i++]); }
    }
}
