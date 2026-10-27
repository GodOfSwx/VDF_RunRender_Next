package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.math.BigDecimal;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;
import static dev.archetype.vfx.core.definition.VdfCurveDecoder.*;
import static dev.archetype.vfx.core.definition.VdfPresentationDecoder.*;
import static dev.archetype.vfx.core.definition.VdfPathDecoder.*;

/** Decodes components and validates their references, hierarchy and pool budgets. */
final class VdfComponentDecoder {
    private VdfComponentDecoder() {}
    record Decoded(Map<String,Component> components,Map<String,List<String>> repeatedComponents) {}
    private static final int MAX_COMPONENTS=4096,MAX_DRIVERS_PER_COMPONENT=64,MAX_KEYS_PER_DRIVER=4096;
    private static final long MAX_PARTICLE_TRAIL_POINTS=262144;
    private static final double[] ZERO_TIME=new double[3];
    static Decoded decode(JsonObject root,JsonObject executableAuthored,Map<String,Model.Path> paths,Map<String,Geometry> geometries,
                          Map<String,Material> materials,ParameterLayout parameterLayout) {
        var components = new LinkedHashMap<String,Component>();
        var repeatedComponents = new LinkedHashMap<String,List<String>>();
        var repeatDistanceTables = new HashMap<String,double[]>();
        int totalParticleCapacity = 0;
        int enabledAeroCount = 0;
        var componentValues=array(root,"components");
        require(componentValues.size()<=MAX_COMPONENTS,"CORE_COLLECTION_SIZE","components","Too many components");
        for(JsonElement e:componentValues) {
            var c=object(e,"components","id","role","geometry","material","path","activation_seconds","emission","drivers","repeat_along_path","parent","orientation","perspective_policy","fpp_cone_angle","fpp_cone_cosine","fpp_near_clip","offset","scale","rotation","presentation_role","inherit","offset_space","orientation_frame","aerodynamics");
            var emission=object(c.get("emission"),"emission","burst_count","rate_per_second","element_lifetime_seconds","motion","particle_simulation");
            ParticleMotion motion=null;
            if(emission.has("motion")) {
                var m=object(emission.get("motion"),"emission.motion","spawn_shape","dimensions","velocity","velocity_variation","acceleration","drag","seed","particle_type","radial_speed",
                        "initial_rotation_radians","initial_rotation_variation_radians","angular_velocity_radians_per_second","angular_velocity_variation_radians_per_second","spline","surface");
                SpawnShape shape=m.has("spawn_shape")?SpawnShape.valueOf(token(m,"spawn_shape","POINT","SPHERE","BOX","RING","CYLINDER","CONE","DISC","SPLINE","GEOMETRY_SURFACE")):SpawnShape.POINT;
                SplineSpawnSpec splineSpawn=null;
                GeometrySurfaceSpawnSpec surfaceSpawn=null;
                if(m.has("surface")) {
                    require(shape==SpawnShape.GEOMETRY_SURFACE,"CORE_GEOMETRY_SPAWN","emission.motion.surface","Surface controls require GEOMETRY_SURFACE");
                    var surface=object(m.get("surface"),"emission.motion.surface","region","normal_speed","tangent_speed","geometry","density_start","density_end");
                    surfaceSpawn=new GeometrySurfaceSpawnSpec(surface.has("region")?GeometrySurfaceRegion.valueOf(token(surface,"region","SURFACE","INNER_EDGE","OUTER_EDGE","SIDE","CAP_START","CAP_END")):GeometrySurfaceRegion.SURFACE,
                            surface.has("normal_speed")?number(surface,"normal_speed",-4096,4096):0,
                            surface.has("tangent_speed")?number(surface,"tangent_speed",-4096,4096):0,
                            surface.has("geometry")?text(surface,"geometry"):null,
                            surface.has("density_start")?number(surface,"density_start",0,1024):1,
                            surface.has("density_end")?number(surface,"density_end",0,1024):1);
                }
                require((shape==SpawnShape.SPLINE)==m.has("spline"),"CORE_SPLINE_SPAWN","emission.motion.spline","SPLINE spawn requires spline settings; other shapes cannot use them");
                if(shape==SpawnShape.GEOMETRY_SURFACE)
                    require(!m.has("dimensions"),"CORE_GEOMETRY_SPAWN","emission.motion.dimensions","GEOMETRY_SURFACE uses the attached geometry dimensions");
                if(shape==SpawnShape.SPLINE) {
                    require(!m.has("dimensions"),"CORE_SPLINE_SPAWN","emission.motion.dimensions","Spline offsets come from the referenced geometry; dimensions are not used");
                    var s=object(m.get("spline"),"emission.motion.spline","geometry","sampling","strata","jitter","section","radius","inner_radius","tangent_speed","follow","radius_profile","surface_distribution");
                    String source=text(s,"geometry");ref(geometries,source,"emission.motion.spline.geometry");
                    require(geometries.get(source).spec() instanceof SplineMeshGeometry,"CORE_SPLINE_SPAWN","emission.motion.spline.geometry","Source geometry must be SPLINE_MESH");
                    var sampling=s.has("sampling")?SplineSpawnSampling.valueOf(token(s,"sampling","RANDOM","STRATIFIED")):SplineSpawnSampling.RANDOM;
                    require(sampling==SplineSpawnSampling.STRATIFIED || !s.has("strata")&&!s.has("jitter"),"CORE_SPLINE_SPAWN","emission.motion.spline","strata and jitter require STRATIFIED sampling");
                    var section=s.has("section")?SplineSpawnSection.valueOf(token(s,"section","CENTERLINE","RING","DISC","MESH_SURFACE")):SplineSpawnSection.CENTERLINE;
                    require(section!=SplineSpawnSection.CENTERLINE && section!=SplineSpawnSection.MESH_SURFACE || !s.has("radius")&&!s.has("inner_radius")&&!s.has("radius_profile"),"CORE_SPLINE_SPAWN","emission.motion.spline","Radius settings require RING or DISC");
                    require(section==SplineSpawnSection.DISC || !s.has("inner_radius"),"CORE_SPLINE_SPAWN","emission.motion.spline.inner_radius","inner_radius requires DISC");
                    require(section==SplineSpawnSection.CENTERLINE || section==SplineSpawnSection.MESH_SURFACE || s.has("radius"),"CORE_SPLINE_SPAWN","emission.motion.spline.radius","RING and DISC require radius");
                    require(section==SplineSpawnSection.MESH_SURFACE || !s.has("surface_distribution"),"CORE_SPLINE_SPAWN","emission.motion.spline.surface_distribution","Surface distribution requires MESH_SURFACE");
                    if(section==SplineSpawnSection.MESH_SURFACE)SplineMeshSection.validateSurfaceSource((SplineMeshGeometry)geometries.get(source).spec());
                    SplineFollowSpec follow=null;
                    if(s.has("follow")) {
                        var f=object(s.get("follow"),"emission.motion.spline.follow","cycles_per_second","units_per_second","end_mode","orbit_degrees_per_second","orbit_phase_degrees","angle_spread_degrees","turns_along_spline","turns_per_unit");
                        require(f.has("cycles_per_second")!=f.has("units_per_second"),"CORE_SPLINE_FOLLOW","emission.motion.spline.follow","Specify exactly one of cycles_per_second or units_per_second");
                        require(section!=SplineSpawnSection.CENTERLINE || !f.has("orbit_degrees_per_second")&&!f.has("orbit_phase_degrees")&&!f.has("angle_spread_degrees")&&!f.has("turns_along_spline")&&!f.has("turns_per_unit"),
                                "CORE_SPLINE_FOLLOW","emission.motion.spline.follow","Orbit settings require RING or DISC");
                        follow=new SplineFollowSpec(f.has("cycles_per_second")?number(f,"cycles_per_second",-64,64):0,f.has("end_mode")?SplineFollowEnd.valueOf(token(f,"end_mode","CLAMP","LOOP","PING_PONG")):SplineFollowEnd.CLAMP,
                                f.has("orbit_degrees_per_second")?number(f,"orbit_degrees_per_second",-23040,23040):0,
                                f.has("orbit_phase_degrees")?number(f,"orbit_phase_degrees",-360000,360000):0,
                                f.has("angle_spread_degrees")?number(f,"angle_spread_degrees",0,360):360,
                                f.has("turns_along_spline")?number(f,"turns_along_spline",-64,64):0,
                                f.has("turns_per_unit")?number(f,"turns_per_unit",-64,64):0,
                                f.has("units_per_second")?number(f,"units_per_second",-4096,4096):null);
                    }
                    List<ScalarKey> radiusProfile=List.of();
                    if(s.has("radius_profile")) {
                        var keys=array(s,"radius_profile");
                        require(keys.size()>=2&&keys.size()<=64,"CORE_SPLINE_SPAWN","emission.motion.spline.radius_profile","Profile requires 2 to 64 keys");
                        radiusProfile=scalarKeys(keys,0,1);
                    }
                    splineSpawn=new SplineSpawnSpec(source,sampling,s.has("strata")?(int)integer(s,"strata",1,4096):64,s.has("jitter")?number(s,"jitter",0,1):1,
                            section,s.has("radius")?number(s,"radius",0,100):0,s.has("inner_radius")?number(s,"inner_radius",0,100):0,
                            s.has("tangent_speed")?number(s,"tangent_speed",-4096,4096):0,follow,radiusProfile,s.has("surface_distribution")?SplineSurfaceDistribution.valueOf(token(s,"surface_distribution","UV","AREA")):SplineSurfaceDistribution.UV);
                }
                VectorProgram dimensionsProgram = shape==SpawnShape.SPLINE||shape==SpawnShape.GEOMETRY_SURFACE?VectorProgram.constant(Vec3.ZERO):ExpressionCompiler.compileVector(m.get("dimensions"), parameterLayout, false);
                VectorProgram velocityProgram = (shape==SpawnShape.SPLINE||shape==SpawnShape.GEOMETRY_SURFACE)&&!m.has("velocity")
                        ?VectorProgram.constant(Vec3.ZERO):ExpressionCompiler.compileVector(m.get("velocity"), parameterLayout, false);
                VectorProgram accelerationProgram = (shape==SpawnShape.SPLINE||shape==SpawnShape.GEOMETRY_SURFACE)&&!m.has("acceleration")
                        ?VectorProgram.constant(Vec3.ZERO):ExpressionCompiler.compileVector(m.get("acceleration"), parameterLayout, false);
                double[] motionStack = new double[64];
                double[] dimScratch = new double[3];
                ExpressionEvaluator.evaluateVector(dimensionsProgram, parameterLayout.defaultValues(), ZERO_TIME, motionStack, dimScratch);
                require(dimScratch[0]>=0&&dimScratch[1]>=0&&dimScratch[2]>=0,"CORE_EMITTER_RANGE","emission.motion.dimensions","Dimensions cannot be negative");
                Vec3 dimensions = new Vec3(dimScratch[0], dimScratch[1], dimScratch[2]);
                double[] velocityScratch = new double[3];
                ExpressionEvaluator.evaluateVector(velocityProgram, parameterLayout.defaultValues(), ZERO_TIME, motionStack, velocityScratch);
                Vec3 velocity=new Vec3(velocityScratch[0],velocityScratch[1],velocityScratch[2]);
                Vec3 variation=m.has("velocity_variation")?vec(m.get("velocity_variation")):Vec3.ZERO;
                double[] accelerationScratch = new double[3];
                ExpressionEvaluator.evaluateVector(accelerationProgram, parameterLayout.defaultValues(), ZERO_TIME, motionStack, accelerationScratch);
                Vec3 acceleration=new Vec3(accelerationScratch[0],accelerationScratch[1],accelerationScratch[2]);
                for(double value:velocityScratch)require(Double.isFinite(value)&&Math.abs(value)<=4096,"CORE_PARTICLE_MOTION","emission.motion.velocity","Velocity values must be finite and within [-4096, 4096]");
                for(double value:accelerationScratch)require(Double.isFinite(value)&&Math.abs(value)<=4096,"CORE_PARTICLE_MOTION","emission.motion.acceleration","Acceleration values must be finite and within [-4096, 4096]");
                require(variation.x()>=0&&variation.y()>=0&&variation.z()>=0,"CORE_EMITTER_RANGE","emission.motion.velocity_variation","Velocity variation cannot be negative");
                ScalarProgram dragProgram = ExpressionCompiler.compileScalarProperty(m.get("drag"), parameterLayout, 0.0, false);
                double drag = ExpressionEvaluator.evaluate(dragProgram, parameterLayout.defaultValues(), ZERO_TIME, motionStack);
                require(drag >= 0.0 && drag <= 1.0 && Double.isFinite(drag), "CORE_RANGE", "emission.motion.drag", "Drag must be in [0, 1]");
                long seed=m.has("seed")?integer(m,"seed",0,0xffffffffL):0;
                String particleType=m.has("particle_type")?text(m,"particle_type"):Model.DEFAULT_PARTICLE_TYPE_ID;
                double radialSpeed=m.has("radial_speed")?number(m,"radial_speed",-64.0,64.0):0.0;
                double initialRotation=m.has("initial_rotation_radians")?number(m,"initial_rotation_radians",-1_000_000.0,1_000_000.0):0.0;
                double initialRotationVariation=m.has("initial_rotation_variation_radians")?number(m,"initial_rotation_variation_radians",0.0,Math.PI*2):0.0;
                double angularVelocity=m.has("angular_velocity_radians_per_second")?number(m,"angular_velocity_radians_per_second",-1000.0,1000.0):0.0;
                double angularVelocityVariation=m.has("angular_velocity_variation_radians_per_second")?number(m,"angular_velocity_variation_radians_per_second",0.0,1000.0):0.0;
                motion=new ParticleMotion(shape,dimensions,velocity,variation,acceleration,drag,seed,particleType,dimensionsProgram,dragProgram,
                        radialSpeed,initialRotation,initialRotationVariation,angularVelocity,angularVelocityVariation,velocityProgram,accelerationProgram,splineSpawn,surfaceSpawn);
            }
            double[] scratchVec = new double[3];
            double[] evalStack = new double[64];

            ScalarProgram rateProgram = ExpressionCompiler.compileScalarProperty(emission.get("rate_per_second"), parameterLayout, 0.0, false);
            ScalarProgram lifetimeProgram = ExpressionCompiler.compileScalarProperty(emission.get("element_lifetime_seconds"), parameterLayout, 0.0, false);
            double rate = ExpressionEvaluator.evaluate(rateProgram, parameterLayout.defaultValues(), ZERO_TIME, evalStack);
            double lifetime = ExpressionEvaluator.evaluate(lifetimeProgram, parameterLayout.defaultValues(), ZERO_TIME, evalStack);
            require(rate >= 0, "CORE_RANGE", "emission.rate_per_second", "Rate cannot be negative");
            require(lifetime >= 0, "CORE_RANGE", "emission.element_lifetime_seconds", "Lifetime cannot be negative");
            ParticleSimulationSpec particleSimulation = null;
            if (emission.has("particle_simulation")) {
                var ps = object(emission.get("particle_simulation"), "emission.particle_simulation", "capacity", "overflow", "size_over_life", "opacity_over_life", "color_over_life", "particle_lifetime_seconds", "particle_lifetime_variation", "sub_emitters", "collision_response", "flipbook", "trail", "simulation_space", "inherit_emitter_velocity", "force_fields", "fluid");
                require(motion != null, "CORE_PARTICLE_SIMULATION", "emission.particle_simulation", "Particle simulation requires emission.motion");
                var overflow = ps.has("overflow")
                        ? ParticleOverflowPolicy.valueOf(token(ps, "overflow", "DROP_NEWEST", "DROP_OLDEST"))
                        : ParticleOverflowPolicy.DROP_OLDEST;
                var sizeCurve = ps.has("size_over_life") ? parseScalarCurve(ps.get("size_over_life"), "emission.particle_simulation.size_over_life") : ScalarCurve.constant(1.0);
                var opacityCurve = ps.has("opacity_over_life") ? parseScalarCurve(ps.get("opacity_over_life"), "emission.particle_simulation.opacity_over_life") : ScalarCurve.constant(1.0);
                var colorCurve = ps.has("color_over_life") ? parseColorGradient(ps.get("color_over_life"), "emission.particle_simulation.color_over_life") : ColorGradient.constant(1, 1, 1, 1);
                for (var key : sizeCurve.keyframes()) require(key.value() >= 0 && key.value() <= 64, "CORE_PARTICLE_APPEARANCE", "emission.particle_simulation.size_over_life", "Size values must be within [0, 64]");
                for (var key : opacityCurve.keyframes()) require(key.value() >= 0 && key.value() <= 1, "CORE_PARTICLE_APPEARANCE", "emission.particle_simulation.opacity_over_life", "Opacity values must be within [0, 1]");
                double particleLifetime = ps.has("particle_lifetime_seconds") ? number(ps, "particle_lifetime_seconds", 0, 3600) : -1;
                double particleLifetimeVariation = ps.has("particle_lifetime_variation") ? number(ps, "particle_lifetime_variation", 0, 1) : 0.0;
                ParticleSubEmitters subEmitters=ParticleSubEmitters.NONE;
                if(ps.has("sub_emitters")) {
                    var subs=object(ps.get("sub_emitters"),"emission.particle_simulation.sub_emitters","on_birth","on_death","on_collision","on_speed_below","on_distance_step");
                    String speedEvent=null,distanceEvent=null;double speedThreshold=0,distanceStep=0;
                    if(subs.has("on_speed_below")) {
                        var trigger=object(subs.get("on_speed_below"),"emission.particle_simulation.sub_emitters.on_speed_below","id","threshold");
                        speedEvent=text(trigger,"id");speedThreshold=number(trigger,"threshold",0,4096);
                    }
                    if(subs.has("on_distance_step")) {
                        var trigger=object(subs.get("on_distance_step"),"emission.particle_simulation.sub_emitters.on_distance_step","id","distance");
                        distanceEvent=text(trigger,"id");distanceStep=number(trigger,"distance",0.000001,4096);
                    }
                    subEmitters=new ParticleSubEmitters(subs.has("on_birth")?text(subs,"on_birth"):null,
                            subs.has("on_death")?text(subs,"on_death"):null,
                            subs.has("on_collision")?text(subs,"on_collision"):null,
                            speedEvent,speedThreshold,distanceEvent,distanceStep);
                }
                ParticleCollisionResponse collisionResponse=ParticleCollisionResponse.NONE;
                if(ps.has("collision_response")) {
                    var response=object(ps.get("collision_response"),"emission.particle_simulation.collision_response","mode","restitution","friction");
                    var mode=ParticleCollisionMode.valueOf(token(response,"mode","NONE","BOUNCE","SLIDE"));
                    double restitution=response.has("restitution")?number(response,"restitution",0,1):1.0;
                    double friction=response.has("friction")?number(response,"friction",0,1):0.0;
                    collisionResponse=new ParticleCollisionResponse(mode,restitution,friction);
                }
                ParticleFlipbookSpec particleFlipbook=null;
                if(ps.has("flipbook")) {
                    var flipbook=object(ps.get("flipbook"),"emission.particle_simulation.flipbook","mode","random_start");
                    var mode=ParticleFlipbookMode.valueOf(token(flipbook,"mode","LOOP","HOLD_LAST"));
                    particleFlipbook=new ParticleFlipbookSpec(mode,flipbook.has("random_start")&&bool(flipbook,"random_start"));
                }
                ParticleTrailSpec particleTrail=null;
                if(ps.has("trail")) {
                    var trail=object(ps.get("trail"),"emission.particle_simulation.trail","lifetime_seconds","sample_spacing_seconds","max_points","width_over_life","color_over_life");
                    double trailLifetime=trail.has("lifetime_seconds")?number(trail,"lifetime_seconds",0.001,3600):0.8;
                    double sampleSpacing=trail.has("sample_spacing_seconds")?number(trail,"sample_spacing_seconds",0.001,3600):0.05;
                    int maxPoints=(int)(trail.has("max_points")?integer(trail,"max_points",2,128):32);
                    var widthCurve=trail.has("width_over_life")?parseScalarCurve(trail.get("width_over_life"),"emission.particle_simulation.trail.width_over_life"):ScalarCurve.constant(1.0);
                    var trailColor=trail.has("color_over_life")?parseColorGradient(trail.get("color_over_life"),"emission.particle_simulation.trail.color_over_life"):ColorGradient.constant(1,1,1,1);
                    for(var key:widthCurve.keyframes()) require(key.value()>=0&&key.value()<=64,"CORE_PARTICLE_TRAIL","emission.particle_simulation.trail.width_over_life","Trail widths must be within [0, 64]");
                    particleTrail=new ParticleTrailSpec(trailLifetime,sampleSpacing,maxPoints,widthCurve,trailColor);
                }
                ParticleSimulationSpace simulationSpace=ps.has("simulation_space")
                        ?ParticleSimulationSpace.valueOf(token(ps,"simulation_space","WORLD","LOCAL")):ParticleSimulationSpace.WORLD;
                boolean inheritEmitterVelocity=ps.has("inherit_emitter_velocity")&&bool(ps,"inherit_emitter_velocity");
                var forceFields=ForceFieldDecoder.parse(ps,"emission.particle_simulation.force_fields",ForceFieldDecoder.Policy.PARTICLE);
                SphFluidSpec fluid = ps.has("fluid") ? SphFluidSpec.parse(ps.get("fluid")) : null;
                particleSimulation = new ParticleSimulationSpec((int) integer(ps, "capacity", 1, 4096), overflow, sizeCurve, opacityCurve, colorCurve,
                        particleLifetime, particleLifetimeVariation, subEmitters, collisionResponse, particleFlipbook, particleTrail,
                        simulationSpace,inheritEmitterVelocity,forceFields, fluid);
                totalParticleCapacity += particleSimulation.capacity();
                require(totalParticleCapacity <= 32768, "CORE_PARTICLE_CAPACITY",
                        "components." + text(c, "id") + ".emission.particle_simulation.capacity",
                        "Total simulated particle capacity cannot exceed 32768");
            }
            var em = new Emission(integer(emission,"burst_count",0,Integer.MAX_VALUE), rate, lifetime, motion, rateProgram, lifetimeProgram, particleSimulation);

            double activation=c.has("activation_seconds")?nonnegative(c,"activation_seconds"):0.0;
            require(Double.isFinite(activation+em.elementLifetimeSeconds()),"CORE_RANGE","activation_seconds","Component end time overflow");
            double particleTail=particleSimulation==null?0.0:particleSimulation.particleLifetimeSeconds()>=0
                    ?particleSimulation.particleLifetimeSeconds():em.elementLifetimeSeconds();
            if (particleSimulation != null) particleTail *= 1.0 + particleSimulation.particleLifetimeVariation();
            double trailTail=particleSimulation==null||particleSimulation.trail()==null?0.0:particleSimulation.trail().lifetimeSeconds();
            require(Double.isFinite(activation+em.elementLifetimeSeconds()+particleTail+trailTail),"CORE_RANGE","activation_seconds","Particle completion horizon overflow");
            var drivers=new ArrayList<Driver>(); var properties=new HashSet<String>();
            var driverValues=array(c,"drivers");
            require(driverValues.size()<=MAX_DRIVERS_PER_COMPONENT,"CORE_COLLECTION_SIZE","drivers","Too many drivers on component");
            for(int driverIndex=0;driverIndex<driverValues.size();driverIndex++) {
                JsonElement entry=driverValues.get(driverIndex);
                var d=object(entry,"drivers","property","clock","interpolation","keys","keyframes","scalar_keys","vec3_keys");
                String property=token(d,"property","transform.scale","transform.rotation","transform.position","material.opacity","material.dissolve","material.color","material.emission","emission.rate");
                require(properties.add(property),"CORE_DUPLICATE_DRIVER","drivers",property);
                boolean vector=property.equals("transform.scale")||property.equals("transform.rotation")||property.equals("transform.position")||property.equals("material.color");
                boolean hasScalarKeys=d.has("scalar_keys"),hasVectorKeys=d.has("vec3_keys");
                boolean hasKeys=d.has("keys"),hasKeyframes=d.has("keyframes");
                require((hasScalarKeys?1:0)+(hasVectorKeys?1:0)+(hasKeys?1:0)+(hasKeyframes?1:0)==1,
                        "CORE_DRIVER_KEYS","drivers","A driver requires exactly one keys, keyframes, scalar_keys or vec3_keys array");
                require(!(hasScalarKeys&&vector)&&!(hasVectorKeys&&!vector),
                        "CORE_DRIVER_KEYS","drivers","Driver key type does not match its property");
                String collection=hasScalarKeys?"scalar_keys":hasVectorKeys?"vec3_keys":hasKeys?"keys":"keyframes";
                JsonArray authoredKeys=array(d,collection);
                require(authoredKeys.size()<=MAX_KEYS_PER_DRIVER,"CORE_COLLECTION_SIZE",collection,"Too many driver keys");
                String driverPath="components."+text(c,"id")+".drivers["+driverIndex+"]";
                Interpolation interpolation=d.has("interpolation")
                        ?Interpolation.valueOf(token(d,"interpolation","LINEAR","CONSTANT","EASE_IN","EASE_OUT","EASE_IN_OUT","SMOOTH_STEP"))
                        :Interpolation.LINEAR;
                Clock clock=d.has("clock")
                        ?Clock.valueOf(token(d,"clock","EFFECT_TIME","PHASE_TIME","ELEMENT_AGE"))
                        :Clock.PHASE_TIME;
                List<ScalarKey> scalar=List.of();
                List<VectorKey> vectors=List.of();
                if(vector) {
                    ParsedCurveSpec<Vec3> parsed=parseCurveKeyArray(authoredKeys,driverPath+"."+collection,
                            "CORE_CURVE",1,MAX_KEYS_PER_DRIVER,-Double.MAX_VALUE,Double.MAX_VALUE,
                            false,true,true,interpolation,(value,valuePath)->vec(value));
                    vectors=parsed.keys().stream().map(key->new VectorKey(key.time(),key.value())).toList();
                    for(VectorKey key:vectors) {
                        Vec3 value=key.value();
                        if(property.equals("transform.scale"))require(value.x()>=0&&value.y()>=0&&value.z()>=0,
                                "CORE_DRIVER_RANGE",driverPath+"."+collection,"Scale cannot be negative");
                        if(property.equals("material.color"))require(value.x()>=0&&value.x()<=1&&value.y()>=0&&value.y()<=1&&value.z()>=0&&value.z()<=1,
                                "CORE_DRIVER_RANGE",driverPath+"."+collection,"Color channels must be in [0, 1]");
                    }
                } else {
                    double maximum=property.equals("emission.rate")||property.equals("material.emission")?Double.MAX_VALUE:1.0;
                    scalar=parseCurveKeyArray(authoredKeys,driverPath+"."+collection,"CORE_CURVE",
                            1,MAX_KEYS_PER_DRIVER,-Double.MAX_VALUE,Double.MAX_VALUE,false,true,
                            true,interpolation,
                            (value,valuePath)->numeric(value,valuePath,0.0,maximum)).keys().stream()
                            .map(key->new ScalarKey(key.time(),key.value())).toList();
                }
                drivers.add(new Driver(property,clock,interpolation,scalar,vectors));
            }
            String id=text(c,"id"),path=c.has("path")&&!c.get("path").isJsonNull()?text(c,"path"):null,geometry=text(c,"geometry"),material=text(c,"material");
            if(path!=null) ref(paths,path,"components."+id+".path"); ref(geometries,geometry,"components."+id+".geometry"); ref(materials,material,"components."+id+".material");
            SphFluidSpec fluidSpec=em.particleSimulation()==null?null:em.particleSimulation().fluid();
            if(fluidSpec==null&&geometries.get(geometry).spec() instanceof Model.GpuParticleGeometry pg)fluidSpec=pg.fluid();
            if(fluidSpec!=null&&fluidSpec.impactSplash()!=null&&fluidSpec.impactSplash().strength()>0.0) {
                boolean collisionResponse=em.particleSimulation()!=null
                        &&(em.particleSimulation().collisionResponse().mode()==ParticleCollisionMode.BOUNCE
                        ||em.particleSimulation().collisionResponse().mode()==ParticleCollisionMode.SLIDE);
                require(collisionResponse,"CORE_FLUID_IMPACT_SPLASH","components."+id+".emission.particle_simulation.collision_response",
                        "Enabled fluid impact_splash requires a component particle simulation with BOUNCE or SLIDE collision response");
            }
            String surfaceGeometry=em.motion()!=null&&em.motion().surface()!=null&&em.motion().surface().geometry()!=null?em.motion().surface().geometry():geometry;
            if(em.motion()!=null&&em.motion().spawnShape()==SpawnShape.GEOMETRY_SURFACE) {
                ref(geometries,surfaceGeometry,"components."+id+".emission.motion.surface.geometry");
                var source=geometries.get(surfaceGeometry).spec();
                require(GeometrySurfaceSpawnSampler.isSupported(source)||source instanceof CustomMeshGeometry||source instanceof SdfMeshGeometry,
                        "CORE_GEOMETRY_SPAWN","components."+id+".emission.motion.spawn_shape","Supported analytic geometry or immutable custom/SDF mesh snapshot required");
                require(GeometrySurfaceSpawnSampler.isSupported(source)||em.motion().surface()!=null,
                        "CORE_GEOMETRY_SPAWN","components."+id+".emission.motion.surface","Mesh surface spawning requires explicit surface controls and a bound snapshot provider");
            }
            if(em.motion()!=null&&em.motion().surface()!=null) {
                require(em.particleSimulation()!=null,"CORE_GEOMETRY_SPAWN","emission.motion.surface","Surface frames require Core particle simulation");
                var source=geometries.get(surfaceGeometry).spec();
                boolean mesh=source instanceof CustomMeshGeometry||source instanceof SdfMeshGeometry;
                var surface=em.motion().surface();
                require(mesh?surface.region()==GeometrySurfaceRegion.SURFACE&&surface.densityStart()==1&&surface.densityEnd()==1:
                                GeometrySurfaceFrameSampler.supportsRegion(source,surface.region()),
                        "CORE_GEOMETRY_SPAWN","emission.motion.surface.region","This geometry does not support the requested surface region");
                if(mesh&&source instanceof SdfMeshGeometry sdf)require(!sdf.hasAnimatedDeformation(),
                        "CORE_GEOMETRY_SPAWN","emission.motion.surface.geometry","Animated SDF requires a matching dynamic surface provider, not a static snapshot");
            }
            if(geometries.get(geometry).spec() instanceof SplineMeshGeometry spline && spline.hasMetricTexture()) {
                var materialSpec=materials.get(material).spec();
                require(materialSpec!=null && materialSpec.surface()!=null && materialSpec.surface().uv().projection()==UvProjection.UV,
                        "CORE_SPLINE_MESH","components."+id+".material","Metric spline texture requires a surface material with UV projection");
            }
            if (em.particleSimulation() != null && geometries.get(geometry).spec() instanceof Model.GpuParticleGeometry pg && (pg.fluid() != null||pg.boids()!=null||pg.flowField()!=null))
                throw new CoreException("CORE_FLUID", "components."+id+".emission.particle_simulation",
                        "GPU fluid, boids or flow geometry cannot also use emission.particle_simulation; their solvers own the geometry pool");
            if(em.particleSimulation()!=null&&em.particleSimulation().flipbook()!=null) {
                var materialSpec=materials.get(material).spec();
                require(materialSpec!=null&&materialSpec.surface()!=null&&materialSpec.surface().flipbook()!=null,
                        "CORE_PARTICLE_FLIPBOOK","components."+id+".emission.particle_simulation.flipbook",
                        "Per-particle flipbook playback requires a material surface flipbook atlas");
            }
            String role=token(c,"role","CORE","SECONDARY","DECORATIVE");
            PresentationRole presentationRole = c.has("presentation_role")
                    ? PresentationRole.valueOf(token(c, "presentation_role", "DEFAULT", "ENTITY_MANTLE"))
                    : PresentationRole.DEFAULT;
            String parent=c.has("parent")?text(c,"parent"):null;
            var inherit=EnumSet.of(TransformChannel.POSITION);
            if(c.has("inherit")) {
                inherit.clear();
                for(String channel:strings(array(c,"inherit"),"components."+id+".inherit")) {
                    require(Set.of("POSITION","ROTATION","SCALE").contains(channel),"CORE_TOKEN","components."+id+".inherit","Expected POSITION, ROTATION or SCALE");
                    inherit.add(TransformChannel.valueOf(channel));
                }
                require(inherit.contains(TransformChannel.POSITION),"CORE_PARENT_INHERIT","components."+id+".inherit","Parent inheritance must include POSITION");
            }
            OffsetSpace offsetSpace=c.has("offset_space")?OffsetSpace.valueOf(token(c,"offset_space","WORLD","PARENT")):OffsetSpace.WORLD;
            require(offsetSpace!=OffsetSpace.PARENT||parent!=null,"CORE_PARENT_OFFSET","components."+id+".offset_space","PARENT offset space requires a parent");
            OrientationMode orientation=c.has("orientation")?OrientationMode.valueOf(token(c,"orientation","FIXED","PATH_TANGENT","PATH_FRAME","SURFACE_NORMAL")):OrientationMode.FIXED;
            OrientationFrame orientationFrame=null;
            if(c.has("orientation_frame")) {
                var frame=object(c.get("orientation_frame"),"components."+id+".orientation_frame","space","plane_normal","normal_axis");
                Space frameSpace=frame.has("space")?Space.valueOf(token(frame,"space","WORLD","LOCAL","PARENT_ATTACHMENT")):null;
                orientationFrame=new OrientationFrame(frameSpace,frame.has("plane_normal")?vec(frame.get("plane_normal")):null,
                        frame.has("normal_axis")?token(frame,"normal_axis","X","Y","Z"):"Y");
            }
            require((orientation!=OrientationMode.PATH_TANGENT&&orientation!=OrientationMode.PATH_FRAME)||path!=null,
                    "CORE_ORIENTATION","components."+id+".orientation",orientation+" requires a path");
            if(geometries.get(geometry).spec() instanceof DistortionWaveGeometry wave
                    && wave.solver() instanceof DistortionSolverSpec.Mach && path!=null)
                require(orientation==OrientationMode.PATH_TANGENT||orientation==OrientationMode.PATH_FRAME,
                        "CORE_ORIENTATION","components."+id+".orientation","Mach path motion requires PATH_TANGENT or PATH_FRAME");
            PerspectivePolicy perspectivePolicy = c.has("perspective_policy")
                    ? PerspectivePolicy.valueOf(token(c, "perspective_policy", "ALL", "FIRST_PERSON_ONLY", "THIRD_PERSON_ONLY", "FPP_CONE_CULL"))
                    : PerspectivePolicy.ALL;
            require(!(c.has("fpp_cone_cosine") && c.has("fpp_cone_angle")), "CORE_CONFLICT", "components."+id, "Cannot specify both fpp_cone_cosine and fpp_cone_angle");
            double fppConeCosine = 0.40;
            if (c.has("fpp_cone_cosine")) {
                fppConeCosine = number(c, "fpp_cone_cosine", -1.0, 1.0);
            } else if (c.has("fpp_cone_angle")) {
                double angle = number(c, "fpp_cone_angle", 0.0, Math.PI);
                fppConeCosine = Math.cos(angle);
            }
            double fppNearClip = c.has("fpp_near_clip") ? number(c, "fpp_near_clip", 0.0, 10.0) : 0.70;

            VectorProgram offsetProgram = ExpressionCompiler.compileOffsetProperty(c.get("offset"), parameterLayout, true);
            VectorProgram scaleProgram = ExpressionCompiler.compileScaleProperty(c.get("scale"), parameterLayout, true);
            VectorProgram rotationProgram = ExpressionCompiler.compileRotationProperty(c.get("rotation"), parameterLayout, true);

            ExpressionEvaluator.evaluateVector(offsetProgram, parameterLayout.defaultValues(), ZERO_TIME, evalStack, scratchVec);
            Vec3 staticOffset = new Vec3(scratchVec[0], scratchVec[1], scratchVec[2]);

            ExpressionEvaluator.evaluateVector(scaleProgram, parameterLayout.defaultValues(), ZERO_TIME, evalStack, scratchVec);
            Vec3 staticScale = new Vec3(scratchVec[0], scratchVec[1], scratchVec[2]);
            if(em.motion()!=null&&em.motion().surface()!=null&&!GeometrySurfaceSpawnSampler.isSupported(geometries.get(surfaceGeometry).spec())){
                require(parent==null&&scaleProgram.isConstant()&&drivers.stream().noneMatch(d->d.property().equals("transform.scale")||d.property().startsWith("geometry.")),
                        "CORE_GEOMETRY_SPAWN","components."+id,"Mesh surface snapshots require fixed scale, no parent, and no geometry drivers");
                require(staticScale.x()>0&&staticScale.y()>0&&staticScale.z()>0,
                        "CORE_GEOMETRY_SPAWN","components."+id+".scale","Positive mesh snapshot scale required");
            }
            require(staticScale.x() >= 0 && staticScale.y() >= 0 && staticScale.z() >= 0, "CORE_RANGE", "components." + id + ".scale", "Scale cannot be negative");

            ExpressionEvaluator.evaluateVector(rotationProgram, parameterLayout.defaultValues(), ZERO_TIME, evalStack, scratchVec);
            Vec3 staticRotation = new Vec3(scratchVec[0], scratchVec[1], scratchVec[2]);

            AerodynamicsSpec aeroSpec = AerodynamicsSpec.DISABLED;
            if (c.has("aerodynamics")) {
                var aeroObj = object(c.get("aerodynamics"), "components." + id + ".aerodynamics",
                        "enabled", "preset", "overrides", "sound_speed", "bluntness", "cone_half_angle_deg",
                        "scale_radius", "scale_length", "pulse_interval_distance",
                        "pulse_spacing_body_factor", "rim_brightness", "edge_sharpness");
                boolean enabled = aeroObj.has("enabled") && bool(aeroObj, "enabled");
                String preset;
                if (aeroObj.has("preset")) {
                    preset = text(aeroObj, "preset");
                } else if (enabled) {
                    preset = isEligibleForAirTunnel(executableAuthored, c, componentValues, geometries, paths, geometry,
                            path, em, drivers, activation, parent, role, presentationRole, orientation, offsetSpace,
                            offsetProgram, scaleProgram, rotationProgram, parameterLayout)
                            ? "air_tunnel" : "subtle_realistic";
                } else {
                    preset = "none";
                }

                JsonObject overridesObj = null;
                if (aeroObj.has("overrides")) {
                    overridesObj = object(aeroObj.get("overrides"), "components." + id + ".aerodynamics.overrides",
                            "sound_speed", "bluntness", "cone_half_angle_deg",
                            "scale_radius", "scale_length", "pulse_interval_distance",
                            "pulse_spacing_body_factor", "rim_brightness", "edge_sharpness", "air_tunnel");
                }

                AirTunnelSpec airTunnelSpec = null;
                if (overridesObj != null && overridesObj.has("air_tunnel")) {
                    var airTunnelObj = object(overridesObj.get("air_tunnel"),
                            "components." + id + ".aerodynamics.overrides.air_tunnel",
                            "wake_count", "sheath_front_ratio", "sheath_rear_ratio",
                            "sheath_radius_scale", "sheath_opacity_scale",
                            "wake_radius_start_ratio", "wake_radius_end_ratio",
                            "wake_expansion_start_seconds", "wake_expansion_end_seconds",
                            "wake_fade_start_after_flight_seconds", "wake_fade_end_after_flight_seconds",
                            "ground");
                    require(dev.archetype.vfx.core.wake.AerodynamicStylePreset.get(preset) == dev.archetype.vfx.core.wake.AerodynamicStylePreset.AIR_TUNNEL,
                            "CORE_AERODYNAMICS_VALIDATION", "components." + id + ".aerodynamics.overrides.air_tunnel",
                            "air_tunnel overrides require air_tunnel preset");
                    int wakeCount = AirTunnelSpec.DEFAULT.wakeCount();
                    if (airTunnelObj.has("wake_count")) {
                        var elem = airTunnelObj.get("wake_count");
                        require(elem != null && elem.isJsonPrimitive() && elem.getAsJsonPrimitive().isNumber(),
                                "CORE_NUMBER", "components." + id + ".aerodynamics.overrides.air_tunnel.wake_count",
                                "Number required");
                        BigDecimal bd;
                        try {
                            bd = new BigDecimal(elem.getAsString());
                        } catch (NumberFormatException nfe) {
                            throw new CoreException("CORE_NUMBER", "components." + id + ".aerodynamics.overrides.air_tunnel.wake_count", "Invalid number");
                        }
                        require(bd.stripTrailingZeros().scale() <= 0,
                                "CORE_INTEGER", "components." + id + ".aerodynamics.overrides.air_tunnel.wake_count",
                                "Integer required");
                        require(bd.compareTo(BigDecimal.valueOf(2)) >= 0 && bd.compareTo(BigDecimal.valueOf(64)) <= 0,
                                "CORE_RANGE", "components." + id + ".aerodynamics.overrides.air_tunnel.wake_count",
                                "Number out of range");
                        wakeCount = bd.intValueExact();
                    }
                    String prefix = "components." + id + ".aerodynamics.overrides.air_tunnel.";
                    double sheathFrontRatio = airTunnelObj.has("sheath_front_ratio")
                            ? numeric(airTunnelObj.get("sheath_front_ratio"), prefix + "sheath_front_ratio", Math.nextUp(0.0), 16.0)
                            : AirTunnelSpec.DEFAULT.sheathFrontRatio();
                    double sheathRearRatio = airTunnelObj.has("sheath_rear_ratio")
                            ? numeric(airTunnelObj.get("sheath_rear_ratio"), prefix + "sheath_rear_ratio", Math.nextUp(0.0), 16.0)
                            : AirTunnelSpec.DEFAULT.sheathRearRatio();
                    double sheathRadiusScale = airTunnelObj.has("sheath_radius_scale")
                            ? numeric(airTunnelObj.get("sheath_radius_scale"), prefix + "sheath_radius_scale", Math.nextUp(0.0), 8.0)
                            : AirTunnelSpec.DEFAULT.sheathRadiusScale();
                    double sheathOpacityScale = airTunnelObj.has("sheath_opacity_scale")
                            ? numeric(airTunnelObj.get("sheath_opacity_scale"), prefix + "sheath_opacity_scale", 0.0, 8.0)
                            : AirTunnelSpec.DEFAULT.sheathOpacityScale();

                    double wakeRadiusStartRatio = airTunnelObj.has("wake_radius_start_ratio")
                            ? numeric(airTunnelObj.get("wake_radius_start_ratio"), prefix + "wake_radius_start_ratio", Math.nextUp(0.0), 8.0)
                            : AirTunnelSpec.DEFAULT.wakeRadiusStartRatio();
                    double wakeRadiusEndRatio = airTunnelObj.has("wake_radius_end_ratio")
                            ? numeric(airTunnelObj.get("wake_radius_end_ratio"), prefix + "wake_radius_end_ratio", Math.nextUp(0.0), 8.0)
                            : AirTunnelSpec.DEFAULT.wakeRadiusEndRatio();
                    require(wakeRadiusEndRatio >= wakeRadiusStartRatio,
                            "CORE_RANGE", prefix + "wake_radius_end_ratio",
                            "wake_radius_end_ratio must be >= wake_radius_start_ratio");

                    double wakeExpansionStartSeconds = airTunnelObj.has("wake_expansion_start_seconds")
                            ? numeric(airTunnelObj.get("wake_expansion_start_seconds"), prefix + "wake_expansion_start_seconds", 0.0, 10.0)
                            : AirTunnelSpec.DEFAULT.wakeExpansionStartSeconds();
                    double wakeExpansionEndSeconds = airTunnelObj.has("wake_expansion_end_seconds")
                            ? numeric(airTunnelObj.get("wake_expansion_end_seconds"), prefix + "wake_expansion_end_seconds", Math.nextUp(0.0), 10.0)
                            : AirTunnelSpec.DEFAULT.wakeExpansionEndSeconds();
                    require(wakeExpansionStartSeconds < wakeExpansionEndSeconds,
                            "CORE_RANGE", prefix + "wake_expansion_start_seconds",
                            "wake_expansion_start_seconds must be < wake_expansion_end_seconds");

                    double wakeFadeStartAfterFlightSeconds = airTunnelObj.has("wake_fade_start_after_flight_seconds")
                            ? numeric(airTunnelObj.get("wake_fade_start_after_flight_seconds"), prefix + "wake_fade_start_after_flight_seconds", 0.0, 10.0)
                            : AirTunnelSpec.DEFAULT.wakeFadeStartAfterFlightSeconds();
                    double wakeFadeEndAfterFlightSeconds = airTunnelObj.has("wake_fade_end_after_flight_seconds")
                            ? numeric(airTunnelObj.get("wake_fade_end_after_flight_seconds"), prefix + "wake_fade_end_after_flight_seconds", Math.nextUp(0.0), 10.0)
                            : AirTunnelSpec.DEFAULT.wakeFadeEndAfterFlightSeconds();
                    require(wakeFadeStartAfterFlightSeconds < wakeFadeEndAfterFlightSeconds,
                            "CORE_RANGE", prefix + "wake_fade_start_after_flight_seconds",
                            "wake_fade_start_after_flight_seconds must be < wake_fade_end_after_flight_seconds");

                    GroundCompressionSpec groundSpec = GroundCompressionSpec.DEFAULT;
                    if (airTunnelObj.has("ground")) {
                        String groundPrefix = prefix + "ground.";
                        var groundObj = object(airTunnelObj.get("ground"),
                                prefix + "ground",
                                "enabled", "width_scale", "surface_relief_scale",
                                "opacity_scale", "recovery_seconds");
                        boolean groundEnabled = GroundCompressionSpec.DEFAULT.enabled();
                        if (groundObj.has("enabled")) {
                            var elem = groundObj.get("enabled");
                            require(elem != null && elem.isJsonPrimitive() && elem.getAsJsonPrimitive().isBoolean(),
                                    "CORE_TYPE", groundPrefix + "enabled", "Boolean required");
                            groundEnabled = elem.getAsBoolean();
                        }
                        double widthScale = groundObj.has("width_scale")
                                ? numeric(groundObj.get("width_scale"), groundPrefix + "width_scale", 0.5, 2.0)
                                : GroundCompressionSpec.DEFAULT.widthScale();
                        double surfaceReliefScale = groundObj.has("surface_relief_scale")
                                ? numeric(groundObj.get("surface_relief_scale"), groundPrefix + "surface_relief_scale", 0.0, 2.0)
                                : GroundCompressionSpec.DEFAULT.surfaceReliefScale();
                        double opacityScale = groundObj.has("opacity_scale")
                                ? numeric(groundObj.get("opacity_scale"), groundPrefix + "opacity_scale", 0.0, 2.0)
                                : GroundCompressionSpec.DEFAULT.opacityScale();
                        double recoverySeconds = groundObj.has("recovery_seconds")
                                ? numeric(groundObj.get("recovery_seconds"), groundPrefix + "recovery_seconds", 0.10, 10.0)
                                : GroundCompressionSpec.DEFAULT.recoverySeconds();
                        groundSpec = new GroundCompressionSpec(groundEnabled, widthScale, surfaceReliefScale, opacityScale, recoverySeconds);
                    }

                    airTunnelSpec = new AirTunnelSpec(
                            wakeCount, sheathFrontRatio, sheathRearRatio, sheathRadiusScale, sheathOpacityScale,
                            wakeRadiusStartRatio, wakeRadiusEndRatio,
                            wakeExpansionStartSeconds, wakeExpansionEndSeconds,
                            wakeFadeStartAfterFlightSeconds, wakeFadeEndAfterFlightSeconds,
                            groundSpec
                    );
                }

                double soundSpeed = Double.NaN;
                if (overridesObj != null && overridesObj.has("sound_speed")) {
                    soundSpeed = number(overridesObj, "sound_speed", 0.001, 100000.0);
                } else if (aeroObj.has("sound_speed")) {
                    soundSpeed = number(aeroObj, "sound_speed", 0.001, 100000.0);
                }

                double bluntness = Double.NaN;
                if (overridesObj != null && overridesObj.has("bluntness")) {
                    bluntness = number(overridesObj, "bluntness", 0.0, 1000.0);
                } else if (aeroObj.has("bluntness")) {
                    bluntness = number(aeroObj, "bluntness", 0.0, 1000.0);
                }

                double coneHalfAngleDeg = Double.NaN;
                if (overridesObj != null && overridesObj.has("cone_half_angle_deg")) {
                    coneHalfAngleDeg = number(overridesObj, "cone_half_angle_deg", 0.1, 89.9);
                } else if (aeroObj.has("cone_half_angle_deg")) {
                    coneHalfAngleDeg = number(aeroObj, "cone_half_angle_deg", 0.1, 89.9);
                }

                double scaleRadius = Double.NaN;
                if (overridesObj != null && overridesObj.has("scale_radius")) {
                    scaleRadius = number(overridesObj, "scale_radius", 0.001, 1000.0);
                } else if (aeroObj.has("scale_radius")) {
                    scaleRadius = number(aeroObj, "scale_radius", 0.001, 1000.0);
                }

                double scaleLength = Double.NaN;
                if (overridesObj != null && overridesObj.has("scale_length")) {
                    scaleLength = number(overridesObj, "scale_length", 0.001, 1000.0);
                } else if (aeroObj.has("scale_length")) {
                    scaleLength = number(aeroObj, "scale_length", 0.001, 1000.0);
                }

                double pulseIntervalDist = Double.NaN;
                if (overridesObj != null && overridesObj.has("pulse_interval_distance")) {
                    pulseIntervalDist = number(overridesObj, "pulse_interval_distance", 0.0, 10000.0);
                } else if (aeroObj.has("pulse_interval_distance")) {
                    pulseIntervalDist = number(aeroObj, "pulse_interval_distance", 0.0, 10000.0);
                }

                double pulseSpacingBodyFactor = Double.NaN;
                if (overridesObj != null && overridesObj.has("pulse_spacing_body_factor")) {
                    pulseSpacingBodyFactor = number(overridesObj, "pulse_spacing_body_factor", 0.001, 1000.0);
                } else if (aeroObj.has("pulse_spacing_body_factor")) {
                    pulseSpacingBodyFactor = number(aeroObj, "pulse_spacing_body_factor", 0.001, 1000.0);
                }

                double rimBrightness = Double.NaN;
                if (overridesObj != null && overridesObj.has("rim_brightness")) {
                    rimBrightness = number(overridesObj, "rim_brightness", 0.0, 100.0);
                } else if (aeroObj.has("rim_brightness")) {
                    rimBrightness = number(aeroObj, "rim_brightness", 0.0, 100.0);
                }

                double edgeSharpness = Double.NaN;
                if (overridesObj != null && overridesObj.has("edge_sharpness")) {
                    edgeSharpness = number(overridesObj, "edge_sharpness", 0.0, 100.0);
                } else if (aeroObj.has("edge_sharpness")) {
                    edgeSharpness = number(aeroObj, "edge_sharpness", 0.0, 100.0);
                }

                aeroSpec = new AerodynamicsSpec(enabled, preset, soundSpeed, bluntness, coneHalfAngleDeg,
                        scaleRadius, scaleLength, pulseIntervalDist, pulseSpacingBodyFactor, rimBrightness, edgeSharpness, airTunnelSpec);
            }
            if (aeroSpec.enabled()) {
                enabledAeroCount++;
                require(enabledAeroCount <= 1, "CORE_AERODYNAMICS_VALIDATION", "components", "At most one component can enable aerodynamics");
            }

            if(c.has("repeat_along_path")) {
                require(path!=null,"CORE_REPEAT_PATH","repeat_along_path","Component must specify a path to repeat along");
                var rep=object(c.get("repeat_along_path"),"repeat_along_path","interval_distance","speed","start_distance","count");
                double intervalDist=number(rep,"interval_distance",0.0001,Double.MAX_VALUE);
                double speed=number(rep,"speed",0.0001,Double.MAX_VALUE);
                double startDist=nonnegative(rep,"start_distance");
                long count=integer(rep,"count",1,256);
                var basePath=paths.get(path);
                var distanceTable=repeatDistanceTables.computeIfAbsent(path,ignored->distanceTable(basePath));
                double pathLen=distanceTable[distanceTable.length-1];
                require(pathLen>0,"CORE_REPEAT_PATH","repeat_along_path","Path must have positive length");
                double finalDist=startDist+(count-1)*intervalDist;
                require(Double.isFinite(finalDist)&&finalDist<=pathLen+Math.max(1e-9,pathLen*1e-9),
                        "CORE_REPEAT_RANGE","repeat_along_path","Repeated instances must fit within the path length");
                var subIds=new ArrayList<String>();
                for(int k=0;k<count;k++) {
                    double dist=startDist+k*intervalDist;
                    double act=activation+dist/speed;
                    require(Double.isFinite(act+em.elementLifetimeSeconds()),"CORE_RANGE","repeat_along_path","Repeated component end time overflow");
                    Vec3 pt=atDistance(basePath,distanceTable,dist);
                    String subPathId="path_"+id+"_"+(k+1);
                    put(paths,subPathId,new Model.Path(subPathId,"LINEAR",basePath.space(),pt,pt,List.of(),Vec3.ZERO,0,0,0,0,0,"Y",false));
                    String subCompId=id+"_"+(k+1);
                    put(components,subCompId,new Component(subCompId,role,geometry,material,subPathId,act,em,drivers,parent,orientation,perspectivePolicy,fppConeCosine,fppNearClip,staticOffset,staticScale,staticRotation,presentationRole,inherit,offsetSpace,offsetProgram,scaleProgram,rotationProgram,orientationFrame,AerodynamicsSpec.DISABLED));
                    subIds.add(subCompId);
                }
                repeatedComponents.put(id,subIds);
                put(components,id,new Component(id,role,geometry,material,path,activation,em,drivers,parent,orientation,perspectivePolicy,fppConeCosine,fppNearClip,staticOffset,staticScale,staticRotation,presentationRole,inherit,offsetSpace,offsetProgram,scaleProgram,rotationProgram,orientationFrame,aeroSpec));
            } else {
                put(components,id,new Component(id,role,geometry,material,path,activation,em,drivers,parent,orientation,perspectivePolicy,fppConeCosine,fppNearClip,staticOffset,staticScale,staticRotation,presentationRole,inherit,offsetSpace,offsetProgram,scaleProgram,rotationProgram,orientationFrame,aeroSpec));
            }
        }
        require(components.size()<=MAX_COMPONENTS,"CORE_COLLECTION_SIZE","components","Expanded component count exceeds limit");
        long expandedParticleCapacity=0;
        for(var component:components.values()) {
            var simulation=component.emission().particleSimulation();
            if(simulation==null)continue;
            expandedParticleCapacity+=simulation.capacity();
            require(expandedParticleCapacity<=32768,"CORE_PARTICLE_CAPACITY",
                    "components."+component.id()+".emission.particle_simulation.capacity",
                    "Expanded total simulated particle capacity cannot exceed 32768");
        }
        long totalTrailPoints=0;
        for(var component:components.values()) {
            var simulation=component.emission().particleSimulation();
            if(simulation!=null&&simulation.trail()!=null) {
                totalTrailPoints+=(long)simulation.capacity()*simulation.trail().maxPoints();
                require(totalTrailPoints<=MAX_PARTICLE_TRAIL_POINTS,
                        "CORE_PARTICLE_TRAIL_CAPACITY",
                        "components." + component.id() + ".emission.particle_simulation.trail.max_points",
                        "Total particle trail history cannot exceed 262144 points");
            }
        }
        validateParents(components);
        return new Decoded(components,repeatedComponents);
    }

