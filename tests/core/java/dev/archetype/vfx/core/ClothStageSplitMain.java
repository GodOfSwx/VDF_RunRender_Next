package dev.archetype.vfx.core;

/**
 * K1: phân tách constraints stretch vs hinge-bend bằng cách đo với
 * bendCompliance = 1000 (solver bỏ qua hinge khi >= 1000) — chỉ để định vị,
 * không phải production change.
 */
public class ClothStageSplitMain {
    public static void main(String[] args) throws Exception {
        profile("mặc định (bend bật)", 0.02);
        profile("bend tắt (compliance>=1000)", 1000.0);
    }

    private static void profile(String label, double bend) throws Exception {
        String clothVdf = """
                {"vdf_version":1,"id":"k1_cloth","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"CLOTH","cloth":{
                   "v2":true,"grid_width":17,"grid_height":17,"width":2.0,"height":2.0,
                   "mass":1.0,"iterations":16,"bend_compliance":%s,"pin":"TOP_EDGE","direction":[0,0,1],
                   "acceleration":[0.5,-9.81,1.0],"drag":0.8,"lift":0.3}}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
                   "activation_seconds":0,"emission":{"burst_count":1,"rate_per_second":0,
                   "element_lifetime_seconds":500.0},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(Double.toString(bend));
        var def = VdfLoader.load(clothVdf);
        var inst = CoreEffectInstance.start(def);
        var buffer = new MeshFrameBuffer();
        for (int i = 0; i < 300; i++) { inst.advance(0.025); inst.snapshotMeshInto(buffer); }
        var engineField = CoreEffectInstance.class.getDeclaredField("engine");
        engineField.setAccessible(true);
        var engine = engineField.get(inst);
        var meshesField = Class.forName("dev.archetype.vfx.core.playback.PlaybackEngine").getDeclaredField("meshes");
        meshesField.setAccessible(true);
        var meshes = meshesField.get(engine);
        var clothField = meshes.getClass().getDeclaredField("clothInstances");
        clothField.setAccessible(true);
        var instances = (Object[]) clothField.get(meshes);
        var solver = instances[0].getClass().getField("solver").get(instances[0]);
        var constraints = solver.getClass().getField("nanoConstraints");
        var reset = solver.getClass().getMethod("resetProfiling");
        reset.invoke(solver);
        long t0 = System.nanoTime();
        for (long i = 0; i < 500; i++) { inst.advance(0.025); inst.snapshotMeshInto(buffer); }
        long total = System.nanoTime() - t0;
        System.out.printf("[SPLIT %s] total=%d us/tick constraints=%d us/tick (%.1f%%)%n",
                label, total / 500 / 1000, constraints.getLong(solver) / 500 / 1000,
                100.0 * constraints.getLong(solver) / total);
    }
}
