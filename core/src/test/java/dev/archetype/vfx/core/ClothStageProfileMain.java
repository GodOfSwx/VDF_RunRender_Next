package dev.archetype.vfx.core;

/**
 * K1 profiling: dùng counter sẵn có của DynamicXpbdCloth (nanoPredict/
 * nanoConstraints/nanoCollisions) sau khi chạy đúng workload cloth 17×17
 * × 10, để phân chia thời gian solver theo stage.
 */
public class ClothStageProfileMain {
    public static void main(String[] args) throws Exception {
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
        var def = VdfLoader.load(clothVdf);
        var inst = CoreEffectInstance.start(def);
        var buffer = new MeshFrameBuffer();

        // Warmup
        for (int i = 0; i < 300; i++) { inst.advance(0.025); inst.snapshotMeshInto(buffer); }

        // Truy cập instance qua engine→meshes→clothInstances[0].solver
        var engineField = CoreEffectInstance.class.getDeclaredField("engine");
        engineField.setAccessible(true);
        var engine = engineField.get(inst);
        var meshesField = Class.forName("dev.archetype.vfx.core.playback.PlaybackEngine").getDeclaredField("meshes");
        meshesField.setAccessible(true);
        var meshes = meshesField.get(engine);
        var clothField = meshes.getClass().getDeclaredField("clothInstances");
        clothField.setAccessible(true);
        var instances = (Object[]) clothField.get(meshes);
        var solverField = instances[0].getClass().getField("solver");
        var solver = solverField.get(instances[0]);
        var predict = solver.getClass().getField("nanoPredict");
        var constraints = solver.getClass().getField("nanoConstraints");
        var collisions = solver.getClass().getField("nanoCollisions");
        var reset = solver.getClass().getMethod("resetProfiling");

        reset.invoke(solver);
        long ticks = 500;
        long t0 = System.nanoTime();
        for (long i = 0; i < ticks; i++) { inst.advance(0.025); inst.snapshotMeshInto(buffer); }
        long total = System.nanoTime() - t0;

        long np = predict.getLong(solver);
        long nc = constraints.getLong(solver);
        long ncol = collisions.getLong(solver);
        System.out.printf("[STAGE] total=%d us/tick | predict=%.1f%% constraints=%.1f%% collisions=%.1f%% other=%.1f%%%n",
                total / ticks / 1000,
                100.0 * np / total, 100.0 * nc / total, 100.0 * ncol / total,
                100.0 * (total - np - nc - ncol) / total);
        System.out.printf("[STAGE] predict=%d ns constraints=%d ns collisions=%d ns total=%d ns per tick%n",
                np / ticks, nc / ticks, ncol / ticks, total / ticks);
    }
}
