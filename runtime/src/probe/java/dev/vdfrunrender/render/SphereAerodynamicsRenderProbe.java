package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model.Definition;
import dev.archetype.vfx.core.wake.AirTunnelProfile;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import javax.imageio.ImageIO;
import java.nio.file.*;
import java.util.*;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Real vanilla-render captures with terrain samples from the loaded client world. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class SphereAerodynamicsRenderProbe {
    private static final Path OUT = Path.of(System.getProperty(
            "vdfrunrender.sphereAerodynamicsProbe.output",
            "../runtime/build/reports/sphere-aerodynamics-probe"));
    private static final Vec3 BG=new Vec3(.133,.133,.133);
    private static int ticks;private static boolean done;
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.sphereAerodynamicsProbe"))return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;if(mc.player!=null)ticks++;
    }
    private record MeasuredEffect(VdfInstance instance,long samplerCallsAtSetup) {}
    private static VdfInstance at(Definition d,Vec3 origin,double age){return measuredAt(d,origin,age).instance();}
    private static MeasuredEffect measuredAt(Definition d,Vec3 origin,double age){
        var e=new VdfInstance(d,origin,new Vec3(0,0,1),Map.of(),499);
        long samplerCallsAtSetup=e.groundCompressionPlayback!=null?e.groundCompressionPlayback.samplerCallCount():0L;
        while(e.current.effectTime+1e-9<age)e.tick(Math.min(.05,age-e.current.effectTime));
        e.prepareRender(1);return new MeasuredEffect(e,samplerCallsAtSetup);
    }
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.sphereAerodynamicsProbe")||done||ticks<20)return;
        var mc=Minecraft.getInstance();var registry=VdfDefinitionRegistry.INSTANCE.snapshot();
        if(mc.level==null||mc.player==null||mc.getOverlay()!=null||registry.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try{
            Files.createDirectories(OUT);var id=ResourceLocation.parse("vdfrunrender:audit/aero_sphere");
            var d=registry.definitions().get(id);
            if(d==null)throw new IllegalStateException("Sphere not registered: "+registry.errors().get(id));
            var origin=mc.player.position().add(0,32,0);var target=origin.add(0,0,6);var eye=target.add(-12,3,2);
            var sphere=at(d,origin,.12);
            if(sphere.airTunnelPlayback==null)throw new IllegalStateException("Missing air tunnel");
            exportNumericBaseline(sphere.airTunnelPlayback.profile(), OUT.resolve("numeric-baseline.json"));
            int side=SceneRenderProbe.render(sphere,"side.png",eye,target,1,OUT,BG);
            int front=SceneRenderProbe.render(sphere,"front.png",origin.add(-3,2,17),target,1,OUT,BG);
            int chase=SceneRenderProbe.render(sphere,"chase.png",origin.add(-4,3,-8),target,1,OUT,BG);
            String json;try(var in=mc.getResourceManager().getResourceOrThrow(FlightDocuments.effectFile(id)).open()){
                json=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            }
            var bodyDoc=JsonParser.parseString(json).getAsJsonObject();
            for(var c:bodyDoc.getAsJsonArray("components"))c.getAsJsonObject().getAsJsonObject("aerodynamics").addProperty("enabled",false);
            SceneRenderProbe.render(at(FlightDocuments.load(bodyDoc.toString()),origin,.12),"body-only.png",eye,target,1,OUT,BG);
            var a=ImageIO.read(OUT.resolve("side.png").toFile());var b=ImageIO.read(OUT.resolve("body-only.png").toFile());
            int changed=0,airOnly=0,neutral=0;
            for(int y=0;y<a.getHeight();y++)for(int x=0;x<a.getWidth();x++){
                int av=a.getRGB(x,y),bv=b.getRGB(x,y);
                int r=((av>>>16)&255)-((bv>>>16)&255),g=((av>>>8)&255)-((bv>>>8)&255),bl=(av&255)-(bv&255);
                if(Math.abs(r)+Math.abs(g)+Math.abs(bl)>12){
                    changed++;
                    // White translucency over the blue sphere inherits its background tint.
                    // Classify color only where the body-only control is the neutral clear color.
                    if(Math.abs(((bv>>>16)&255)-34)<=2&&Math.abs(((bv>>>8)&255)-34)<=2&&Math.abs((bv&255)-34)<=2){
                        airOnly++;if(Math.abs(r-g)<=3&&Math.abs(g-bl)<=3)neutral++;
                    }
                }
            }
            if(side<100||front<100||chase<100||changed<100||airOnly<100||neutral<airOnly*.95)
                throw new IllegalStateException("Missing neutral white air: "+changed+" / "+neutral);
            int tail=SceneRenderProbe.render(at(d,origin,.30),"tunnel.png",eye,target,1,OUT,BG);
            int fading=SceneRenderProbe.render(at(d,origin,.52),"air-fading.png",eye,target,1,OUT,BG);
            int gone=SceneRenderProbe.render(at(d,origin,.80),"air-faded.png",eye,target,1,OUT,BG);
            if(tail<100||fading<50||gone!=0)throw new IllegalStateException("Air cohort fade failed: "+tail+" -> "+fading+" -> "+gone);
            double px=Math.floor(mc.player.getX())+.5,pz=Math.floor(mc.player.getZ())+.5;
            Vec3 low=null;MeasuredEffect measuredGround=null;int bestSegments=0;int loaded=0,solid=0;
            report.put("initialClientHeights",Map.of(
                    "motionBlocking",mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING,(int)Math.floor(px),(int)Math.floor(pz)),
                    "motionBlockingNoLeaves",mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,(int)Math.floor(px),(int)Math.floor(pz))));
            // The saved player's column can be water or foliage. Find loaded solid terrain;
            // never fabricate a surface or change world blocks to satisfy this visual check.
            for(int dx=-16;dx<=16&&bestSegments<30;dx+=2)for(int dz=-16;dz<=16&&bestSegments<30;dz+=2){
                int bx=(int)Math.floor(px)+dx,bz=(int)Math.floor(pz)+dz;
                if(!mc.level.hasChunkAt(new BlockPos(bx,mc.level.getMinBuildHeight(),bz)))continue;
                loaded++;
                int h=mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING,bx,bz);
                var bp=new BlockPos(bx,h-1,bz);var state=mc.level.getBlockState(bp);
                if(!state.isSolidRender(mc.level,bp))continue;
                solid++;
                var candidate=new Vec3(bx+.5,h+1.25,bz+.5);var effect=measuredAt(d,candidate,.55);
                int segments=effect.instance().groundCompressionPlayback.validSegments();
                if(segments>bestSegments){low=candidate;measuredGround=effect;bestSegments=segments;}
            }
            if(measuredGround==null)throw new IllegalStateException("No loaded solid near-ground strip around "+px+","+pz+" loaded="+loaded+" solid="+solid);
            var ground=measuredGround.instance();
            var gt=low.add(0,-.5,6);var ge=gt.add(-11,5,2);
            int groundPixels=SceneRenderProbe.render(ground,"ground.png",ge,gt,1,OUT,BG);
            int groundTail=SceneRenderProbe.render(at(d,low,1),"ground-tail.png",ge,gt,1,OUT,BG);
            if(groundPixels<100||groundTail<100)throw new IllegalStateException("Ground effect invisible");
            if(!at(d,low,3).isFinished())throw new IllegalStateException("Ground tail did not finish");
            report.put("effect", id.toString());
            int sphereWakeCaps = sphere.airTunnelPlayback.profile().wakeCount();
            if (sphereWakeCaps != 8) throw new IllegalStateException("Default sphere must have 8 wake caps, got: " + sphereWakeCaps);
            report.put("wakeCaps", sphereWakeCaps);
            report.put("airPixels",changed);report.put("airOnlyPixels",airOnly);report.put("neutralAirPixels",neutral);
            report.put("views",Map.of("side",side,"front",front,"chase",chase,"tunnel",tail,"airFading",fading,"airFaded",gone,"ground",groundPixels,"groundTail",groundTail));
            
            var variantDoc = JsonParser.parseString(json).getAsJsonObject();
            for (var c : variantDoc.getAsJsonArray("components")) {
                var aero = c.getAsJsonObject().getAsJsonObject("aerodynamics");
                var overrides = aero.getAsJsonObject("overrides");
                if (overrides == null) {
                    overrides = new com.google.gson.JsonObject();
                    aero.add("overrides", overrides);
                }
                var tunnelObj = new com.google.gson.JsonObject();
                tunnelObj.addProperty("wake_count", 5);
                tunnelObj.addProperty("sheath_front_ratio", 1.3);
                tunnelObj.addProperty("sheath_rear_ratio", 1.2);
                tunnelObj.addProperty("sheath_radius_scale", 1.1);
                tunnelObj.addProperty("sheath_opacity_scale", 0.7);
                overrides.add("air_tunnel", tunnelObj);
            }
            var variantDef = FlightDocuments.load(variantDoc.toString());
            var variantSphere = at(variantDef, origin, 0.12);
            if (variantSphere.airTunnelPlayback == null || variantSphere.airTunnelPlayback.profile().wakeCount() != 5) {
                throw new IllegalStateException("Variant air tunnel failed to configure 5 wake caps");
            }
            int variantSide = SceneRenderProbe.render(variantSphere, "variant-side.png", eye, target, 1, OUT, BG);
            int variantTail = SceneRenderProbe.render(at(variantDef, origin, 0.30), "variant-tunnel.png", eye, target, 1, OUT, BG);
            report.put("variant", Map.of(
                    "wakeCaps", variantSphere.airTunnelPlayback.profile().wakeCount(),
                    "views", Map.of("side", variantSide, "tunnel", variantTail),
                    "spec", Map.of(
                            "wakeCount", variantSphere.airTunnelPlayback.profile().spec().wakeCount(),
                            "sheathFrontRatio", variantSphere.airTunnelPlayback.profile().spec().sheathFrontRatio(),
                            "sheathRearRatio", variantSphere.airTunnelPlayback.profile().spec().sheathRearRatio(),
                            "sheathRadiusScale", variantSphere.airTunnelPlayback.profile().spec().sheathRadiusScale(),
                            "sheathOpacityScale", variantSphere.airTunnelPlayback.profile().spec().sheathOpacityScale()
                    )
            ));

            // Phase 2 Showcase variants: Compact, Wide, Lingering
            var compactDef = makeVariantDef(json, 8, 0.49/0.42, 0.74/0.42, 1.0, 1.0, 1.4, 1.8, 0.02, 0.25, 0.05, 0.30);
            var compactSphere = at(compactDef, origin, 0.12);
            int compactSide = SceneRenderProbe.render(compactSphere, "variant-compact-side.png", eye, target, 1, OUT, BG);
            int compactTail = SceneRenderProbe.render(at(compactDef, origin, 0.30), "variant-compact-tunnel.png", eye, target, 1, OUT, BG);

            var wideDef = makeVariantDef(json, 8, 0.49/0.42, 0.74/0.42, 1.0, 1.0, 2.0, 3.5, 0.02, 0.60, 0.19, 0.90);
            var wideSphere = at(wideDef, origin, 0.12);
            int wideSide = SceneRenderProbe.render(wideSphere, "variant-wide-side.png", eye, target, 1, OUT, BG);
            int wideTail = SceneRenderProbe.render(at(wideDef, origin, 0.30), "variant-wide-tunnel.png", eye, target, 1, OUT, BG);

            var lingeringDef = makeVariantDef(json, 8, 0.49/0.42, 0.74/0.42, 1.0, 1.0, 2.0, 2.6, 0.02, 0.42, 0.40, 1.40);
            var lingeringSphere = at(lingeringDef, origin, 0.12);
            int lingeringSide = SceneRenderProbe.render(lingeringSphere, "variant-lingering-side.png", eye, target, 1, OUT, BG);
            int lingeringTail = SceneRenderProbe.render(at(lingeringDef, origin, 0.30), "variant-lingering-tunnel.png", eye, target, 1, OUT, BG);

            report.put("variants", Map.of(
                    "compact", Map.of("views", Map.of("side", compactSide, "tunnel", compactTail)),
                    "wide", Map.of("views", Map.of("side", wideSide, "tunnel", wideTail)),
                    "lingering", Map.of("views", Map.of("side", lingeringSide, "tunnel", lingeringTail))
            ));

            var noGroundDef = makeGroundVariantDef(json, false, 1.0, 1.0, 1.0, 2.50);
            var softDef = makeGroundVariantDef(json, true, 0.75, 0.5, 0.6, 1.0);
            var heavyDef = makeGroundVariantDef(json, true, 1.5, 1.8, 1.2, 4.0);
            var longRecoveryDef = makeGroundVariantDef(json, true, 1.0, 1.0, 1.0, 8.0);

            var noGroundMeasured = measuredAt(noGroundDef, low, 0.55);
            var noGroundTailMeasured = measuredAt(noGroundDef, low, 3.0);
            var softMeasured = measuredAt(softDef, low, 0.55);
            var heavyMeasured = measuredAt(heavyDef, low, 0.55);
            var longRecoveryMeasured = measuredAt(longRecoveryDef, low, 3.0);
            var noGroundInstance = noGroundMeasured.instance();
            var softInstance = softMeasured.instance();
            var heavyInstance = heavyMeasured.instance();
            var longRecoveryInstance = longRecoveryMeasured.instance();

            int noGroundPixels = SceneRenderProbe.render(noGroundInstance, "variant-noground.png", ge, gt, 1, OUT, BG);
            int noGroundTailPixels = SceneRenderProbe.render(noGroundTailMeasured.instance(), "variant-noground-tail.png", ge, gt, 1, OUT, BG);
            int softPixels = SceneRenderProbe.render(softInstance, "variant-soft.png", ge, gt, 1, OUT, BG);
            int heavyPixels = SceneRenderProbe.render(heavyInstance, "variant-heavy.png", ge, gt, 1, OUT, BG);
            int longRecoveryPixels = SceneRenderProbe.render(longRecoveryInstance, "variant-longrecovery.png", ge, gt, 1, OUT, BG);
            int softGroundDifference = imageDifferencePixels("variant-soft.png", "variant-noground.png");
            int heavyGroundDifference = imageDifferencePixels("variant-heavy.png", "variant-noground.png");
            int longGroundDifference = imageDifferencePixels("variant-longrecovery.png", "variant-noground-tail.png");
            if(noGroundTailPixels!=0||softGroundDifference==0||heavyGroundDifference==0||longGroundDifference==0)
                throw new IllegalStateException("Ground overlays did not differ from their same-age NoGround references");

            report.put("groundVariants", Map.of(
                    "noGround", groundImageMetadata("variant-noground.png",.55,noGroundPixels,null,null,0),
                    "soft", groundImageMetadata("variant-soft.png",.55,softPixels,"variant-noground.png",.55,softGroundDifference),
                    "heavy", groundImageMetadata("variant-heavy.png",.55,heavyPixels,"variant-noground.png",.55,heavyGroundDifference),
                    "longRecovery", groundImageMetadata("variant-longrecovery.png",3.0,longRecoveryPixels,"variant-noground-tail.png",3.0,longGroundDifference)
            ));

            var groundCases = Map.of(
                    "default",measuredGround,
                    "noGround",noGroundMeasured,
                    "soft",softMeasured,
                    "heavy",heavyMeasured,
                    "longRecovery",longRecoveryMeasured);
            var managerLifecycles = new LinkedHashMap<String,Map<String,Object>>();
            managerLifecycles.put("default",groundManagerLifecycle(d,low,499,measuredGround.samplerCallsAtSetup()));
            managerLifecycles.put("noGround",groundManagerLifecycle(noGroundDef,low,499,noGroundMeasured.samplerCallsAtSetup()));
            managerLifecycles.put("soft",groundManagerLifecycle(softDef,low,499,softMeasured.samplerCallsAtSetup()));
            managerLifecycles.put("heavy",groundManagerLifecycle(heavyDef,low,499,heavyMeasured.samplerCallsAtSetup()));
            managerLifecycles.put("longRecovery",groundManagerLifecycle(longRecoveryDef,low,499,longRecoveryMeasured.samplerCallsAtSetup()));
            var stopControl=groundManagerStopControl(d,low,499);

            exportWakeConfigTelemetry(OUT.resolve("wake-config-telemetry.json"), Map.of(
                    "default", sphere.airTunnelPlayback,
                    "compact", compactSphere.airTunnelPlayback,
                    "wide", wideSphere.airTunnelPlayback,
                    "lingering", lingeringSphere.airTunnelPlayback
            ));

            exportGroundConfigTelemetry(OUT.resolve("ground-config-telemetry.json"), groundCases, managerLifecycles, stopControl, Map.of(
                    "default", groundPixels,
                    "noGround", noGroundPixels,
                    "soft", softPixels,
                    "heavy", heavyPixels,
                    "longRecovery", longRecoveryPixels
            ));
            report.put("captureSettings",Map.of(
                    "seed",499,
                    "resolution","640x480",
                    "origin",origin.toString(),
                    "target",target.toString(),
                    "eye",eye.toString(),
                    "quality",1.0,
                    "ages",Map.of("head",0.12,"tunnel",0.30,"fading",0.52,"faded",0.80,"ground",0.55,"groundTail",1.0)));
            report.put("groundSamplesFromLoadedWorld",true);report.put("offscreenCaptureIncludesWorldTerrain",false);report.put("success",true);
            report.put("validGroundSegments",bestSegments);report.put("groundOrigin",low.toString());
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Sphere probe failed",failure);}
        try{Files.writeString(OUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}
        catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot save sphere probe",failure);}mc.stop();
    }

    private static void exportNumericBaseline(AirTunnelProfile profile, Path file) throws Exception {
        var root = new LinkedHashMap<String, Object>();
        root.put("range", profile.range());
        root.put("speed", profile.speed());
        root.put("radius", profile.radius());
        root.put("flightDuration", profile.flightDuration());
        root.put("fadeStartTime", profile.fadeStartTime());
        root.put("endTime", profile.endTime());

        var sheathPoints = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < AirTunnelProfile.SHEATH_POINT_COUNT; i++) {
            var pt = new LinkedHashMap<String, Object>();
            pt.put("point", i);
            pt.put("offset", profile.sheathOffset(i));
            pt.put("radius", profile.sheathRadius(i));
            pt.put("alpha", profile.sheathAlpha(i));
            sheathPoints.add(pt);
        }
        root.put("sheathPoints", sheathPoints);

        double[] sampleAges = {0.0, 0.02, 0.08, 0.16, 0.30, 0.35, 0.42, 0.69, 0.80};
        var timelineSamples = new ArrayList<Map<String, Object>>();
        int wakeCount = profile.wakeCount();
        for (double t : sampleAges) {
            var sample = new LinkedHashMap<String, Object>();
            sample.put("age", t);
            sample.put("sheathActive", profile.sheathActive(t));
            sample.put("wakeFade", profile.wakeFade(t));

            var wakes = new ArrayList<Map<String, Object>>();
            for (int w = 0; w < wakeCount; w++) {
                double birth = profile.wakeBirthTime(w);
                double dist = profile.wakeDistance(w);
                double age = t - birth;
                boolean active = age >= 0.0;
                double opacity = active ? profile.wakeOpacity(age, t) : 0.0;
                double radius = active ? profile.wakeRadius(age) : 0.0;
                double depth = active ? profile.wakeDepth(age) : 0.0;
                var wakeMap = new LinkedHashMap<String, Object>();
                wakeMap.put("wake", w);
                wakeMap.put("birth", birth);
                wakeMap.put("distance", dist);
                wakeMap.put("age", age);
                wakeMap.put("active", active);
                wakeMap.put("opacity", opacity);
                wakeMap.put("radius", radius);
                wakeMap.put("depth", depth);
                wakes.add(wakeMap);
            }
            sample.put("wakes", wakes);
            timelineSamples.add(sample);
        }
        root.put("timelineSamples", timelineSamples);

        Files.writeString(file, new GsonBuilder().serializeSpecialFloatingPointValues().setPrettyPrinting().create().toJson(root));
    }

    private static Definition makeVariantDef(String json, int wakeCount, double sheathFront, double sheathRear,
                                             double sheathRadScale, double sheathOpScale,
                                             double wakeRadStart, double wakeRadEnd,
                                             double expStart, double expEnd,
                                             double fadeStart, double fadeEnd) {
        var doc = JsonParser.parseString(json).getAsJsonObject();
        for (var c : doc.getAsJsonArray("components")) {
            var aero = c.getAsJsonObject().getAsJsonObject("aerodynamics");
            var overrides = aero.getAsJsonObject("overrides");
            if (overrides == null) {
                overrides = new com.google.gson.JsonObject();
                aero.add("overrides", overrides);
            }
            var tunnelObj = new com.google.gson.JsonObject();
            tunnelObj.addProperty("wake_count", wakeCount);
            tunnelObj.addProperty("sheath_front_ratio", sheathFront);
            tunnelObj.addProperty("sheath_rear_ratio", sheathRear);
            tunnelObj.addProperty("sheath_radius_scale", sheathRadScale);
            tunnelObj.addProperty("sheath_opacity_scale", sheathOpScale);
            tunnelObj.addProperty("wake_radius_start_ratio", wakeRadStart);
            tunnelObj.addProperty("wake_radius_end_ratio", wakeRadEnd);
            tunnelObj.addProperty("wake_expansion_start_seconds", expStart);
            tunnelObj.addProperty("wake_expansion_end_seconds", expEnd);
            tunnelObj.addProperty("wake_fade_start_after_flight_seconds", fadeStart);
            tunnelObj.addProperty("wake_fade_end_after_flight_seconds", fadeEnd);
            overrides.add("air_tunnel", tunnelObj);
        }
        return FlightDocuments.load(doc.toString());
    }

    private static void exportWakeConfigTelemetry(Path file, Map<String, AirTunnelPlayback> cases) throws Exception {
        var renderer = new AirTunnelRenderer();
        var root = new LinkedHashMap<String, Object>();
        for (var entry : cases.entrySet()) {
            String name = entry.getKey();
            var playback = entry.getValue();
            var profile = playback.profile();
            var spec = profile.spec();

            var caseMap = new LinkedHashMap<String, Object>();
            var specMap = new LinkedHashMap<String, Object>();
            specMap.put("wakeCount", spec.wakeCount());
            specMap.put("sheathFrontRatio", spec.sheathFrontRatio());
            specMap.put("sheathRearRatio", spec.sheathRearRatio());
            specMap.put("sheathRadiusScale", spec.sheathRadiusScale());
            specMap.put("sheathOpacityScale", spec.sheathOpacityScale());
            specMap.put("wakeRadiusStartRatio", spec.wakeRadiusStartRatio());
            specMap.put("wakeRadiusEndRatio", spec.wakeRadiusEndRatio());
            specMap.put("wakeExpansionStartSeconds", spec.wakeExpansionStartSeconds());
            specMap.put("wakeExpansionEndSeconds", spec.wakeExpansionEndSeconds());
            specMap.put("wakeFadeStartAfterFlightSeconds", spec.wakeFadeStartAfterFlightSeconds());
            specMap.put("wakeFadeEndAfterFlightSeconds", spec.wakeFadeEndAfterFlightSeconds());
            caseMap.put("spec", specMap);
            caseMap.put("deadlines", Map.of(
                    "flightEndTime", profile.flightEndTime(),
                    "fadeStartTime", profile.fadeStartTime(),
                    "wakeFadeEndTime", profile.wakeFadeEndTime(),
                    "sheathEndTime", profile.sheathEndTime(),
                    "endTime", profile.endTime()
            ));

            double flightEnd = profile.flightEndTime();
            double fadeEnd = spec.wakeFadeEndAfterFlightSeconds();
            double[] ages = {0.12, 0.30, 0.52, 0.80, flightEnd + fadeEnd + 0.05};
            var samples = new ArrayList<Map<String, Object>>();
            for (double t : ages) {
                var s = new LinkedHashMap<String, Object>();
                s.put("age", t);
                s.put("sheathActive", profile.sheathActive(t));
                s.put("wakeFade", profile.wakeFade(t));
                long primCost = renderer.primitiveCost(playback, t, true, true, 28);
                long vertCost = renderer.vertexCost(playback, t, true, true, 28);
                s.put("primitiveCost", primCost);
                s.put("vertexCost", vertCost);

                var bounds = new RenderBounds();
                renderer.accumulateBounds(bounds, playback, t, true, true);
                if (bounds.isEmpty()) {
                    s.put("bounds", Map.of("empty", true));
                } else {
                    s.put("bounds", Map.of(
                            "empty", false,
                            "minX", bounds.minX(), "maxX", bounds.maxX(),
                            "minY", bounds.minY(), "maxY", bounds.maxY(),
                            "minZ", bounds.minZ(), "maxZ", bounds.maxZ()
                    ));
                }

                var wakes = new ArrayList<Map<String, Object>>();
                for (int w = 0; w < profile.wakeCount(); w++) {
                    double capAge = t - profile.wakeBirthTime(w);
                    boolean active = capAge >= 0.0;
                    wakes.add(Map.of(
                            "wake", w,
                            "birthTime", profile.wakeBirthTime(w),
                            "distance", profile.wakeDistance(w),
                            "age", capAge,
                            "active", active,
                            "opacity", active ? profile.wakeOpacity(capAge, t) : 0.0,
                            "radius", active ? profile.wakeRadius(capAge) : 0.0,
                            "depth", active ? profile.wakeDepth(capAge) : 0.0
                    ));
                }
                s.put("wakes", wakes);
                samples.add(s);
            }
            caseMap.put("samples", samples);
            root.put(name, caseMap);
        }
        Files.writeString(file, new GsonBuilder().serializeSpecialFloatingPointValues().setPrettyPrinting().create().toJson(root));
    }

    private static Definition makeGroundVariantDef(String json, boolean enabled, double widthScale,
                                                   double reliefScale, double opacityScale, double recoverySeconds) {
        var doc = JsonParser.parseString(json).getAsJsonObject();
        for (var c : doc.getAsJsonArray("components")) {
            var aero = c.getAsJsonObject().getAsJsonObject("aerodynamics");
            var overrides = aero.getAsJsonObject("overrides");
            if (overrides == null) {
                overrides = new com.google.gson.JsonObject();
                aero.add("overrides", overrides);
            }
            var tunnelObj = overrides.getAsJsonObject("air_tunnel");
            if (tunnelObj == null) {
                tunnelObj = new com.google.gson.JsonObject();
                overrides.add("air_tunnel", tunnelObj);
            }
            var groundObj = new com.google.gson.JsonObject();
            groundObj.addProperty("enabled", enabled);
            groundObj.addProperty("width_scale", widthScale);
            groundObj.addProperty("surface_relief_scale", reliefScale);
            groundObj.addProperty("opacity_scale", opacityScale);
            groundObj.addProperty("recovery_seconds", recoverySeconds);
            tunnelObj.add("ground", groundObj);
        }
        return FlightDocuments.load(doc.toString());
    }

    private static Map<String,Object> groundImageMetadata(String view,double age,int pixels,
                                                          String referenceView,Double referenceAge,int differencePixels) {
        var metadata=new LinkedHashMap<String,Object>();
        metadata.put("view",view);metadata.put("age",age);metadata.put("pixels",pixels);
        if(referenceView!=null){metadata.put("referenceView",referenceView);metadata.put("referenceAge",referenceAge);metadata.put("differencePixels",differencePixels);}
        return metadata;
    }

    private static int imageDifferencePixels(String first,String second)throws Exception {
        var a=ImageIO.read(OUT.resolve(first).toFile());var b=ImageIO.read(OUT.resolve(second).toFile());
        if(a==null||b==null||a.getWidth()!=b.getWidth()||a.getHeight()!=b.getHeight())
            throw new IllegalStateException("Cannot compare ground images "+first+" and "+second);
        int changed=0;
        for(int y=0;y<a.getHeight();y++)for(int x=0;x<a.getWidth();x++){
            int av=a.getRGB(x,y),bv=b.getRGB(x,y);
            int delta=Math.abs(((av>>>16)&255)-((bv>>>16)&255))
                    +Math.abs(((av>>>8)&255)-((bv>>>8)&255))+Math.abs((av&255)-(bv&255));
            if(delta>12)changed++;
        }
        return changed;
    }

    private static Map<String,Object> groundManagerLifecycle(Definition definition,Vec3 origin,long seed,
                                                             long expectedSamplerCalls) {
        var manager=new VdfRuntimeManager(VdfRuntimeManager.MAX_EFFECTS,
                VdfRuntimeManager.MAX_CONFIGURED_PARTICLES,VdfRuntimeManager.MAX_RIBBON_POINTS);
        var instance=manager.playDefinition(definition,origin,new Vec3(0,0,1),Map.of(),seed);
        var playback=instance.groundCompressionPlayback;
        long samplerAtSetup=playback!=null?playback.samplerCallCount():0L;
        if(samplerAtSetup!=expectedSamplerCalls)
            throw new IllegalStateException("Manager ground sampler setup count mismatch: expected="+expectedSamplerCalls+" actual="+samplerAtSetup);
        if(playback!=null&&playback.validSegments()==0)
            throw new IllegalStateException("Manager ground fixture has no valid terrain segments");
        double airEnd=instance.airTunnelPlayback!=null?instance.airTunnelPlayback.endTime():0.0;
        double groundEnd=playback!=null?playback.endTime():0.0;
        double expectedEnd=Math.max(airEnd,groundEnd);
        boolean activeAtStart=manager.activeCount()==1;
        int guard=0;
        while(instance.current.effectTime+1e-9<expectedEnd-.05&&guard++<260)manager.tick(.05);
        double beforePauseAge=instance.current.effectTime;
        boolean activeBeforeDeadline=manager.activeCount()==1&&beforePauseAge<expectedEnd;
        instance.setPaused(true);
        double pausedAge=instance.current.effectTime;
        manager.tick(.05);manager.tick(.05);
        boolean pausedActive=manager.activeCount()==1&&instance.isPaused();
        boolean pausedStable=Math.abs(instance.current.effectTime-pausedAge)<=1e-12;
        instance.setPaused(false);
        boolean activeAfterResume=manager.activeCount()==1&&!instance.isPaused();
        guard=0;
        while(manager.activeCount()>0&&guard++<260)manager.tick(.05);
        double removedAge=instance.current.effectTime;
        boolean removedAfterDeadline=manager.activeCount()==0&&removedAge+1e-9>=expectedEnd;
        boolean finishedAfterRemoval=manager.activeCount()==0&&instance.isFinished();
        long samplerAfterLifecycle=playback!=null?playback.samplerCallCount():0L;
        if(manager.failureCount()!=0||!activeAtStart||!activeBeforeDeadline||!pausedActive||!pausedStable
                ||!activeAfterResume||!removedAfterDeadline||!finishedAfterRemoval
                ||samplerAfterLifecycle!=samplerAtSetup)
            throw new IllegalStateException("Ground manager lifecycle failed; manager active="+manager.activeCount()
                    +" failures="+manager.failureCount()+" deadline="+expectedEnd+" removedAge="+removedAge);
        var lifecycle = new LinkedHashMap<String,Object>();
        lifecycle.put("localManager",true);
        lifecycle.put("activeAtStart",activeAtStart);
        lifecycle.put("activeBeforeDeadline",activeBeforeDeadline);
        lifecycle.put("pausedActive",pausedActive);
        lifecycle.put("pausedEffectTimeStable",pausedStable);
        lifecycle.put("activeAfterResume",activeAfterResume);
        lifecycle.put("removedAfterDeadline",removedAfterDeadline);
        lifecycle.put("effectFinishedAfterRemoval",finishedAfterRemoval);
        lifecycle.put("expectedEndTime",expectedEnd);
        lifecycle.put("beforePauseEffectTime",beforePauseAge);
        lifecycle.put("removedEffectTime",removedAge);
        lifecycle.put("managerFailureCount",manager.failureCount());
        lifecycle.put("samplerCallsAtSetup",samplerAtSetup);
        lifecycle.put("samplerCallsAfterLifecycle",samplerAfterLifecycle);
        return lifecycle;
    }

    private static Map<String,Object> groundManagerStopControl(Definition definition,Vec3 origin,long seed) {
        var manager=new VdfRuntimeManager(VdfRuntimeManager.MAX_EFFECTS,
                VdfRuntimeManager.MAX_CONFIGURED_PARTICLES,VdfRuntimeManager.MAX_RIBBON_POINTS);
        var instance=manager.playDefinition(definition,origin,new Vec3(0,0,1),Map.of(),seed);
        boolean activeBeforeStop=manager.activeCount()==1;
        manager.stopAll();
        boolean removedByStopAll=manager.activeCount()==0;
        boolean finishedAfterStopAll=instance.isFinished();
        if(manager.failureCount()!=0||!activeBeforeStop||!removedByStopAll||!finishedAfterStopAll)
            throw new IllegalStateException("Ground manager Stop control failed");
        return Map.of("activeBeforeStop",activeBeforeStop,"removedByStopAll",removedByStopAll,
                "finishedAfterStopAll",finishedAfterStopAll,"managerFailureCount",manager.failureCount());
    }

    private static Map<String,Object> boundsTelemetry(RenderBounds bounds) {
        if(bounds.isEmpty())return Map.of("empty",true);
        return Map.of("empty",false,"minX",bounds.minX(),"maxX",bounds.maxX(),
                "minY",bounds.minY(),"maxY",bounds.maxY(),"minZ",bounds.minZ(),"maxZ",bounds.maxZ());
    }

    private static final class GroundGeometryCapture implements VertexConsumer {
        private final Vector3f transformed=new Vector3f();
        private int count;private double minX,minY,minZ,maxX,maxY,maxZ;private float minAlpha,maxAlpha;private boolean pendingColor;
        void reset(){count=0;minX=minY=minZ=Double.POSITIVE_INFINITY;maxX=maxY=maxZ=Double.NEGATIVE_INFINITY;
            minAlpha=Float.POSITIVE_INFINITY;maxAlpha=Float.NEGATIVE_INFINITY;pendingColor=false;}
        private void add(float x,float y,float z){
            if(!Float.isFinite(x)||!Float.isFinite(y)||!Float.isFinite(z))throw new IllegalStateException("Nonfinite emitted ground vertex");
            count++;minX=Math.min(minX,x);minY=Math.min(minY,y);minZ=Math.min(minZ,z);
            maxX=Math.max(maxX,x);maxY=Math.max(maxY,y);maxZ=Math.max(maxZ,z);pendingColor=true;
        }
        private void color(float alpha){if(pendingColor){if(!Float.isFinite(alpha))throw new IllegalStateException("Nonfinite ground alpha");
            minAlpha=Math.min(minAlpha,alpha);maxAlpha=Math.max(maxAlpha,alpha);pendingColor=false;}}
        @Override public VertexConsumer addVertex(float x,float y,float z){add(x,y,z);return this;}
        @Override public VertexConsumer addVertex(Matrix4f matrix,float x,float y,float z){
            matrix.transformPosition(x,y,z,transformed);add(transformed.x,transformed.y,transformed.z);return this;
        }
        @Override public VertexConsumer setColor(int red,int green,int blue,int alpha){color(alpha/255.0f);return this;}
        @Override public VertexConsumer setColor(float red,float green,float blue,float alpha){color(alpha);return this;}
        @Override public VertexConsumer setUv(float u,float v){return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
        int count(){return count;}
        Map<String,Object> alphaTelemetry(){return count==0?Map.of("empty",true,"min",0.0,"max",0.0):
                Map.of("empty",false,"min",minAlpha,"max",maxAlpha);}
        Map<String,Object> boundsTelemetry(){return count==0?Map.of("empty",true):Map.of("empty",false,
                "minX",minX,"maxX",maxX,"minY",minY,"maxY",maxY,"minZ",minZ,"maxZ",maxZ);}
    }

    private static void exportGroundConfigTelemetry(Path file, Map<String, MeasuredEffect> cases,
            Map<String,Map<String,Object>> managerLifecycles,Map<String,Object> stopControl,
            Map<String, Integer> pixelCounts) throws Exception {
        var renderer = new GroundCompressionRenderer();
        var capture=new GroundGeometryCapture();var identityView=new Matrix4f();
        var root = new LinkedHashMap<String, Object>();
        for (var entry : cases.entrySet()) {
            String name = entry.getKey();
            var measured=entry.getValue();var instance = measured.instance();
            var pb = instance.groundCompressionPlayback;
            var spec = (pb != null) ? pb.spec()
                    : (instance.airTunnelPlayback != null && instance.airTunnelPlayback.profile().spec() != null
                    ? instance.airTunnelPlayback.profile().spec().ground()
                    : dev.archetype.vfx.core.GroundCompressionSpec.DEFAULT);

            var caseMap = new LinkedHashMap<String, Object>();
            var specMap = new LinkedHashMap<String, Object>();
            specMap.put("enabled", spec.enabled());
            specMap.put("widthScale", spec.widthScale());
            specMap.put("surfaceReliefScale", spec.surfaceReliefScale());
            specMap.put("opacityScale", spec.opacityScale());
            specMap.put("recoverySeconds", spec.recoverySeconds());
            caseMap.put("spec", specMap);
            caseMap.put("width", pb != null ? pb.width() : 0.0);
            caseMap.put("timeScale", pb != null ? pb.timeScale() : 1.0);
            long setupCalls=measured.samplerCallsAtSetup();
            caseMap.put("stationCount",pb!=null?pb.stationCount():0);
            caseMap.put("crossSamples",GroundCompressionPlayback.CROSS_SAMPLES);
            caseMap.put("samplerCallsAtSetup",setupCalls);
            caseMap.put("validSegments", pb != null ? pb.validSegments() : 0);
            double flightEnd = instance.airTunnelPlayback != null ? instance.airTunnelPlayback.flightEndTime() : 0.16;
            double airEnd = instance.airTunnelPlayback != null ? instance.airTunnelPlayback.endTime() : 0.69;
            double groundEnd = pb != null ? pb.endTime() : 0.0;
            double lastValidStationBirth = 0.0;
            if (pb != null) {
                for (int station = 0; station + 1 < pb.stationCount(); station++) {
                    if (pb.validSegment(station)) {
                        lastValidStationBirth = Math.max(lastValidStationBirth, pb.stationBirthTime(station + 1));
                    }
                }
            }
            caseMap.put("lastValidStationBirthTime", lastValidStationBirth);
            caseMap.put("deadlines", Map.of(
                    "flightEndTime", flightEnd,
                    "airEndTime", airEnd,
                    "groundEndTime", groundEnd
            ));

            double[] ages = {0.20, 0.55, 1.0, 3.0, 8.3};
            var samples = new ArrayList<Map<String, Object>>();
            for (double t : ages) {
                var s = new LinkedHashMap<String, Object>();
                s.put("age", t);
                s.put("active", pb != null && pb.keepsAlive(t));
                int cost = renderer.vertexCost(pb, t);
                s.put("vertexCost", cost);

                var bounds = new RenderBounds();
                renderer.accumulateBounds(pb, t, bounds);
                s.put("bounds",boundsTelemetry(bounds));
                capture.reset();
                renderer.render(pb,t,capture,Vec3.ZERO,identityView,1.0f,false);
                s.put("emittedVertices",capture.count());
                s.put("emittedBounds",capture.boundsTelemetry());
                s.put("emittedAlpha",capture.alphaTelemetry());
                if(capture.count()>cost)throw new IllegalStateException("Ground emitted vertices exceeded cost at age "+t+" in "+name);
                samples.add(s);
            }
            long samplerCallsAfterProbe=pb!=null?pb.samplerCallCount():0L;
            caseMap.put("samplerCallsAfterSetup",samplerCallsAfterProbe-setupCalls);
            caseMap.put("samples", samples);
            caseMap.put("pixels", pixelCounts.getOrDefault(name, 0));
            caseMap.put("managerLifecycle",managerLifecycles.get(name));
            root.put(name, caseMap);
        }
        root.put("stopControl",stopControl);
        Files.writeString(file, new GsonBuilder().serializeSpecialFloatingPointValues().setPrettyPrinting().create().toJson(root));
    }
}
