package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.world.phys.Vec3;

/**
 * Port nhóm Dễ (GEOMETRY-INVENTORY): real-client probe cho 5 geometry mới
 * (PYRAMID, CONE, ANNULUS, ARC_BLADE, RING_SHELL). Mỗi geometry: render qua
 * đường BasicRenderBackend thật (vanilla pipeline), capture 768×512, kiểm
 * visible pixels > 0, submitted vertices > 0, frame không fail — chứng minh
 * đường decode → Core → render → vanilla submit hoạt động end-to-end.
 */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class BasicGeometryRenderProbe {
    private static final Path OUT = Path.of(System.getProperty(
            "vdfrunrender.basicGeometryProbe.output", "../runtime/build/reports/basic-geometry-probe"));
    private static final Vec3 EYE = new Vec3(0.0, 0.0, 3.0);
    private static final Vec3 RING_SHELL_EYE = new Vec3(3.0, 2.2, 3.0);
    private static final Vec3 TARGET = new Vec3(0.0, 0.0, 0.0);
    private static boolean done;

    private BasicGeometryRenderProbe() {}

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) {
        if (!Boolean.getBoolean("vdfrunrender.basicGeometryProbe") || done) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.getOverlay() != null) return;
        mc.options.pauseOnLostFocus = false;
        done = true;

        var report = new LinkedHashMap<String, Object>();
        var captures = new LinkedHashMap<String, Object>();
        var originalBackend = ComputeRegistry.activeBackend();
        var profiler = SceneRenderProbe.profiler();
        var quality = SceneRenderProbe.quality();
        boolean originalProfiling = profiler.enabled();
        boolean originalQualityEnabled = quality.enabled();

        try {
            ComputeRegistry.register(CpuFallbackComputeBackend.INSTANCE);
            profiler.setEnabled(true);
            quality.setEnabled(true);
            Files.createDirectories(OUT);
            report.put("backend", ComputeRegistry.getActiveBackendType().name());
            report.put("renderPipeline", "vanilla");
            report.put("qualityMode", "AUTO");
            report.put("captures", captures);

            // ==== PYRAMID ====
            captures.put("pyramid", renderCase("pyramid", """
                {"vdf_version":1,"id":"probe_pyramid","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"PYRAMID","base_size":1.2,"height":1.5}],
                 "materials":[{"id":"m","color":[0.9,0.6,0.2,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """, EYE));

            // ==== CONE ====
            captures.put("cone", renderCase("cone", """
                {"vdf_version":1,"id":"probe_cone","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"CONE","radius":0.8,"height":1.4,"facets":12}],
                 "materials":[{"id":"m","color":[0.3,0.8,0.5,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """, EYE));

            // ==== ANNULUS ====
            captures.put("annulus", renderCase("annulus", """
                {"vdf_version":1,"id":"probe_annulus","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"ANNULUS","inner_radius":0.4,"outer_radius":1.0,"plane":"XY"}],
                 "materials":[{"id":"m","color":[0.4,0.5,0.9,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """, EYE));

            // ==== ARC_BLADE ====
            captures.put("arc_blade", renderCase("arc_blade", """
                {"vdf_version":1,"id":"probe_arc_blade","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"ARC_BLADE","centerline_radius":1.0,"width":0.5,
                   "start_angle_degrees":-90,"arc_angle_degrees":180,"arc_segments":24,"width_segments":2,
                   "taper_start":0.15,"taper_end":0.15,"thickness":0.05,"plane":"XY"}],
                 "materials":[{"id":"m","color":[0.95,0.3,0.35,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """, EYE));

            // ==== RING_SHELL ====
            captures.put("ring_shell", renderCase("ring_shell", """
                {"vdf_version":1,"id":"probe_ring_shell","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"RING_SHELL","centerline_radius":1.0,"width":0.5,"height":0.3,
                   "topology":"TORUS","closed_bottom":false,"ring_segments":24,"profile_segments":8,"plane":"XZ"}],
                 "materials":[{"id":"m","color":[0.7,0.4,0.9,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """, RING_SHELL_EYE));

            // Verify every capture: visible pixels + submitted vertices + no frame failure
            for (var entry : captures.entrySet()) {
                var cap = (Map<String, Object>) entry.getValue();
                if (((Number) cap.get("visiblePixels")).intValue() <= 0)
                    throw new IllegalStateException(entry.getKey() + " invisible — geometry không render");
                if (((Number) cap.get("submittedVertices")).longValue() <= 0)
                    throw new IllegalStateException(entry.getKey() + " submitted no vertices");
                if (!Boolean.TRUE.equals(cap.get("admitted")))
                    throw new IllegalStateException(entry.getKey() + " was not admitted by AUTO quality");
                long expected = ((Number) cap.get("expectedVertices")).longValue();
                long reserved = ((Number) cap.get("reservedVertices")).longValue();
                long submitted = ((Number) cap.get("submittedVertices")).longValue();
                if (reserved != expected)
                    throw new IllegalStateException(entry.getKey() + " reserved " + reserved + " vertices; expected " + expected);
                if (submitted != expected)
                    throw new IllegalStateException(entry.getKey() + " submitted " + submitted + " vertices; expected " + expected);
                if ((boolean) cap.get("profilerFrameFailed"))
                    throw new IllegalStateException(entry.getKey() + " frame failed");
            }

            report.put("success", true);
            Files.writeString(OUT.resolve("result.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(report));
            System.out.println("[BasicGeometryRenderProbe] PASS: PYRAMID/CONE/ANNULUS/ARC_BLADE/RING_SHELL render verified");

        } catch (Throwable failure) {
            report.put("success", false);
            report.put("failure", failure.toString());
            try {
                Files.createDirectories(OUT);
                Files.writeString(OUT.resolve("result.json"),
                        new GsonBuilder().setPrettyPrinting().create().toJson(report));
            } catch (Exception ignored) {}
            failure.printStackTrace();
        } finally {
            ComputeRegistry.register(originalBackend);
            profiler.setEnabled(originalProfiling);
            quality.setEnabled(originalQualityEnabled);
            mc.execute(mc::stop);
        }
    }

    private static Map<String, Object> renderCase(String name, String json, Vec3 eye) throws Exception {
        String filename = "geometry_" + name + ".png";
        var inst = new dev.vdfrunrender.runtime.VdfInstance(
                dev.vdfrunrender.runtime.FlightDocuments.load(json), net.minecraft.world.phys.Vec3.ZERO,
                new net.minecraft.world.phys.Vec3(0, 0, 1), java.util.Map.of(), 499);
        for (int i = 0; i < 5; i++) inst.tick(0.05);
        int row = componentRow(inst, "c");
        var component = inst.definition().components().get(inst.current.ids[row]);
        var geometry = inst.definition().geometries().get(component.geometry()).spec();
        var quality = SceneRenderProbe.quality();
        int authoredDetail = BasicGeometryTopology.authoredDetail(geometry);

        int visible = SceneRenderProbe.render(inst, filename, eye, TARGET, 1.0f, OUT);
        int selectedDetail = quality.facets(inst, row, authoredDetail);
        boolean admitted = quality.component(inst, row);
        long expectedVertices = RenderQuality.vertices(geometry, selectedDetail, false, false);
        long reservedVertices = quality.stats().reservedVertices();
        var pframe = SceneRenderProbe.profiler().snapshot().frame();
        var result = new LinkedHashMap<String, Object>();
        result.put("visiblePixels", visible);
        result.put("submittedVertices", pframe.vertices());
        result.put("selectedDetail", selectedDetail);
        result.put("admitted", admitted);
        result.put("expectedVertices", expectedVertices);
        result.put("reservedVertices", reservedVertices);
        result.put("profilerFrameFailed", pframe.failed());
        return result;
    }

    private static int componentRow(dev.vdfrunrender.runtime.VdfInstance instance, String componentId) {
        for (int row = 0; row < instance.current.count; row++) {
            if (componentId.equals(instance.current.ids[row])) return row;
        }
        throw new IllegalStateException("Probe component was not emitted: " + componentId);
    }
}
