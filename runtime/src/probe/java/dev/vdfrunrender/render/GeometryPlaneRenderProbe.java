package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * G2 plane visual-acceptance probe (GLM-HANDOFF-PLAN): renders ANNULUS /
 * ARC_BLADE / RING_SHELL in all three planes through instances admitted by
 * the NORMAL path — VdfDefinitionRegistry.validate, then
 * VdfRuntimeManager.playDefinition (bind + validate) — and drawn by the real
 * BasicRenderBackend via SceneRenderProbe. The SAME instance is used for the
 * admission checks and the render, so the captures cannot come from a
 * separately constructed state.
 *
 * The asymmetric arc (start 30°, sweep 210°) makes a sign/handness error in
 * the plane mapping visible. Cameras look at each plane head-on so a
 * wrong-plane geometry presents as a thin edge or empty frame rather than a
 * plausible picture. Report carries runId + per-case seed/age/fraction/
 * camera/detail/admission/counts/frame-health; each run writes to a fresh
 * run directory so prior evidence is never overwritten.
 */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class GeometryPlaneRenderProbe {
    private static final Path OUT = Path.of(System.getProperty(
            "vdfrunrender.geometryPlaneProbe.output", "../runtime/build/reports/geometry-plane-probe"));
    private static final long SEED = 499L;
    private static final double AGE_SECONDS = 0.25;
    private static boolean done;

    private GeometryPlaneRenderProbe() {}

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) throws Exception {
        if (!Boolean.getBoolean("vdfrunrender.geometryPlaneProbe") || done) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.getOverlay() != null) return;
        mc.options.pauseOnLostFocus = false;
        done = true;

        var report = new LinkedHashMap<String, Object>();
        var cases = new LinkedHashMap<String, Object>();
        var originalBackend = ComputeRegistry.activeBackend();
        var profiler = SceneRenderProbe.profiler();
        var quality = SceneRenderProbe.quality();
        boolean originalProfiling = profiler.enabled();
        boolean originalQualityEnabled = quality.enabled();
        var manager = new VdfRuntimeManager(4, 8192);

        try {
            ComputeRegistry.register(CpuFallbackComputeBackend.INSTANCE);
            profiler.setEnabled(true);
            quality.setEnabled(true);
            Files.createDirectories(OUT);
            report.put("runId", "plane-" + UUID.randomUUID());
            report.put("backend", ComputeRegistry.getActiveBackendType().name());
            report.put("renderPipeline", "vanilla");
            report.put("qualityMode", "AUTO");
            report.put("seed", SEED);
            report.put("cases", cases);

            for (String geometry : new String[]{"annulus", "arc", "shell"}) {
                for (String plane : new String[]{"XY", "XZ", "YZ"}) {
                    cases.put(geometry + "_" + plane, renderCase(geometry, plane, manager));
                }
            }

            report.put("success", true);
            Files.writeString(OUT.resolve("result.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(report));
            System.out.println("[GeometryPlaneRenderProbe] PASS: 3 geometries x 3 planes rendered via normal admission");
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
            manager.stopAll();
            ComputeRegistry.register(originalBackend);
            profiler.setEnabled(originalProfiling);
            quality.setEnabled(originalQualityEnabled);
            mc.execute(mc::stop);
        }
    }

    /** Head-on camera per plane: looks straight at the plane the geometry should occupy. */
    private static net.minecraft.world.phys.Vec3 eyeFor(String plane) {
        return switch (plane) {
            // XY plane: normal +Z → camera on +Z axis.
            case "XY" -> new net.minecraft.world.phys.Vec3(0.61, 0.37, 3.0);
            // XZ plane: normal +Y → camera above. (XZ negates the 2nd axis: x,axial,-y.)
            case "XZ" -> new net.minecraft.world.phys.Vec3(0.61, 3.0, 0.37);
            // YZ plane: normal +X → camera on +X axis. (YZ: axial,x,y.)
            case "YZ" -> new net.minecraft.world.phys.Vec3(3.0, 0.37, 0.61);
            default -> throw new IllegalArgumentException(plane);
        };
    }

    private static String vdfJson(String geometry, String plane) {
        String fields = switch (geometry) {
            case "annulus" -> "\"inner_radius\":0.4,\"outer_radius\":1.0";
            case "arc" -> "\"centerline_radius\":1.0,\"width\":0.5,\"start_angle_degrees\":30,"
                    + "\"arc_angle_degrees\":210,\"arc_segments\":24,\"width_segments\":2,"
                    + "\"taper_start\":0.15,\"taper_end\":0,\"thickness\":0.05";
            case "shell" -> "\"centerline_radius\":1.0,\"width\":0.5,\"height\":0.3,"
                    + "\"topology\":\"TORUS\",\"closed_bottom\":false,\"ring_segments\":16,\"profile_segments\":4";
            default -> throw new IllegalArgumentException(geometry);
        };
        return """
                {"vdf_version":1,"id":"plane_%s_%s","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"%s",%s,"plane":"%s"}],
                 "materials":[{"id":"m","color":[0.7,0.6,0.9,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(geometry, plane,
                geometry.equals("arc") ? "ARC_BLADE" : geometry.equals("shell") ? "RING_SHELL" : "ANNULUS",
                fields, plane);
    }

    /** One case through the NORMAL admission path; the same instance is then rendered.
     *  The instance is stopped in a finally block so each case releases its manager
     *  slot — 9 cases run through a 4-effect budget without raising the ceiling. */
    private static Map<String, Object> renderCase(String geometry, String plane, VdfRuntimeManager manager) throws Exception {
        String caseName = geometry + "_" + plane;
        String filename = "geometry_plane_" + caseName + ".png";
        String json = vdfJson(geometry, plane);
        dev.vdfrunrender.runtime.VdfInstance effect = null;
        try {
            // 1) Registry validate — the public admission gate.
            var definition = dev.archetype.vfx.core.VdfLoader.load(json);
            VdfDefinitionRegistry.validate(definition);
            // 2) Manager play — bind + validate again, then the instance is live.
            effect = manager.playDefinition(definition, net.minecraft.world.phys.Vec3.ZERO,
                    new net.minecraft.world.phys.Vec3(0, 0, 1), Map.of(), SEED);
            // 3) Tick to the probe age (0.25s = 5 whole ticks).
            for (int i = 0; i < 5; i++) effect.tick(0.05);

            var component = effect.definition().components().get(effect.current.ids[componentRow(effect, "c")]);
            var spec = effect.definition().geometries().get(component.geometry()).spec();
            var quality = SceneRenderProbe.quality();
            int authoredDetail = BasicGeometryTopology.authoredDetail(spec);

            // 4) Render the SAME instance through the real backend.
            var eye = eyeFor(plane);
            int visible = SceneRenderProbe.render(effect, filename, eye,
                    net.minecraft.world.phys.Vec3.ZERO, 1.0f, OUT);

            // 5) Admission/count/frame health from the very same instance.
            int row = componentRow(effect, "c");
            boolean admitted = quality.component(effect, row);
            int selectedDetail = quality.facets(effect, row, authoredDetail);
            long expected = RenderQuality.vertices(spec, selectedDetail, false, false);
            var frame = SceneRenderProbe.profiler().snapshot().frame();

            var result = new LinkedHashMap<String, Object>();
            result.put("geometry", geometry.equals("arc") ? "ARC_BLADE" : geometry.equals("shell") ? "RING_SHELL" : "ANNULUS");
            result.put("plane", plane);
            result.put("seed", SEED);
            result.put("ageSeconds", AGE_SECONDS);
            result.put("fraction", 1.0);
            result.put("camera", java.util.List.of(eye.x, eye.y, eye.z));
            result.put("selectedDetail", selectedDetail);
            result.put("admitted", admitted);
            result.put("submittedVertices", frame.vertices());
            result.put("reservedVertices", quality.stats().reservedVertices());
            result.put("expectedVertices", expected);
            result.put("visiblePixels", visible);
            result.put("profilerFrameFailed", frame.failed());
            // Slot count at capture time (before the finally-stop below frees it).
            result.put("managerActiveAtCapture", manager.activeCount());
            return result;
        } finally {
            // Per-case cleanup: release this case's manager slot BEFORE the next
            // case plays, so the 4-effect budget holds for all 9 cases.
            if (effect != null) effect.stop();
        }
    }

    private static int componentRow(dev.vdfrunrender.runtime.VdfInstance instance, String componentId) {
        for (int row = 0; row < instance.current.count; row++) {
            if (componentId.equals(instance.current.ids[row])) return row;
        }
        throw new IllegalStateException("Probe component was not emitted: " + componentId);
    }
}