    static void validateParents(Map<String,Component> components) {
        for(var component:components.values())if(component.parentComponent()!=null)
            ref(components,component.parentComponent(),"components."+component.id()+".parent");
        var complete=new HashSet<String>();
        var visiting=new HashSet<String>();
        for(var id:components.keySet())validateParent(id,components,visiting,complete);
    }

    private static boolean isEligibleForAirTunnel(JsonObject root, JsonObject component, JsonArray allComponents,
            Map<String,Geometry> geometries, Map<String,Model.Path> paths, String geometryId, String pathId,
            Emission emission, List<Driver> drivers, double activation, String parent, String role,
            PresentationRole presentationRole, OrientationMode orientation, OffsetSpace offsetSpace,
            VectorProgram offset, VectorProgram scale, VectorProgram rotation, ParameterLayout layout) {
        if (allComponents.size() != 1 || !"CORE".equals(role) || presentationRole != PresentationRole.DEFAULT
                || activation != 0.0 || parent != null || component.has("repeat_along_path")
                || !drivers.isEmpty() || emission.burstCount() != 1 || emission.motion() != null
                || emission.particleSimulation() != null || !emission.rateProgram().isConstant()
                || emission.rateProgram().constantValue() != 0.0
                || offsetSpace != OffsetSpace.WORLD || !isConstantVector(offset, Vec3.ZERO)
                || !isConstantVector(scale, new Vec3(1.0, 1.0, 1.0))
                || !isConstantVector(rotation, Vec3.ZERO)) {
            return false;
        }

        Geometry geometry = geometries.get(geometryId);
        if (geometry == null || !(geometry.spec() instanceof SphereGeometry sphere)
                || !sphere.radiusProgram().isConstant() || sphere.radius() <= 0.0 || pathId == null) {
            return false;
        }

        JsonObject metadata = root.has("metadata") && root.get("metadata").isJsonObject() ? root.getAsJsonObject("metadata") : null;
        if (!"PROJECTILE".equals(airTunnelToken(metadata, "effect_kind"))
                || !"runrender:straight_projectile".equals(airTunnelToken(metadata, "procedural_profile"))) return false;
        var range = layout.slot("range");
        var speed = layout.slot("speed");
        if (range == null || speed == null || range.mutability() != ParameterMutability.STRUCTURAL
                || speed.mutability() != ParameterMutability.STRUCTURAL
                || range.defaultValue() < 0 || speed.defaultValue() <= 0
                || !Double.isFinite(range.defaultValue() / speed.defaultValue())) return false;
        Model.Path path = paths.get(pathId);
        if (path == null || !"LINEAR".equals(path.kind()) || path.space() != Space.LOCAL
                || !Vec3.ZERO.equals(path.start()) || path.end() == null
                || path.end().x() != 0 || path.end().y() != 0 || path.end().z() != range.defaultValue()) return false;

        // Prove that binding a new range/speed preserves the analytic flight contract.
        JsonObject authoredEmission = root.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        JsonElement authoredLifetime = authoredEmission.get("element_lifetime_seconds");
        JsonObject lifetime = authoredLifetime != null && authoredLifetime.isJsonObject() ? authoredLifetime.getAsJsonObject() : null;
        if (lifetime == null || !lifetime.keySet().equals(Set.of("parameter", "divisor"))
                || !"range".equals(airTunnelToken(lifetime, "parameter"))
                || !"speed".equals(airTunnelToken(lifetime, "divisor"))) return false;
        boolean boundEndpoint = false;
        for (JsonElement value : root.getAsJsonArray("paths")) {
            JsonObject authored = value.getAsJsonObject();
            if (!pathId.equals(airTunnelToken(authored, "id"))) continue;
            var end = authored.get("end");
            var start = authored.get("start");
            if (start != null && start.isJsonArray() && start.getAsJsonArray().size() == 3
                    && literalZero(start.getAsJsonArray().get(0)) && literalZero(start.getAsJsonArray().get(1))
                    && literalZero(start.getAsJsonArray().get(2))
                    && end != null && end.isJsonArray() && end.getAsJsonArray().size() == 3
                    && literalZero(end.getAsJsonArray().get(0)) && literalZero(end.getAsJsonArray().get(1))) {
                var z = end.getAsJsonArray().get(2);
                boundEndpoint = z.isJsonObject() && z.getAsJsonObject().keySet().equals(Set.of("parameter"))
                        && "range".equals(airTunnelToken(z.getAsJsonObject(), "parameter"));
            }
        }
        if (!boundEndpoint) return false;
        var composition = root.has("composition") && root.get("composition").isJsonObject() ? root.getAsJsonObject("composition") : null;
        if (composition == null || !composition.has("phases") || !composition.get("phases").isJsonArray()
                || composition.getAsJsonArray("phases").size() != 1
                || composition.has("transitions") && (!composition.get("transitions").isJsonArray()
                || !composition.getAsJsonArray("transitions").isEmpty())) return false;
        var phaseValue = composition.getAsJsonArray("phases").get(0);
        if (!phaseValue.isJsonObject()) return false;
        var phase = phaseValue.getAsJsonObject();
        var members = phase.has("components") && phase.get("components").isJsonArray() ? phase.getAsJsonArray("components") : null;
        var completion = phase.has("completion") && phase.get("completion").isJsonObject() ? phase.getAsJsonObject("completion") : null;
        return members != null && members.size() == 1
                && members.get(0).isJsonPrimitive() && airTunnelToken(component, "id").equals(members.get(0).getAsString())
                && "ALL_COMPONENTS".equals(airTunnelToken(completion, "kind"));
    }

    private static boolean isConstantVector(VectorProgram program, Vec3 expected) {
        return program != null && program.isConstant() && expected.equals(program.constantValue());
    }

    private static String airTunnelToken(JsonObject object, String key) {
        return object != null && object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : null;
    }

    private static boolean literalZero(JsonElement value) {
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() && value.getAsDouble() == 0.0;
    }

    static void validateParent(String id,Map<String,Component> components,Set<String> visiting,Set<String> complete) {
        if(complete.contains(id))return;
        require(visiting.add(id),"CORE_PARENT_CYCLE","components."+id+".parent","Component parent cycle");
        String parent=components.get(id).parentComponent();
        if(parent!=null)validateParent(parent,components,visiting,complete);
        visiting.remove(id);complete.add(id);
    }

}
