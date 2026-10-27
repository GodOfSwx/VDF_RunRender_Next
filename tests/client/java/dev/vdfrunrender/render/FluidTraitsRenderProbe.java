package dev.vdfrunrender.render;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.Model.Definition;
import dev.archetype.vfx.core.Model.SphereGeometry;
import dev.archetype.vfx.core.SphFluidSpec;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.vdfrunrender.client.MinecraftParticleCollisions;
import dev.vdfrunrender.runtime.FlightDocuments;
import dev.vdfrunrender.runtime.ParticleCollisionQuery;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.time.Duration;
import jdk.jfr.Recording;
import java.util.*;

/**
 * Real OpenGL client render probe for 3D fluid droplet clusters:
 * - Viscosity and surface tension divergence proof across water, oil, and slime.
 * - Solid ground contact with correct radius offset and center normalization.
 * - 4-stage lifecycle milestones: before hit, after hit/slide, mid-fade, and after expiration.
 * - RenderBounds, RenderQuality, and actual submitted vertex counts.
 * - VdfRuntimeManager lifecycle: Play -> Pause -> Resume -> Stop -> Natural Removal.
 * - Steady-state heap allocation audit.
 */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class FluidTraitsRenderProbe {

    private static final Path OUT = Path.of(System.getProperty(
            "vdfrunrender.fluidTraitsProbe.output",
            "../runtime/build/reports/fluid-traits-probe"));
    private static final Vec3 BG = new Vec3(0.133, 0.133, 0.133);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static int ticks;
    private static boolean done;
    private static volatile String allocationProfileDumpFailure;

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (!Boolean.getBoolean("vdfrunrender.fluidTraitsProbe")) return;
        var mc = Minecraft.getInstance();
        mc.options.pauseOnLostFocus = false;
        if (mc.player != null) ticks++;
    }

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) {
        if (!Boolean.getBoolean("vdfrunrender.fluidTraitsProbe") || done || ticks < 20) return;
        var mc = Minecraft.getInstance();
        var registry = VdfDefinitionRegistry.INSTANCE.snapshot();
        if (mc.level == null || mc.player == null || mc.getOverlay() != null || registry.revision() == 0) return;

        done = true;
        var report = new LinkedHashMap<String, Object>();
        var originalBackend = ComputeRegistry.activeBackend();
        long fallbackCountBefore = ComputeRegistry.cpuFallbacks();
        try {
            // Make the backend used by these fluid measurements explicit and reproducible.
            ComputeRegistry.register(CpuFallbackComputeBackend.INSTANCE);
            Files.createDirectories(OUT);

            // 1. Resolve and validate the three liquid definitions
            var waterId = ResourceLocation.parse("vdfrunrender:audit/liquid_water");
            var oilId = ResourceLocation.parse("vdfrunrender:audit/liquid_oil");
            var slimeId = ResourceLocation.parse("vdfrunrender:audit/liquid_slime");

            var waterDef = registry.definitions().get(waterId);
            var oilDef = registry.definitions().get(oilId);
            var slimeDef = registry.definitions().get(slimeId);

            if (waterDef == null) throw new IllegalStateException("Missing liquid_water: " + registry.errors().get(waterId));
            if (oilDef == null) throw new IllegalStateException("Missing liquid_oil: " + registry.errors().get(oilId));
            if (slimeDef == null) throw new IllegalStateException("Missing liquid_slime: " + registry.errors().get(slimeId));

            report.put("backend", ComputeRegistry.getActiveBackendType().name());
            report.put("backendSelection", "explicit_cpu_for_probe");

            // 2. Extract and assert resolved fluid specs
            var specsMap = new LinkedHashMap<String, Object>();
            specsMap.put("water", extractSpec(waterDef));
            specsMap.put("oil", extractSpec(oilDef));
            specsMap.put("slime", extractSpec(slimeDef));
            report.put("resolvedSpecs", specsMap);

            // Assert exact parameters for water, oil, slime
            assertSpecParams(waterDef, 0.05, 0.02, "BOUNCE", 0.2, 0.3);
            assertSpecParams(oilDef, 0.50, 0.08, "SLIDE", 0.05, 0.4);
            assertSpecParams(slimeDef, 2.0, 0.20, "SLIDE", 0.0, 0.8);

            // 3. Physical Traits Divergence in Free Fall (non-collision, age = 0.50s)
            var divergenceReport = verifyTraitsDivergence(waterDef, oilDef, slimeDef, mc);
            report.put("traitsComparison", divergenceReport);

            // 4. Solid Ground Contact & Real Client Visual Captures
            double px = Math.floor(mc.player.getX()) + .5, pz = Math.floor(mc.player.getZ()) + .5;
            int bx = (int) Math.floor(px), bz = (int) Math.floor(pz);
            int groundY = mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
            BlockPos bp = new BlockPos(bx, groundY - 1, bz);
            BlockState bs = mc.level.getBlockState(bp);
            if (!bs.isSolidRender(mc.level, bp)) {
                boolean found = false;
                for (int dx = -8; dx <= 8 && !found; dx += 2) {
                    for (int dz = -8; dz <= 8 && !found; dz += 2) {
                        int cx = (int) Math.floor(px) + dx, cz = (int) Math.floor(pz) + dz;
                        int gy = mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, cx, cz);
                        var cbp = new BlockPos(cx, gy - 1, cz);
                        if (mc.level.getBlockState(cbp).isSolidRender(mc.level, cbp)) {
                            bx = cx; bz = cz; groundY = gy; bp = cbp; found = true;
                        }
                    }
                }
                if (!found) throw new IllegalStateException("No loaded solid ground around player at " + px + ", " + pz);
            }

            // A freely spreading liquid can travel several blocks before the contact sample.
            // Require a known flat, solid patch so a neighboring hillside is not mistaken for penetration.
            GroundPatch patch = findFlatGroundPatch(mc, bx, bz, groundY, 5, 8);
            if (patch == null) {
                throw new IllegalStateException("No loaded flat solid ground patch (radius 5 blocks) near " + bx + "," + bz);
            }
            bx = patch.x();
            bz = patch.z();
            groundY = patch.y();
            bp = new BlockPos(bx, groundY - 1, bz);

            Vec3 origin = new Vec3(bx + 0.5, groundY, bz + 0.5);
            Vec3 target = new Vec3(bx + 0.5, groundY + 0.5, bz + 0.5);
            Vec3 eyeSide = target.add(-3.5, 1.2, 0);
            Vec3 eyeFront = target.add(0, 1.2, -3.5);

            var collisionQuery = new MinecraftParticleCollisions(mc.level);

            var showcaseReport = new LinkedHashMap<String, Object>();
            var contactProof = new LinkedHashMap<String, Object>();
            contactProof.put("groundY", groundY);
            contactProof.put("dropletRadius", 0.08);
            contactProof.put("groundPatch", Map.of(
                    "flatSolid", true,
                    "radiusBlocks", patch.radiusBlocks(),
                    "sampledBlocks", (2 * patch.radiusBlocks() + 1) * (2 * patch.radiusBlocks() + 1),
                    "groundY", groundY
            ));

            Map<String, Definition> liquids = Map.of(
                    "water", waterDef,
                    "oil", oilDef,
                    "slime", slimeDef
            );

            for (var entry : liquids.entrySet()) {
                String name = entry.getKey();
                Definition def = entry.getValue();

                var liquidTelemetry = captureLiquidMilestones(name, def, origin, target, eyeSide, eyeFront, collisionQuery, groundY);
                showcaseReport.put(name, liquidTelemetry.milestones());
                contactProof.put(name, liquidTelemetry.contact());
            }

            report.put("showcaseMilestones", showcaseReport);
            report.put("solidContactProof", contactProof);

            // 5. Manager Lifecycle & Control Verification
            var lifecycleReport = verifyManagerLifecycle(waterDef, origin, collisionQuery);
            report.put("managerLifecycle", lifecycleReport);

            // 6. Zero Steady-State Allocation Audit
            var allocationReport = runAllocationAudit(liquids, origin, collisionQuery, eyeSide, target);
            report.put("zeroAllocationAudit", allocationReport);
            verifyZeroAllocationAudit(allocationReport);
            if (Boolean.getBoolean("vdfrunrender.fluidTraitsProbe.allocationProfile")) {
                report.put("allocationProfile", allocationProfileStatus());
            }
            report.put("cpuFallbacksDuringProbe", ComputeRegistry.cpuFallbacks() - fallbackCountBefore);

            report.put("success", true);
            Files.writeString(OUT.resolve("result.json"), GSON.toJson(report));
            Files.writeString(OUT.resolve("fluid-traits-telemetry.json"), GSON.toJson(report));

            System.out.println("[FluidTraitsRenderProbe] REAL CLIENT PROBE PASS: Viscosity/surface tension traits, solid contact, 4-stage milestones, manager lifecycle, and allocation verified.");
        } catch (Throwable failure) {
            report.put("success", false);
            report.put("failure", failure.toString());
            if (Boolean.getBoolean("vdfrunrender.fluidTraitsProbe.allocationProfile")) {
                report.put("allocationProfile", allocationProfileStatus());
            }
            try {
                Files.writeString(OUT.resolve("result.json"), GSON.toJson(report));
            } catch (Exception ignored) {}
            failure.printStackTrace();
        } finally {
            ComputeRegistry.register(originalBackend);
            mc.execute(() -> mc.stop());
        }
    }

    private record SpecDetails(
            double smoothingRadius,
            double particleMass,
            double restDensity,
            double stiffness,
            double viscosity,
            double maxStepSeconds,
            double surfaceTension,
            int iterations,
            String collisionMode,
            double restitution,
            double friction,
            double dropletRadius,
            int facets
    ) {}

    private static SpecDetails extractSpec(Definition def) {
        var comp = def.components().values().iterator().next();
        var sim = comp.emission().particleSimulation();
        var fluid = sim.fluid();
        var col = sim.collisionResponse();
        var geom = (SphereGeometry) def.geometries().get(comp.geometry()).spec();

        return new SpecDetails(
                fluid.smoothingRadius(),
                fluid.particleMass(),
                fluid.restDensity(),
                fluid.stiffness(),
                fluid.viscosity(),
                fluid.maxStepSeconds(),
                fluid.surfaceTension(),
                fluid.iterations(),
                col.mode().name(),
                col.restitution(),
                col.friction(),
                geom.radius(),
                geom.facets()
        );
    }

    private static void assertSpecParams(Definition def, double expVisc, double expTens, String expMode, double expRest, double expFric) {
        var spec = extractSpec(def);
        if (Math.abs(spec.viscosity() - expVisc) > 1e-6) throw new IllegalStateException("Viscosity mismatch: exp " + expVisc + ", got " + spec.viscosity());
        if (Math.abs(spec.surfaceTension() - expTens) > 1e-6) throw new IllegalStateException("Surface tension mismatch: exp " + expTens + ", got " + spec.surfaceTension());
        if (!spec.collisionMode().equalsIgnoreCase(expMode)) throw new IllegalStateException("Mode mismatch: exp " + expMode + ", got " + spec.collisionMode());
        if (Math.abs(spec.restitution() - expRest) > 1e-6) throw new IllegalStateException("Restitution mismatch: exp " + expRest + ", got " + spec.restitution());
        if (Math.abs(spec.friction() - expFric) > 1e-6) throw new IllegalStateException("Friction mismatch: exp " + expFric + ", got " + spec.friction());
    }

    private static Map<String, Object> verifyTraitsDivergence(Definition waterDef, Definition oilDef, Definition slimeDef, Minecraft mc) throws Exception {
        var res = new LinkedHashMap<String, Object>();
        res.put("age", 0.50);

        var dataWater = simulateFreeFall(waterDef, 0.50);
        var dataOil = simulateFreeFall(oilDef, 0.50);
        var dataSlime = simulateFreeFall(slimeDef, 0.50);

        res.put("water", dataWater.telemetry());
        res.put("oil", dataOil.telemetry());
        res.put("slime", dataSlime.telemetry());

        // Viscosity and surface tension divergence proof:
        // Slime has highest viscosity (2.0) and tension (0.20) -> tightest cluster, lowest velocity variation
        // Water has lowest viscosity (0.05) and tension (0.02) -> highest dispersion, highest velocity variance
        double varWater = dataWater.variance();
        double varOil = dataOil.variance();
        double varSlime = dataSlime.variance();

        double dispWater = dataWater.dispersion();
        double dispOil = dataOil.dispersion();
        double dispSlime = dataSlime.dispersion();

        boolean varDivergence = varWater > varOil && varOil > varSlime;
        boolean dispDivergence = dispWater > dispOil && dispOil > dispSlime;

        if (!varDivergence) {
            throw new IllegalStateException("Velocity variance did not satisfy water > oil > slime: "
                    + varWater + ", " + varOil + ", " + varSlime);
        }
        if (!dispDivergence) {
            throw new IllegalStateException("Dispersion did not satisfy water > oil > slime: "
                    + dispWater + ", " + dispOil + ", " + dispSlime);
        }

        res.put("varianceDivergenceVerified", varDivergence);
        res.put("dispersionDivergenceVerified", dispDivergence);

        // Render neutral same-color captures for direct visual trait comparison
        Vec3 neutralTarget = new Vec3(0, 4.0, 0);
        Vec3 neutralEye = neutralTarget.add(-3.5, 1.0, 0);

        int pxWater = SceneRenderProbe.render(dataWater.instance(), "water_trait_side.png", neutralEye, neutralTarget, 1.0f, OUT, BG);
        int pxOil = SceneRenderProbe.render(dataOil.instance(), "oil_trait_side.png", neutralEye, neutralTarget, 1.0f, OUT, BG);
        int pxSlime = SceneRenderProbe.render(dataSlime.instance(), "slime_trait_side.png", neutralEye, neutralTarget, 1.0f, OUT, BG);

        if (pxWater < 50 || pxOil < 50 || pxSlime < 50) {
            throw new IllegalStateException("Trait comparison captures invisible: water=" + pxWater + ", oil=" + pxOil + ", slime=" + pxSlime);
        }

        res.put("neutralSidePixels", Map.of("water", pxWater, "oil", pxOil, "slime", pxSlime));
        return res;
    }

    private record SimResult(VdfInstance instance, double variance, double dispersion, Map<String, Object> telemetry) {}

    private static SimResult simulateFreeFall(Definition def, double targetAge) {
        var e = new VdfInstance(def, new Vec3(0, 5, 0), new Vec3(0, 0, 1), Map.of(), 47001L);
        int steps = (int) Math.round(targetAge / 0.05);
        for (int i = 0; i < steps; i++) {
            e.tick(0.05);
        }
        e.prepareRender(1.0f);

        var p = e.currentParticles;
        int count = p.count;
        if (count == 0) throw new IllegalStateException("No particles emitted in free fall");

        double sumX = 0, sumY = 0, sumZ = 0;
        double sumVx = 0, sumVy = 0, sumVz = 0;
        for (int i = 0; i < count; i++) {
            sumX += p.x[i]; sumY += p.y[i]; sumZ += p.z[i];
            sumVx += p.velocityX[i]; sumVy += p.velocityY[i]; sumVz += p.velocityZ[i];
        }
        double cx = sumX / count, cy = sumY / count, cz = sumZ / count;
        double cvx = sumVx / count, cvy = sumVy / count, cvz = sumVz / count;

        double sumVar = 0, sumDispSq = 0;
        for (int i = 0; i < count; i++) {
            double dvx = p.velocityX[i] - cvx, dvy = p.velocityY[i] - cvy, dvz = p.velocityZ[i] - cvz;
            sumVar += (dvx * dvx + dvy * dvy + dvz * dvz);
            double dx = p.x[i] - cx, dy = p.y[i] - cy, dz = p.z[i] - cz;
            sumDispSq += (dx * dx + dy * dy + dz * dz);
        }
        double variance = sumVar / count;
        double dispersion = Math.sqrt(sumDispSq / count);

        var map = new LinkedHashMap<String, Object>();
        map.put("liveCount", count);
        map.put("centroid", List.of(cx, cy, cz));
        map.put("relativeVelocityVariance", variance);
        map.put("dispersion", dispersion);

        return new SimResult(e, variance, dispersion, map);
    }

    private record LiquidMilestonesResult(Map<String, Object> milestones, Map<String, Object> contact) {}

    private record GroundPatch(int x, int z, int y, int radiusBlocks) {}

    private static GroundPatch findFlatGroundPatch(
            Minecraft mc, int aroundX, int aroundZ, int preferredY, int radius, int searchRadius
    ) {
        var level = mc.level;
        for (int ring = 0; ring <= searchRadius; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    int x = aroundX + dx, z = aroundZ + dz;
                    int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                    if (Math.abs(y - preferredY) > searchRadius || !level.hasChunkAt(new BlockPos(x, y - 1, z))) continue;
                    boolean flat = true;
                    for (int ox = -radius; ox <= radius && flat; ox++) {
                        for (int oz = -radius; oz <= radius; oz++) {
                            int sx = x + ox, sz = z + oz;
                            if (level.getHeight(Heightmap.Types.MOTION_BLOCKING, sx, sz) != y) {
                                flat = false;
                                break;
                            }
                            var surface = new BlockPos(sx, y - 1, sz);
                            if (!level.hasChunkAt(surface) || !level.getBlockState(surface).isSolidRender(level, surface)) {
                                flat = false;
                                break;
                            }
                        }
                    }
                    if (flat) return new GroundPatch(x, z, y, radius);
                }
            }
        }
        return null;
    }

    private static LiquidMilestonesResult captureLiquidMilestones(
            String name, Definition def, Vec3 origin, Vec3 target, Vec3 eyeSide, Vec3 eyeFront,
            ParticleCollisionQuery query, int groundY
    ) throws Exception {
        var milestones = new LinkedHashMap<String, Object>();
        var contact = new LinkedHashMap<String, Object>();

        // We create fresh managers and advance to each milestone age
        double[] ages = {0.20, 0.90, 2.60, 3.50};
        String[] stageNames = {"before_hit", "after_hit", "mid_fade", "expired"};

        for (int s = 0; s < ages.length; s++) {
            double age = ages[s];
            String stage = stageNames[s];

            var manager = new VdfRuntimeManager(64, 4096);
            manager.setParticleCollisionQuery(query);
            var instance = manager.playDefinition(def, origin, new Vec3(0, 0, 1), Map.of(), 47001L);

            int wholeTicks = (int) Math.round(age / 0.05);
            var radiusSpec = (SphereGeometry) def.geometries().get(
                    def.components().values().iterator().next().geometry()).spec();
            double sphereRadius = radiusSpec.radius();
            var priorParticles = instance.currentParticles;
            int particleCapacity = priorParticles.age.length;
            double[] priorPose = new double[Math.max(1, particleCapacity) * 4];
            long[] priorSpawn = new long[Math.max(1, particleCapacity)];
            long supportParticleSteps = 0;
            double tangentialDistance = 0.0;
            double minBottomYObserved = Double.POSITIVE_INFINITY;
            for (int t = 0; t < wholeTicks; t++) {
                int priorCount = instance.currentParticles.count;
                priorParticles = instance.currentParticles;
                for (int i = 0; i < priorCount; i++) {
                    int at = i * 4;
                    priorPose[at] = priorParticles.x[i];
                    priorPose[at + 1] = priorParticles.y[i];
                    priorPose[at + 2] = priorParticles.z[i];
                    priorPose[at + 3] = priorParticles.size[i];
                    priorSpawn[i] = priorParticles.spawnIndices[i];
                }
                manager.tick(0.05);
                if (stage.equals("after_hit")) {
                    var current = instance.currentParticles;
                    for (int i = 0; i < current.count; i++) {
                        minBottomYObserved = Math.min(minBottomYObserved,
                                current.y[i] - Math.abs(current.size[i] * sphereRadius));
                    }
                    for (int i = 0; i < Math.min(priorCount, current.count); i++) {
                        if (priorSpawn[i] != current.spawnIndices[i]) continue;
                        int at = i * 4;
                        double beforeBottom = priorPose[at + 1] - Math.abs(priorPose[at + 3] * sphereRadius);
                        double afterBottom = current.y[i] - Math.abs(current.size[i] * sphereRadius);
                        if (Math.abs(beforeBottom - groundY) <= 0.02
                                && Math.abs(afterBottom - groundY) <= 0.02) {
                            double tangent = Math.hypot(current.x[i] - priorPose[at],
                                    current.z[i] - priorPose[at + 2]);
                            if (tangent > 1e-8) {
                                supportParticleSteps++;
                                tangentialDistance += tangent;
                            }
                        }
                    }
                }
            }
            instance.prepareRender(1.0f);

            var p = instance.currentParticles;
            int count = p.count;

            var bounds = new RenderBounds();
            bounds.sample(instance, 1.0f);

            var quality = new RenderQuality();
            quality.prepare(List.of(instance), eyeSide, 1.0f, null, 0, 1.0f);
            long reservedCost = quality.stats().reservedVertices();

            // Render side view
            SceneRenderProbe.profiler().setEnabled(true);
            int sidePixels = SceneRenderProbe.render(instance, name + "_side_" + stage + ".png", eyeSide, target, 1.0f, OUT, BG);
            long actualVertices = SceneRenderProbe.profiler().snapshot().frame().vertices();

            // Render front view
            int frontPixels = SceneRenderProbe.render(instance, name + "_front_" + stage + ".png", eyeFront, target, 1.0f, OUT, BG);
            SceneRenderProbe.profiler().setEnabled(false);

            var stageMap = new LinkedHashMap<String, Object>();
            stageMap.put("age", age);
            stageMap.put("liveCount", count);
            stageMap.put("actualVertexCount", actualVertices);
            stageMap.put("reservedCost", reservedCost);
            stageMap.put("sidePixels", sidePixels);
            stageMap.put("frontPixels", frontPixels);

            var boundsMap = new LinkedHashMap<String, Object>();
            boundsMap.put("empty", bounds.empty);
            if (!bounds.empty) {
                boundsMap.put("minX", bounds.minX);
                boundsMap.put("maxX", bounds.maxX);
                boundsMap.put("minY", bounds.minY);
                boundsMap.put("maxY", bounds.maxY);
                boundsMap.put("minZ", bounds.minZ);
                boundsMap.put("maxZ", bounds.maxZ);
            }
            stageMap.put("emittedBounds", boundsMap);

            if (count > 0) {
                double sumX = 0, sumY = 0, sumZ = 0;
                double sumVx = 0, sumVy = 0, sumVz = 0;
                float minA = 1.0f, maxA = 0.0f;
                for (int i = 0; i < count; i++) {
                    sumX += p.x[i]; sumY += p.y[i]; sumZ += p.z[i];
                    sumVx += p.velocityX[i]; sumVy += p.velocityY[i]; sumVz += p.velocityZ[i];
                    minA = Math.min(minA, p.colorA[i] * p.opacity[i]);
                    maxA = Math.max(maxA, p.colorA[i] * p.opacity[i]);
                }
                double cx = sumX / count, cy = sumY / count, cz = sumZ / count;
                double cvx = sumVx / count, cvy = sumVy / count, cvz = sumVz / count;

                double sumVar = 0, sumDispSq = 0;
                for (int i = 0; i < count; i++) {
                    double dvx = p.velocityX[i] - cvx, dvy = p.velocityY[i] - cvy, dvz = p.velocityZ[i] - cvz;
                    sumVar += (dvx * dvx + dvy * dvy + dvz * dvz);
                    double dx = p.x[i] - cx, dy = p.y[i] - cy, dz = p.z[i] - cz;
                    sumDispSq += (dx * dx + dy * dy + dz * dz);
                }
                stageMap.put("centroid", List.of(cx, cy, cz));
                stageMap.put("relativeVelocityVariance", sumVar / count);
                stageMap.put("dispersion", Math.sqrt(sumDispSq / count));
                stageMap.put("alphaRange", List.of((double) minA, (double) maxA));
            } else {
                stageMap.put("alphaRange", List.of(0.0, 0.0));
            }

            // Milestone specific assertions
            if (stage.equals("before_hit")) {
                if (count != 64) throw new IllegalStateException(name + " before_hit liveCount expected 64, got " + count);
                if (actualVertices <= 0) throw new IllegalStateException(name + " before_hit actualVertices must be > 0");
                if (sidePixels <= 0 || frontPixels <= 0) throw new IllegalStateException(name + " before_hit pixels must be > 0");
                if (bounds.empty) throw new IllegalStateException(name + " before_hit bounds must not be empty");
                double spanX = bounds.maxX - bounds.minX;
                double spanY = bounds.maxY - bounds.minY;
                double spanZ = bounds.maxZ - bounds.minZ;
                if (spanX < 0.16 - 1e-4 || spanY < 0.16 - 1e-4 || spanZ < 0.16 - 1e-4) {
                    throw new IllegalStateException(name + " before_hit cluster lacks 3D extent: " + spanX + "x" + spanY + "x" + spanZ);
                }
            } else if (stage.equals("after_hit")) {
                if (count == 0) throw new IllegalStateException(name + " after_hit particles must remain alive");
                // Solid surface contact proof: all live particles sit on or bounce above ground
                double minLiveY = Double.POSITIVE_INFINITY;
                double finalMinBottomY = Double.POSITIVE_INFINITY;
                boolean hasUpwardBounce = false;
                for (int i = 0; i < count; i++) {
                    minLiveY = Math.min(minLiveY, p.y[i]);
                    finalMinBottomY = Math.min(finalMinBottomY,
                            p.y[i] - Math.abs(p.size[i] * sphereRadius));
                    if (p.velocityY[i] > 0.05) hasUpwardBounce = true;
                }
                double minBottomY = Math.min(minBottomYObserved, finalMinBottomY);
                double floorTolerance = groundY - 1e-4;
                if (minBottomY < floorTolerance) {
                    throw new IllegalStateException(name + " sphere penetrated ground: min bottom Y "
                            + minBottomY + " < " + floorTolerance);
                }
                contact.put("minLiveY", minLiveY);
                contact.put("minBottomY", minBottomY);
                contact.put("sitsAboveGround", true);
                if (name.equals("water")) {
                    contact.put("bouncedUpward", hasUpwardBounce);
                } else {
                    contact.put("supportParticleSteps", supportParticleSteps);
                    contact.put("tangentialDistance", tangentialDistance);
                    if (supportParticleSteps == 0 || tangentialDistance <= 1e-4) {
                        throw new IllegalStateException(name + " did not show measured slide along solid support");
                    }
                }
            } else if (stage.equals("mid_fade")) {
                if (sidePixels <= 0) throw new IllegalStateException(name + " mid_fade must still have visible pixels");
                // Opacity must have decayed
                double maxA = ((Number) ((List<?>) stageMap.get("alphaRange")).get(1)).doubleValue();
                if (maxA > 0.85 + 1e-4) {
                    throw new IllegalStateException(name + " mid_fade alpha has not decayed: " + maxA);
                }
            } else if (stage.equals("expired")) {
                if (count != 0) throw new IllegalStateException(name + " expired liveCount must be 0, got " + count);
                if (actualVertices != 0) throw new IllegalStateException(name + " expired actualVertices must be 0, got " + actualVertices);
                if (reservedCost != 0) throw new IllegalStateException(name + " expired reservedCost must be 0, got " + reservedCost);
                if (!bounds.empty) throw new IllegalStateException(name + " expired bounds must be empty");
                if (sidePixels != 0 || frontPixels != 0) throw new IllegalStateException(name + " expired pixels must be 0");
            }

            milestones.put(stage, stageMap);
        }

        return new LiquidMilestonesResult(milestones, contact);
    }

    private static Map<String, Object> verifyManagerLifecycle(Definition def, Vec3 origin, ParticleCollisionQuery query) {
        var res = new LinkedHashMap<String, Object>();
        var manager = new VdfRuntimeManager(64, 4096);
        manager.setParticleCollisionQuery(query);

        var instance = manager.playDefinition(def, origin, new Vec3(0, 0, 1), Map.of(), 47001L);
        if (instance == null || manager.activeCount() != 1) {
            throw new IllegalStateException("Manager play failed");
        }
        res.put("playSuccessful", true);
        res.put("activeAtStart", true);

        // Advance 8 ticks
        for (int i = 0; i < 8; i++) manager.tick(0.05);

        // Pause
        instance.setPaused(true);
        if (!instance.isPaused()) throw new IllegalStateException("Instance pause failed");
        res.put("pausedActive", true);

        double pausedTime = instance.current.effectTime;
        for (int i = 0; i < 5; i++) manager.tick(0.05);
        if (Math.abs(instance.current.effectTime - pausedTime) > 1e-9) {
            throw new IllegalStateException("Paused instance advanced effectTime: " + instance.current.effectTime + " vs " + pausedTime);
        }
        res.put("pausedEffectTimeStable", true);

        // Resume
        instance.setPaused(false);
        if (instance.isPaused()) throw new IllegalStateException("Instance resume failed");
        res.put("activeAfterResume", true);

        // Tick to expiration (> 6.0s component completion horizon: 3.0s emitter + 3.0s particle lifetime)
        for (int i = 0; i < 125; i++) manager.tick(0.05);

        if (manager.activeCount() != 0) {
            throw new IllegalStateException("Expired instance was not naturally removed from manager: activeCount="
                    + manager.activeCount()
                    + ", isFinished=" + instance.isFinished()
                    + ", coreStatus=" + instance.core().status()
                    + ", currentParticles=" + instance.currentParticles.count
                    + ", effectTime=" + instance.current.effectTime);
        }
        res.put("expiredNaturallyRemoved", true);
        res.put("activeAfterExpiry", manager.activeCount());
        res.put("managerFailureCount", manager.failureCount());
        if (manager.failureCount() != 0) {
            throw new IllegalStateException("Manager reported simulation failures: " + manager.lastFailure());
        }

        // Stop control verification
        var e2 = manager.playDefinition(def, origin, new Vec3(0, 0, 1), Map.of(), 47002L);
        manager.tick(0.05);
        if (manager.activeCount() != 1) throw new IllegalStateException("Second instance play failed");
        manager.stopAll();
        if (manager.activeCount() != 0) throw new IllegalStateException("Manager stopAll failed to remove active instances");
        res.put("stopControlVerified", true);

        return res;
    }

    private static Map<String, Object> runAllocationAudit(
            Map<String, Definition> liquids, Vec3 origin, ParticleCollisionQuery query,
            Vec3 eye, Vec3 target
    ) throws Exception {
        var allocationProfile = AllocationProfile.startIfRequested();
        Map<String, Object> audit = null;
        try {
            audit = runAllocationAuditMeasurements(liquids, origin, query, eye, target);
        } finally {
            allocationProfile.close();
            if (audit != null) allocationProfile.addResultFields(audit);
        }
        return audit;
    }

    private static Map<String, Object> runAllocationAuditMeasurements(
            Map<String, Definition> liquids, Vec3 origin, ParticleCollisionQuery query,
            Vec3 eye, Vec3 target
    ) throws Exception {
        var res = new LinkedHashMap<String, Object>();
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        boolean supported = bean.isThreadAllocatedMemorySupported();
        res.put("threadAllocatedMemorySupported", supported);
        if (!supported) return res;
        if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
        long threadId = Thread.currentThread().threadId();
        int warmTicks = 100, measuredTicks = 50, renderSamples = 100;
        double warmDt = 0.01, measuredDt = 0.005;
        Definition water = Objects.requireNonNull(liquids.get("water"));
        Definition oil = Objects.requireNonNull(liquids.get("oil"));
        Vec3 direction = new Vec3(0, 0, 1);

        // Warm a live simulation outside every measurement window. Total windows stay below lifetime.
        var noHit = new VdfInstance(water, origin.add(0, 50, 0), direction, Map.of(), 47001L);
        for (int i = 0; i < warmTicks; i++) noHit.tick(warmDt);
        int liveParticles = noHit.currentParticles.count;
        if (liveParticles == 0) throw new IllegalStateException("No-hit allocation fixture has no live particles");
        long before = bean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < measuredTicks; i++) noHit.tick(measuredDt);
        long noHitSimulationBytes = bean.getThreadAllocatedBytes(threadId) - before;
        res.put("noHitSimulationMeasuredTicks", measuredTicks);
        res.put("noHitSimulationAllocatedBytes", noHitSimulationBytes);

        var noHitManager = new VdfRuntimeManager(64, 4096);
        noHitManager.setParticleCollisionQuery(query);
        var noHitWorld = noHitManager.playDefinition(water, origin.add(0, 50, 0), direction, Map.of(), 47001L);
        for (int i = 0; i < warmTicks; i++) noHitManager.tick(warmDt);
        if (noHitWorld.currentParticles.count == 0) throw new IllegalStateException("No-hit world-query fixture expired");
        long noHitCollisionCount = noHitWorld.particleFeatures.collisions();
        AllocationWindowEvent noHitWindow = beginAllocationWindow("noHitWorldCollisionQuery");
        before = bean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < measuredTicks; i++) noHitManager.tick(measuredDt);
        long noHitQueryBytes = bean.getThreadAllocatedBytes(threadId) - before;
        endAllocationWindow(noHitWindow, noHitQueryBytes);
        if (noHitWorld.particleFeatures.collisions() != noHitCollisionCount) {
            throw new IllegalStateException("No-hit world-query fixture unexpectedly collided");
        }
        res.put("noHitCollisionQueryMeasuredTicks", measuredTicks);
        res.put("noHitCollisionQueryAllocatedBytes", noHitQueryBytes);

        var bounceManager = new VdfRuntimeManager(64, 4096);
        bounceManager.setParticleCollisionQuery(query);
        var bounce = bounceManager.playDefinition(water, origin, direction, Map.of(), 47001L);
        for (int i = 0; i < warmTicks; i++) bounceManager.tick(warmDt);
        long bounceBefore = bounce.particleFeatures.collisions();
        before = bean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < measuredTicks; i++) bounceManager.tick(measuredDt);
        long bounceBytes = bean.getThreadAllocatedBytes(threadId) - before;
        long bounceContacts = bounce.particleFeatures.collisions() - bounceBefore;
        if (bounce.currentParticles.count == 0) throw new IllegalStateException("Bounce allocation fixture expired");
        res.put("bounceContactMeasuredTicks", measuredTicks);
        res.put("bounceContactAllocatedBytes", bounceBytes);
        res.put("bounceContactCount", bounceContacts);

        var slideManager = new VdfRuntimeManager(64, 4096);
        slideManager.setParticleCollisionQuery(query);
        var slide = slideManager.playDefinition(oil, origin, direction, Map.of(), 47001L);
        for (int i = 0; i < warmTicks; i++) slideManager.tick(warmDt);
        long slideBefore = slide.particleFeatures.collisions();
        long supportQueriesBefore = slide.particleFeatures.supportQueries();
        long supportCorrectionsBefore = slide.particleFeatures.supportCorrections();
        before = bean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < measuredTicks; i++) slideManager.tick(measuredDt);
        long slideBytes = bean.getThreadAllocatedBytes(threadId) - before;
        long slideContacts = slide.particleFeatures.collisions() - slideBefore;
        long supportQueries = slide.particleFeatures.supportQueries() - supportQueriesBefore;
        long supportCorrections = slide.particleFeatures.supportCorrections() - supportCorrectionsBefore;
        if (slide.currentParticles.count == 0) throw new IllegalStateException("Slide allocation fixture expired");
        res.put("slideContactMeasuredTicks", measuredTicks);
        res.put("slideContactAllocatedBytes", slideBytes);
        res.put("slideCollisionEventsDuringMeasurement", slideContacts);
        res.put("slideSupportQueryCount", supportQueries);
        res.put("slideSupportCorrectionCount", supportCorrections);

        int supportWarmTicks = 100, supportMeasuredTicks = 50, supportQueriesPerTick = 64;
        double supportFromX = origin.x + 4.25, supportFromY = origin.y + 0.09, supportFromZ = origin.z;
        double supportToY = origin.y + 0.06, supportRadius = 0.08;
        var supportHit = new ParticleCollisionQuery.MutableHit();
        long supportWarmQueries = 0, supportWarmHits = 0;
        for (int tick = 0; tick < supportWarmTicks; tick++) {
            query.begin();
            for (int particle = 0; particle < supportQueriesPerTick; particle++) {
                supportWarmQueries++;
                if (query.sweepSphereInto(supportFromX, supportFromY, supportFromZ,
                        supportFromX, supportToY, supportFromZ, supportRadius, null, supportHit)) {
                    if (supportHit.surfacePoint && supportHit.normalY > 0.9
                            && Math.abs(supportHit.y - origin.y) <= 1e-4) supportWarmHits++;
                }
            }
        }
        long supportMeasuredQueries = 0, supportMeasuredHits = 0;
        before = bean.getThreadAllocatedBytes(threadId);
        for (int tick = 0; tick < supportMeasuredTicks; tick++) {
            query.begin();
            for (int particle = 0; particle < supportQueriesPerTick; particle++) {
                supportMeasuredQueries++;
                if (query.sweepSphereInto(supportFromX, supportFromY, supportFromZ,
                        supportFromX, supportToY, supportFromZ, supportRadius, null, supportHit)) {
                    if (supportHit.surfacePoint && supportHit.normalY > 0.9
                            && Math.abs(supportHit.y - origin.y) <= 1e-4) supportMeasuredHits++;
                }
            }
        }
        long supportBytes = bean.getThreadAllocatedBytes(threadId) - before;
        res.put("supportSurfaceProbeWarmTicks", supportWarmTicks);
        res.put("supportSurfaceProbeWarmQueries", supportWarmQueries);
        res.put("supportSurfaceProbeWarmUpwardHits", supportWarmHits);
        res.put("supportSurfaceProbeMeasuredTicks", supportMeasuredTicks);
        res.put("supportSurfaceProbeMeasuredQueries", supportMeasuredQueries);
        res.put("supportSurfaceProbeMeasuredUpwardHits", supportMeasuredHits);
        res.put("supportSurfaceProbeGroundY", origin.y);
        res.put("supportSurfaceProbeRadius", supportRadius);
        res.put("supportSurfaceProbeStartBottomY", supportFromY - supportRadius);
        res.put("supportSurfaceProbeEndBottomY", supportToY - supportRadius);
        res.put("supportSurfaceProbeAllocatedBytes", supportBytes);
        res.put("warmedTicks", warmTicks);
        res.put("liveParticleCount", Math.min(Math.min(noHit.currentParticles.count,
                noHitWorld.currentParticles.count), Math.min(bounce.currentParticles.count,
                slide.currentParticles.count)));

        var bounds = new RenderBounds();
        var quality = new RenderQuality();
        var qualityEffects = List.of(slide);
        for (int i = 0; i < 20_000; i++) bounds.sample(slide, 1.0f);
        for (int i = 0; i < 20_000; i++) {
            quality.prepare(qualityEffects, eye, 1.0f, null, 0, 1.0f);
        }
        before = bean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < renderSamples; i++) bounds.sample(slide, 1.0f);
        long boundsBytes = bean.getThreadAllocatedBytes(threadId) - before;
        res.put("boundsSamples", renderSamples);
        res.put("boundsSampleAllocatedBytes", boundsBytes);

        before = bean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < renderSamples; i++) {
            quality.prepare(qualityEffects, eye, 1.0f, null, 0, 1.0f);
        }
        long qualityBytes = bean.getThreadAllocatedBytes(threadId) - before;
        res.put("qualityPrepareCalls", renderSamples);
        res.put("qualityPrepareAllocatedBytes", qualityBytes);
        return res;
    }

    private static void verifyZeroAllocationAudit(Map<String, Object> audit) {
        for (String counter : List.of("noHitSimulationAllocatedBytes", "noHitCollisionQueryAllocatedBytes",
                "bounceContactAllocatedBytes", "slideContactAllocatedBytes", "supportSurfaceProbeAllocatedBytes",
                "boundsSampleAllocatedBytes",
                "qualityPrepareAllocatedBytes")) {
            Object value = audit.get(counter);
            if (!(value instanceof Number number) || number.longValue() != 0 || number.doubleValue() != 0.0) {
                audit.put("allocationZeroVerified", false);
                throw new IllegalStateException(counter + " must be 0 steady-state bytes, got " + value);
            }
        }
        if (((Number) audit.getOrDefault("bounceContactCount", 0L)).longValue() <= 0
                || ((Number) audit.getOrDefault("slideCollisionEventsDuringMeasurement", 0L)).longValue() <= 0
                || ((Number) audit.getOrDefault("supportSurfaceProbeWarmTicks", 0L)).longValue() <= 0
                || ((Number) audit.getOrDefault("supportSurfaceProbeWarmQueries", 0L)).longValue() <= 0
                || ((Number) audit.getOrDefault("supportSurfaceProbeWarmUpwardHits", 0L)).longValue() <= 0
                || ((Number) audit.getOrDefault("supportSurfaceProbeMeasuredTicks", 0L)).longValue() <= 0
                || ((Number) audit.getOrDefault("supportSurfaceProbeMeasuredQueries", 0L)).longValue() <= 0
                || ((Number) audit.getOrDefault("supportSurfaceProbeMeasuredUpwardHits", 0L)).longValue() <= 0
                || ((Number) audit.getOrDefault("liveParticleCount", 0)).intValue() <= 0) {
            audit.put("allocationZeroVerified", false);
            throw new IllegalStateException("Allocation audit did not measure live particles, SLIDE collisions, and support-plane queries");
        }
        if (((Number) audit.get("slideSupportCorrectionCount")).longValue()
                    > ((Number) audit.get("slideSupportQueryCount")).longValue()
                || ((Number) audit.get("supportSurfaceProbeWarmUpwardHits")).longValue()
                    > ((Number) audit.get("supportSurfaceProbeWarmQueries")).longValue()
                || ((Number) audit.get("supportSurfaceProbeMeasuredUpwardHits")).longValue()
                    > ((Number) audit.get("supportSurfaceProbeMeasuredQueries")).longValue()) {
            audit.put("allocationZeroVerified", false);
            throw new IllegalStateException("Support-plane hit counters exceeded support-query calls");
        }
        audit.put("allocationZeroVerified", true);
    }

    private static Map<String, Object> allocationProfileStatus() {
        Path path = OUT.resolve("allocation-audit.jfr");
        var status = new LinkedHashMap<String, Object>();
        status.put("enabled", true);
        status.put("event", "jdk.ObjectAllocationOutsideTLAB");
        status.put("stackTraces", true);
        status.put("file", path.getFileName().toString());
        status.put("dumped", Files.isRegularFile(path));
        if (allocationProfileDumpFailure != null) status.put("dumpFailure", allocationProfileDumpFailure);
        return status;
    }

    private static AllocationWindowEvent beginAllocationWindow(String workload) {
        if (!Boolean.getBoolean("vdfrunrender.fluidTraitsProbe.allocationProfile")) return null;
        var event = new AllocationWindowEvent();
        event.workload = workload;
        event.begin();
        return event;
    }

    private static void endAllocationWindow(AllocationWindowEvent event, long allocatedBytes) {
        if (event == null) return;
        event.allocatedBytes = allocatedBytes;
        event.end();
        event.commit();
    }

    @jdk.jfr.Name("vdfrunrender.FluidAllocationWindow")
    @jdk.jfr.Label("Fluid Allocation Audit Window")
    @jdk.jfr.Category({"VDF RunRender", "Diagnostics"})
    private static final class AllocationWindowEvent extends jdk.jfr.Event {
        public String workload;
        public long allocatedBytes;

        static void ensureRegistered() { }
    }

    private static final class AllocationProfile implements AutoCloseable {
        private final Recording recording;
        private final Path output;

        private AllocationProfile(Recording recording, Path output) {
            this.recording = recording;
            this.output = output;
        }

        static AllocationProfile startIfRequested() {
            if (!Boolean.getBoolean("vdfrunrender.fluidTraitsProbe.allocationProfile")) {
                return new AllocationProfile(null, null);
            }
            Path output = OUT.resolve("allocation-audit.jfr");
            Recording recording = new Recording();
            try {
                Files.createDirectories(OUT);
                recording.setName("fluid-traits-allocation-audit");
                recording.setToDisk(true);
                recording.enable("jdk.ObjectAllocationOutsideTLAB").withStackTrace();
                AllocationWindowEvent.ensureRegistered();
                recording.enable("vdfrunrender.FluidAllocationWindow").withThreshold(Duration.ZERO).withStackTrace();
                recording.start();
                allocationProfileDumpFailure = null;
                return new AllocationProfile(recording, output);
            } catch (RuntimeException | IOException failure) {
                recording.close();
                throw new IllegalStateException("Could not start allocation JFR recording", failure);
            }
        }

        void addResultFields(Map<String, Object> audit) {
            if (recording == null) return;
            audit.put("allocationProfileEnabled", true);
            audit.put("allocationProfileFile", output.getFileName().toString());
            audit.put("allocationProfileDumped", Files.isRegularFile(output));
        }

        @Override
        public void close() {
            if (recording == null) return;
            try {
                if (recording.getState() == jdk.jfr.RecordingState.RUNNING) recording.stop();
                recording.dump(output);
            } catch (IOException | RuntimeException failure) {
                allocationProfileDumpFailure = failure.toString();
                System.err.println("[FluidTraitsRenderProbe] Could not dump allocation JFR: " + failure);
            } finally {
                recording.close();
            }
        }
    }
}
