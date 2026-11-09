package dev.archetype.vfx.core;

import dev.archetype.vfx.core.geometry.SdfModelSupport;
import dev.archetype.vfx.core.math.CurveSampling;

import java.util.*;

import static dev.archetype.vfx.core.geometry.SdfModelSupport.*;

/** Platform-neutral immutable data. No Minecraft classes or tick units. */
public final class Model {
    private Model() {}
    public static final int VDF_VERSION = 1;
    public static final int IR_VERSION = 1;
    /** Neutral adapter-resolved particle selection used when an author does not name a type. */
    public static final String DEFAULT_PARTICLE_TYPE_ID = "default";
    public enum Space { WORLD, LOCAL, PARENT_ATTACHMENT }
    public enum Clock { EFFECT_TIME, PHASE_TIME, ELEMENT_AGE }
    public enum Blend { ALPHA, ADDITIVE, OPAQUE }
    public enum Lighting { WORLD_LIT, FULLBRIGHT }
    public enum OrientationMode { FIXED, PATH_TANGENT, PATH_FRAME, SURFACE_NORMAL }
    public enum TransformChannel { POSITION, ROTATION, SCALE }
    public enum OffsetSpace { WORLD, PARENT }
    public enum GeometryPlane { XY, XZ, YZ }
    public enum GeometryPivot { START, CENTER }
    public enum UvProjection { UV, TRIPLANAR }
    /** Face culling for closed surfaces; NONE is the shell-safe compatibility default. */
    public enum CullMode { NONE, BACK }
    public enum SpawnShape { POINT, SPHERE, BOX, RING, CYLINDER, CONE, DISC, SPLINE, GEOMETRY_SURFACE }
    public enum GeometrySurfaceRegion { SURFACE, INNER_EDGE, OUTER_EDGE, SIDE, CAP_START, CAP_END }
    /** Speeds in local units/second; normals use inverse-transpose under emitter scaling. */
    public record GeometrySurfaceSpawnSpec(GeometrySurfaceRegion region, double normalSpeed, double tangentSpeed,
                                           String geometry, double densityStart, double densityEnd) {
        public GeometrySurfaceSpawnSpec(GeometrySurfaceRegion region,double normalSpeed,double tangentSpeed) {
            this(region,normalSpeed,tangentSpeed,null,1,1);
        }
        public GeometrySurfaceSpawnSpec {
            if (region == null || !Double.isFinite(normalSpeed) || Math.abs(normalSpeed) > 4096
                    || !Double.isFinite(tangentSpeed) || Math.abs(tangentSpeed) > 4096
                    || !Double.isFinite(densityStart+densityEnd) || densityStart<0 || densityEnd<0
                    || densityStart+densityEnd==0 || Math.max(densityStart,densityEnd)>1024)
                throw new CoreException("CORE_GEOMETRY_SPAWN", "emission.motion.surface", "Invalid surface launch controls");
        }
    }
    public enum SplineSpawnSampling { RANDOM, STRATIFIED }
    public enum SplineSpawnSection { CENTERLINE, RING, DISC, MESH_SURFACE }
    public enum SplineFollowEnd { CLAMP, LOOP, PING_PONG }
    public enum SplineSurfaceDistribution { UV, AREA }
    public record SplineFollowSpec(double cyclesPerSecond,SplineFollowEnd endMode,
                                   double orbitDegreesPerSecond,double orbitPhaseDegrees,
                                   double angleSpreadDegrees,double turnsAlongSpline,double turnsPerUnit,Double unitsPerSecond) {
        public SplineFollowSpec(double cyclesPerSecond,SplineFollowEnd endMode,double orbitDegreesPerSecond,double orbitPhaseDegrees,
                                double angleSpreadDegrees,double turnsAlongSpline,double turnsPerUnit) {
            this(cyclesPerSecond,endMode,orbitDegreesPerSecond,orbitPhaseDegrees,angleSpreadDegrees,turnsAlongSpline,turnsPerUnit,null);
        }
        public SplineFollowSpec(double cyclesPerSecond,SplineFollowEnd endMode,double orbitDegreesPerSecond,double orbitPhaseDegrees,
                                double angleSpreadDegrees,double turnsAlongSpline) {
            this(cyclesPerSecond,endMode,orbitDegreesPerSecond,orbitPhaseDegrees,angleSpreadDegrees,turnsAlongSpline,0);
        }
        public SplineFollowSpec(double cyclesPerSecond,SplineFollowEnd endMode) {
            this(cyclesPerSecond,endMode,0,0);
        }
        public SplineFollowSpec(double cyclesPerSecond,SplineFollowEnd endMode,double orbitDegreesPerSecond,double orbitPhaseDegrees) {
            this(cyclesPerSecond,endMode,orbitDegreesPerSecond,orbitPhaseDegrees,360,0);
        }
        public SplineFollowSpec {
            if(!Double.isFinite(cyclesPerSecond)||Math.abs(cyclesPerSecond)>64||endMode==null
                    || !Double.isFinite(orbitDegreesPerSecond)||Math.abs(orbitDegreesPerSecond)>23040
                    || !Double.isFinite(orbitPhaseDegrees)||Math.abs(orbitPhaseDegrees)>360000
                    || !Double.isFinite(angleSpreadDegrees)||angleSpreadDegrees<0||angleSpreadDegrees>360
                    || !Double.isFinite(turnsAlongSpline)||Math.abs(turnsAlongSpline)>64
                    || !Double.isFinite(turnsPerUnit)||Math.abs(turnsPerUnit)>64
                    || unitsPerSecond!=null&&(!Double.isFinite(unitsPerSecond)||Math.abs(unitsPerSecond)>4096||cyclesPerSecond!=0))
                throw new CoreException("CORE_SPLINE_FOLLOW","emission.motion.spline.follow","Invalid spline follow controls");
        }
        public double fraction(double initial,double age) {
            if(hasDistanceFollow())throw new CoreException("CORE_SPLINE_FOLLOW","length","Distance follow requires sampled length");
            double f=initial+cyclesPerSecond*age;
            if(!Double.isFinite(f))throw new CoreException("CORE_SPLINE_FOLLOW","age","Follow coordinate overflow");
            return mapFraction(f);
        }
        public double mapFraction(double raw) {
            if(!Double.isFinite(raw))throw new CoreException("CORE_SPLINE_FOLLOW","age","Follow coordinate overflow");
            if(endMode==SplineFollowEnd.PING_PONG){double p=raw-2*Math.floor(raw/2);return p<=1?p:2-p;}
            return endMode==SplineFollowEnd.LOOP?raw-Math.floor(raw):Math.clamp(raw,0,1);
        }
        /** One-sided departing derivative at the turn; position is continuous, velocity reverses. */
        public double branchSign(double raw,double travelRate) {
            if(endMode!=SplineFollowEnd.PING_PONG)return 1;
            double p=raw-2*Math.floor(raw/2);
            if(p==0)return travelRate<0?-1:1;
            if(p==1)return travelRate<0?1:-1;
            return p<1?1:-1;
        }
        public boolean hasDistanceFollow(){return unitsPerSecond!=null;}
        /** Offset from the moving birth material coordinate, in sampled local units. */
        public double rawFraction(double initial,double age,double length) {
            if(!hasDistanceFollow())return initial+cyclesPerSecond*age;
            if(!(length>0)||!Double.isFinite(length))throw new CoreException("CORE_SPLINE_FOLLOW","length","Invalid sampled length");
            double raw=initial+unitsPerSecond*age/length;
            if(!Double.isFinite(raw))throw new CoreException("CORE_SPLINE_FOLLOW","age","Distance coordinate overflow");
            return raw;
        }
        public boolean hasMetricWinding(){return turnsPerUnit!=0;}
        public boolean hasFilament(){return angleSpreadDegrees!=360 || turnsAlongSpline!=0 || hasMetricWinding();}
        public boolean hasOrbit(){return orbitDegreesPerSecond!=0 || orbitPhaseDegrees!=0;}
        public double angle(double birthAngleUnit,double age) {
            return angle(birthAngleUnit,age,0);
        }
        /** Angle in turns; spatial winding is evaluated at the current sampled-distance fraction. */
        public double angle(double birthAngleUnit,double age,double fraction) {
            return angle(birthAngleUnit,age,fraction,0);
        }
        /** Sampled local distance is independent of mesh taper, world scale and texture UV. */
        public double angle(double birthAngleUnit,double age,double fraction,double sampledDistance) {
            if(!hasOrbit()&&!hasFilament())return birthAngleUnit;
            double angle=birthAngleUnit*(angleSpreadDegrees/360)+(orbitPhaseDegrees+orbitDegreesPerSecond*age)/360+turnsAlongSpline*fraction+turnsPerUnit*sampledDistance;
            if(!Double.isFinite(angle))throw new CoreException("CORE_SPLINE_FOLLOW","age","Orbit coordinate overflow");
            return angle-Math.floor(angle);
        }
    }
    public record SplineSpawnSpec(String geometry, SplineSpawnSampling sampling, int strata, double jitter,
                                  SplineSpawnSection section, double radius, double innerRadius, double tangentSpeed,SplineFollowSpec follow,
                                  List<ScalarKey> radiusProfile,SplineSurfaceDistribution surfaceDistribution) {
        public SplineSpawnSpec(String geometry,SplineSpawnSampling sampling,int strata,double jitter,
                               SplineSpawnSection section,double radius,double innerRadius,double tangentSpeed,SplineFollowSpec follow,List<ScalarKey> radiusProfile) {
            this(geometry,sampling,strata,jitter,section,radius,innerRadius,tangentSpeed,follow,radiusProfile,SplineSurfaceDistribution.UV);
        }
        public SplineSpawnSpec(String geometry,SplineSpawnSampling sampling,int strata,double jitter,
                               SplineSpawnSection section,double radius,double innerRadius,double tangentSpeed,SplineFollowSpec follow) {
            this(geometry,sampling,strata,jitter,section,radius,innerRadius,tangentSpeed,follow,List.of());
        }
        public SplineSpawnSpec(String geometry,SplineSpawnSampling sampling,int strata,double jitter,
                               SplineSpawnSection section,double radius,double innerRadius,double tangentSpeed) {
            this(geometry,sampling,strata,jitter,section,radius,innerRadius,tangentSpeed,null);
        }
        public SplineSpawnSpec(String geometry, SplineSpawnSampling sampling, int strata, double jitter) {
            this(geometry,sampling,strata,jitter,SplineSpawnSection.CENTERLINE,0,0,0);
        }
        public SplineSpawnSpec {
            if(radiusProfile!=null)for(var key:radiusProfile)if(key==null)
                throw new CoreException("CORE_SPLINE_SPAWN","emission.motion.spline.radius_profile","Profile keys cannot be null");
            radiusProfile=radiusProfile==null?List.of():List.copyOf(radiusProfile);
            if(!radiusProfile.isEmpty()) {
                if(radiusProfile.size()<2||radiusProfile.size()>64||radiusProfile.getFirst().time()!=0||radiusProfile.getLast().time()!=1)
                    throw new CoreException("CORE_SPLINE_SPAWN","emission.motion.spline.radius_profile","Profile requires 2 to 64 keys covering [0,1]");
                double previous=-1;
                for(var key:radiusProfile) {
                    if(!Double.isFinite(key.time())||key.time()<0||key.time()>1||key.time()<=previous
                            || !Double.isFinite(key.value())||key.value()<0||key.value()>1)
                        throw new CoreException("CORE_SPLINE_SPAWN","emission.motion.spline.radius_profile","Ordered profile keys require positions and scale values in [0,1]");
                    previous=key.time();
                }
            }
            if(surfaceDistribution==null || surfaceDistribution!=SplineSurfaceDistribution.UV && section!=SplineSpawnSection.MESH_SURFACE)
                throw new CoreException("CORE_SPLINE_SPAWN","emission.motion.spline.surface_distribution","Area distribution requires MESH_SURFACE");
            if(geometry==null || geometry.isBlank() || sampling==null || strata<1 || strata>4096
                    || !Double.isFinite(jitter) || jitter<0 || jitter>1 || section==null
                    || !Double.isFinite(radius) || !Double.isFinite(innerRadius) || radius<0 || radius>100
                    || innerRadius<0 || (section==SplineSpawnSection.CENTERLINE || section==SplineSpawnSection.MESH_SURFACE ? radius!=0 || innerRadius!=0
                        : radius<=0 || innerRadius>=radius || section==SplineSpawnSection.RING && innerRadius!=0)
                    || !Double.isFinite(tangentSpeed) || Math.abs(tangentSpeed)>4096
                    || section==SplineSpawnSection.MESH_SURFACE && !radiusProfile.isEmpty()
                    || section==SplineSpawnSection.CENTERLINE && (!radiusProfile.isEmpty()||follow!=null && (follow.hasOrbit()||follow.hasFilament())))
                throw new CoreException("CORE_SPLINE_SPAWN","emission.motion.spline","Invalid spline spawn settings");
        }
        public boolean requiresFrame(){return section!=SplineSpawnSection.CENTERLINE || tangentSpeed!=0;}
        /** Both DISC radii scale together; the independent area coordinate stays unchanged. */
        public double radiusScaleAt(double fraction) {
            return radiusProfile.isEmpty()?1:sampleSdfScalarKeys(radiusProfile,Interpolation.LINEAR,fraction);
        }
        public double sampleFraction(long spawnIndex,double unit) {
            if(spawnIndex<0 || !Double.isFinite(unit) || unit<0 || unit>1)throw new IllegalArgumentException("Invalid spawn sample");
            return sampling==SplineSpawnSampling.RANDOM?unit:((spawnIndex%strata)+.5+jitter*(unit-.5))/strata;
        }
    }
    public enum Interpolation { LINEAR, CONSTANT, EASE_IN, EASE_OUT, EASE_IN_OUT, SMOOTH_STEP;
        public double apply(double t) {
            return switch(this) {
                case CONSTANT -> 0; case LINEAR -> t; case EASE_IN -> t*t;
                case EASE_OUT -> t*(2-t);
                case EASE_IN_OUT -> t<.5 ? 2*t*t : 1-2*(1-t)*(1-t);
                case SMOOTH_STEP -> t*t*(3-2*t);
            };
        }
        public double integral(double t) {
            return switch(this) {
                case CONSTANT -> 0; case LINEAR -> t*t/2; case EASE_IN -> t*t*t/3;
                case EASE_OUT -> t*t-t*t*t/3;
                case EASE_IN_OUT -> t<=.5 ? 2*t*t*t/3 : t-.5+2*Math.pow(1-t,3)/3;
                case SMOOTH_STEP -> t*t*t-.5*t*t*t*t;
            };
        }
    }
    public enum EffectStatus {
        CREATED,
        RUNNING,
        PAUSED,
        STOPPED,
        CANCELLED,
        COMPLETED,
        FAILED;

        public boolean isTerminal() {
            return this == COMPLETED || this == STOPPED || this == CANCELLED || this == FAILED;
        }

        public boolean isActive() {
            return this == RUNNING || this == PAUSED;
        }
    }
    public enum ComponentStatus { CREATED, ACTIVE, COMPLETED }
    public enum PerspectivePolicy { ALL, FIRST_PERSON_ONLY, THIRD_PERSON_ONLY, FPP_CONE_CULL }
    public enum EffectKind { GENERIC, AURA, PROJECTILE, BEAM, IMPACT }
    public enum PresentationRole { DEFAULT, ENTITY_MANTLE }
    public record EffectMetadata(
        EffectKind effectKind,
        List<PresentationRole> presentation,
        String proceduralProfile,
        String channel,
        int priority,
        boolean allowProximityMantle
    ) {
        public EffectMetadata {
            if (effectKind == null) effectKind = EffectKind.GENERIC;
            presentation = presentation == null ? List.of() : List.copyOf(presentation);
            if (channel == null || channel.isBlank()) channel = "PRIMARY_AURA";
        }
        public EffectMetadata(EffectKind effectKind, List<PresentationRole> presentation, String proceduralProfile, String channel, int priority) {
            this(effectKind, presentation, proceduralProfile, channel, priority, false);
        }
        public EffectMetadata(EffectKind effectKind, List<PresentationRole> presentation, String proceduralProfile) {
            this(effectKind, presentation, proceduralProfile, "PRIMARY_AURA", 0, false);
        }
        public static final EffectMetadata EMPTY = new EffectMetadata(EffectKind.GENERIC, List.of(), null, "PRIMARY_AURA", 0, false);
    }
    public record ParameterSpec(double defaultValue, double min, double max, ParameterMutability mutability) {
        public ParameterSpec {
            if (mutability == null) mutability = ParameterMutability.RUNTIME;
            if (!Double.isFinite(defaultValue) || !Double.isFinite(min) || !Double.isFinite(max))
                throw new CoreException("CORE_PARAM_SPEC", "value", "Parameter spec values must be finite");
            if (min > max)
                throw new CoreException("CORE_PARAM_SPEC", "range", "min cannot be greater than max");
            defaultValue = Math.clamp(defaultValue, min, max);
        }
        public ParameterSpec(double defaultValue, double min, double max) {
            this(defaultValue, min, max, ParameterMutability.RUNTIME);
        }
        public double clamp(double value) {
            if (Double.isNaN(value)) return defaultValue;
            return Math.clamp(value, min, max);
        }
    }
    public record Vec2(double x, double y) {
        public Vec2 {
            if (!Double.isFinite(x) || !Double.isFinite(y))
                throw new CoreException("CORE_VEC2", "vector", "Coordinates must be finite");
        }
        public static final Vec2 ZERO = new Vec2(0, 0);
        public static final Vec2 ONE = new Vec2(1, 1);
        public Vec2 add(Vec2 b) { return new Vec2(x + b.x, y + b.y); }
        public Vec2 subtract(Vec2 b) { return new Vec2(x - b.x, y - b.y); }
        public Vec2 scale(double s) { return new Vec2(x * s, y * s); }
        public double dot(Vec2 b) { return x * b.x + y * b.y; }
        public double length() { return Math.hypot(x, y); }
        public Vec2 normalize() {
            double l = length();
            return l < 1e-12 ? ZERO : new Vec2(x / l, y / l);
        }
    }
    public record Vec3(double x, double y, double z) {
        public Vec3 {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
                throw new CoreException("CORE_VEC3", "position", "Coordinates must be finite");
        }
        public static final Vec3 ZERO = new Vec3(0, 0, 0);
        public static final Vec3 UP = new Vec3(0, 1, 0);
        public static final Vec3 FORWARD = new Vec3(0, 0, 1);
        public Vec3 add(Vec3 b) { return new Vec3(x + b.x, y + b.y, z + b.z); }
        public Vec3 subtract(Vec3 b){return new Vec3(x-b.x,y-b.y,z-b.z);}
        public Vec3 scale(double s) { return new Vec3(x * s, y * s, z * s); }
        public Vec3 mix(Vec3 b, double t) {
            return new Vec3(x + (b.x - x) * t, y + (b.y - y) * t, z + (b.z - z) * t);
        }
        public double dot(Vec3 b) { return x * b.x + y * b.y + z * b.z; }
        public double length() { return Math.hypot(Math.hypot(x, y), z); }
        public Vec3 normalize() {
            double l = length();
            return l < 1e-12 ? ZERO : new Vec3(x / l, y / l, z / l);
        }
        public Vec3 reflect(Vec3 normal) {
            double d = dot(normal);
            return new Vec3(x - 2.0 * d * normal.x, y - 2.0 * d * normal.y, z - 2.0 * d * normal.z);
        }
    }
    public record Segment(Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3) {}
    public static final class Path {
        private final String id, kind, axis;
        private final Space space;
        private final Vec3 start, end, center;
        private final List<Segment> segments;
        private final List<VectorProgram> controlPointPrograms;
        private final double startRadius, endRadius, turns, height, angle;
        private final double[] params;
        private final double[] lengths;
        private final double[] frameRight,frameUp,frameForward;
        private final boolean arcLength;
        private final double resumeProgress;
        private final Vec3 heldPosition,seedRight,seedUp,seedForward;
        private final boolean fixedRetargetFrame;
        private final boolean rmf,closed;
        private final Bounds3 bounds=new Bounds3();
        public Path(String id, String kind, Space space, Vec3 start, Vec3 end, List<Segment> segments) {
            this(id,kind,space,start,end,segments,Vec3.ZERO,0,0,0,0,0,"Y",false,List.of());
        }
        public Path(String id, String kind, Space space, Vec3 start, Vec3 end, List<Segment> segments,
                    Vec3 center, double startRadius, double endRadius, double turns, double height,
                    double angle, String axis, boolean arcLength) {
            this(id,kind,space,start,end,segments,center,startRadius,endRadius,turns,height,angle,axis,arcLength,List.of());
        }
        public Path(String id, String kind, Space space, Vec3 start, Vec3 end, List<Segment> segments,
                    Vec3 center, double startRadius, double endRadius, double turns, double height,
                    double angle, String axis, boolean arcLength, List<VectorProgram> controlPointPrograms) {
            this(id,kind,space,start,end,segments,center,startRadius,endRadius,turns,height,angle,axis,arcLength,controlPointPrograms,0,null,null,null,null,false);
        }
        private Path(String id, String kind, Space space, Vec3 start, Vec3 end, List<Segment> segments,
                     Vec3 center, double startRadius, double endRadius, double turns, double height,
                     double angle, String axis, boolean arcLength, List<VectorProgram> controlPointPrograms,
                     double resumeProgress,Vec3 heldPosition,Vec3 seedRight,Vec3 seedUp,Vec3 seedForward,boolean fixedRetargetFrame) {
            this(id,kind,space,start,end,segments,center,startRadius,endRadius,turns,height,angle,axis,arcLength,controlPointPrograms,resumeProgress,heldPosition,seedRight,seedUp,seedForward,fixedRetargetFrame,false,false);
        }
        private Path(String id,String kind,Space space,Vec3 start,Vec3 end,List<Segment> segments,Vec3 center,double startRadius,double endRadius,double turns,double height,double angle,String axis,boolean arcLength,List<VectorProgram> controlPointPrograms,double resumeProgress,Vec3 heldPosition,Vec3 seedRight,Vec3 seedUp,Vec3 seedForward,boolean fixedRetargetFrame,boolean rmf,boolean closed) {
            this.rmf=rmf;this.closed=closed;
            this.id=id; this.kind=kind; this.space=space; this.start=start; this.end=end;
            this.segments=List.copyOf(segments); this.center=center; this.startRadius=startRadius;
            this.endRadius=endRadius; this.turns=turns; this.height=height; this.angle=angle; this.axis=axis;
            this.arcLength=arcLength; this.controlPointPrograms=List.copyOf(controlPointPrograms);
            this.resumeProgress=resumeProgress;this.heldPosition=heldPosition;this.seedRight=seedRight;this.seedUp=seedUp;
            this.seedForward=seedForward;this.fixedRetargetFrame=fixedRetargetFrame;
            if(arcLength) {
                var tList = new ArrayList<Double>();
                var sList = new ArrayList<Double>();
                tList.add(0.0);
                sList.add(0.0);

                int coarseSteps;
                if(kind.equals("CUBIC_BEZIER")) {
                    coarseSteps = Math.max(8, segments.size() * 4);
                } else if(kind.equals("LINEAR")) {
                    coarseSteps = 1;
                } else {
                    coarseSteps = Math.max(16, (int)Math.ceil(Math.abs(turns) * 8.0) + 4);
                }

                double[] p0 = new double[3];
                double[] p1 = new double[3];
                for(int i = 0; i < coarseSteps; i++) {
                    double t0 = (double) i / coarseSteps;
                    double t1 = (double) (i + 1) / coarseSteps;
                    raw(t0, p0);
                    raw(t1, p1);
                    subdivide(t0, t1, p0, p1, 0, tList, sList);
                }

                params = new double[tList.size()];
                lengths = new double[sList.size()];
                for(int i = 0; i < tList.size(); i++) {
                    params[i] = tList.get(i);
                    lengths[i] = sList.get(i);
                }
                if(!Double.isFinite(lengths[lengths.length-1]))
                    throw new CoreException("CORE_PATH_LENGTH",id,"Arc length overflow");
            } else {
                params = null;
                lengths = null;
            }
            int frameCount=adaptiveFrameCount();
            frameRight=new double[frameCount*3];frameUp=new double[frameCount*3];frameForward=new double[frameCount*3];
            buildFrames(frameCount);
            if(kind.equals("LINEAR")) {
                bounds.include(start.x(),start.y(),start.z());bounds.include(end.x(),end.y(),end.z());
            } else if(kind.equals("CUBIC_BEZIER")) {
                for(var segment:segments)bounds.includeBezier(segment);
            } else {
                // Native helix/spiral: conservative radial/height envelope.
                bounds.includeSphere(center.x(),center.y(),center.z(),Math.max(Math.abs(startRadius),Math.abs(endRadius))+Math.abs(height));
            }
            if(heldPosition!=null)bounds.include(heldPosition.x(),heldPosition.y(),heldPosition.z());
        }

        /** Cached O(1) path envelope; cubic/linear bounds are tight, native spirals conservative. */
        public void boundsInto(Bounds3 out){out.set(bounds);}

        public boolean rotationMinimizingFrames(){return rmf;}
        /** Spatial orientation samples, independent of render FPS and simulation step rate. */
        public int orientationSampleCount(){return frameForward.length/3;}
        public boolean closed(){return closed;}
        public Path withFrames(boolean useRmf,boolean isClosed) {
            if(rmf==useRmf&&closed==isClosed)return this;
            return new Path(id,kind,space,start,end,segments,center,startRadius,endRadius,turns,height,angle,axis,arcLength,controlPointPrograms,resumeProgress,heldPosition,seedRight,seedUp,seedForward,fixedRetargetFrame,useRmf,isClosed);
        }
        private void buildFrames(int count) {
            if(rmf) {
                double[] positions=new double[count*3];
                for(int i=0;i<count;i++){double t=frameProgress((double)i/(count-1));evaluateInto(t,positions,i*3);tangentInto(t,frameForward,i*3);}
                initialFrame(frameForward[0],frameForward[1],frameForward[2],frameRight,frameUp,0);
                if(seedRight!=null){frameRight[0]=seedRight.x();frameRight[1]=seedRight.y();frameRight[2]=seedRight.z();}
                RotationMinimizingFrames.build(positions,frameForward,frameRight,frameUp,count,closed);
                return;
            }
            double[] tangent=new double[3];
            for(int i=0;i<count;i++) {
                double local=(double)i/(count-1);
                tangentInto(heldPosition==null?local:resumeProgress+local*(1.0-resumeProgress),tangent);
                int o=i*3;
                frameForward[o]=tangent[0];frameForward[o+1]=tangent[1];frameForward[o+2]=tangent[2];
                if(i==0) {
                    if(seedForward!=null) {
                        frameRight[o]=seedRight.x();frameRight[o+1]=seedRight.y();frameRight[o+2]=seedRight.z();
                        frameUp[o]=seedUp.x();frameUp[o+1]=seedUp.y();frameUp[o+2]=seedUp.z();
                    } else initialFrame(tangent[0],tangent[1],tangent[2],frameRight,frameUp,o);
                    continue;
                }
                int p=o-3;
                double dot=frameRight[p]*tangent[0]+frameRight[p+1]*tangent[1]+frameRight[p+2]*tangent[2];
                double rx=frameRight[p]-dot*tangent[0];
                double ry=frameRight[p+1]-dot*tangent[1];
                double rz=frameRight[p+2]-dot*tangent[2];
                double len=Math.hypot(Math.hypot(rx,ry),rz);
                if(len<1e-10) {
                    initialFrame(tangent[0],tangent[1],tangent[2],frameRight,frameUp,o);
                } else {
                    rx/=len;ry/=len;rz/=len;
                    frameRight[o]=rx;frameRight[o+1]=ry;frameRight[o+2]=rz;
                    frameUp[o]=tangent[1]*rz-tangent[2]*ry;
                    frameUp[o+1]=tangent[2]*rx-tangent[0]*rz;
                    frameUp[o+2]=tangent[0]*ry-tangent[1]*rx;
                }
            }
        }

        private double frameProgress(double local) {
            return heldPosition==null?local:resumeProgress+local*(1-resumeProgress);
        }

        private int adaptiveFrameCount() {
            if(kind.equals("LINEAR")) return 2;
            int minimum=kind.equals("CUBIC_BEZIER")?Math.min(512,Math.max(16,segments.size()*4)):
                    (int)Math.min(512,Math.max(16,Math.ceil(Math.abs(turns)*16)));
            int intervals=16;
            while(intervals<minimum) intervals*=2;
            double[] a=new double[3],b=new double[3],p=new double[3],ta=new double[3],tb=new double[3];
            // Refine using sampled chord deviation and direction changes. Quarter points catch
            // S-curves whose midpoint lies on the chord. This is not a continuous error certificate;
            // work is capped at 512 intervals even when the sampled tolerance remains exceeded.
            for(;intervals<512;intervals*=2) {
                boolean refine=false;
                for(int i=0;i<intervals&&!refine;i++) {
                    double t0=(double)i/intervals,t1=(double)(i+1)/intervals;
                    evaluateInto(frameProgress(t0),a);evaluateInto(frameProgress(t1),b);
                    tangentInto(frameProgress(t0),ta);
                    for(int k=1;k<=4;k++) {
                        double f=k*.25,t=t0+(t1-t0)*f;
                        evaluateInto(frameProgress(t),p);tangentInto(frameProgress(t),tb);
                        double dx=p[0]-(a[0]+(b[0]-a[0])*f),dy=p[1]-(a[1]+(b[1]-a[1])*f),dz=p[2]-(a[2]+(b[2]-a[2])*f);
                        if(Math.hypot(Math.hypot(dx,dy),dz)>.0025||ta[0]*tb[0]+ta[1]*tb[1]+ta[2]*tb[2]<.9961946980917455) {
                            refine=true;break;
                        }
                    }
                }
                if(!refine) break;
            }
            return intervals+1;
        }

        private static void initialFrame(double fx,double fy,double fz,double[] right,double[] up,int offset) {
            double ux=Math.abs(fy)>.95?1:0,uy=Math.abs(fy)>.95?0:1,uz=0;
            double rx=uy*fz-uz*fy,ry=uz*fx-ux*fz,rz=ux*fy-uy*fx;
            double len=Math.hypot(Math.hypot(rx,ry),rz);
            if(len<1e-12){rx=1;ry=0;rz=0;}else{rx/=len;ry/=len;rz/=len;}
            right[offset]=rx;right[offset+1]=ry;right[offset+2]=rz;
            up[offset]=fy*rz-fz*ry;up[offset+1]=fz*rx-fx*rz;up[offset+2]=fx*ry-fy*rx;
        }

        private void subdivide(double t0, double t1, double[] p0, double[] p1, int depth, List<Double> tList, List<Double> sList) {
            double tm = 0.5 * (t0 + t1);
            double[] pm = new double[3];
            raw(tm, pm);

            double dx = p1[0] - p0[0], dy = p1[1] - p0[1], dz = p1[2] - p0[2];
            double direct = Math.hypot(Math.hypot(dx, dy), dz);

            double dx0 = pm[0] - p0[0], dy0 = pm[1] - p0[1], dz0 = pm[2] - p0[2];
            double l0 = Math.hypot(Math.hypot(dx0, dy0), dz0);

            double dx1 = p1[0] - pm[0], dy1 = p1[1] - pm[1], dz1 = p1[2] - pm[2];
            double l1 = Math.hypot(Math.hypot(dx1, dy1), dz1);

            double delta = (l0 + l1) - direct;

            double sagitta;
            if (direct > 1e-12) {
                double cx = dy0 * dz - dz0 * dy;
                double cy = dz0 * dx - dx0 * dz;
                double cz = dx0 * dy - dy0 * dx;
                sagitta = Math.hypot(Math.hypot(cx, cy), cz) / direct;
            } else {
                sagitta = l0;
            }

            double lDiff = Math.abs(l1 - l0);
            if ((delta > 1e-4 || sagitta > 1e-4 || lDiff > 1e-4) && depth < 10) {
                subdivide(t0, tm, p0, pm, depth + 1, tList, sList);
                subdivide(tm, t1, pm, p1, depth + 1, tList, sList);
            } else {
                double segLen = l0 + l1;
                double prevS = sList.get(sList.size() - 1);
                tList.add(t1);
                sList.add(prevS + segLen);
            }
        }
        public String id(){return id;} public String kind(){return kind;} public Space space(){return space;}
        public Vec3 start(){return start;} public Vec3 end(){return end;} public List<Segment> segments(){return segments;}
        public double turns(){return turns;} public boolean arcLength(){return arcLength;}
        /**
         * Diagnostic shape accessors for the raw-state comparator.
         *
         * <p>Two paths can share id/kind/space and still bend differently: a helix differs by
         * centre, radii, height and axis, an arc by angle. These expose only read-only scalars and
         * an immutable vector, so nothing mutable escapes, and they let the comparator see the
         * geometry rather than only its name.
         */
        public Vec3 centerForDiagnostics(){return center;}
        public double startRadiusForDiagnostics(){return startRadius;}
        public double endRadiusForDiagnostics(){return endRadius;}
        public double heightForDiagnostics(){return height;}
        public double angleForDiagnostics(){return angle;}
        public String axisForDiagnostics(){return axis;}
        /**
         * Remaining shape flags that change how the curve is evaluated.
         *
         * <p>A rotation-minimising frame or a closed loop evaluates the same control points
         * differently, and dynamic control-point programs move them per tick, so a comparator
         * that recorded only the points would treat two distinct paths as identical.
         */
        public boolean rotationMinimizingFramesForDiagnostics(){return rmf;}
        public boolean closedForDiagnostics(){return closed;}
        public List<VectorProgram> controlPointProgramsForDiagnostics(){return controlPointPrograms;}
        /** Retarget state for checkpoint codecs across Core packages; vectors are immutable. */
        public double resumeProgressForCheckpoint(){return resumeProgress;}
        public Vec3 heldPositionForCheckpoint(){return heldPosition;}
        public Vec3 seedRightForCheckpoint(){return seedRight;}
        public Vec3 seedUpForCheckpoint(){return seedUp;}
        public Vec3 seedForwardForCheckpoint(){return seedForward;}
        public boolean fixedRetargetFrameForCheckpoint(){return fixedRetargetFrame;}
        /** Reconstructs a retargeted path from validated checkpoint state. */
        public static Path restoreRetargeted(String id,Space space,List<Segment> segments,boolean arcLength,double resumeProgress,
                                      Vec3 heldPosition,Vec3 seedRight,Vec3 seedUp,Vec3 seedForward,boolean fixedRetargetFrame) {
            if(!Double.isFinite(resumeProgress)||resumeProgress<0||resumeProgress>=1||segments.size()!=1
                    ||heldPosition==null||seedRight==null||seedUp==null||seedForward==null)
                throw new CoreException("CORE_CHECKPOINT_PATH",id,"Invalid retargeted path checkpoint");
            return new Path(id,"CUBIC_BEZIER",space,null,null,segments,Vec3.ZERO,0,0,0,0,0,"Y",arcLength,List.of(),
                    resumeProgress,heldPosition,seedRight,seedUp,seedForward,fixedRetargetFrame);
        }
        public boolean hasDynamicControlPoints(){
            for(int i=0;i<controlPointPrograms.size();i++)if(!controlPointPrograms.get(i).isConstant())return true;
            return false;
        }
        public boolean dependsOnParameter(int slot) {
            for (var program : controlPointPrograms) for (var scalar : List.of(program.x(),program.y(),program.z())) {
                byte[] ops=scalar.opcodesInternal(); int[] operands=scalar.operandsInternal();
                for(int i=0;i<ops.length;i++) if(ops[i]==ScalarProgram.OP_PARAM&&operands[i]==slot)return true;
            }
            return false;
        }
        public Path withParameters(double[] values, double[] stack) {
            if(!hasDynamicControlPoints())return this;
            var points=new ArrayList<Vec3>(controlPointPrograms.size()); double[] out=new double[3];
            for(var program:controlPointPrograms) {
                ExpressionEvaluator.evaluateVector(program,values,stack,out);
                points.add(new Vec3(out[0],out[1],out[2]));
            }
            Vec3 nextStart=null,nextEnd=null; var nextSegments=new ArrayList<Segment>();
            if(kind.equals("LINEAR")) { nextStart=points.get(0); nextEnd=points.get(1); }
            else {
                for(int i=0;i<points.size();i+=4) {
                    if(i>0&&!points.get(i-1).equals(points.get(i)))
                        throw new CoreException("CORE_PATH_JOIN",id,"Parameterized Bézier segments must join exactly");
                    nextSegments.add(new Segment(points.get(i),points.get(i+1),points.get(i+2),points.get(i+3)));
                }
            }
            boolean unchanged=kind.equals("LINEAR")?Objects.equals(start,nextStart)&&Objects.equals(end,nextEnd):segments.equals(nextSegments);
            if(unchanged)return this;
            return new Path(id,kind,space,nextStart,nextEnd,nextSegments,center,startRadius,endRadius,turns,height,angle,axis,arcLength,controlPointPrograms).withFrames(rmf,closed);
        }
        public static Path retarget(String id,Space space,Vec3 current,Vec3 destination,double progress,
                                    Vec3 forward,Vec3 endForward,Vec3 right,Vec3 up,boolean arcLength) {
            if(!Double.isFinite(progress)||progress<0||progress>=1)
                throw new CoreException("CORE_PATH_TARGET_PROGRESS",id,"A running path must have progress in [0, 1) to accept a new target");
            Vec3 delta=new Vec3(destination.x()-current.x(),destination.y()-current.y(),destination.z()-current.z()); double distance=delta.length();
            Vec3 p1=current.add(forward.scale(distance/3.0));
            Vec3 endHandle=endForward.scale(distance/3.0);
            Vec3 p2=new Vec3(destination.x()-endHandle.x(),destination.y()-endHandle.y(),destination.z()-endHandle.z());
            var segment=new Segment(current,p1,p2,destination);
            return new Path(id,"CUBIC_BEZIER",space,null,null,List.of(segment),Vec3.ZERO,0,0,0,0,0,"Y",arcLength,List.of(),
                    progress,current,right,up,forward,distance<1e-12);
        }
        public Vec3 evaluate(double progress) {
            double[] out=new double[3]; evaluateInto(progress,out); return new Vec3(out[0],out[1],out[2]);
        }
        /** Position derivative with respect to global normalized component progress. */
        public void derivativeInto(double progress,double[] out) {
            if(!Double.isFinite(progress)||progress<0||progress>1)throw new CoreException("CORE_PATH_PROGRESS",id,"Progress within [0,1] required");
            if(heldPosition!=null&&progress<resumeProgress){out[0]=out[1]=out[2]=0;return;}
            double local=localProgress(progress),t=parameter(local),scale=heldPosition==null?1:1/(1-resumeProgress);
            if(lengths!=null&&lengths[lengths.length-1]>0) {
                double distance=local*lengths[lengths.length-1];int lo=0,hi=lengths.length-1;
                while(lo+1<hi){int mid=(lo+hi)>>>1;if(lengths[mid]<distance)lo=mid;else hi=mid;}
                double span=lengths[hi]-lengths[lo];scale*=span>1e-15?(params[hi]-params[lo])*lengths[lengths.length-1]/span:0;
            }
            if(kind.equals("LINEAR")){out[0]=(end.x()-start.x())*scale;out[1]=(end.y()-start.y())*scale;out[2]=(end.z()-start.z())*scale;}
            else if(kind.equals("CUBIC_BEZIER")) {
                double q=t*segments.size();int index=t==1?segments.size()-1:(int)q;double v=t==1?1:q-index,u=1-v;var s=segments.get(index);scale*=segments.size();
                out[0]=(3*u*u*(s.p1.x()-s.p0.x())+6*u*v*(s.p2.x()-s.p1.x())+3*v*v*(s.p3.x()-s.p2.x()))*scale;
                out[1]=(3*u*u*(s.p1.y()-s.p0.y())+6*u*v*(s.p2.y()-s.p1.y())+3*v*v*(s.p3.y()-s.p2.y()))*scale;
                out[2]=(3*u*u*(s.p1.z()-s.p0.z())+6*u*v*(s.p2.z()-s.p1.z())+3*v*v*(s.p3.z()-s.p2.z()))*scale;
            } else {
                double dr=endRadius-startRadius,theta=angle+2*Math.PI*turns*t,omega=2*Math.PI*turns,r=startRadius*(1-t)+endRadius*t;
                double a=dr*Math.cos(theta)-r*Math.sin(theta)*omega,b=dr*Math.sin(theta)+r*Math.cos(theta)*omega;
                out[0]=(axis.equals("X")?height:a)*scale;out[1]=(axis.equals("Y")?height:axis.equals("X")?a:b)*scale;out[2]=(axis.equals("Z")?height:b)*scale;
            }
        }
        public static Path retargetC1(String id,Space space,Vec3 current,Vec3 destination,double progress,
                Vec3 derivative,Vec3 endDerivative,Vec3 right,Vec3 up,Vec3 forward) {
            if(!Double.isFinite(progress)||progress<0||progress>=1)throw new CoreException("CORE_PATH_TARGET_PROGRESS",id,"Progress within [0,1) required");
            for(Vec3 value:new Vec3[]{current,destination,derivative,endDerivative,right,up,forward})
                if(value==null||!Double.isFinite(value.x())||!Double.isFinite(value.y())||!Double.isFinite(value.z()))throw new CoreException("CORE_PATH_TARGET",id,"Finite vectors required");
            double duration=1-progress;
            Vec3 p1=current.add(derivative.scale(duration/3)),p2=destination.add(endDerivative.scale(-duration/3));
            return new Path(id,"CUBIC_BEZIER",space,null,null,List.of(new Segment(current,p1,p2,destination)),Vec3.ZERO,0,0,0,0,0,"Y",false,List.of(),progress,current,right,up,forward,false);
        }
        public void evaluateInto(double progress,double[] out) {
            evaluateInto(progress,out,0);
        }
        public void evaluateInto(double progress,double[] out,int offset) {
            if(!Double.isFinite(progress)||progress<0||progress>1)
                throw new CoreException("CORE_PATH_PROGRESS",id,"Progress must be within [0, 1]");
            if(heldPosition!=null&&progress<=resumeProgress) {
                out[offset]=heldPosition.x();out[offset+1]=heldPosition.y();out[offset+2]=heldPosition.z();return;
            }
            double t=parameter(localProgress(progress));
            raw(t,out,offset);
            for(int i=0;i<3;i++) if(!Double.isFinite(out[offset+i]))
                throw new CoreException("CORE_VEC3",id,"Path position overflow");
        }
        private double parameter(double progress) {
            double t=progress;
            if(lengths!=null && progress>0 && progress<1 && lengths[lengths.length-1]>0) {
                double distance=progress*lengths[lengths.length-1];
                int lo=0,hi=lengths.length-1;
                while(lo+1<hi){int mid=(lo+hi)>>>1;if(lengths[mid]<distance)lo=mid;else hi=mid;}
                double span=lengths[hi]-lengths[lo];
                double frac=span<=1e-12?0:(distance-lengths[lo])/span;
                t=params[lo]+frac*(params[hi]-params[lo]);
            }
            return t;
        }
        private double localProgress(double progress) {
            return heldPosition==null?progress:Math.clamp((progress-resumeProgress)/(1.0-resumeProgress),0.0,1.0);
        }
        private void raw(double t,double[] out) {
            raw(t,out,0);
        }
        private void raw(double t,double[] out,int offset) {
            if(kind.equals("LINEAR")) {
                out[offset]=start.x()*(1-t)+end.x()*t; out[offset+1]=start.y()*(1-t)+end.y()*t; out[offset+2]=start.z()*(1-t)+end.z()*t;
            } else if(kind.equals("CUBIC_BEZIER")) {
                double q=t*segments.size(); int index=t==1?segments.size()-1:(int)q;
                double v=t==1?1:q-index,u=1-v; Segment s=segments.get(index);
                double a=u*u*u,b=3*u*u*v,c=3*u*v*v,d=v*v*v;
                out[offset]=a*s.p0.x()+b*s.p1.x()+c*s.p2.x()+d*s.p3.x();
                out[offset+1]=a*s.p0.y()+b*s.p1.y()+c*s.p2.y()+d*s.p3.y();
                out[offset+2]=a*s.p0.z()+b*s.p1.z()+c*s.p2.z()+d*s.p3.z();
            } else {
                double radius=startRadius*(1-t)+endRadius*t, theta=angle+2*Math.PI*turns*t;
                double a=radius*Math.cos(theta), b=radius*Math.sin(theta), h=height*t;
                out[offset]=center.x()+(axis.equals("X")?h:a);
                out[offset+1]=center.y()+(axis.equals("Y")?h:axis.equals("X")?a:b);
                out[offset+2]=center.z()+(axis.equals("Z")?h:b);
            }
        }
        private double rawCoordinate(double t,int component) {
            if(kind.equals("LINEAR")) {
                double a=component==0?start.x():component==1?start.y():start.z();
                double b=component==0?end.x():component==1?end.y():end.z();
                return a*(1-t)+b*t;
            }
            if(kind.equals("CUBIC_BEZIER")) {
                double q=t*segments.size();int index=t==1?segments.size()-1:(int)q;
                double v=t==1?1:q-index,u=1-v;Segment s=segments.get(index);
                Vec3 p0=s.p0(),p1=s.p1(),p2=s.p2(),p3=s.p3();
                double a=component==0?p0.x():component==1?p0.y():p0.z();
                double b=component==0?p1.x():component==1?p1.y():p1.z();
                double c=component==0?p2.x():component==1?p2.y():p2.z();
                double d=component==0?p3.x():component==1?p3.y():p3.z();
                return u*u*u*a+3*u*u*v*b+3*u*v*v*c+v*v*v*d;
            }
            double radius=startRadius*(1-t)+endRadius*t,theta=angle+2*Math.PI*turns*t;
            double a=radius*Math.cos(theta),b=radius*Math.sin(theta),h=height*t;
            return switch(component) {
                case 0 -> center.x()+(axis.equals("X")?h:a);
                case 1 -> center.y()+(axis.equals("Y")?h:axis.equals("X")?a:b);
                default -> center.z()+(axis.equals("Z")?h:b);
            };
        }
        /** Unit tangent in authoring space, following the same distance parameterization as evaluate. */
        public void tangentInto(double progress,double[] out) {
            tangentInto(progress,out,0);
        }
        public void tangentInto(double progress,double[] out,int offset) {
            if(!Double.isFinite(progress)||progress<0||progress>1)
                throw new CoreException("CORE_PATH_PROGRESS",id,"Progress must be within [0, 1]");
            if(seedForward!=null&&(progress<=resumeProgress||fixedRetargetFrame)) {
                out[offset]=seedForward.x();out[offset+1]=seedForward.y();out[offset+2]=seedForward.z();return;
            }
            double t=parameter(localProgress(progress)),dx,dy,dz;
            if(kind.equals("LINEAR")) {
                dx=end.x()-start.x();dy=end.y()-start.y();dz=end.z()-start.z();
            } else if(kind.equals("CUBIC_BEZIER")) {
                double q=t*segments.size();int index=t==1?segments.size()-1:(int)q;
                double v=t==1?1:q-index,u=1-v;Segment s=segments.get(index);
                dx=3*u*u*(s.p1.x()-s.p0.x())+6*u*v*(s.p2.x()-s.p1.x())+3*v*v*(s.p3.x()-s.p2.x());
                dy=3*u*u*(s.p1.y()-s.p0.y())+6*u*v*(s.p2.y()-s.p1.y())+3*v*v*(s.p3.y()-s.p2.y());
                dz=3*u*u*(s.p1.z()-s.p0.z())+6*u*v*(s.p2.z()-s.p1.z())+3*v*v*(s.p3.z()-s.p2.z());
            } else {
                double dr=endRadius-startRadius,theta=angle+2*Math.PI*turns*t,dtheta=2*Math.PI*turns;
                double radius=startRadius*(1-t)+endRadius*t;
                double da=dr*Math.cos(theta)-radius*Math.sin(theta)*dtheta;
                double db=dr*Math.sin(theta)+radius*Math.cos(theta)*dtheta;
                dx=axis.equals("X")?height:da;
                dy=axis.equals("Y")?height:axis.equals("X")?da:db;
                dz=axis.equals("Z")?height:db;
            }
            double length=Math.hypot(Math.hypot(dx,dy),dz);
            if(length<1e-12) {
                double a=Math.max(0,progress-1e-5),b=Math.min(1,progress+1e-5);
                if(b>a) {
                    double ta=parameter(a),tb=parameter(b);
                    dx=rawCoordinate(tb,0)-rawCoordinate(ta,0);
                    dy=rawCoordinate(tb,1)-rawCoordinate(ta,1);
                    dz=rawCoordinate(tb,2)-rawCoordinate(ta,2);
                    length=Math.hypot(Math.hypot(dx,dy),dz);
                }
            }
            if(length<1e-12){out[offset]=0;out[offset+1]=0;out[offset+2]=1;}
            else {out[offset]=dx/length;out[offset+1]=dy/length;out[offset+2]=dz/length;}
        }
        /** Stable right/up/forward basis generated by parallel transport along the path. */
        public void frameInto(double progress,double[] right,double[] up,double[] forward) {
            frameInto(progress,right,0,up,0,forward,0);
        }
        public void frameInto(double progress,double[] right,int rightOffset,double[] up,int upOffset,double[] forward,int forwardOffset) {
            if(!Double.isFinite(progress)||progress<0||progress>1)
                throw new CoreException("CORE_PATH_PROGRESS",id,"Progress must be within [0, 1]");
            if(seedForward!=null&&progress<=resumeProgress) {
                right[rightOffset]=seedRight.x();right[rightOffset+1]=seedRight.y();right[rightOffset+2]=seedRight.z();
                up[upOffset]=seedUp.x();up[upOffset+1]=seedUp.y();up[upOffset+2]=seedUp.z();
                forward[forwardOffset]=seedForward.x();forward[forwardOffset+1]=seedForward.y();forward[forwardOffset+2]=seedForward.z();return;
            }
            double q=localProgress(progress)*(frameForward.length/3-1);
            int a=(int)Math.floor(q),b=Math.min(frameForward.length/3-1,a+1);
            double t=q-a;
            int oa=a*3,ob=b*3;
            double fx=frameForward[oa]*(1-t)+frameForward[ob]*t;
            double fy=frameForward[oa+1]*(1-t)+frameForward[ob+1]*t;
            double fz=frameForward[oa+2]*(1-t)+frameForward[ob+2]*t;
            double fl=Math.hypot(Math.hypot(fx,fy),fz);
            if(fl<1e-12){fx=0;fy=0;fz=1;}else{fx/=fl;fy/=fl;fz/=fl;}
            double rx=frameRight[oa]*(1-t)+frameRight[ob]*t;
            double ry=frameRight[oa+1]*(1-t)+frameRight[ob+1]*t;
            double rz=frameRight[oa+2]*(1-t)+frameRight[ob+2]*t;
            double projection=rx*fx+ry*fy+rz*fz;
            rx-=projection*fx;ry-=projection*fy;rz-=projection*fz;
            double rl=Math.hypot(Math.hypot(rx,ry),rz);
            if(rl<1e-12) {
                double ux=Math.abs(fy)>.95?1:0,uy=Math.abs(fy)>.95?0:1;
                rx=uy*fz;ry=-ux*fz;rz=ux*fy-uy*fx;
                rl=Math.hypot(Math.hypot(rx,ry),rz);
                if(rl<1e-12){rx=1;ry=0;rz=0;}else{rx/=rl;ry/=rl;rz/=rl;}
            } else {rx/=rl;ry/=rl;rz/=rl;}
            right[rightOffset]=rx;right[rightOffset+1]=ry;right[rightOffset+2]=rz;
            up[upOffset]=fy*rz-fz*ry;up[upOffset+1]=fz*rx-fx*rz;up[upOffset+2]=fx*ry-fy*rx;
            forward[forwardOffset]=fx;forward[forwardOffset+1]=fy;forward[forwardOffset+2]=fz;
        }
        public List<Vec3> sample(int count) {
            if(count<1||count>4096) throw new CoreException("CORE_PATH_SEGMENTS",id,"Sample count must be within [1, 4096]");
            var result=new ArrayList<Vec3>(); for(int i=0;i<=count;i++) result.add(evaluate((double)i/count));
            return List.copyOf(result);
        }
    }
    public record ScalarKey(double time, double value) {}
    public record VectorKey(double time, Vec3 value) {}
    public record Driver(String property, Clock clock, Interpolation interpolation,
                         List<ScalarKey> scalarKeys, List<VectorKey> vec3Keys) {
        public Driver { scalarKeys = List.copyOf(scalarKeys); vec3Keys = List.copyOf(vec3Keys); }
        public double scalar(double time) {
            if (time <= scalarKeys.getFirst().time()) return scalarKeys.getFirst().value();
            for (int i = 1; i < scalarKeys.size(); i++) {
                var a = scalarKeys.get(i-1); var b = scalarKeys.get(i);
                if (time < b.time()) return interpolation == Interpolation.CONSTANT ? a.value()
                        : a.value() + (b.value()-a.value()) * interpolation.apply((time-a.time()) / (b.time()-a.time()));
            }
            return scalarKeys.getLast().value();
        }
        public Vec3 vector(double time) {
            if (time <= vec3Keys.getFirst().time()) return vec3Keys.getFirst().value();
            for (int i = 1; i < vec3Keys.size(); i++) {
                var a = vec3Keys.get(i-1); var b = vec3Keys.get(i);
                if (time < b.time()) return interpolation == Interpolation.CONSTANT ? a.value()
                        : a.value().mix(b.value(), interpolation.apply((time-a.time()) / (b.time()-a.time())));
            }
            return vec3Keys.getLast().value();
        }
        public void vectorInto(double time,double[] out) {
            vectorInto(time,out,0);
        }
        public void vectorInto(double time,double[] out,int offset) {
            VectorKey a=vec3Keys.getFirst(),b=a;
            double t=0;
            if(time>=vec3Keys.getLast().time()) a=b=vec3Keys.getLast();
            else if(time>a.time()) {
                for(int i=1;i<vec3Keys.size();i++) if(time<vec3Keys.get(i).time()) {
                    a=vec3Keys.get(i-1); b=vec3Keys.get(i);
                    t=interpolation.apply((time-a.time())/(b.time()-a.time())); break;
                }
            }
            out[offset]=a.value().x()*(1-t)+b.value().x()*t;
            out[offset+1]=a.value().y()*(1-t)+b.value().y()*t;
            out[offset+2]=a.value().z()*(1-t)+b.value().z()*t;
        }
        public double integrate(double from,double to) {
            if(to<=from)return 0;
            double sum=0,first=scalarKeys.getFirst().time(),last=scalarKeys.getLast().time();
            if(from<first)sum+=(Math.min(to,first)-from)*scalarKeys.getFirst().value();
            for(int i=1;i<scalarKeys.size();i++) {
                var a=scalarKeys.get(i-1); var b=scalarKeys.get(i);
                double left=Math.max(from,a.time()),right=Math.min(to,b.time());
                if(right<=left)continue;
                double width=b.time()-a.time(),u=(left-a.time())/width,v=(right-a.time())/width;
                sum+=(right-left)*a.value()+width*(b.value()-a.value())*(interpolation.integral(v)-interpolation.integral(u));
            }
            if(to>last)sum+=(to-Math.max(from,last))*scalarKeys.getLast().value();
            return sum;
        }
    }
    public enum ParticleShape { CYLINDER, SPHERE, DISC }
    public enum ParticleTrajectory { VERTICAL_SURGE, SPIRAL_UP, MEANDER }
    public enum DistortionPlane { HORIZONTAL_GROUND, CAMERA_FACING }
    public enum VolumeFieldShape { SPHERE, CYLINDER, CAPSULE, CONE, AURA_SHELL }
    public enum ElectricArcDistribution { SPHERE, CYLINDER, CONE }
    public enum ParticleSpawnShape { POINT, SPHERE, BOX, RING, CYLINDER, CONE, DISC }
    public enum ParticleFacing { CAMERA, VELOCITY, WORLD_ALIGNED }
    public enum ParticleSilhouette { TEXTURE, SOFT, SMOKE, FLAME }
    public enum RibbonFacing { CAMERA, SURFACE_NORMAL, FIXED_AXIS }

    public sealed interface GeometrySpec permits BillboardGeometry, AnnulusGeometry, ArcBladeGeometry, RingShellGeometry, DirectionalHullGeometry, SplineMeshGeometry, MetaballMeshGeometry, SdfMeshGeometry, SphereGeometry, CubeGeometry, PyramidGeometry, ConeGeometry, ParticleFieldGeometry, DistortionWaveGeometry, CustomMeshGeometry, VolumeFieldGeometry, ElectricArcFieldGeometry, GpuParticleGeometry, RibbonGeometry, ClothGeometry, RodGeometry {}
    public record ParticleTier(
            double ratio,
            double baseSize,
            double sizeVariance,
            double opacity,
            double twinkleSpeed,
            double r,
            double g,
            double b
    ) {
        public ParticleTier {
            if (!Double.isFinite(ratio) || ratio < 0 || ratio > 1)
                throw new CoreException("CORE_PARTICLE_TIER", "ratio", "Ratio must be within [0, 1]");
            if (!Double.isFinite(baseSize) || baseSize <= 0)
                throw new CoreException("CORE_PARTICLE_TIER", "base_size", "Base size must be > 0 and finite");
            if (!Double.isFinite(sizeVariance) || sizeVariance < 0)
                throw new CoreException("CORE_PARTICLE_TIER", "size_variance", "Size variance must be >= 0 and finite");
            if (!Double.isFinite(opacity) || opacity < 0 || opacity > 1)
                throw new CoreException("CORE_PARTICLE_TIER", "opacity", "Opacity must be within [0, 1]");
            if (!Double.isFinite(twinkleSpeed) || twinkleSpeed < 0)
                throw new CoreException("CORE_PARTICLE_TIER", "twinkle_speed", "Twinkle speed must be >= 0 and finite");
            if (!Double.isFinite(r) || r < 0 || r > 1 ||
                !Double.isFinite(g) || g < 0 || g > 1 ||
                !Double.isFinite(b) || b < 0 || b > 1)
                throw new CoreException("CORE_PARTICLE_TIER", "color", "Color channels must be within [0, 1]");
        }
    }
    public record ParticleFieldGeometry(
            int numParticles,
            ParticleShape shape,
            double minRadius,
            double maxRadius,
            double minHeight,
            double maxHeight,
            double speedMin,
            double speedMax,
            ParticleTrajectory trajectory,
            double wobbleFrequency,
            double wobbleAmplitude,
            List<ParticleTier> tiers
    ) implements GeometrySpec {
        public ParticleFieldGeometry {
            Objects.requireNonNull(shape, "shape");
            Objects.requireNonNull(trajectory, "trajectory");
            tiers = (tiers == null) ? List.of() : List.copyOf(tiers);
            if (numParticles <= 0 || numParticles > 4096)
                throw new CoreException("CORE_PARTICLE_FIELD", "num_particles", "Must be within [1, 4096]");
            if (!Double.isFinite(minRadius) || minRadius < 0)
                throw new CoreException("CORE_PARTICLE_FIELD", "min_radius", "Min radius must be >= 0 and finite");
            if (!Double.isFinite(maxRadius) || maxRadius < minRadius)
                throw new CoreException("CORE_PARTICLE_FIELD", "max_radius", "Max radius must be >= min_radius and finite");
            if (!Double.isFinite(minHeight))
                throw new CoreException("CORE_PARTICLE_FIELD", "min_height", "Min height must be finite");
            if (!Double.isFinite(maxHeight) || maxHeight < minHeight)
                throw new CoreException("CORE_PARTICLE_FIELD", "max_height", "Max height must be >= min_height and finite");
            if (!Double.isFinite(speedMin))
                throw new CoreException("CORE_PARTICLE_FIELD", "speed_min", "Speed min must be finite");
            if (!Double.isFinite(speedMax) || speedMax < speedMin)
                throw new CoreException("CORE_PARTICLE_FIELD", "speed_max", "Speed max must be >= speed_min and finite");
            if (!Double.isFinite(wobbleFrequency) || wobbleFrequency < 0)
                throw new CoreException("CORE_PARTICLE_FIELD", "wobble_frequency", "Wobble frequency must be >= 0 and finite");
            if (!Double.isFinite(wobbleAmplitude) || wobbleAmplitude < 0)
                throw new CoreException("CORE_PARTICLE_FIELD", "wobble_amplitude", "Wobble amplitude must be >= 0 and finite");
            if (tiers.size() > 16)
                throw new CoreException("CORE_PARTICLE_FIELD", "tiers", "Maximum of 16 tiers allowed");
            if (!tiers.isEmpty()) {
                double totalRatio = 0.0;
                for (var t : tiers) totalRatio += t.ratio();
                if (Math.abs(totalRatio - 1.0) > 0.05)
                    throw new CoreException("CORE_PARTICLE_FIELD", "tiers", "Sum of tier ratios must be ~1.0");
            }
        }

        public ParticleFieldGeometry(
                int numParticles,
                String shape,
                double minRadius,
                double maxRadius,
                double minHeight,
                double maxHeight,
                double speedMin,
                double speedMax,
                String trajectory,
                double wobbleFrequency,
                double wobbleAmplitude,
                List<ParticleTier> tiers
        ) {
            this(numParticles, ParticleShape.valueOf(shape), minRadius, maxRadius, minHeight, maxHeight,
                 speedMin, speedMax, ParticleTrajectory.valueOf(trajectory), wobbleFrequency, wobbleAmplitude, tiers);
        }
    }
    public record DistortionWaveGeometry(
            double period,
            double minRadius,
            double maxRadius,
            DistortionPlane plane,
            double maxAlpha,
            DistortionSolverSpec solver
    ) implements GeometrySpec {
        public DistortionWaveGeometry(double period,double minRadius,double maxRadius,DistortionPlane plane,double maxAlpha) {
            this(period,minRadius,maxRadius,plane,maxAlpha,null);
        }
        public DistortionWaveGeometry {
            Objects.requireNonNull(plane, "plane");
            if (!Double.isFinite(period) || period <= 0)
                throw new CoreException("CORE_DISTORTION_WAVE", "period", "Period must be > 0 and finite");
            if (!Double.isFinite(minRadius) || minRadius < 0)
                throw new CoreException("CORE_DISTORTION_WAVE", "min_radius", "Min radius must be >= 0 and finite");
            if (!Double.isFinite(maxRadius) || maxRadius < minRadius)
                throw new CoreException("CORE_DISTORTION_WAVE", "max_radius", "Max radius must be >= min_radius and finite");
            if (!Double.isFinite(maxAlpha) || maxAlpha < 0 || maxAlpha > 1)
                throw new CoreException("CORE_DISTORTION_WAVE", "max_alpha", "Max alpha must be within [0, 1]");
        }

        public DistortionWaveGeometry(double period, double minRadius, double maxRadius, String plane, double maxAlpha) {
            this(period, minRadius, maxRadius, DistortionPlane.valueOf(plane), maxAlpha);
        }
    }
    public record BillboardGeometry(double width, double height, ScalarProgram widthProgram, ScalarProgram heightProgram) implements GeometrySpec {
        public BillboardGeometry {
            if (widthProgram == null) widthProgram = ScalarProgram.constant(width);
            if (heightProgram == null) heightProgram = ScalarProgram.constant(height);
        }
        public BillboardGeometry(double width, double height) {
            this(width, height, null, null);
        }
    }
    public record AnnulusGeometry(
            double innerRadius,
            double outerRadius,
            GeometryPlane plane,
            ScalarProgram innerRadiusProgram,
            ScalarProgram outerRadiusProgram
    ) implements GeometrySpec {
        public AnnulusGeometry {
            Objects.requireNonNull(plane, "plane");
            if (innerRadiusProgram == null) innerRadiusProgram = ScalarProgram.constant(innerRadius);
            if (outerRadiusProgram == null) outerRadiusProgram = ScalarProgram.constant(outerRadius);
        }
        public AnnulusGeometry(double innerRadius, double outerRadius, GeometryPlane plane) {
            this(innerRadius, outerRadius, plane, null, null);
        }
        public AnnulusGeometry(double innerRadius, double outerRadius) {
            this(innerRadius, outerRadius, GeometryPlane.XY, null, null);
        }
    }
    public record ArcBladeGeometry(
            double centerlineRadius,
            double width,
            double startAngleDegrees,
            double arcAngleDegrees,
            int arcSegments,
            int widthSegments,
            double taperStart,
            double taperEnd,
            double thickness,
            GeometryPlane plane,
            ScalarProgram centerlineRadiusProgram,
            ScalarProgram widthProgram
    ) implements GeometrySpec {
        public ArcBladeGeometry {
            Objects.requireNonNull(plane, "plane");
            if (!Double.isFinite(centerlineRadius) || centerlineRadius <= 0)
                throw new CoreException("CORE_ARC_BLADE", "centerline_radius", "Centerline radius must be positive and finite");
            if (!Double.isFinite(width) || width <= 0)
                throw new CoreException("CORE_ARC_BLADE", "width", "Width must be positive and finite");
            if (width >= 2.0 * centerlineRadius)
                throw new CoreException("CORE_RANGE", "width", "Width must be strictly less than 2 * centerline_radius (inner radius must be positive)");
            if (!Double.isFinite(startAngleDegrees))
                throw new CoreException("CORE_ARC_BLADE", "start_angle_degrees", "Start angle must be finite");
            if (!Double.isFinite(arcAngleDegrees) || arcAngleDegrees <= 0 || arcAngleDegrees > 360)
                throw new CoreException("CORE_ARC_BLADE", "arc_angle_degrees", "Arc angle must be within (0, 360] degrees");
            if (arcSegments < 3 || arcSegments > 256)
                throw new CoreException("CORE_ARC_BLADE", "arc_segments", "Arc segments must be within [3, 256]");
            if (widthSegments < 1 || widthSegments > 32)
                throw new CoreException("CORE_ARC_BLADE", "width_segments", "Width segments must be within [1, 32]");
            if (!Double.isFinite(taperStart) || taperStart < 0 || taperStart >= 1)
                throw new CoreException("CORE_ARC_BLADE", "taper_start", "Taper start must be within [0, 1)");
            if (!Double.isFinite(taperEnd) || taperEnd < 0 || taperEnd >= 1)
                throw new CoreException("CORE_ARC_BLADE", "taper_end", "Taper end must be within [0, 1)");
            if (taperStart + taperEnd > 1.0)
                throw new CoreException("CORE_ARC_BLADE", "taper", "Sum of taper_start and taper_end must be <= 1.0");
            if (!Double.isFinite(thickness) || thickness < 0)
                throw new CoreException("CORE_ARC_BLADE", "thickness", "Thickness must be non-negative and finite");
            if (centerlineRadiusProgram == null) centerlineRadiusProgram = ScalarProgram.constant(centerlineRadius);
            if (widthProgram == null) widthProgram = ScalarProgram.constant(width);
        }
        public ArcBladeGeometry(double centerlineRadius, double width, double startAngleDegrees, double arcAngleDegrees,
                                int arcSegments, int widthSegments, double taperStart, double taperEnd, double thickness, GeometryPlane plane) {
            this(centerlineRadius, width, startAngleDegrees, arcAngleDegrees, arcSegments, widthSegments, taperStart, taperEnd, thickness, plane, null, null);
        }
        public ArcBladeGeometry(double centerlineRadius, double width, double startAngleDegrees, double arcAngleDegrees) {
            this(centerlineRadius, width, startAngleDegrees, arcAngleDegrees, 32, 1, 0.2, 0.2, 0.0, GeometryPlane.XY, null, null);
        }
    }
    public enum RingShellTopology {
        DOME,
        TORUS
    }
    public record RingShellGeometry(
            double centerlineRadius,
            double width,
            double height,
            RingShellTopology topology,
            boolean closedBottom,
            int ringSegments,
            int profileSegments,
            GeometryPlane plane,
            ScalarProgram centerlineRadiusProgram,
            ScalarProgram widthProgram
    ) implements GeometrySpec {
        public RingShellGeometry {
            Objects.requireNonNull(topology, "topology");
            Objects.requireNonNull(plane, "plane");
            if (!Double.isFinite(centerlineRadius) || centerlineRadius <= 0)
                throw new CoreException("CORE_RING_SHELL", "centerline_radius", "Centerline radius must be positive and finite");
            if (!Double.isFinite(width) || width <= 0)
                throw new CoreException("CORE_RING_SHELL", "width", "Width must be positive and finite");
            if (width >= 2.0 * centerlineRadius)
                throw new CoreException("CORE_RANGE", "width", "Width must be strictly less than 2 * centerline_radius (inner radius must be positive)");
            if (!Double.isFinite(height) || height <= 0)
                throw new CoreException("CORE_RING_SHELL", "height", "Height must be positive and finite");
            if (ringSegments < 3 || ringSegments > 256)
                throw new CoreException("CORE_RING_SHELL", "ring_segments", "Ring segments must be within [3, 256]");
            int minProfileSegments = topology == RingShellTopology.TORUS ? 3 : 2;
            if (profileSegments < minProfileSegments || profileSegments > 128)
                throw new CoreException("CORE_RING_SHELL", "profile_segments", "Profile segments must be within [" + minProfileSegments + ", 128] for " + topology);
            if (centerlineRadiusProgram == null) centerlineRadiusProgram = ScalarProgram.constant(centerlineRadius);
            if (widthProgram == null) widthProgram = ScalarProgram.constant(width);
        }
        public RingShellGeometry(double centerlineRadius, double width, double height,
                                 RingShellTopology topology, boolean closedBottom,
                                 int ringSegments, int profileSegments, GeometryPlane plane) {
            this(centerlineRadius, width, height, topology, closedBottom, ringSegments, profileSegments, plane, null, null);
        }
        public RingShellGeometry(double centerlineRadius, double width, double height) {
            this(centerlineRadius, width, height, RingShellTopology.DOME, false, 32, 16, GeometryPlane.XZ, null, null);
        }
    }
    public record DirectionalHullGeometry(
            double length,
            double radialScale,
            int facets,
            List<ScalarKey> profile,
            GeometryPivot pivot,
            ScalarProgram lengthProgram,
            ScalarProgram radialScaleProgram
    ) implements GeometrySpec {
        public DirectionalHullGeometry {
            profile = List.copyOf(profile);
            Objects.requireNonNull(pivot, "pivot");
            if (lengthProgram == null) lengthProgram = ScalarProgram.constant(length);
            if (radialScaleProgram == null) radialScaleProgram = ScalarProgram.constant(radialScale);
        }
        public DirectionalHullGeometry(double length, double radialScale, int facets, List<ScalarKey> profile, GeometryPivot pivot) {
            this(length, radialScale, facets, profile, pivot, null, null);
        }
        public DirectionalHullGeometry(double length, double radialScale, int facets, List<ScalarKey> profile) {
            this(length, radialScale, facets, profile, GeometryPivot.START, null, null);
        }
    }
    public enum SplineSection { CIRCLE, STAR, DIAMOND, RIBBON, CUSTOM }
    public record SplineSectionKey(double time, SplineSection section) {
        public SplineSectionKey {
            Objects.requireNonNull(section, "section");
        }
    }
    public record SplineSectionMorph(SplineSection from, SplineSection to, double weight) {}
    public record MetaballBall(Vec3 center, double radius) {
        public MetaballBall {
            Objects.requireNonNull(center, "center");
            if (Math.abs(center.x()) > 100 || Math.abs(center.y()) > 100 || Math.abs(center.z()) > 100)
                throw new CoreException("CORE_METABALL_MESH", "balls.center", "Ball centers must be within [-100, 100]");
            if (!Double.isFinite(radius) || radius < 0.01 || radius > 32)
                throw new CoreException("CORE_METABALL_MESH", "balls.radius", "Ball radius must be within [0.01, 32]");
        }
    }
    public record MetaballMeshGeometry(List<MetaballBall> balls, double smoothness, int resolution) implements GeometrySpec {
        public MetaballMeshGeometry {
            balls = List.copyOf(balls);
            if (balls.size() < 2 || balls.size() > 16)
                throw new CoreException("CORE_METABALL_MESH", "balls", "Metaball mesh requires 2 to 16 balls");
            if (!Double.isFinite(smoothness) || smoothness < 0 || smoothness > 4)
                throw new CoreException("CORE_METABALL_MESH", "smoothness", "Smoothness must be within [0, 4]");
            if (resolution < 8 || resolution > 40)
                throw new CoreException("CORE_METABALL_MESH", "resolution", "Resolution must be within [8, 40]");
        }
    }
    public enum SdfShapeKind { SPHERE, ROUNDED_BOX, CAPSULE, TORUS, CYLINDER, CONE, HEX_PRISM, OCTAHEDRON, STAR_PRISM, BEZIER_TUBE }
    public enum SdfNormalMode { SMOOTH, FLAT }
    public sealed interface SdfNode permits SdfPrimitive, SdfCsgNode, SdfFieldMorphNode, SdfShellNode, SdfRadialRepeatYNode, SdfRadialRepeatNode, SdfMirrorNode,
            SdfPlaneCutNode, SdfPlaneMirrorNode, SdfTranslateNode, SdfRotateNode, SdfShearNode, SdfScaleNode,
            SdfTwistNode, SdfTwistYNode, SdfTaperYNode, SdfBendYNode, SdfBendNode, SdfSplineBendNode,
            SdfSplineRepeatNode, SdfNoiseDisplaceNode, SdfGyroidCutNode, SdfVoronoiCutNode, SdfOffsetNode,
            SdfPrimitiveAnimationNode {}
    public sealed interface SdfPrimitive extends SdfNode permits SdfSphere, SdfRoundedBox, SdfCapsule, SdfTorus,
            SdfCylinder, SdfCone, SdfHexPrism, SdfOctahedron, SdfStarPrism, SdfBezierTube {
        Vec3 center();
        Vec3 rotationDegrees();
    }
    public record SdfSphere(Vec3 center, double radius, Vec3 rotationDegrees) implements SdfPrimitive {
        public SdfSphere {
            validateSdfCenter(center);
            validateSdfRotation(rotationDegrees);
            if (!Double.isFinite(radius) || radius < 0.01 || radius > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.radius", "Sphere radius must be within [0.01, 32]");
        }
        public SdfSphere(Vec3 center, double radius) { this(center, radius, Vec3.ZERO); }
    }
    public record SdfRoundedBox(Vec3 center, Vec3 halfExtents, double cornerRadius, Vec3 rotationDegrees) implements SdfPrimitive {
        public SdfRoundedBox {
            validateSdfCenter(center);
            validateSdfRotation(rotationDegrees);
            Objects.requireNonNull(halfExtents, "halfExtents");
            if (!Double.isFinite(halfExtents.x()) || halfExtents.x() < 0.01 || halfExtents.x() > 32
                    || !Double.isFinite(halfExtents.y()) || halfExtents.y() < 0.01 || halfExtents.y() > 32
                    || !Double.isFinite(halfExtents.z()) || halfExtents.z() < 0.01 || halfExtents.z() > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.half_extents", "Rounded box half-extents must be within [0.01, 32]");
            if (!Double.isFinite(cornerRadius) || cornerRadius < 0 || cornerRadius > Math.min(halfExtents.x(), Math.min(halfExtents.y(), halfExtents.z())))
                throw new CoreException("CORE_SDF_MESH", "primitives.corner_radius", "Corner radius must be between zero and the smallest half-extent");
        }
        public SdfRoundedBox(Vec3 center, Vec3 halfExtents, double cornerRadius) {
            this(center, halfExtents, cornerRadius, Vec3.ZERO);
        }
    }
    public record SdfCapsule(Vec3 center, double radius, double halfHeight, Vec3 rotationDegrees) implements SdfPrimitive {
        public SdfCapsule {
            validateSdfCenter(center);
            validateSdfRotation(rotationDegrees);
            if (!Double.isFinite(radius) || radius < 0.01 || radius > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.radius", "Capsule radius must be within [0.01, 32]");
            if (!Double.isFinite(halfHeight) || halfHeight < 0 || halfHeight > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.half_height", "Capsule half-height must be within [0, 32]");
        }
        public SdfCapsule(Vec3 center, double radius, double halfHeight) {
            this(center, radius, halfHeight, Vec3.ZERO);
        }
    }
    public record SdfTorus(Vec3 center, double majorRadius, double minorRadius, Vec3 rotationDegrees) implements SdfPrimitive {
        public SdfTorus {
            validateSdfCenter(center);
            validateSdfRotation(rotationDegrees);
            if (!Double.isFinite(majorRadius) || majorRadius < 0.01 || majorRadius > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.major_radius", "Torus major radius must be within [0.01, 32]");
            if (!Double.isFinite(minorRadius) || minorRadius < 0.01 || minorRadius > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.minor_radius", "Torus minor radius must be within [0.01, 32]");
        }
        public SdfTorus(Vec3 center, double majorRadius, double minorRadius) {
            this(center, majorRadius, minorRadius, Vec3.ZERO);
        }
    }
    public record SdfCylinder(Vec3 center, double radius, double halfHeight, Vec3 rotationDegrees) implements SdfPrimitive {
        public SdfCylinder {
            validateSdfCenter(center);
            validateSdfRotation(rotationDegrees);
            if (!Double.isFinite(radius) || radius < 0.01 || radius > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.radius", "Cylinder radius must be within [0.01, 32]");
            if (!Double.isFinite(halfHeight) || halfHeight < 0.01 || halfHeight > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.half_height", "Cylinder half-height must be within [0.01, 32]");
        }
        public SdfCylinder(Vec3 center, double radius, double halfHeight) { this(center, radius, halfHeight, Vec3.ZERO); }
    }
    /** A finite cone with its circular base at local -Y and its tip at local +Y. */
    public record SdfCone(Vec3 center, double radius, double halfHeight, Vec3 rotationDegrees) implements SdfPrimitive {
        public SdfCone {
            validateSdfCenter(center);
            validateSdfRotation(rotationDegrees);
            if (!Double.isFinite(radius) || radius < 0.01 || radius > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.radius", "Cone base radius must be within [0.01, 32]");
            if (!Double.isFinite(halfHeight) || halfHeight < 0.01 || halfHeight > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.half_height", "Cone half-height must be within [0.01, 32]");
        }
        public SdfCone(Vec3 center, double radius, double halfHeight) { this(center, radius, halfHeight, Vec3.ZERO); }
    }
    /** A regular hexagonal prism whose radius is measured from its center to a vertex. */
    public record SdfHexPrism(Vec3 center, double radius, double halfHeight, Vec3 rotationDegrees) implements SdfPrimitive {
        public SdfHexPrism {
            validateSdfCenter(center);
            validateSdfRotation(rotationDegrees);
            if (!Double.isFinite(radius) || radius < 0.01 || radius > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.radius", "Hex-prism vertex radius must be within [0.01, 32]");
            if (!Double.isFinite(halfHeight) || halfHeight < 0.01 || halfHeight > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.half_height", "Hex-prism half-height must be within [0.01, 32]");
        }
        public SdfHexPrism(Vec3 center, double radius, double halfHeight) { this(center, radius, halfHeight, Vec3.ZERO); }
    }
    /** A regular octahedron with vertices on the local coordinate axes. */
    public record SdfOctahedron(Vec3 center, double radius, Vec3 rotationDegrees) implements SdfPrimitive {
        public SdfOctahedron {
            validateSdfCenter(center);
            validateSdfRotation(rotationDegrees);
            if (!Double.isFinite(radius) || radius < 0.01 || radius > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.radius", "Octahedron radius must be within [0.01, 32]");
        }
        public SdfOctahedron(Vec3 center, double radius) { this(center, radius, Vec3.ZERO); }
    }
    /** An extruded regular star polygon with alternating outer and inner radii. */
    public record SdfStarPrism(Vec3 center, int points, double outerRadius, double innerRadius,
                               double halfHeight, Vec3 rotationDegrees) implements SdfPrimitive {
        public SdfStarPrism {
            validateSdfCenter(center);
            validateSdfRotation(rotationDegrees);
            if (points < 3 || points > 16)
                throw new CoreException("CORE_SDF_MESH", "primitives.points", "Star-prism points must be within [3, 16]");
            if (!Double.isFinite(outerRadius) || outerRadius < 0.01 || outerRadius > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.outer_radius", "Star-prism outer radius must be within [0.01, 32]");
            if (!Double.isFinite(innerRadius) || innerRadius < 0.01 || innerRadius >= outerRadius)
                throw new CoreException("CORE_SDF_MESH", "primitives.inner_radius", "Star-prism inner radius must be positive and smaller than its outer radius");
            if (!Double.isFinite(halfHeight) || halfHeight < 0.01 || halfHeight > 32)
                throw new CoreException("CORE_SDF_MESH", "primitives.half_height", "Star-prism half-height must be within [0.01, 32]");
        }
        public SdfStarPrism(Vec3 center, int points, double outerRadius, double innerRadius, double halfHeight) {
            this(center, points, outerRadius, innerRadius, halfHeight, Vec3.ZERO);
        }
    }
    /** A profiled tube swept along one cubic Bezier curve with optional frame twist and circumferential lobes. */
    public record SdfBezierTube(Vec3 center, List<Vec3> controlPoints, List<Double> radiusControlPoints,
                                double crossSectionRatio, int segments, Vec3 rotationDegrees,
                                List<ScalarKey> crossSectionRatioKeys,
                                Interpolation crossSectionRatioInterpolation,
                                boolean crossSectionRatioSpecified,
                                List<Double> twistProfileDegrees,
                                List<Double> crossSectionProfile,
                                List<Double> crossSectionExponentProfile,
                                int crossSectionLobeCount,
                                List<Double> crossSectionLobeProfile) implements SdfPrimitive {
        public SdfBezierTube {
            validateSdfCenter(center);
            validateSdfRotation(rotationDegrees);
            controlPoints = List.copyOf(Objects.requireNonNull(controlPoints, "controlPoints"));
            radiusControlPoints = List.copyOf(Objects.requireNonNull(radiusControlPoints, "radiusControlPoints"));
            crossSectionRatioKeys = crossSectionRatioKeys == null ? List.of() : List.copyOf(crossSectionRatioKeys);
            twistProfileDegrees = twistProfileDegrees == null ? List.of() : List.copyOf(twistProfileDegrees);
            crossSectionProfile = crossSectionProfile == null ? List.of() : List.copyOf(crossSectionProfile);
            crossSectionExponentProfile = crossSectionExponentProfile == null
                    ? List.of() : List.copyOf(crossSectionExponentProfile);
            crossSectionLobeProfile = crossSectionLobeProfile == null
                    ? List.of() : List.copyOf(crossSectionLobeProfile);
            if (crossSectionRatioInterpolation == null) crossSectionRatioInterpolation = Interpolation.SMOOTH_STEP;
            if (controlPoints.size() != 4)
                throw new CoreException("CORE_SDF_MESH", "primitives.control_points",
                        "Bezier tube requires exactly four cubic control points");
            for (Vec3 point : controlPoints) {
                if (point == null || Math.abs(point.x()) > 32 || Math.abs(point.y()) > 32 || Math.abs(point.z()) > 32)
                    throw new CoreException("CORE_SDF_MESH", "primitives.control_points",
                            "Bezier control-point offsets must be within [-32, 32]");
            }
            if (radiusControlPoints.size() != 4)
                throw new CoreException("CORE_SDF_MESH", "primitives.radius_profile",
                        "Bezier tube radius profile requires exactly four cubic control values");
            double maxRadius = 0.0;
            for (Double radius : radiusControlPoints) {
                if (radius == null || !Double.isFinite(radius) || radius < 0.0 || radius > 32.0)
                    throw new CoreException("CORE_SDF_MESH", "primitives.radius_profile",
                            "Bezier radius values must be within [0, 32]");
                maxRadius = Math.max(maxRadius, radius);
            }
            if (maxRadius <= 0.0)
                throw new CoreException("CORE_SDF_MESH", "primitives.radius_profile",
                        "Bezier tube radius profile must have a positive value");
            if (!Double.isFinite(crossSectionRatio) || crossSectionRatio < 0.05 || crossSectionRatio > 1.0)
                throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_ratio",
                        "Bezier tube cross-section ratio must be within [0.05, 1]");
            if (!crossSectionRatioKeys.isEmpty()) {
                if (crossSectionRatioKeys.size() < 2 || crossSectionRatioKeys.size() > 8)
                    throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_ratio",
                            "Animated Bezier cross-section ratio requires 2 to 8 keys");
                double previous = -1.0;
                for (ScalarKey key : crossSectionRatioKeys) {
                    if (key == null || !Double.isFinite(key.time()) || key.time() < 0.0 || key.time() > 1.0
                            || key.time() <= previous || !Double.isFinite(key.value())
                            || key.value() < 0.05 || key.value() > 1.0)
                        throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_ratio",
                                "Bezier cross-section keys must be ordered in [0, 1] with ratios in [0.05, 1]");
                    previous = key.time();
                }
                if (crossSectionRatioKeys.getFirst().time() != 0.0
                        || crossSectionRatioKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_ratio",
                            "Animated Bezier cross-section ratio keys must begin at 0 and end at 1");
            }
            if (!twistProfileDegrees.isEmpty()) {
                if (twistProfileDegrees.size() != 4)
                    throw new CoreException("CORE_SDF_MESH", "primitives.twist_profile_degrees",
                            "Bezier cross-section twist profile requires exactly four cubic control values");
                for (Double angle : twistProfileDegrees) {
                    if (angle == null || !Double.isFinite(angle) || angle < -720.0 || angle > 720.0)
                        throw new CoreException("CORE_SDF_MESH", "primitives.twist_profile_degrees",
                                "Bezier cross-section twist angles must be within [-720, 720] degrees");
                }
            }
            if (!crossSectionProfile.isEmpty()) {
                if (crossSectionProfile.size() != 4)
                    throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_profile",
                            "Bezier spatial cross-section profile requires exactly four cubic control values");
                double minimumProfileRatio = 1.0;
                for (Double ratio : crossSectionProfile) {
                    if (ratio == null || !Double.isFinite(ratio) || ratio < 0.05 || ratio > 1.0)
                        throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_profile",
                                "Bezier spatial cross-section ratios must be within [0.05, 1]");
                    minimumProfileRatio = Math.min(minimumProfileRatio, ratio);
                }
                double minimumLifetimeRatio = crossSectionRatioKeys.isEmpty() ? crossSectionRatio
                        : crossSectionRatioKeys.stream().mapToDouble(ScalarKey::value).min().orElse(crossSectionRatio);
                if (minimumLifetimeRatio * minimumProfileRatio < 0.05 - 1.0e-12)
                    throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_profile",
                            "Combined lifetime and spatial cross-section ratio must stay within [0.05, 1]");
            }
            if (!crossSectionExponentProfile.isEmpty()) {
                if (crossSectionExponentProfile.size() != 4)
                    throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_exponent_profile",
                            "Bezier cross-section exponent profile requires exactly four cubic control values");
                for (Double exponent : crossSectionExponentProfile) {
                    if (exponent == null || !Double.isFinite(exponent) || exponent < 1.0 || exponent > 8.0)
                        throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_exponent_profile",
                                "Bezier cross-section exponents must be within [1, 8]");
                }
            }
            if (crossSectionLobeProfile.isEmpty() != (crossSectionLobeCount == 0))
                throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_lobe_profile",
                        "Bezier lobe count and spatial lobe profile must be provided together");
            if (crossSectionLobeCount != 0 && (crossSectionLobeCount < 2 || crossSectionLobeCount > 16))
                throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_lobe_count",
                        "Bezier cross-section lobe count must be within [2, 16]");
            if (!crossSectionLobeProfile.isEmpty()) {
                if (crossSectionLobeProfile.size() != 4)
                    throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_lobe_profile",
                            "Bezier cross-section lobe profile requires exactly four cubic control values");
                for (Double amplitude : crossSectionLobeProfile) {
                    if (amplitude == null || !Double.isFinite(amplitude) || amplitude < -0.45 || amplitude > 0.45)
                        throw new CoreException("CORE_SDF_MESH", "primitives.cross_section_lobe_profile",
                                "Bezier cross-section lobe amplitudes must be within [-0.45, 0.45]");
                }
            }
            if (segments < 4 || segments > 64)
                throw new CoreException("CORE_SDF_MESH", "primitives.segments", "Bezier-tube segments must be within [4, 64]");
        }
        public double maximumRadius() { return radiusControlPoints.stream().mapToDouble(Double::doubleValue).max().orElse(0.0); }
        public double maximumBoundsRadius() {
            double maximumExponent = crossSectionExponentProfile.stream().mapToDouble(Double::doubleValue)
                    .max().orElse(2.0);
            double radialFactor = maximumExponent <= 2.0 ? 1.0
                    : Math.sqrt(2.0) * Math.pow(2.0, -1.0 / maximumExponent);
            double maximumLobeAmplitude = crossSectionLobeProfile.stream()
                    .mapToDouble(value -> Math.abs(value)).max().orElse(0.0);
            return maximumRadius() * radialFactor * (1.0 + maximumLobeAmplitude);
        }
        public boolean animatedCrossSectionRatio() { return !crossSectionRatioKeys.isEmpty(); }
        public int requiredOperatorVersion() {
            if (!crossSectionLobeProfile.isEmpty()) return 6;
            if (!crossSectionExponentProfile.isEmpty()) return 5;
            if (!crossSectionProfile.isEmpty()) return 4;
            if (!twistProfileDegrees.isEmpty()) return 3;
            return crossSectionRatioSpecified || animatedCrossSectionRatio() ? 2 : 1;
        }
        public double crossSectionRatioAt(double progress) {
            return crossSectionRatioKeys.isEmpty() ? crossSectionRatio
                    : sampleSdfScalarKeys(crossSectionRatioKeys, crossSectionRatioInterpolation,
                            Math.clamp(progress, 0.0, 1.0));
        }
        public double crossSectionProfileAt(double position) {
            if (crossSectionProfile.isEmpty()) return 1.0;
            double t = Math.clamp(position, 0.0, 1.0), u = 1.0 - t;
            return u * u * u * crossSectionProfile.get(0)
                    + 3.0 * u * u * t * crossSectionProfile.get(1)
                    + 3.0 * u * t * t * crossSectionProfile.get(2)
                    + t * t * t * crossSectionProfile.get(3);
        }
        public double crossSectionExponentAt(double position) {
            if (crossSectionExponentProfile.isEmpty()) return 2.0;
            double t = Math.clamp(position, 0.0, 1.0), u = 1.0 - t;
            return u * u * u * crossSectionExponentProfile.get(0)
                    + 3.0 * u * u * t * crossSectionExponentProfile.get(1)
                    + 3.0 * u * t * t * crossSectionExponentProfile.get(2)
                    + t * t * t * crossSectionExponentProfile.get(3);
        }
        public double crossSectionLobeAmplitudeAt(double position) {
            if (crossSectionLobeProfile.isEmpty()) return 0.0;
            double t = Math.clamp(position, 0.0, 1.0), u = 1.0 - t;
            return u * u * u * crossSectionLobeProfile.get(0)
                    + 3.0 * u * u * t * crossSectionLobeProfile.get(1)
                    + 3.0 * u * t * t * crossSectionLobeProfile.get(2)
                    + t * t * t * crossSectionLobeProfile.get(3);
        }
        public SdfBezierTube(Vec3 center, List<Vec3> controlPoints, List<Double> radiusControlPoints,
                             double crossSectionRatio, int segments, Vec3 rotationDegrees,
                             List<ScalarKey> crossSectionRatioKeys,
                             Interpolation crossSectionRatioInterpolation,
                             boolean crossSectionRatioSpecified,
                             List<Double> twistProfileDegrees,
                             List<Double> crossSectionProfile) {
            this(center, controlPoints, radiusControlPoints, crossSectionRatio, segments, rotationDegrees,
                    crossSectionRatioKeys, crossSectionRatioInterpolation, crossSectionRatioSpecified,
                    twistProfileDegrees, crossSectionProfile, List.of(), 0, List.of());
        }
        public SdfBezierTube(Vec3 center, List<Vec3> controlPoints, List<Double> radiusControlPoints,
                             double crossSectionRatio, int segments, Vec3 rotationDegrees,
                             List<ScalarKey> crossSectionRatioKeys,
                             Interpolation crossSectionRatioInterpolation,
                             boolean crossSectionRatioSpecified,
                             List<Double> twistProfileDegrees) {
            this(center, controlPoints, radiusControlPoints, crossSectionRatio, segments, rotationDegrees,
                    crossSectionRatioKeys, crossSectionRatioInterpolation, crossSectionRatioSpecified,
                    twistProfileDegrees, List.of(), List.of(), 0, List.of());
        }
        public SdfBezierTube(Vec3 center, List<Vec3> controlPoints, List<Double> radiusControlPoints,
                             double crossSectionRatio, int segments, Vec3 rotationDegrees,
                             List<ScalarKey> crossSectionRatioKeys,
                             Interpolation crossSectionRatioInterpolation,
                             boolean crossSectionRatioSpecified) {
            this(center, controlPoints, radiusControlPoints, crossSectionRatio, segments, rotationDegrees,
                    crossSectionRatioKeys, crossSectionRatioInterpolation, crossSectionRatioSpecified,
                    List.of(), List.of(), List.of(), 0, List.of());
        }
        public SdfBezierTube(Vec3 center, List<Vec3> controlPoints, List<Double> radiusControlPoints,
                             double crossSectionRatio, int segments, Vec3 rotationDegrees,
                             List<ScalarKey> crossSectionRatioKeys,
                             Interpolation crossSectionRatioInterpolation) {
            this(center, controlPoints, radiusControlPoints, crossSectionRatio, segments, rotationDegrees,
                    crossSectionRatioKeys, crossSectionRatioInterpolation,
                    crossSectionRatio != 1.0 || crossSectionRatioKeys != null && !crossSectionRatioKeys.isEmpty(),
                    List.of());
        }
        public SdfBezierTube(Vec3 center, List<Vec3> controlPoints, List<Double> radiusControlPoints,
                             double crossSectionRatio, int segments, Vec3 rotationDegrees) {
            this(center, controlPoints, radiusControlPoints, crossSectionRatio, segments, rotationDegrees,
                    List.of(), Interpolation.SMOOTH_STEP, crossSectionRatio != 1.0, List.of());
        }
        public SdfBezierTube(Vec3 center, List<Vec3> controlPoints, List<Double> radiusControlPoints,
                             int segments, Vec3 rotationDegrees) {
            this(center, controlPoints, radiusControlPoints, 1.0, segments, rotationDegrees);
        }
        public SdfBezierTube(Vec3 center, List<Vec3> controlPoints, List<Double> radiusControlPoints,
                             int segments) {
            this(center, controlPoints, radiusControlPoints, 1.0, segments, Vec3.ZERO);
        }
        public SdfBezierTube(Vec3 center, List<Vec3> controlPoints, double radius,
                             int segments, Vec3 rotationDegrees) {
            this(center, controlPoints, List.of(radius, radius, radius, radius), 1.0, segments, rotationDegrees);
        }
        public SdfBezierTube(Vec3 center, List<Vec3> controlPoints, double radius, int segments) {
            this(center, controlPoints, radius, segments, Vec3.ZERO);
        }
    }
    public record SdfPrimitiveScalarCurve(List<ScalarKey> keys, Interpolation interpolation) {
        public SdfPrimitiveScalarCurve {
            keys = List.copyOf(Objects.requireNonNull(keys, "keys"));
            if (interpolation == null) interpolation = Interpolation.SMOOTH_STEP;
            validateSdfPrimitiveCurve(keys);
            for (ScalarKey key : keys)
                if (key == null || !Double.isFinite(key.value()))
                    throw new CoreException("CORE_SDF_MESH", "primitives.animation", "Scalar animation values must be finite");
        }
        public double sample(double progress) { return sampleSdfScalarKeys(keys, interpolation, progress); }
        public double minimum() { return keys.stream().mapToDouble(ScalarKey::value).min().orElse(0.0); }
        public double maximum() { return keys.stream().mapToDouble(ScalarKey::value).max().orElse(0.0); }
    }
    public record SdfPrimitiveVectorCurve(List<VectorKey> keys, Interpolation interpolation) {
        public SdfPrimitiveVectorCurve {
            keys = List.copyOf(Objects.requireNonNull(keys, "keys"));
            if (interpolation == null) interpolation = Interpolation.SMOOTH_STEP;
            validateSdfPrimitiveCurve(keys);
            for (VectorKey key : keys)
                if (key == null || key.value() == null
                        || !Double.isFinite(key.value().x()) || !Double.isFinite(key.value().y())
                        || !Double.isFinite(key.value().z()))
                    throw new CoreException("CORE_SDF_MESH", "primitives.animation", "Vector animation values must be finite");
        }
        public Vec3 sample(double progress) { return sampleSdfVectorKeys(keys, interpolation, progress); }
    }
    /** Applies normalized lifetime curves directly to one SDF primitive's local parameters. */
    public record SdfPrimitiveAnimationNode(SdfPrimitive primitive,
                                            Map<String, SdfPrimitiveScalarCurve> scalarCurves,
                                            Map<String, SdfPrimitiveVectorCurve> vectorCurves) implements SdfNode {
        public SdfPrimitiveAnimationNode {
            Objects.requireNonNull(primitive, "primitive");
            var scalars = new TreeMap<String, SdfPrimitiveScalarCurve>();
            if (scalarCurves != null) scalars.putAll(scalarCurves);
            var vectors = new TreeMap<String, SdfPrimitiveVectorCurve>();
            if (vectorCurves != null) vectors.putAll(vectorCurves);
            if (scalars.isEmpty() && vectors.isEmpty())
                throw new CoreException("CORE_SDF_MESH", "primitives.animation", "Primitive animation must contain at least one curve");
            Set<String> allowedScalars = sdfPrimitiveScalarProperties(primitive);
            Set<String> allowedVectors = sdfPrimitiveVectorProperties(primitive);
            for (var entry : scalars.entrySet()) {
                if (!allowedScalars.contains(entry.getKey()) || entry.getValue() == null)
                    throw new CoreException("CORE_SDF_MESH", "primitives.animation." + entry.getKey(), "Scalar animation is not valid for this primitive");
                double[] range = sdfPrimitiveScalarRange(primitive, entry.getKey());
                for (ScalarKey key : entry.getValue().keys())
                    if (key.value() < range[0] || key.value() > range[1])
                        throw new CoreException("CORE_SDF_MESH", "primitives.animation." + entry.getKey(),
                                "Animated values must be within [" + range[0] + ", " + range[1] + "]");
            }
            for (var entry : vectors.entrySet()) {
                if (!allowedVectors.contains(entry.getKey()) || entry.getValue() == null)
                    throw new CoreException("CORE_SDF_MESH", "primitives.animation." + entry.getKey(), "Vector animation is not valid for this primitive");
                for (VectorKey key : entry.getValue().keys()) validateSdfPrimitiveVector(primitive, entry.getKey(), key.value());
            }
            if (primitive instanceof SdfRoundedBox box) {
                double minExtent = Math.min(vectorMinimum("half_extents", 0, box.halfExtents().x()),
                        Math.min(vectorMinimum("half_extents", 1, box.halfExtents().y()),
                                vectorMinimum("half_extents", 2, box.halfExtents().z())));
                if (scalarMaximum("corner_radius", box.cornerRadius()) > minExtent)
                    throw new CoreException("CORE_SDF_MESH", "primitives.animation.corner_radius",
                            "Corner radius must not exceed the smallest half-extent at any key");
            } else if (primitive instanceof SdfStarPrism star
                    && scalarMaximum("inner_radius", star.innerRadius())
                    >= scalarMinimum("outer_radius", star.outerRadius())) {
                throw new CoreException("CORE_SDF_MESH", "primitives.animation.inner_radius",
                        "Inner radius must remain smaller than outer radius throughout the animation");
            }
            scalarCurves = Collections.unmodifiableMap(scalars);
            vectorCurves = Collections.unmodifiableMap(vectors);
        }
        private static Set<String> sdfPrimitiveScalarProperties(SdfPrimitive primitive) {
            if (primitive instanceof SdfSphere || primitive instanceof SdfOctahedron) return Set.of("radius");
            if (primitive instanceof SdfRoundedBox) return Set.of("corner_radius");
            if (primitive instanceof SdfCapsule) return Set.of("radius", "half_height");
            if (primitive instanceof SdfTorus) return Set.of("major_radius", "minor_radius");
            if (primitive instanceof SdfCylinder || primitive instanceof SdfCone || primitive instanceof SdfHexPrism)
                return Set.of("radius", "half_height");
            if (primitive instanceof SdfStarPrism) return Set.of("outer_radius", "inner_radius", "half_height");
            return Set.of();
        }
        private static Set<String> sdfPrimitiveVectorProperties(SdfPrimitive primitive) {
            if (primitive instanceof SdfRoundedBox) return Set.of("center", "rotation_degrees", "half_extents");
            if (primitive instanceof SdfBezierTube) return Set.of("center", "rotation_degrees");
            return Set.of("center", "rotation_degrees");
        }
        private static double[] sdfPrimitiveScalarRange(SdfPrimitive primitive, String property) {
            if (property.equals("corner_radius")) return new double[]{0.0, 32.0};
            if (primitive instanceof SdfCapsule && property.equals("half_height")) return new double[]{0.0, 32.0};
            if (property.equals("radius") || property.equals("major_radius") || property.equals("minor_radius")
                    || property.equals("half_height") || property.equals("outer_radius") || property.equals("inner_radius"))
                return new double[]{0.01, 32.0};
            throw new CoreException("CORE_SDF_MESH", "primitives.animation." + property, "Unknown animated primitive parameter");
        }
        private static void validateSdfPrimitiveVector(SdfPrimitive primitive, String property, Vec3 value) {
            if (property.equals("center")) validateSdfCenter(value);
            else if (property.equals("rotation_degrees")) validateSdfRotation(value);
            else if (primitive instanceof SdfRoundedBox && property.equals("half_extents")) {
                if (value.x() < 0.01 || value.x() > 32 || value.y() < 0.01 || value.y() > 32
                        || value.z() < 0.01 || value.z() > 32)
                    throw new CoreException("CORE_SDF_MESH", "primitives.animation.half_extents", "Animated half-extents must be within [0.01, 32]");
            } else throw new CoreException("CORE_SDF_MESH", "primitives.animation." + property, "Unknown animated primitive vector");
        }
        private double scalarMinimum(String property, double fallback) {
            var curve = scalarCurves.get(property);
            return curve == null ? fallback : curve.minimum();
        }
        private double scalarMaximum(String property, double fallback) {
            var curve = scalarCurves.get(property);
            return curve == null ? fallback : curve.maximum();
        }
        private double vectorMinimum(String property, int axis, double fallback) {
            var curve = vectorCurves.get(property);
            if (curve == null) return fallback;
            return curve.keys().stream().mapToDouble(key -> axis == 0 ? key.value().x()
                    : axis == 1 ? key.value().y() : key.value().z()).min().orElse(fallback);
        }
        private double scalar(String property, double fallback, double progress) {
            var curve = scalarCurves.get(property);
            return curve == null ? fallback : curve.sample(progress);
        }
        private Vec3 vector(String property, Vec3 fallback, double progress) {
            var curve = vectorCurves.get(property);
            return curve == null ? fallback : curve.sample(progress);
        }
        public boolean animated() { return !scalarCurves.isEmpty() || !vectorCurves.isEmpty(); }
        public List<Double> sampledState(double progress) {
            var values = new ArrayList<Double>(scalarCurves.size() + vectorCurves.size() * 3);
            for (var entry : scalarCurves.entrySet()) values.add(entry.getValue().sample(progress));
            for (var entry : vectorCurves.entrySet()) {
                Vec3 value = entry.getValue().sample(progress);
                values.add(value.x()); values.add(value.y()); values.add(value.z());
            }
            return List.copyOf(values);
        }
        public SdfPrimitive primitiveAt(double progress) {
            Vec3 center = vector("center", primitive.center(), progress);
            Vec3 rotation = vector("rotation_degrees", primitive.rotationDegrees(), progress);
            if (primitive instanceof SdfSphere sphere)
                return new SdfSphere(center, scalar("radius", sphere.radius(), progress), rotation);
            if (primitive instanceof SdfRoundedBox box)
                return new SdfRoundedBox(center, vector("half_extents", box.halfExtents(), progress),
                        scalar("corner_radius", box.cornerRadius(), progress), rotation);
            if (primitive instanceof SdfCapsule capsule)
                return new SdfCapsule(center, scalar("radius", capsule.radius(), progress),
                        scalar("half_height", capsule.halfHeight(), progress), rotation);
            if (primitive instanceof SdfTorus torus)
                return new SdfTorus(center, scalar("major_radius", torus.majorRadius(), progress),
                        scalar("minor_radius", torus.minorRadius(), progress), rotation);
            if (primitive instanceof SdfCylinder cylinder)
                return new SdfCylinder(center, scalar("radius", cylinder.radius(), progress),
                        scalar("half_height", cylinder.halfHeight(), progress), rotation);
            if (primitive instanceof SdfCone cone)
                return new SdfCone(center, scalar("radius", cone.radius(), progress),
                        scalar("half_height", cone.halfHeight(), progress), rotation);
            if (primitive instanceof SdfHexPrism hex)
                return new SdfHexPrism(center, scalar("radius", hex.radius(), progress),
                        scalar("half_height", hex.halfHeight(), progress), rotation);
            if (primitive instanceof SdfOctahedron octahedron)
                return new SdfOctahedron(center, scalar("radius", octahedron.radius(), progress), rotation);
            if (primitive instanceof SdfStarPrism star)
                return new SdfStarPrism(center, star.points(), scalar("outer_radius", star.outerRadius(), progress),
                        scalar("inner_radius", star.innerRadius(), progress),
                        scalar("half_height", star.halfHeight(), progress), rotation);
            SdfBezierTube tube = (SdfBezierTube) primitive;
            return new SdfBezierTube(center, tube.controlPoints(), tube.radiusControlPoints(),
                    tube.crossSectionRatio(), tube.segments(), rotation, tube.crossSectionRatioKeys(),
                    tube.crossSectionRatioInterpolation(), tube.crossSectionRatioSpecified(),
                    tube.twistProfileDegrees(), tube.crossSectionProfile(), tube.crossSectionExponentProfile(),
                    tube.crossSectionLobeCount(), tube.crossSectionLobeProfile());
        }
    }
    public enum SdfOperationKind { UNION, SMOOTH_UNION, SUBTRACT, SMOOTH_SUBTRACT, INTERSECT, SMOOTH_INTERSECT }
    public record SdfOperation(SdfOperationKind kind, double smoothness, List<ScalarKey> smoothnessKeys,
                               Interpolation smoothnessInterpolation) {
        public SdfOperation {
            Objects.requireNonNull(kind, "kind");
            smoothnessKeys = smoothnessKeys == null ? List.of() : List.copyOf(smoothnessKeys);
            if (smoothnessInterpolation == null) smoothnessInterpolation = Interpolation.SMOOTH_STEP;
            if (!Double.isFinite(smoothness) || smoothness < 0 || smoothness > 4)
                throw new CoreException("CORE_SDF_MESH", "operations.smoothness", "Operation smoothness must be within [0, 4]");
            if (!smoothnessKeys.isEmpty()) {
                if (!kind.name().startsWith("SMOOTH_"))
                    throw new CoreException("CORE_SDF_MESH", "operations.smoothness", "Animated smoothness requires a smooth CSG operation");
                if (smoothnessKeys.size() < 2 || smoothnessKeys.size() > 8
                        || smoothnessKeys.getFirst().time() != 0.0 || smoothnessKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "operations.smoothness", "Animated operation smoothness requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1.0;
                for (ScalarKey key : smoothnessKeys) {
                    if (key == null || !Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1
                            || key.time() <= previous || !Double.isFinite(key.value()) || key.value() < 0 || key.value() > 4)
                        throw new CoreException("CORE_SDF_MESH", "operations.smoothness", "Operation smoothness keys must be ordered in [0, 1] with values in [0, 4]");
                    previous = key.time();
                }
            }
            if (!kind.name().startsWith("SMOOTH_") && (smoothness != 0 || !smoothnessKeys.isEmpty()))
                throw new CoreException("CORE_SDF_MESH", "operations.smoothness", "Hard operations must have zero smoothness");
        }
        public SdfOperation(SdfOperationKind kind, double smoothness) {
            this(kind, smoothness, List.of(), Interpolation.SMOOTH_STEP);
        }
        public SdfOperation(SdfOperationKind kind, List<ScalarKey> smoothnessKeys, Interpolation interpolation) {
            this(kind, smoothnessKeys == null || smoothnessKeys.isEmpty() ? 0.3 : smoothnessKeys.getFirst().value(),
                    smoothnessKeys, interpolation);
        }
        public boolean animated() { return !smoothnessKeys.isEmpty(); }
        public double smoothnessAt(double progress) {
            return smoothnessKeys.isEmpty() ? smoothness : sampleSdfScalarKeys(smoothnessKeys, smoothnessInterpolation, progress);
        }
        public double maximumSmoothness() {
            return smoothnessKeys.isEmpty() ? smoothness
                    : smoothnessKeys.stream().mapToDouble(ScalarKey::value).max().orElse(smoothness);
        }
    }
    public record SdfCsgNode(SdfOperation operation, SdfNode left, SdfNode right) implements SdfNode {
        public SdfCsgNode {
            Objects.requireNonNull(operation, "operation");
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(right, "right");
        }
    }

    /** Blends two signed-distance fields over normalized component progress. */
    public record SdfFieldMorphNode(double amount, List<ScalarKey> amountKeys,
                                    Interpolation amountInterpolation, SdfNode from, SdfNode to) implements SdfNode {
        public SdfFieldMorphNode {
            if (!Double.isFinite(amount) || amount < 0.0 || amount > 1.0)
                throw new CoreException("CORE_SDF_MESH", "expression.amount", "Field-morph amount must be within [0, 1]");
            amountKeys = amountKeys == null ? List.of() : List.copyOf(amountKeys);
            if (amountInterpolation == null) amountInterpolation = Interpolation.SMOOTH_STEP;
            if (!amountKeys.isEmpty()) {
                if (amountKeys.size() < 2 || amountKeys.size() > 8
                        || amountKeys.getFirst().time() != 0.0 || amountKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.amount", "Animated field morph requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1.0;
                for (ScalarKey key : amountKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0.0 || key.time() > 1.0 || key.time() <= previous
                            || !Double.isFinite(key.value()) || key.value() < 0.0 || key.value() > 1.0)
                        throw new CoreException("CORE_SDF_MESH", "expression.amount", "Field-morph keys must be ordered in [0, 1] with amounts in [0, 1]");
                    previous = key.time();
                }
            }
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
        }
        public SdfFieldMorphNode(double amount, SdfNode from, SdfNode to) {
            this(amount, List.of(), Interpolation.SMOOTH_STEP, from, to);
        }
        public SdfFieldMorphNode(List<ScalarKey> amountKeys, Interpolation interpolation, SdfNode from, SdfNode to) {
            this(amountKeys == null || amountKeys.isEmpty() ? 0.0 : amountKeys.getFirst().value(),
                    amountKeys, interpolation, from, to);
        }
        public boolean animated() { return !amountKeys.isEmpty(); }
        public double amountAt(double progress) {
            return amountKeys.isEmpty() ? amount : sampleSdfScalarKeys(amountKeys, amountInterpolation, progress);
        }
    }

    /** Turns the child surface into a hollow wall with an optional animated half-thickness. */
    public record SdfShellNode(double thickness, List<ScalarKey> thicknessKeys,
                               Interpolation thicknessInterpolation, SdfNode child) implements SdfNode {
        public SdfShellNode {
            if (!Double.isFinite(thickness) || thickness < 0.01 || thickness > 4.0)
                throw new CoreException("CORE_SDF_MESH", "expression.thickness", "Shell thickness must be within [0.01, 4] blocks");
            thicknessKeys = thicknessKeys == null ? List.of() : List.copyOf(thicknessKeys);
            if (thicknessInterpolation == null) thicknessInterpolation = Interpolation.SMOOTH_STEP;
            if (!thicknessKeys.isEmpty()) {
                if (thicknessKeys.size() < 2 || thicknessKeys.size() > 8
                        || thicknessKeys.getFirst().time() != 0.0 || thicknessKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.thickness", "Animated shell thickness requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (ScalarKey key : thicknessKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous
                            || !Double.isFinite(key.value()) || key.value() < 0.01 || key.value() > 4.0)
                        throw new CoreException("CORE_SDF_MESH", "expression.thickness", "Shell keys must be ordered in [0, 1] with thickness in [0.01, 4]");
                    previous = key.time();
                }
            }
            Objects.requireNonNull(child, "child");
        }
        public SdfShellNode(double thickness, SdfNode child) {
            this(thickness, List.of(), Interpolation.SMOOTH_STEP, child);
        }
        public SdfShellNode(List<ScalarKey> thicknessKeys, Interpolation interpolation, SdfNode child) {
            this(thicknessKeys == null || thicknessKeys.isEmpty() ? 0.01 : thicknessKeys.getFirst().value(),
                    thicknessKeys, interpolation, child);
        }
        public boolean animated() { return !thicknessKeys.isEmpty(); }
        public double thicknessAt(double progress) {
            return thicknessKeys.isEmpty() ? thickness : sampleSdfScalarKeys(thicknessKeys, thicknessInterpolation, progress);
        }
        public double maximumThickness() {
            return thicknessKeys.isEmpty() ? thickness
                    : thicknessKeys.stream().mapToDouble(ScalarKey::value).max().orElse(thickness);
        }
    }

    /** Repeats a child around the local Y axis with evenly spaced radial symmetry. */
    public record SdfRadialRepeatYNode(int count, SdfNode child) implements SdfNode {
        public SdfRadialRepeatYNode {
            if (count < 3 || count > 32)
                throw new CoreException("CORE_SDF_MESH", "expression.count", "Radial repeat count must be within [3, 32]");
            Objects.requireNonNull(child, "child");
        }
    }

    /** Repeats a child around an arbitrary local axis through a pivot. */
    public record SdfRadialRepeatNode(int count, Vec3 axis, Vec3 pivot, SdfNode child) implements SdfNode {
        public SdfRadialRepeatNode {
            if (count < 3 || count > 32)
                throw new CoreException("CORE_SDF_MESH", "expression.count", "Radial repeat count must be within [3, 32]");
            Objects.requireNonNull(axis, "axis");
            double length = axis.length();
            if (!Double.isFinite(length) || length < 1.0e-12)
                throw new CoreException("CORE_SDF_MESH", "expression.axis", "Radial-repeat axis must have non-zero finite length");
            axis = axis.scale(1.0 / length);
            Objects.requireNonNull(pivot, "pivot");
            if (Math.abs(pivot.x()) > 64 || Math.abs(pivot.y()) > 64 || Math.abs(pivot.z()) > 64)
                throw new CoreException("CORE_SDF_MESH", "expression.pivot", "Radial-repeat pivot must be within [-64, 64] blocks");
            Objects.requireNonNull(child, "child");
        }
    }

    /** Reflects a child field across one or more local coordinate planes through the origin. */
    public record SdfMirrorNode(boolean x, boolean y, boolean z, SdfNode child) implements SdfNode {
        public SdfMirrorNode {
            if (!x && !y && !z)
                throw new CoreException("CORE_SDF_MESH", "expression.axes", "Mirror requires at least one axis");
            Objects.requireNonNull(child, "child");
        }
    }

    /** Mirrors a child field across an arbitrary normalized local plane. */
    public record SdfPlaneMirrorNode(Vec3 normal, double offset, SdfNode child) implements SdfNode {
        public SdfPlaneMirrorNode {
            Objects.requireNonNull(normal, "normal");
            double length = Math.hypot(Math.hypot(normal.x(), normal.y()), normal.z());
            if (!Double.isFinite(length) || length < 1.0e-12)
                throw new CoreException("CORE_SDF_MESH", "expression.normal", "Plane-mirror normal must have non-zero finite length");
            normal = new Vec3(normal.x() / length, normal.y() / length, normal.z() / length);
            if (!Double.isFinite(offset) || offset < -64 || offset > 64)
                throw new CoreException("CORE_SDF_MESH", "expression.offset", "Plane-mirror offset must be within [-64, 64] blocks");
            Objects.requireNonNull(child, "child");
        }
    }

    /** Clips a child to the half-space dot(position, normal) <= offset, with an optional animated offset. */
    public record SdfPlaneCutNode(Vec3 normal, double offset, List<ScalarKey> offsetKeys,
                                  Interpolation offsetInterpolation, SdfNode child) implements SdfNode {
        public SdfPlaneCutNode {
            Objects.requireNonNull(normal, "normal");
            double length = Math.hypot(Math.hypot(normal.x(), normal.y()), normal.z());
            if (!Double.isFinite(length) || length < 1.0e-12)
                throw new CoreException("CORE_SDF_MESH", "expression.normal", "Plane-cut normal must have non-zero finite length");
            normal = new Vec3(normal.x() / length, normal.y() / length, normal.z() / length);
            if (!Double.isFinite(offset) || offset < -64 || offset > 64)
                throw new CoreException("CORE_SDF_MESH", "expression.offset", "Plane-cut offset must be within [-64, 64] blocks");
            offsetKeys = offsetKeys == null ? List.of() : List.copyOf(offsetKeys);
            if (offsetInterpolation == null) offsetInterpolation = Interpolation.SMOOTH_STEP;
            if (!offsetKeys.isEmpty()) {
                if (offsetKeys.size() < 2 || offsetKeys.size() > 8
                        || offsetKeys.getFirst().time() != 0.0 || offsetKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.offset", "Animated plane-cut offset requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (ScalarKey key : offsetKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous
                            || !Double.isFinite(key.value()) || key.value() < -64 || key.value() > 64)
                        throw new CoreException("CORE_SDF_MESH", "expression.offset", "Plane-cut keys must be ordered in [0, 1] with offsets in [-64, 64]");
                    previous = key.time();
                }
            }
            Objects.requireNonNull(child, "child");
        }
        public SdfPlaneCutNode(Vec3 normal, double offset, SdfNode child) {
            this(normal, offset, List.of(), Interpolation.SMOOTH_STEP, child);
        }
        public SdfPlaneCutNode(Vec3 normal, List<ScalarKey> offsetKeys,
                               Interpolation interpolation, SdfNode child) {
            this(normal, offsetKeys == null || offsetKeys.isEmpty() ? 0.0 : offsetKeys.getFirst().value(),
                    offsetKeys, interpolation, child);
        }
        public boolean animated() { return !offsetKeys.isEmpty(); }
        public double offsetAt(double progress) {
            return offsetKeys.isEmpty() ? offset : sampleSdfScalarKeys(offsetKeys, offsetInterpolation, progress);
        }
    }

    /** Translates one expression branch in local space, optionally moving it over component progress. */
    public record SdfTranslateNode(Vec3 translation, List<VectorKey> translationKeys,
                                   Interpolation translationInterpolation, SdfNode child) implements SdfNode {
        public SdfTranslateNode {
            validateSdfTranslation(translation);
            translationKeys = translationKeys == null ? List.of() : List.copyOf(translationKeys);
            if (translationInterpolation == null) translationInterpolation = Interpolation.SMOOTH_STEP;
            if (!translationKeys.isEmpty()) {
                if (translationKeys.size() < 2 || translationKeys.size() > 8
                        || translationKeys.getFirst().time() != 0.0 || translationKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.translation", "Animated translation requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (VectorKey key : translationKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous)
                        throw new CoreException("CORE_SDF_MESH", "expression.translation", "Translation keys must be ordered in [0, 1]");
                    validateSdfTranslation(key.value());
                    previous = key.time();
                }
            }
            Objects.requireNonNull(child, "child");
        }
        public SdfTranslateNode(Vec3 translation, SdfNode child) {
            this(translation, List.of(), Interpolation.SMOOTH_STEP, child);
        }
        public SdfTranslateNode(List<VectorKey> translationKeys, Interpolation interpolation, SdfNode child) {
            this(translationKeys == null || translationKeys.isEmpty() ? Vec3.ZERO : translationKeys.getFirst().value(),
                    translationKeys, interpolation, child);
        }
        public boolean animated() { return !translationKeys.isEmpty(); }
        public Vec3 translationAt(double progress) {
            return translationKeys.isEmpty() ? translation : sampleSdfVectorKeys(translationKeys, translationInterpolation, progress);
        }
        public Vec3 minimumTranslation() {
            return translationKeys.isEmpty() ? translation : new Vec3(
                    translationKeys.stream().mapToDouble(key -> key.value().x()).min().orElse(translation.x()),
                    translationKeys.stream().mapToDouble(key -> key.value().y()).min().orElse(translation.y()),
                    translationKeys.stream().mapToDouble(key -> key.value().z()).min().orElse(translation.z()));
        }
        public Vec3 maximumTranslation() {
            return translationKeys.isEmpty() ? translation : new Vec3(
                    translationKeys.stream().mapToDouble(key -> key.value().x()).max().orElse(translation.x()),
                    translationKeys.stream().mapToDouble(key -> key.value().y()).max().orElse(translation.y()),
                    translationKeys.stream().mapToDouble(key -> key.value().z()).max().orElse(translation.z()));
        }
    }

    /** Rotates one expression branch in its local space around an explicit pivot. */
    public record SdfRotateNode(Vec3 rotationDegrees, List<VectorKey> rotationKeys,
                                Interpolation rotationInterpolation, Vec3 pivot, SdfNode child) implements SdfNode {
        public SdfRotateNode {
            validateSdfTransformRotation(rotationDegrees);
            rotationKeys = rotationKeys == null ? List.of() : List.copyOf(rotationKeys);
            if (rotationInterpolation == null) rotationInterpolation = Interpolation.SMOOTH_STEP;
            if (!rotationKeys.isEmpty()) {
                if (rotationKeys.size() < 2 || rotationKeys.size() > 8
                        || rotationKeys.getFirst().time() != 0.0 || rotationKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.rotation_degrees",
                            "Animated rotation requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (VectorKey key : rotationKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous)
                        throw new CoreException("CORE_SDF_MESH", "expression.rotation_degrees",
                                "Rotation keys must be ordered in [0, 1]");
                    validateSdfTransformRotation(key.value());
                    previous = key.time();
                }
            }
            Objects.requireNonNull(pivot, "pivot");
            if (!Double.isFinite(pivot.x()) || !Double.isFinite(pivot.y()) || !Double.isFinite(pivot.z())
                    || Math.abs(pivot.x()) > 64 || Math.abs(pivot.y()) > 64 || Math.abs(pivot.z()) > 64)
                throw new CoreException("CORE_SDF_MESH", "expression.pivot",
                        "SDF rotation pivot components must be finite and within [-64, 64]");
            Objects.requireNonNull(child, "child");
        }
        public SdfRotateNode(Vec3 rotationDegrees, Vec3 pivot, SdfNode child) {
            this(rotationDegrees, List.of(), Interpolation.SMOOTH_STEP, pivot, child);
        }
        public SdfRotateNode(Vec3 rotationDegrees, SdfNode child) {
            this(rotationDegrees, Vec3.ZERO, child);
        }
        public SdfRotateNode(List<VectorKey> rotationKeys, Interpolation interpolation, Vec3 pivot, SdfNode child) {
            this(rotationKeys == null || rotationKeys.isEmpty() ? Vec3.ZERO : rotationKeys.getFirst().value(),
                    rotationKeys, interpolation, pivot, child);
        }
        public boolean animated() { return !rotationKeys.isEmpty(); }
        public Vec3 rotationAt(double progress) {
            return rotationKeys.isEmpty() ? rotationDegrees
                    : sampleSdfVectorKeys(rotationKeys, rotationInterpolation, progress);
        }
    }


    /** Six row-major off-diagonal coefficients for an invertible local shear. */
    public record SdfShearCoefficients(double xFromY, double xFromZ, double yFromX, double yFromZ,
                                       double zFromX, double zFromY) {
        public SdfShearCoefficients {
            validateSdfShear(xFromY, xFromZ, yFromX, yFromZ, zFromX, zFromY);
        }

        public SdfShearCoefficients mix(SdfShearCoefficients other, double amount) {
            return new SdfShearCoefficients(
                    xFromY + (other.xFromY - xFromY) * amount,
                    xFromZ + (other.xFromZ - xFromZ) * amount,
                    yFromX + (other.yFromX - yFromX) * amount,
                    yFromZ + (other.yFromZ - yFromZ) * amount,
                    zFromX + (other.zFromX - zFromX) * amount,
                    zFromY + (other.zFromY - zFromY) * amount);
        }
    }
    public record SdfShearKey(double time, SdfShearCoefficients value) {}

    /** Applies a bounded, invertible local shear using six row-major off-diagonal coefficients. */
    public record SdfShearNode(double xFromY, double xFromZ, double yFromX, double yFromZ,
                               double zFromX, double zFromY, Vec3 pivot, List<SdfShearKey> shearKeys,
                               Interpolation shearInterpolation, SdfNode child) implements SdfNode {
        public SdfShearNode {
            validateSdfShear(xFromY, xFromZ, yFromX, yFromZ, zFromX, zFromY);
            Objects.requireNonNull(pivot, "pivot");
            if (!Double.isFinite(pivot.x()) || !Double.isFinite(pivot.y()) || !Double.isFinite(pivot.z())
                    || Math.abs(pivot.x()) > 64 || Math.abs(pivot.y()) > 64 || Math.abs(pivot.z()) > 64)
                throw new CoreException("CORE_SDF_MESH", "expression.pivot",
                        "SDF shear pivot components must be finite and within [-64, 64]");
            shearKeys = shearKeys == null ? List.of() : List.copyOf(shearKeys);
            if (shearInterpolation == null) shearInterpolation = Interpolation.SMOOTH_STEP;
            if (!shearKeys.isEmpty()) {
                if (shearKeys.size() < 2 || shearKeys.size() > 8
                        || shearKeys.getFirst().time() != 0.0 || shearKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.shear",
                            "Animated shear requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (SdfShearKey key : shearKeys) {
                    if (key == null || !Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1
                            || key.time() <= previous || key.value() == null)
                        throw new CoreException("CORE_SDF_MESH", "expression.shear",
                                "Shear keys must be ordered in [0, 1] and contain six valid coefficients");
                    previous = key.time();
                }
            }
            Objects.requireNonNull(child, "child");
        }
        public SdfShearNode(double xFromY, double xFromZ, double yFromX, double yFromZ,
                            double zFromX, double zFromY, Vec3 pivot, SdfNode child) {
            this(xFromY, xFromZ, yFromX, yFromZ, zFromX, zFromY, pivot, List.of(),
                    Interpolation.SMOOTH_STEP, child);
        }
        public SdfShearNode(double xFromY, double xFromZ, double yFromX, double yFromZ,
                            double zFromX, double zFromY, SdfNode child) {
            this(xFromY, xFromZ, yFromX, yFromZ, zFromX, zFromY, Vec3.ZERO, child);
        }
        public boolean animated() { return !shearKeys.isEmpty(); }
        public SdfShearCoefficients shearAt(double progress) {
            return shearKeys.isEmpty()
                    ? new SdfShearCoefficients(xFromY, xFromZ, yFromX, yFromZ, zFromX, zFromY)
                    : sampleSdfShearKeys(shearKeys, shearInterpolation, progress);
        }
    }


    /** Scales one expression branch in local space around an explicit pivot. */
    public record SdfScaleNode(Vec3 scale, List<VectorKey> scaleKeys, Interpolation scaleInterpolation,
                               Vec3 pivot, SdfNode child) implements SdfNode {
        public SdfScaleNode {
            validateSdfScale(scale);
            scaleKeys = scaleKeys == null ? List.of() : List.copyOf(scaleKeys);
            if (scaleInterpolation == null) scaleInterpolation = Interpolation.SMOOTH_STEP;
            if (!scaleKeys.isEmpty()) {
                if (scaleKeys.size() < 2 || scaleKeys.size() > 8
                        || scaleKeys.getFirst().time() != 0.0 || scaleKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.scale",
                            "Animated scale requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (VectorKey key : scaleKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous)
                        throw new CoreException("CORE_SDF_MESH", "expression.scale",
                                "Scale keys must be ordered in [0, 1]");
                    validateSdfScale(key.value());
                    previous = key.time();
                }
            }
            Objects.requireNonNull(pivot, "pivot");
            if (!Double.isFinite(pivot.x()) || !Double.isFinite(pivot.y()) || !Double.isFinite(pivot.z())
                    || Math.abs(pivot.x()) > 64 || Math.abs(pivot.y()) > 64 || Math.abs(pivot.z()) > 64)
                throw new CoreException("CORE_SDF_MESH", "expression.pivot",
                        "SDF scale pivot components must be finite and within [-64, 64]");
            Objects.requireNonNull(child, "child");
        }
        public SdfScaleNode(Vec3 scale, Vec3 pivot, SdfNode child) {
            this(scale, List.of(), Interpolation.SMOOTH_STEP, pivot, child);
        }
        public SdfScaleNode(Vec3 scale, SdfNode child) {
            this(scale, Vec3.ZERO, child);
        }
        public SdfScaleNode(List<VectorKey> scaleKeys, Interpolation interpolation, Vec3 pivot, SdfNode child) {
            this(scaleKeys == null || scaleKeys.isEmpty() ? new Vec3(1, 1, 1) : scaleKeys.getFirst().value(),
                    scaleKeys, interpolation, pivot, child);
        }
        public boolean animated() { return !scaleKeys.isEmpty(); }
        public Vec3 scaleAt(double progress) {
            return scaleKeys.isEmpty() ? scale : sampleSdfVectorKeys(scaleKeys, scaleInterpolation, progress);
        }
        public Vec3 minimumScale() {
            return scaleKeys.isEmpty() ? scale : new Vec3(
                    scaleKeys.stream().mapToDouble(key -> key.value().x()).min().orElse(scale.x()),
                    scaleKeys.stream().mapToDouble(key -> key.value().y()).min().orElse(scale.y()),
                    scaleKeys.stream().mapToDouble(key -> key.value().z()).min().orElse(scale.z()));
        }
        public Vec3 maximumScale() {
            return scaleKeys.isEmpty() ? scale : new Vec3(
                    scaleKeys.stream().mapToDouble(key -> key.value().x()).max().orElse(scale.x()),
                    scaleKeys.stream().mapToDouble(key -> key.value().y()).max().orElse(scale.y()),
                    scaleKeys.stream().mapToDouble(key -> key.value().z()).max().orElse(scale.z()));
        }
    }

    private static double sampleSdfScalarKeys(List<ScalarKey> keys, Interpolation interpolation, double progress) {
        double t = Math.clamp(progress, 0.0, 1.0);
        if (t <= keys.getFirst().time()) return keys.getFirst().value();
        for (int i = 1; i < keys.size(); i++) {
            ScalarKey left = keys.get(i - 1), right = keys.get(i);
            boolean beforeRightKey = interpolation == Interpolation.CONSTANT
                    ? t < right.time()
                    : t <= right.time();
            if (beforeRightKey) {
                if (interpolation == Interpolation.CONSTANT) return left.value();
                double fraction = (t - left.time()) / (right.time() - left.time());
                double eased = interpolation.apply(fraction);
                return left.value() + eased * (right.value() - left.value());
            }
        }
        return keys.getLast().value();
    }

    private static Vec3 sampleSdfVectorKeys(List<VectorKey> keys, Interpolation interpolation, double progress) {
        double t = Math.clamp(progress, 0.0, 1.0);
        if (t <= keys.getFirst().time()) return keys.getFirst().value();
        for (int i = 1; i < keys.size(); i++) {
            VectorKey left = keys.get(i - 1), right = keys.get(i);
            boolean beforeRightKey = interpolation == Interpolation.CONSTANT
                    ? t < right.time()
                    : t <= right.time();
            if (beforeRightKey) {
                if (interpolation == Interpolation.CONSTANT) return left.value();
                double fraction = (t - left.time()) / (right.time() - left.time());
                return left.value().mix(right.value(), interpolation.apply(fraction));
            }
        }
        return keys.getLast().value();
    }

    private static SdfShearCoefficients sampleSdfShearKeys(List<SdfShearKey> keys,
                                                            Interpolation interpolation, double progress) {
        double t = Math.clamp(progress, 0.0, 1.0);
        if (t <= keys.getFirst().time()) return keys.getFirst().value();
        for (int i = 1; i < keys.size(); i++) {
            SdfShearKey left = keys.get(i - 1), right = keys.get(i);
            boolean beforeRightKey = interpolation == Interpolation.CONSTANT
                    ? t < right.time()
                    : t <= right.time();
            if (beforeRightKey) {
                if (interpolation == Interpolation.CONSTANT) return left.value();
                double fraction = (t - left.time()) / (right.time() - left.time());
                return left.value().mix(right.value(), interpolation.apply(fraction));
            }
        }
        return keys.getLast().value();
    }

    /** Warps an SDF branch by rotating its XZ domain around the local Y axis as Y changes. */
    public record SdfTwistYNode(double strength, List<ScalarKey> strengthKeys,
                                Interpolation strengthInterpolation, SdfNode child) implements SdfNode {
        public SdfTwistYNode {
            if (!Double.isFinite(strength) || strength < -24 || strength > 24)
                throw new CoreException("CORE_SDF_MESH", "expression.strength", "Twist strength must be within [-24, 24] radians per block");
            strengthKeys = strengthKeys == null ? List.of() : List.copyOf(strengthKeys);
            if (strengthInterpolation == null) strengthInterpolation = Interpolation.SMOOTH_STEP;
            if (!strengthKeys.isEmpty()) {
                if (strengthKeys.size() < 2 || strengthKeys.size() > 8
                        || strengthKeys.getFirst().time() != 0.0 || strengthKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.strength", "Animated twist strength requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (ScalarKey key : strengthKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous
                            || !Double.isFinite(key.value()) || key.value() < -24 || key.value() > 24)
                        throw new CoreException("CORE_SDF_MESH", "expression.strength", "Twist keys must be ordered in [0, 1] with values in [-24, 24]");
                    previous = key.time();
                }
            }
            Objects.requireNonNull(child, "child");
        }
        public SdfTwistYNode(double strength, SdfNode child) {
            this(strength, List.of(), Interpolation.SMOOTH_STEP, child);
        }
        public SdfTwistYNode(List<ScalarKey> strengthKeys, Interpolation interpolation, SdfNode child) {
            this(strengthKeys == null || strengthKeys.isEmpty() ? 0.0 : strengthKeys.getFirst().value(),
                    strengthKeys, interpolation, child);
        }
        public boolean animated() { return !strengthKeys.isEmpty(); }
        public double strengthAt(double progress) {
            if (strengthKeys.isEmpty()) return strength;
            return sampleSdfScalarKeys(strengthKeys, strengthInterpolation, progress);
        }
    }
    /** Twists an expression branch around an arbitrary local axis and pivot. */
    public record SdfTwistNode(Vec3 axis, List<VectorKey> axisKeys, Interpolation axisInterpolation,
                               Vec3 pivot, double strength, List<ScalarKey> strengthKeys,
                               Interpolation strengthInterpolation, SdfNode child) implements SdfNode {
        public SdfTwistNode {
            Objects.requireNonNull(axis, "axis");
            axisKeys = axisKeys == null ? List.of() : List.copyOf(axisKeys);
            if (axisInterpolation == null) axisInterpolation = Interpolation.SMOOTH_STEP;
            if (!axisKeys.isEmpty()) {
                if (axisKeys.size() < 2 || axisKeys.size() > 8
                        || axisKeys.getFirst().time() != 0.0 || axisKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.axis",
                            "Animated twist axis requires 2 to 8 keys beginning at 0 and ending at 1");
                var normalizedKeys = new ArrayList<VectorKey>(axisKeys.size());
                double previousTime = -1.0;
                Vec3 previousAxis = null;
                for (VectorKey key : axisKeys) {
                    if (key == null || !Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1
                            || key.time() <= previousTime || key.value() == null)
                        throw new CoreException("CORE_SDF_MESH", "expression.axis",
                                "Twist axis keys must be ordered in [0, 1] and contain non-zero vectors");
                    double length = key.value().length();
                    if (!Double.isFinite(length) || length < 1e-9)
                        throw new CoreException("CORE_SDF_MESH", "expression.axis",
                                "Twist axis key vectors must be finite and non-zero");
                    Vec3 normalized = key.value().scale(1.0 / length);
                    if (previousAxis != null && previousAxis.dot(normalized) <= -0.999)
                        throw new CoreException("CORE_SDF_MESH", "expression.axis",
                                "Adjacent twist axis keys cannot point in opposite directions");
                    normalizedKeys.add(new VectorKey(key.time(), normalized));
                    previousAxis = normalized;
                    previousTime = key.time();
                }
                axisKeys = List.copyOf(normalizedKeys);
                axis = axisKeys.getFirst().value();
            } else {
                double axisLength = axis.length();
                if (!Double.isFinite(axisLength) || axisLength < 1e-9)
                    throw new CoreException("CORE_SDF_MESH", "expression.axis", "Twist axis must be a finite non-zero vector");
                axis = axis.scale(1.0 / axisLength);
            }
            Objects.requireNonNull(pivot, "pivot");
            if (Math.abs(pivot.x()) > 64 || Math.abs(pivot.y()) > 64 || Math.abs(pivot.z()) > 64)
                throw new CoreException("CORE_SDF_MESH", "expression.pivot",
                        "SDF twist pivot components must be finite and within [-64, 64]");
            if (!Double.isFinite(strength) || strength < -24 || strength > 24)
                throw new CoreException("CORE_SDF_MESH", "expression.strength",
                        "Twist strength must be within [-24, 24] radians per block");
            strengthKeys = strengthKeys == null ? List.of() : List.copyOf(strengthKeys);
            if (strengthInterpolation == null) strengthInterpolation = Interpolation.SMOOTH_STEP;
            if (!strengthKeys.isEmpty()) {
                if (strengthKeys.size() < 2 || strengthKeys.size() > 8
                        || strengthKeys.getFirst().time() != 0.0 || strengthKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.strength",
                            "Animated twist strength requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (ScalarKey key : strengthKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous
                            || !Double.isFinite(key.value()) || key.value() < -24 || key.value() > 24)
                        throw new CoreException("CORE_SDF_MESH", "expression.strength",
                                "Twist keys must be ordered in [0, 1] with values in [-24, 24]");
                    previous = key.time();
                }
            }
            Objects.requireNonNull(child, "child");
        }
        public SdfTwistNode(Vec3 axis, Vec3 pivot, double strength, SdfNode child) {
            this(axis, List.of(), Interpolation.SMOOTH_STEP, pivot,
                    strength, List.of(), Interpolation.SMOOTH_STEP, child);
        }
        public SdfTwistNode(Vec3 axis, Vec3 pivot, List<ScalarKey> strengthKeys,
                            Interpolation interpolation, SdfNode child) {
            this(axis, List.of(), Interpolation.SMOOTH_STEP, pivot,
                    strengthKeys == null || strengthKeys.isEmpty() ? 0.0 : strengthKeys.getFirst().value(),
                    strengthKeys, interpolation, child);
        }
        public SdfTwistNode(List<VectorKey> axisKeys, Interpolation axisInterpolation, Vec3 pivot,
                            List<ScalarKey> strengthKeys, Interpolation strengthInterpolation, SdfNode child) {
            this(axisKeys == null || axisKeys.isEmpty() ? Vec3.UP : axisKeys.getFirst().value(), axisKeys,
                    axisInterpolation, pivot,
                    strengthKeys == null || strengthKeys.isEmpty() ? 0.0 : strengthKeys.getFirst().value(),
                    strengthKeys, strengthInterpolation, child);
        }
        public SdfTwistNode(List<VectorKey> axisKeys, Interpolation axisInterpolation, Vec3 pivot,
                            double strength, SdfNode child) {
            this(axisKeys == null || axisKeys.isEmpty() ? Vec3.UP : axisKeys.getFirst().value(), axisKeys,
                    axisInterpolation, pivot, strength, List.of(), Interpolation.SMOOTH_STEP, child);
        }
        public boolean axisAnimated() { return !axisKeys.isEmpty(); }
        public int requiredOperatorVersion() { return axisAnimated() ? 2 : 1; }
        public Vec3 axisAt(double progress) {
            if (axisKeys.isEmpty()) return axis;
            Vec3 sampled = sampleSdfVectorKeys(axisKeys, axisInterpolation, progress);
            double length = sampled.length();
            if (!Double.isFinite(length) || length < 1e-9)
                throw new CoreException("CORE_SDF_MESH", "expression.axis", "Sampled twist axis must be non-zero");
            return sampled.scale(1.0 / length);
        }
        public boolean animated() { return axisAnimated() || !strengthKeys.isEmpty(); }
        public double strengthAt(double progress) {
            if (strengthKeys.isEmpty()) return strength;
            return sampleSdfScalarKeys(strengthKeys, strengthInterpolation, progress);
        }
    }
    /** Scales an SDF branch radially as it moves along its local Y axis. */
    public record SdfTaperYNode(double strength, List<ScalarKey> strengthKeys,
                                Interpolation strengthInterpolation, SdfNode child) implements SdfNode {
        public SdfTaperYNode {
            if (!Double.isFinite(strength) || strength < -2 || strength > 2)
                throw new CoreException("CORE_SDF_MESH", "expression.strength", "Taper strength must be within [-2, 2] per block");
            strengthKeys = strengthKeys == null ? List.of() : List.copyOf(strengthKeys);
            if (strengthInterpolation == null) strengthInterpolation = Interpolation.SMOOTH_STEP;
            if (!strengthKeys.isEmpty()) {
                if (strengthKeys.size() < 2 || strengthKeys.size() > 8
                        || strengthKeys.getFirst().time() != 0.0 || strengthKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.strength", "Animated taper strength requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (ScalarKey key : strengthKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous
                            || !Double.isFinite(key.value()) || key.value() < -2 || key.value() > 2)
                        throw new CoreException("CORE_SDF_MESH", "expression.strength", "Taper keys must be ordered in [0, 1] with values in [-2, 2]");
                    previous = key.time();
                }
            }
            Objects.requireNonNull(child, "child");
        }
        public SdfTaperYNode(double strength, SdfNode child) {
            this(strength, List.of(), Interpolation.SMOOTH_STEP, child);
        }
        public SdfTaperYNode(List<ScalarKey> strengthKeys, Interpolation interpolation, SdfNode child) {
            this(strengthKeys == null || strengthKeys.isEmpty() ? 0.0 : strengthKeys.getFirst().value(),
                    strengthKeys, interpolation, child);
        }
        public boolean animated() { return !strengthKeys.isEmpty(); }
        public double strengthAt(double progress) {
            if (strengthKeys.isEmpty()) return strength;
            return sampleSdfScalarKeys(strengthKeys, strengthInterpolation, progress);
        }
        public double minimumStrength() {
            return strengthKeys.isEmpty() ? strength : strengthKeys.stream().mapToDouble(ScalarKey::value).min().orElse(strength);
        }
        public double maximumStrength() {
            return strengthKeys.isEmpty() ? strength : strengthKeys.stream().mapToDouble(ScalarKey::value).max().orElse(strength);
        }
    }
    /** Curves an SDF branch sideways as local Y increases, using a bounded parabolic offset. */
    public record SdfBendYNode(double strength, List<ScalarKey> strengthKeys,
                               Interpolation strengthInterpolation, SdfNode child) implements SdfNode {
        public SdfBendYNode {
            if (!Double.isFinite(strength) || strength < -1 || strength > 1)
                throw new CoreException("CORE_SDF_MESH", "expression.strength", "Bend strength must be within [-1, 1]");
            strengthKeys = strengthKeys == null ? List.of() : List.copyOf(strengthKeys);
            if (strengthInterpolation == null) strengthInterpolation = Interpolation.SMOOTH_STEP;
            if (!strengthKeys.isEmpty()) {
                if (strengthKeys.size() < 2 || strengthKeys.size() > 8
                        || strengthKeys.getFirst().time() != 0.0 || strengthKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.strength", "Animated bend strength requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (ScalarKey key : strengthKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous
                            || !Double.isFinite(key.value()) || key.value() < -1 || key.value() > 1)
                        throw new CoreException("CORE_SDF_MESH", "expression.strength", "Bend keys must be ordered in [0, 1] with values in [-1, 1]");
                    previous = key.time();
                }
            }
            Objects.requireNonNull(child, "child");
        }
        public SdfBendYNode(double strength, SdfNode child) {
            this(strength, List.of(), Interpolation.SMOOTH_STEP, child);
        }
        public SdfBendYNode(List<ScalarKey> strengthKeys, Interpolation interpolation, SdfNode child) {
            this(strengthKeys == null || strengthKeys.isEmpty() ? 0.0 : strengthKeys.getFirst().value(),
                    strengthKeys, interpolation, child);
        }
        public boolean animated() { return !strengthKeys.isEmpty(); }
        public double strengthAt(double progress) {
            if (strengthKeys.isEmpty()) return strength;
            return sampleSdfScalarKeys(strengthKeys, strengthInterpolation, progress);
        }
        public double minimumStrength() {
            return strengthKeys.isEmpty() ? strength : strengthKeys.stream().mapToDouble(ScalarKey::value).min().orElse(strength);
        }
        public double maximumStrength() {
            return strengthKeys.isEmpty() ? strength : strengthKeys.stream().mapToDouble(ScalarKey::value).max().orElse(strength);
        }
    }
    /** Parabolically bends a branch along an authored local axis and perpendicular direction. */
    public record SdfBendNode(Vec3 axis, Vec3 direction, Vec3 pivot, double strength,
                              List<ScalarKey> strengthKeys, Interpolation strengthInterpolation,
                              SdfNode child) implements SdfNode {
        public SdfBendNode {
            Objects.requireNonNull(axis, "axis");
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(pivot, "pivot");
            double axisLength = axis.length();
            if (!Double.isFinite(axisLength) || axisLength < 1e-9)
                throw new CoreException("CORE_SDF_MESH", "expression.axis", "Bend axis must be a finite non-zero vector");
            axis = axis.scale(1.0 / axisLength);
            double alongAxis = direction.dot(axis);
            Vec3 perpendicularDirection = direction.add(axis.scale(-alongAxis));
            double directionLength = perpendicularDirection.length();
            if (!Double.isFinite(directionLength) || directionLength < 1e-9)
                throw new CoreException("CORE_SDF_MESH", "expression.direction",
                        "Bend direction must not be parallel to the bend axis");
            direction = perpendicularDirection.scale(1.0 / directionLength);
            if (Math.abs(pivot.x()) > 64 || Math.abs(pivot.y()) > 64 || Math.abs(pivot.z()) > 64)
                throw new CoreException("CORE_SDF_MESH", "expression.pivot",
                        "Bend pivot components must be within [-64, 64]");
            if (!Double.isFinite(strength) || strength < -1 || strength > 1)
                throw new CoreException("CORE_SDF_MESH", "expression.strength", "Bend strength must be within [-1, 1]");
            strengthKeys = strengthKeys == null ? List.of() : List.copyOf(strengthKeys);
            if (strengthInterpolation == null) strengthInterpolation = Interpolation.SMOOTH_STEP;
            if (!strengthKeys.isEmpty()) {
                if (strengthKeys.size() < 2 || strengthKeys.size() > 8
                        || strengthKeys.getFirst().time() != 0.0 || strengthKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.strength",
                            "Animated bend strength requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (ScalarKey key : strengthKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1
                            || key.time() <= previous || !Double.isFinite(key.value())
                            || key.value() < -1 || key.value() > 1)
                        throw new CoreException("CORE_SDF_MESH", "expression.strength",
                                "Bend keys must be ordered in [0, 1] with values in [-1, 1]");
                    previous = key.time();
                }
            }
            Objects.requireNonNull(child, "child");
        }
        public boolean animated() { return !strengthKeys.isEmpty(); }
        public double strengthAt(double progress) {
            return strengthKeys.isEmpty() ? strength : sampleSdfScalarKeys(strengthKeys, strengthInterpolation, progress);
        }
        public double minimumStrength() {
            return strengthKeys.isEmpty() ? strength : strengthKeys.stream().mapToDouble(ScalarKey::value).min().orElse(strength);
        }
        public double maximumStrength() {
            return strengthKeys.isEmpty() ? strength : strengthKeys.stream().mapToDouble(ScalarKey::value).max().orElse(strength);
        }
    }
    /** Warps a child along a sampled cubic Bezier centerline in its authored axis frame. */
    public record SdfSplineBendNode(Vec3 axis, Vec3 pivot, List<Vec3> controlPoints,
                                    int segments, SdfNode child) implements SdfNode {
        public SdfSplineBendNode {
            Objects.requireNonNull(axis, "axis");
            double axisLength = axis.length();
            if (!Double.isFinite(axisLength) || axisLength < 1.0e-9)
                throw new CoreException("CORE_SDF_MESH", "expression.axis", "Spline-bend axis must be a finite non-zero vector");
            axis = axis.scale(1.0 / axisLength);
            Objects.requireNonNull(pivot, "pivot");
            if (Math.abs(pivot.x()) > 64 || Math.abs(pivot.y()) > 64 || Math.abs(pivot.z()) > 64)
                throw new CoreException("CORE_SDF_MESH", "expression.pivot", "Spline-bend pivot must be within [-64, 64] blocks");
            controlPoints = List.copyOf(Objects.requireNonNull(controlPoints, "controlPoints"));
            if (controlPoints.size() != 4)
                throw new CoreException("CORE_SDF_MESH", "expression.control_points", "Spline bend requires exactly four cubic Bezier control points");
            double controlPolygonLength = 0.0;
            for (int i = 0; i < controlPoints.size(); i++) {
                Vec3 point = controlPoints.get(i);
                if (point == null || Math.abs(point.x()) > 64 || Math.abs(point.y()) > 64 || Math.abs(point.z()) > 64)
                    throw new CoreException("CORE_SDF_MESH", "expression.control_points", "Spline control points must be within [-64, 64]");
                if (i > 0) {
                    Vec3 previous = controlPoints.get(i - 1);
                    controlPolygonLength += Math.hypot(Math.hypot(point.x() - previous.x(), point.y() - previous.y()),
                            point.z() - previous.z());
                }
            }
            if (controlPolygonLength < 1.0e-5)
                throw new CoreException("CORE_SDF_MESH", "expression.control_points", "Spline bend path must have non-zero length");
            if (segments < 4 || segments > 16)
                throw new CoreException("CORE_SDF_MESH", "expression.segments", "Spline-bend segments must be within [4, 16]");
            Objects.requireNonNull(child, "child");
        }
    }
    /** Places oriented copies of a child at equal arc-length intervals along a cubic Bezier. */
    public record SdfSplineRepeatNode(Vec3 axis, Vec3 pivot, List<Vec3> controlPoints,
                                      int count, int segments, SdfNode child) implements SdfNode {
        public SdfSplineRepeatNode {
            Objects.requireNonNull(axis, "axis");
            double axisLength = axis.length();
            if (!Double.isFinite(axisLength) || axisLength < 1.0e-9)
                throw new CoreException("CORE_SDF_MESH", "expression.axis", "Spline-repeat axis must be a finite non-zero vector");
            axis = axis.scale(1.0 / axisLength);
            Objects.requireNonNull(pivot, "pivot");
            if (!Double.isFinite(pivot.x()) || !Double.isFinite(pivot.y()) || !Double.isFinite(pivot.z())
                    || Math.abs(pivot.x()) > 64 || Math.abs(pivot.y()) > 64 || Math.abs(pivot.z()) > 64)
                throw new CoreException("CORE_SDF_MESH", "expression.pivot", "Spline-repeat pivot must be finite and within [-64, 64] blocks");
            controlPoints = List.copyOf(Objects.requireNonNull(controlPoints, "controlPoints"));
            if (controlPoints.size() != 4)
                throw new CoreException("CORE_SDF_MESH", "expression.control_points", "Spline repeat requires exactly four cubic Bezier control points");
            double controlPolygonLength = 0.0;
            for (int i = 0; i < controlPoints.size(); i++) {
                Vec3 point = controlPoints.get(i);
                if (point == null || !Double.isFinite(point.x()) || !Double.isFinite(point.y()) || !Double.isFinite(point.z())
                        || Math.abs(point.x()) > 64 || Math.abs(point.y()) > 64 || Math.abs(point.z()) > 64)
                    throw new CoreException("CORE_SDF_MESH", "expression.control_points", "Spline control points must be finite and within [-64, 64]");
                if (i > 0) {
                    Vec3 previous = controlPoints.get(i - 1);
                    controlPolygonLength += Math.hypot(Math.hypot(point.x() - previous.x(), point.y() - previous.y()),
                            point.z() - previous.z());
                }
            }
            if (controlPolygonLength < 1.0e-5)
                throw new CoreException("CORE_SDF_MESH", "expression.control_points", "Spline repeat path must have non-zero length");
            if (count < 2 || count > 32)
                throw new CoreException("CORE_SDF_MESH", "expression.count", "Spline repeat count must be within [2, 32]");
            if (segments < 4 || segments > 64)
                throw new CoreException("CORE_SDF_MESH", "expression.segments", "Spline-repeat segments must be within [4, 64]");
            Objects.requireNonNull(child, "child");
        }
    }
    /** Adds deterministic, seeded scalar noise to an SDF surface. */
    public record SdfNoiseDisplaceNode(double amplitude, List<ScalarKey> amplitudeKeys,
                                       Interpolation amplitudeInterpolation, double frequency, long seed,
                                       SdfNode child) implements SdfNode {
        public SdfNoiseDisplaceNode {
            if (!Double.isFinite(amplitude) || amplitude < 0 || amplitude > 0.5)
                throw new CoreException("CORE_SDF_MESH", "expression.amplitude", "Noise amplitude must be within [0, 0.5] blocks");
            amplitudeKeys = amplitudeKeys == null ? List.of() : List.copyOf(amplitudeKeys);
            if (amplitudeInterpolation == null) amplitudeInterpolation = Interpolation.SMOOTH_STEP;
            if (!amplitudeKeys.isEmpty()) {
                if (amplitudeKeys.size() < 2 || amplitudeKeys.size() > 8
                        || amplitudeKeys.getFirst().time() != 0.0 || amplitudeKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.amplitude", "Animated noise amplitude requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (ScalarKey key : amplitudeKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous
                            || !Double.isFinite(key.value()) || key.value() < 0 || key.value() > 0.5)
                        throw new CoreException("CORE_SDF_MESH", "expression.amplitude", "Noise keys must be ordered in [0, 1] with amplitudes in [0, 0.5]");
                    previous = key.time();
                }
            }
            if (!Double.isFinite(frequency) || frequency < 0.05 || frequency > 8)
                throw new CoreException("CORE_SDF_MESH", "expression.frequency", "Noise frequency must be within [0.05, 8]");
            if (seed < 0 || seed > 65_535)
                throw new CoreException("CORE_SDF_MESH", "expression.seed", "Noise seed must be within [0, 65535]");
            Objects.requireNonNull(child, "child");
        }
        public SdfNoiseDisplaceNode(double amplitude, double frequency, long seed, SdfNode child) {
            this(amplitude, List.of(), Interpolation.SMOOTH_STEP, frequency, seed, child);
        }
        public SdfNoiseDisplaceNode(List<ScalarKey> amplitudeKeys, Interpolation interpolation,
                                    double frequency, long seed, SdfNode child) {
            this(amplitudeKeys == null || amplitudeKeys.isEmpty() ? 0.0 : amplitudeKeys.getFirst().value(),
                    amplitudeKeys, interpolation, frequency, seed, child);
        }
        public boolean animated() { return !amplitudeKeys.isEmpty(); }
        public double amplitudeAt(double progress) {
            if (amplitudeKeys.isEmpty()) return amplitude;
            return sampleSdfScalarKeys(amplitudeKeys, amplitudeInterpolation, progress);
        }
        public double maximumAmplitude() {
            return amplitudeKeys.isEmpty() ? amplitude
                    : amplitudeKeys.stream().mapToDouble(ScalarKey::value).max().orElse(amplitude);
        }
    }
    /** Offsets a signed-distance surface; positive values grow the solid and negative values shrink it. */
    public record SdfOffsetNode(double offset, List<ScalarKey> offsetKeys,
                                Interpolation offsetInterpolation, SdfNode child) implements SdfNode {
        public SdfOffsetNode {
            if (!Double.isFinite(offset) || offset < -4.0 || offset > 4.0)
                throw new CoreException("CORE_SDF_MESH", "expression.offset", "SDF offset must be within [-4, 4] blocks");
            offsetKeys = offsetKeys == null ? List.of() : List.copyOf(offsetKeys);
            if (offsetInterpolation == null) offsetInterpolation = Interpolation.SMOOTH_STEP;
            if (!offsetKeys.isEmpty()) {
                if (offsetKeys.size() < 2 || offsetKeys.size() > 8
                        || offsetKeys.getFirst().time() != 0.0 || offsetKeys.getLast().time() != 1.0)
                    throw new CoreException("CORE_SDF_MESH", "expression.offset", "Animated SDF offset requires 2 to 8 keys beginning at 0 and ending at 1");
                double previous = -1;
                for (ScalarKey key : offsetKeys) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous
                            || !Double.isFinite(key.value()) || key.value() < -4.0 || key.value() > 4.0)
                        throw new CoreException("CORE_SDF_MESH", "expression.offset", "Offset keys must be ordered in [0, 1] with values in [-4, 4]");
                    previous = key.time();
                }
            }
            Objects.requireNonNull(child, "child");
        }
        public SdfOffsetNode(double offset, SdfNode child) {
            this(offset, List.of(), Interpolation.SMOOTH_STEP, child);
        }
        public SdfOffsetNode(List<ScalarKey> offsetKeys, Interpolation interpolation, SdfNode child) {
            this(offsetKeys == null || offsetKeys.isEmpty() ? 0.0 : offsetKeys.getFirst().value(),
                    offsetKeys, interpolation, child);
        }
        public boolean animated() { return !offsetKeys.isEmpty(); }
        public double offsetAt(double progress) {
            if (offsetKeys.isEmpty()) return offset;
            return sampleSdfScalarKeys(offsetKeys, offsetInterpolation, progress);
        }
        public double maximumOffset() {
            return offsetKeys.isEmpty() ? offset
                    : offsetKeys.stream().mapToDouble(ScalarKey::value).max().orElse(offset);
        }
    }
    /** Intersects a bounded child with a thickened gyroid zero-set. */
    public record SdfGyroidCutNode(double frequency, double thickness, SdfNode child) implements SdfNode {
        public SdfGyroidCutNode {
            if (!Double.isFinite(frequency) || frequency < 0.25 || frequency > 8.0)
                throw new CoreException("CORE_SDF_MESH", "expression.frequency", "Gyroid frequency must be within [0.25, 8]");
            if (!Double.isFinite(thickness) || thickness < 0.01 || thickness > 0.5)
                throw new CoreException("CORE_SDF_MESH", "expression.thickness", "Gyroid thickness must be within [0.01, 0.5] blocks");
            Objects.requireNonNull(child, "child");
        }
    }
    /** Cuts a child along seeded, jittered Voronoi cell boundaries to create controllable fractures. */
    public record SdfVoronoiCutNode(double frequency, double thickness, double jitter, long seed,
                                    SdfNode child) implements SdfNode {
        public SdfVoronoiCutNode {
            if (!Double.isFinite(frequency) || frequency < 0.25 || frequency > 8.0)
                throw new CoreException("CORE_SDF_MESH", "expression.frequency", "Voronoi frequency must be within [0.25, 8]");
            if (!Double.isFinite(thickness) || thickness < 0.005 || thickness > 0.5)
                throw new CoreException("CORE_SDF_MESH", "expression.thickness", "Voronoi cut thickness must be within [0.005, 0.5] blocks");
            if (!Double.isFinite(jitter) || jitter < 0.0 || jitter > 1.0)
                throw new CoreException("CORE_SDF_MESH", "expression.jitter", "Voronoi cell jitter must be within [0, 1]");
            if (seed < 0 || seed > 65_535)
                throw new CoreException("CORE_SDF_MESH", "expression.seed", "Voronoi seed must be within [0, 65535]");
            Objects.requireNonNull(child, "child");
        }
    }
    public record SdfMeshGeometry(List<SdfPrimitive> primitives, List<SdfOperation> operations, int resolution,
                                  SdfNode expression, SdfNormalMode normalMode) implements GeometrySpec {
        public SdfMeshGeometry {
            primitives = List.copyOf(primitives);
            operations = List.copyOf(operations);
            if (normalMode == null) normalMode = SdfNormalMode.SMOOTH;
            if (expression == null) {
                if (primitives.isEmpty() || primitives.size() > 16)
                    throw new CoreException("CORE_SDF_MESH", "primitives", "SDF mesh requires 1 to 16 primitives");
                if (operations.size() != primitives.size() - 1)
                    throw new CoreException("CORE_SDF_MESH", "operations", "SDF mesh requires exactly one operation between each pair of primitives");
            } else {
                if (!primitives.isEmpty() || !operations.isEmpty())
                    throw new CoreException("CORE_SDF_MESH", "expression", "Use either expression or the flat primitives and operations fields");
                int[] primitiveCount = {0};
                validateSdfNode(expression, 0, primitiveCount);
                if (primitiveCount[0] < 1 || primitiveCount[0] > 16)
                    throw new CoreException("CORE_SDF_MESH", "expression", "SDF expression requires 1 to 16 primitive leaves");
            }
            if (resolution < 8 || resolution > 40)
                throw new CoreException("CORE_SDF_MESH", "resolution", "Resolution must be within [8, 40]");
        }
        public SdfMeshGeometry(List<SdfPrimitive> primitives, List<SdfOperation> operations,
                               int resolution, SdfNode expression) {
            this(primitives, operations, resolution, expression, SdfNormalMode.SMOOTH);
        }
        public SdfMeshGeometry(List<SdfPrimitive> primitives, List<SdfOperation> operations, int resolution) {
            this(primitives, operations, resolution, null, SdfNormalMode.SMOOTH);
        }
        public SdfMeshGeometry(SdfNode expression, int resolution) {
            this(List.of(), List.of(), resolution, expression, SdfNormalMode.SMOOTH);
        }
        public SdfMeshGeometry(SdfNode expression, int resolution, SdfNormalMode normalMode) {
            this(List.of(), List.of(), resolution, expression, normalMode);
        }
        public SdfNode expressionTree() {
            return SdfModelSupport.expressionTree(primitives, operations, expression);
        }
        public boolean hasAnimatedTwist() { return containsAnimatedTwist(expressionTree()); }
        public boolean hasAnimatedDeformation() { return containsAnimatedDeformation(expressionTree()); }
    }
    public record AdaptiveSplineSampling(double maxChordError,int minSubdivisions,int maxSubdivisions,double maxTwistStepDegrees,double maxWaveStepDegrees,double maxSectionStepDegrees) {
        public AdaptiveSplineSampling(double maxChordError,int minSubdivisions,int maxSubdivisions){
            this(maxChordError,minSubdivisions,maxSubdivisions,0,0,0);
        }
        public AdaptiveSplineSampling(double maxChordError,int minSubdivisions,int maxSubdivisions,double maxTwistStepDegrees){
            this(maxChordError,minSubdivisions,maxSubdivisions,maxTwistStepDegrees,0,0);
        }
        public AdaptiveSplineSampling(double maxChordError,int minSubdivisions,int maxSubdivisions,double maxTwistStepDegrees,double maxWaveStepDegrees){
            this(maxChordError,minSubdivisions,maxSubdivisions,maxTwistStepDegrees,maxWaveStepDegrees,0);
        }
        public AdaptiveSplineSampling {
            int limit=maxWaveStepDegrees>0?256:32;
            if(!Double.isFinite(maxChordError)||maxChordError<.0001||maxChordError>1
                    || minSubdivisions<2||maxSubdivisions>limit||minSubdivisions>maxSubdivisions
                    || (minSubdivisions&(minSubdivisions-1))!=0||(maxSubdivisions&(maxSubdivisions-1))!=0)
                throw new CoreException("CORE_SPLINE_SAMPLING","adaptive_sampling","Error must be in [0.0001,1]; subdivision bounds must be powers of two in [2,"+limit+"]");
            if(!Double.isFinite(maxTwistStepDegrees) || maxTwistStepDegrees!=0 && (maxTwistStepDegrees<5 || maxTwistStepDegrees>90))
                throw new CoreException("CORE_SPLINE_SAMPLING","max_twist_step_degrees","Twist step must be zero (disabled) or within [5,90] degrees");
            if(!Double.isFinite(maxSectionStepDegrees) || maxSectionStepDegrees!=0 && (maxSectionStepDegrees<5 || maxSectionStepDegrees>90))
                throw new CoreException("CORE_SPLINE_SAMPLING","max_section_step_degrees","Section step must be zero (disabled) or within [5,90] degrees");
            if(!Double.isFinite(maxWaveStepDegrees) || maxWaveStepDegrees!=0 && (maxWaveStepDegrees<5 || maxWaveStepDegrees>90))
                throw new CoreException("CORE_SPLINE_SAMPLING","max_wave_step_degrees","Wave step must be zero (disabled) or within [5,90] degrees");
        }
    }
    public enum SplineTextureDistance { CENTERLINE, SURFACE, SURFACE_WAVE }
    public record SplineMeshGeometry(
            List<Vec3> controlPoints,
            SplineSection section,
            List<Vec2> sectionPoints,
            List<SplineSectionKey> sectionMorph,
            int sectionSides,
            double width,
            double depth,
            int subdivisions,
            List<ScalarKey> widthProfile,
            List<ScalarKey> depthProfile,
            double twistDegrees,
            double rippleStrength,
            int rippleWaves,
            double waveAmplitude,
            double waveFrequency,
            double waveSpeed,
            long seed,
            boolean capped,
            ScalarProgram waveAmplitudeProgram, ScalarProgram waveFrequencyProgram, ScalarProgram wavePhaseProgram,
            ScalarProgram widthProgram, ScalarProgram depthProgram, ScalarProgram twistProgram,
            List<VectorProgram> controlPointPrograms,
            double textureRepeatLength, double textureScrollSpeed,AdaptiveSplineSampling adaptiveSampling,
            SplineTextureDistance textureDistance
    ) implements GeometrySpec {
        public boolean hasMetricTexture(){return textureRepeatLength>0;}
        public boolean hasPostWaveTexture(){return textureDistance==SplineTextureDistance.SURFACE_WAVE;}
        public boolean hasDynamicDimensions() { return widthProgram!=null || depthProgram!=null || twistProgram!=null; }
        public boolean hasDynamicControlPoints(){return !controlPointPrograms.isEmpty();}
        public boolean hasDynamicShape(){return hasDynamicDimensions()||hasDynamicControlPoints();}
        public SplineMeshGeometry(List<Vec3> controlPoints, SplineSection section, List<Vec2> sectionPoints,
                List<SplineSectionKey> sectionMorph, int sectionSides, double width, double depth, int subdivisions,
                List<ScalarKey> widthProfile,List<ScalarKey> depthProfile,double twistDegrees,double rippleStrength,
                int rippleWaves,double waveAmplitude,double waveFrequency,double waveSpeed,long seed,boolean capped,
                ScalarProgram amplitudeProgram,ScalarProgram frequencyProgram,ScalarProgram phaseProgram,
                ScalarProgram widthProgram,ScalarProgram depthProgram,ScalarProgram twistProgram,List<VectorProgram> controlPointPrograms,
                double textureRepeatLength,double textureScrollSpeed,AdaptiveSplineSampling adaptiveSampling) {
            this(controlPoints,section,sectionPoints,sectionMorph,sectionSides,width,depth,subdivisions,widthProfile,depthProfile,
                    twistDegrees,rippleStrength,rippleWaves,waveAmplitude,waveFrequency,waveSpeed,seed,capped,
                    amplitudeProgram,frequencyProgram,phaseProgram,widthProgram,depthProgram,twistProgram,controlPointPrograms,
                    textureRepeatLength,textureScrollSpeed,adaptiveSampling,SplineTextureDistance.CENTERLINE);
        }
        public SplineMeshGeometry(List<Vec3> controlPoints, SplineSection section, List<Vec2> sectionPoints,
                List<SplineSectionKey> sectionMorph, int sectionSides, double width, double depth, int subdivisions,
                List<ScalarKey> widthProfile,List<ScalarKey> depthProfile,double twistDegrees,double rippleStrength,
                int rippleWaves,double waveAmplitude,double waveFrequency,double waveSpeed,long seed,boolean capped,
                ScalarProgram amplitudeProgram,ScalarProgram frequencyProgram,ScalarProgram phaseProgram,
                ScalarProgram widthProgram,ScalarProgram depthProgram,ScalarProgram twistProgram,List<VectorProgram> controlPointPrograms,
                double textureRepeatLength,double textureScrollSpeed) {
            this(controlPoints,section,sectionPoints,sectionMorph,sectionSides,width,depth,subdivisions,widthProfile,depthProfile,
                    twistDegrees,rippleStrength,rippleWaves,waveAmplitude,waveFrequency,waveSpeed,seed,capped,
                    amplitudeProgram,frequencyProgram,phaseProgram,widthProgram,depthProgram,twistProgram,controlPointPrograms,
                    textureRepeatLength,textureScrollSpeed,null);
        }
        public SplineMeshGeometry(List<Vec3> controlPoints, SplineSection section, List<Vec2> sectionPoints,
                List<SplineSectionKey> sectionMorph, int sectionSides, double width, double depth, int subdivisions,
                List<ScalarKey> widthProfile,List<ScalarKey> depthProfile,double twistDegrees,double rippleStrength,
                int rippleWaves,double waveAmplitude,double waveFrequency,double waveSpeed,long seed,boolean capped,
                ScalarProgram amplitudeProgram,ScalarProgram frequencyProgram,ScalarProgram phaseProgram,
                ScalarProgram widthProgram,ScalarProgram depthProgram,ScalarProgram twistProgram,List<VectorProgram> controlPointPrograms) {
            this(controlPoints,section,sectionPoints,sectionMorph,sectionSides,width,depth,subdivisions,widthProfile,depthProfile,
                    twistDegrees,rippleStrength,rippleWaves,waveAmplitude,waveFrequency,waveSpeed,seed,capped,
                    amplitudeProgram,frequencyProgram,phaseProgram,widthProgram,depthProgram,twistProgram,controlPointPrograms,0,0);
        }
        public SplineMeshGeometry(List<Vec3> controlPoints, SplineSection section, List<Vec2> sectionPoints,
                List<SplineSectionKey> sectionMorph, int sectionSides, double width, double depth, int subdivisions,
                List<ScalarKey> widthProfile,List<ScalarKey> depthProfile,double twistDegrees,double rippleStrength,
                int rippleWaves,double waveAmplitude,double waveFrequency,double waveSpeed,long seed,boolean capped,
                ScalarProgram amplitudeProgram,ScalarProgram frequencyProgram,ScalarProgram phaseProgram,
                ScalarProgram widthProgram,ScalarProgram depthProgram,ScalarProgram twistProgram) {
            this(controlPoints,section,sectionPoints,sectionMorph,sectionSides,width,depth,subdivisions,widthProfile,depthProfile,
                    twistDegrees,rippleStrength,rippleWaves,waveAmplitude,waveFrequency,waveSpeed,seed,capped,
                    amplitudeProgram,frequencyProgram,phaseProgram,widthProgram,depthProgram,twistProgram,List.of());
        }
        public SplineMeshGeometry(List<Vec3> controlPoints, SplineSection section, List<Vec2> sectionPoints,
                List<SplineSectionKey> sectionMorph, int sectionSides, double width, double depth, int subdivisions,
                List<ScalarKey> widthProfile, List<ScalarKey> depthProfile, double twistDegrees, double rippleStrength,
                int rippleWaves, double waveAmplitude, double waveFrequency, double waveSpeed, long seed, boolean capped,
                ScalarProgram amplitudeProgram,ScalarProgram frequencyProgram,ScalarProgram phaseProgram) {
            this(controlPoints,section,sectionPoints,sectionMorph,sectionSides,width,depth,subdivisions,widthProfile,
                 depthProfile,twistDegrees,rippleStrength,rippleWaves,waveAmplitude,waveFrequency,waveSpeed,seed,capped,
                 amplitudeProgram,frequencyProgram,phaseProgram,null,null,null);
        }
        public SplineMeshGeometry(List<Vec3> controlPoints, SplineSection section, List<Vec2> sectionPoints,
                List<SplineSectionKey> sectionMorph, int sectionSides, double width, double depth, int subdivisions,
                List<ScalarKey> widthProfile, List<ScalarKey> depthProfile, double twistDegrees, double rippleStrength,
                int rippleWaves, double waveAmplitude, double waveFrequency, double waveSpeed, long seed, boolean capped) {
            this(controlPoints,section,sectionPoints,sectionMorph,sectionSides,width,depth,subdivisions,widthProfile,
                 depthProfile,twistDegrees,rippleStrength,rippleWaves,waveAmplitude,waveFrequency,waveSpeed,seed,capped,null,null,null);
        }
        public SplineMeshGeometry {
            Objects.requireNonNull(textureDistance,"textureDistance");
            if(textureDistance!=SplineTextureDistance.CENTERLINE && textureRepeatLength<=0)
                throw new CoreException("CORE_SPLINE_MESH","texture_distance","Surface distance requires texture_repeat_length");
            if(!Double.isFinite(textureRepeatLength) || textureRepeatLength!=0 && (textureRepeatLength<.001 || textureRepeatLength>100))
                throw new CoreException("CORE_SPLINE_MESH","texture_repeat_length","Repeat length must be zero (disabled) or within [0.001,100]");
            if(!Double.isFinite(textureScrollSpeed) || Math.abs(textureScrollSpeed)>100 || textureRepeatLength==0 && textureScrollSpeed!=0)
                throw new CoreException("CORE_SPLINE_MESH","texture_scroll_speed","Scroll speed must be within [-100,100] and requires metric texture mapping");
            controlPointPrograms=List.copyOf(controlPointPrograms);
            if(!controlPointPrograms.isEmpty() && controlPointPrograms.size()!=controlPoints.size())
                throw new CoreException("CORE_SPLINE_MESH","control_points","Control programs must match point count");
            for(var program:controlPointPrograms)if(program.normalize())throw new CoreException("CORE_SPLINE_MESH","control_points","Coordinates must not be normalized");
            controlPoints = List.copyOf(controlPoints);
            sectionPoints = List.copyOf(sectionPoints);
            sectionMorph = List.copyOf(sectionMorph);
            widthProfile = List.copyOf(widthProfile);
            depthProfile = List.copyOf(depthProfile);
            Objects.requireNonNull(section, "section");
            if (controlPoints.size() < 2 || controlPoints.size() > 24)
                throw new CoreException("CORE_SPLINE_MESH", "control_points", "Spline requires 2 to 24 control points");
            for (Vec3 point : controlPoints) {
                if (Math.abs(point.x()) > 100 || Math.abs(point.y()) > 100 || Math.abs(point.z()) > 100)
                    throw new CoreException("CORE_SPLINE_MESH", "control_points", "Control points must be within [-100, 100]");
            }
            for (int i = 1; i < controlPoints.size(); i++) {
                Vec3 a = controlPoints.get(i - 1), b = controlPoints.get(i);
                if (Math.hypot(Math.hypot(b.x() - a.x(), b.y() - a.y()), b.z() - a.z()) < 1.0e-5)
                    throw new CoreException("CORE_SPLINE_MESH", "control_points", "Adjacent control points must differ");
            }
            int maxSectionSides = section == SplineSection.STAR ? 32 : 64;
            if (sectionSides < 3 || sectionSides > maxSectionSides)
                throw new CoreException("CORE_SPLINE_MESH", "section_sides", "Section sides exceed the selected shape limit");
            if (!Double.isFinite(width) || width <= 0 || width > 100
                    || !Double.isFinite(depth) || depth <= 0 || depth > 100)
                throw new CoreException("CORE_SPLINE_MESH", "dimensions", "Width and depth must be finite and within (0, 100]");
            if (subdivisions < 2 || subdivisions > 32)
                throw new CoreException("CORE_SPLINE_MESH", "subdivisions", "Subdivisions must be within [2, 32]");
            if(adaptiveSampling!=null) {
                if(!controlPointPrograms.isEmpty())throw new CoreException("CORE_SPLINE_SAMPLING","control_points","Adaptive sampling requires numeric static control points");
            }
            if (widthProfile.size() < 2 || widthProfile.size() > 64
                    || depthProfile.size() < 2 || depthProfile.size() > 64
                    || widthProfile.getFirst().time() != 0 || widthProfile.getLast().time() != 1
                    || depthProfile.getFirst().time() != 0 || depthProfile.getLast().time() != 1)
                throw new CoreException("CORE_SPLINE_MESH", "profile", "Width and depth profiles must cover [0, 1]");
            validateSplineProfile(widthProfile, "width_profile");
            validateSplineProfile(depthProfile, "depth_profile");
            if (!Double.isFinite(twistDegrees) || Math.abs(twistDegrees) > 720)
                throw new CoreException("CORE_SPLINE_MESH", "twist_degrees", "Twist must be within [-720, 720]");
            if (!Double.isFinite(rippleStrength) || rippleStrength < 0 || rippleStrength > 0.5)
                throw new CoreException("CORE_SPLINE_MESH", "ripple_strength", "Ripple strength must be within [0, 0.5]");
            if (rippleWaves < 1 || rippleWaves > 32)
                throw new CoreException("CORE_SPLINE_MESH", "ripple_waves", "Ripple waves must be within [1, 32]");
            if (!Double.isFinite(waveAmplitude) || waveAmplitude < 0 || waveAmplitude > 0.25)
                throw new CoreException("CORE_SPLINE_MESH", "wave_amplitude", "Animated wave amplitude must be within [0, 0.25]");
            if (!Double.isFinite(waveFrequency) || waveFrequency < 0 || waveFrequency > 32)
                throw new CoreException("CORE_SPLINE_MESH", "wave_frequency", "Animated wave frequency must be within [0, 32]");
            if (!Double.isFinite(waveSpeed) || Math.abs(waveSpeed) > 64)
                throw new CoreException("CORE_SPLINE_MESH", "wave_speed", "Animated wave speed must be within [-64, 64]");
            int sampledRings=adaptiveSampling==null?(controlPoints.size()-1)*subdivisions+1:
                    SplineSampling.parameters(controlPoints,adaptiveSampling,widthProfile,depthProfile,
                    twistProgram==null?Math.abs(twistDegrees):720,
                    waveAmplitude==0 && waveAmplitudeProgram==null?0:waveFrequencyProgram==null?waveFrequency:32).length;
            if(adaptiveSampling!=null && adaptiveSampling.maxSectionStepDegrees()>0
                    && (section!=SplineSection.CIRCLE || !sectionMorph.isEmpty()))
                throw new CoreException("CORE_SPLINE_SAMPLING","max_section_step_degrees","Angular section sampling requires a CIRCLE without section morph");
            if(textureDistance==SplineTextureDistance.SURFACE_WAVE){
                int sampledSides=SplineSectionSampling.maximumVertexCount(section,sectionSides,sectionPoints,sectionMorph,adaptiveSampling);
                long vertices=(long)(sampledRings-1)*sampledSides*4+(capped?sampledSides*8L:0);
                if(vertices>SplineWaveSurfaceMetric.MAX_VERTICES)
                    throw new CoreException("CORE_SPLINE_MESH","texture_distance","SURFACE_WAVE exceeds its 65536-vertex CPU metric budget");
            }
            if (section == SplineSection.CUSTOM) {
                if (sectionPoints.size() < 3 || sectionPoints.size() > 64)
                    throw new CoreException("CORE_SPLINE_MESH", "section_points", "Custom section requires 3 to 64 points");
                double area = 0;
                for (int i = 0; i < sectionPoints.size(); i++) {
                    Vec2 a = sectionPoints.get(i), b = sectionPoints.get((i + 1) % sectionPoints.size());
                    if (Math.abs(a.x()) > 1 || Math.abs(a.y()) > 1)
                        throw new CoreException("CORE_SPLINE_MESH", "section_points", "Custom section coordinates must be within [-1, 1]");
                    area += a.x() * b.y() - b.x() * a.y();
                }
                if (Math.abs(area) < 1.0e-5)
                    throw new CoreException("CORE_SPLINE_MESH", "section_points", "Custom section must enclose an area");
                if (area < 0) {
                    var ordered = new ArrayList<>(sectionPoints);
                    Collections.reverse(ordered);
                    sectionPoints = List.copyOf(ordered);
                }
                for (int i = 0; i < sectionPoints.size(); i++) {
                    Vec2 a = sectionPoints.get(i), b = sectionPoints.get((i + 1) % sectionPoints.size());
                    Vec2 c = sectionPoints.get((i + 2) % sectionPoints.size());
                    double turn = (b.x() - a.x()) * (c.y() - b.y()) - (b.y() - a.y()) * (c.x() - b.x());
                    if (turn < -1.0e-6)
                        throw new CoreException("CORE_SPLINE_MESH", "section_points", "Custom section must be convex");
                }
            } else if (!sectionPoints.isEmpty()) {
                throw new CoreException("CORE_SPLINE_MESH", "section_points", "section_points is only valid for CUSTOM sections");
            }
            if (!sectionMorph.isEmpty()) {
                if (sectionMorph.size() < 2 || sectionMorph.size() > 8
                        || sectionMorph.getFirst().time() != 0 || sectionMorph.getLast().time() != 1
                        || sectionMorph.getFirst().section() != section)
                    throw new CoreException("CORE_SPLINE_MESH", "section_morph", "Morph keys must contain 2 to 8 entries, begin at zero with the base section, and end at one");
                double previous = -1;
                for (SplineSectionKey key : sectionMorph) {
                    if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous)
                        throw new CoreException("CORE_SPLINE_MESH", "section_morph", "Morph key times must be ordered in [0, 1]");
                    if (key.section() == SplineSection.CUSTOM && section != SplineSection.CUSTOM)
                        throw new CoreException("CORE_SPLINE_MESH", "section_morph", "CUSTOM morph keys require a CUSTOM base section");
                    previous = key.time();
                }
            }
        }
        public SplineSectionMorph sectionMorphAt(double progress) {
            if (sectionMorph.isEmpty()) return new SplineSectionMorph(section, section, 0);
            double t = Math.clamp(progress, 0, 1);
            for (int i = 1; i < sectionMorph.size(); i++) {
                SplineSectionKey right = sectionMorph.get(i);
                if (t <= right.time()) {
                    SplineSectionKey left = sectionMorph.get(i - 1);
                    double span = right.time() - left.time();
                    double weight = span <= 1.0e-12 ? 0 : (t - left.time()) / span;
                    weight = weight * weight * (3 - 2 * weight);
                    return new SplineSectionMorph(left.section(), right.section(), weight);
                }
            }
            SplineSection last = sectionMorph.getLast().section();
            return new SplineSectionMorph(last, last, 0);
        }
        private static void validateSplineProfile(List<ScalarKey> keys, String field) {
            double previous = -1;
            for (ScalarKey key : keys) {
                if (!Double.isFinite(key.time()) || key.time() < 0 || key.time() > 1 || key.time() <= previous
                        || !Double.isFinite(key.value()) || key.value() < 0 || key.value() > 4)
                    throw new CoreException("CORE_SPLINE_MESH", field, "Profile keys must be ordered in [0, 1] with values in [0, 4]");
                previous = key.time();
            }
        }
    }
    public record SphereGeometry(double radius, int facets, ScalarProgram radiusProgram) implements GeometrySpec {
        public SphereGeometry {
            if (radiusProgram == null) radiusProgram = ScalarProgram.constant(radius);
        }
        public SphereGeometry(double radius, int facets) {
            this(radius, facets, null);
        }
    }
    public record CubeGeometry(double size, ScalarProgram sizeProgram) implements GeometrySpec {
        public CubeGeometry {
            if (sizeProgram == null) sizeProgram = ScalarProgram.constant(size);
            if (!Double.isFinite(size) || size <= 0.0 || size > 100.0)
                throw new CoreException("CORE_CUBE", "size", "Cube size must be finite and within (0, 100]");
        }
        public CubeGeometry(double size) { this(size, null); }
    }
    public record PyramidGeometry(double baseSize, double height, ScalarProgram baseSizeProgram, ScalarProgram heightProgram) implements GeometrySpec {
        public PyramidGeometry {
            if (baseSizeProgram == null) baseSizeProgram = ScalarProgram.constant(baseSize);
            if (heightProgram == null) heightProgram = ScalarProgram.constant(height);
            if (!Double.isFinite(baseSize) || baseSize <= 0.0 || baseSize > 100.0)
                throw new CoreException("CORE_PYRAMID", "base_size", "Pyramid base size must be finite and within (0, 100]");
            if (!Double.isFinite(height) || height <= 0.0 || height > 100.0)
                throw new CoreException("CORE_PYRAMID", "height", "Pyramid height must be finite and within (0, 100]");
        }
        public PyramidGeometry(double baseSize, double height) { this(baseSize, height, null, null); }
    }
    public record ConeGeometry(
            double radius,
            double height,
            int facets,
            ScalarProgram radiusProgram,
            ScalarProgram heightProgram
    ) implements GeometrySpec {
        public ConeGeometry {
            if (radiusProgram == null) radiusProgram = ScalarProgram.constant(radius);
            if (heightProgram == null) heightProgram = ScalarProgram.constant(height);
            if (!Double.isFinite(radius) || radius <= 0.0 || radius > 100.0)
                throw new CoreException("CORE_CONE", "radius", "Cone radius must be finite and within (0, 100]");
            if (!Double.isFinite(height) || height <= 0.0 || height > 100.0)
                throw new CoreException("CORE_CONE", "height", "Cone height must be finite and within (0, 100]");
            if (facets < 3 || facets > 128)
                throw new CoreException("CORE_CONE", "facets", "Cone facets must be within [3, 128]");
        }
        public ConeGeometry(double radius, double height, int facets) {
            this(radius, height, facets, null, null);
        }
    }
    public record VolumeFieldGeometry(
            VolumeFieldShape shape,
            double radius,
            double height,
            int facets,
            int steps,
            double noiseScale,
            double absorption,
            double emission,
            double hollow,
            double scattering,
            double anisotropy,
            double warp,
            double curl,
            double shellThickness,
            double baseFalloff,
            double topFalloff,
            double envelopeWarp
    ) implements GeometrySpec {
        public static final double DEFAULT_SCATTERING = 0.0;
        public static final double DEFAULT_ANISOTROPY = 0.0;
        public static final double DEFAULT_WARP = 0.0;
        public static final double DEFAULT_CURL = 0.0;
        /** Sentinel value (-1.0) indicating that warp was omitted in JSON geometry definition. */
        public static final double WARP_UNSET = -1.0;
        /** Sentinel value (-1.0) indicating that curl was omitted in JSON geometry definition. */
        public static final double CURL_UNSET = -1.0;
        public static final double DEFAULT_SHELL_THICKNESS = 0.25;
        public static final double DEFAULT_BASE_FALLOFF = 0.15;
        public static final double DEFAULT_TOP_FALLOFF = 0.15;
        public static final double DEFAULT_ENVELOPE_WARP = 0.0;

        /** Source-compatible constructor for the pre-envelope-warp geometry shape. */
        public VolumeFieldGeometry(
                VolumeFieldShape shape,
                double radius,
                double height,
                int facets,
                int steps,
                double noiseScale,
                double absorption,
                double emission,
                double hollow,
                double scattering,
                double anisotropy,
                double warp,
                double curl,
                double shellThickness,
                double baseFalloff,
                double topFalloff
        ) {
            this(shape, radius, height, facets, steps, noiseScale, absorption, emission, hollow,
                    scattering, anisotropy, warp, curl, shellThickness, baseFalloff, topFalloff,
                    DEFAULT_ENVELOPE_WARP);
        }

        /**
         * Backward-compatible 9-parameter constructor.
         * <p>
         * <b>API Contract Notice:</b> In this constructor (and when omitted from JSON), {@link #warp()}
         * and {@link #curl()} return the sentinel {@code -1.0} ({@link #WARP_UNSET} / {@link #CURL_UNSET})
         * rather than {@code 0.0}. This enables runtime layers to distinguish an omitted field (which should
         * fallback to smoke material settings) from an explicit author choice of {@code 0.0}.
         * Callers should query {@link #hasExplicitWarp()} and {@link #hasExplicitCurl()} before using raw values.
         * </p>
         */
        public VolumeFieldGeometry(
                VolumeFieldShape shape,
                double radius,
                double height,
                int facets,
                int steps,
                double noiseScale,
                double absorption,
                double emission,
                double hollow
        ) {
            this(shape, radius, height, facets, steps, noiseScale, absorption, emission, hollow,
                    DEFAULT_SCATTERING, DEFAULT_ANISOTROPY, WARP_UNSET, CURL_UNSET,
                    DEFAULT_SHELL_THICKNESS, DEFAULT_BASE_FALLOFF, DEFAULT_TOP_FALLOFF);
        }

        /**
         * Returns true if warp was explicitly defined in the geometry (>= 0.0),
         * false if unset (-1.0) and eligible for fallback to smoke material.
         */
        public boolean hasExplicitWarp() {
            return warp >= 0.0;
        }

        /**
         * Returns true if curl was explicitly defined in the geometry (>= 0.0),
         * false if unset (-1.0) and eligible for fallback to smoke material.
         */
        public boolean hasExplicitCurl() {
            return curl >= 0.0;
        }

        public boolean isV2() {
            return shape == VolumeFieldShape.CAPSULE
                    || shape == VolumeFieldShape.CONE
                    || shape == VolumeFieldShape.AURA_SHELL
                    || scattering != DEFAULT_SCATTERING
                    || anisotropy != DEFAULT_ANISOTROPY
                    || (hasExplicitWarp() && warp != DEFAULT_WARP)
                    || (hasExplicitCurl() && curl != DEFAULT_CURL)
                    || shellThickness != DEFAULT_SHELL_THICKNESS
                    || baseFalloff != DEFAULT_BASE_FALLOFF
                    || topFalloff != DEFAULT_TOP_FALLOFF
                    || envelopeWarp != DEFAULT_ENVELOPE_WARP;
        }

        public VolumeFieldGeometry {
            Objects.requireNonNull(shape, "shape");
            if (!Double.isFinite(radius) || radius <= 0)
                throw new CoreException("CORE_VOLUME_FIELD", "radius", "Radius must be > 0 and finite");
            if (!Double.isFinite(height) || height <= 0)
                throw new CoreException("CORE_VOLUME_FIELD", "height", "Height must be > 0 and finite");
            if (facets < 8 || facets > 64)
                throw new CoreException("CORE_VOLUME_FIELD", "facets", "Facets must be within [8, 64]");
            if (steps < 8 || steps > 64)
                throw new CoreException("CORE_VOLUME_FIELD", "steps", "Ray steps must be within [8, 64]");
            if (!Double.isFinite(noiseScale) || noiseScale <= 0 || noiseScale > 16)
                throw new CoreException("CORE_VOLUME_FIELD", "noise_scale", "Noise scale must be within (0, 16]");
            if (!Double.isFinite(absorption) || absorption < 0 || absorption > 12)
                throw new CoreException("CORE_VOLUME_FIELD", "absorption", "Absorption must be within [0, 12]");
            if (!Double.isFinite(emission) || emission < 0 || emission > 8)
                throw new CoreException("CORE_VOLUME_FIELD", "emission", "Emission must be within [0, 8]");
            if (!Double.isFinite(hollow) || hollow < 0 || hollow > 0.95)
                throw new CoreException("CORE_VOLUME_FIELD", "hollow", "Hollow radius must be within [0, 0.95]");
            if (!Double.isFinite(scattering) || scattering < 0 || scattering > 16)
                throw new CoreException("CORE_VOLUME_FIELD", "scattering", "Scattering must be within [0, 16]");
            if (!Double.isFinite(anisotropy) || anisotropy < -0.8 || anisotropy > 0.8)
                throw new CoreException("CORE_VOLUME_FIELD", "anisotropy", "Anisotropy must be within [-0.8, 0.8]");
            if (!Double.isFinite(warp) || (warp < 0 && warp != WARP_UNSET) || warp > 8)
                throw new CoreException("CORE_VOLUME_FIELD", "warp", "Warp must be within [0, 8] or WARP_UNSET");
            if (!Double.isFinite(curl) || (curl < 0 && curl != CURL_UNSET) || curl > 8)
                throw new CoreException("CORE_VOLUME_FIELD", "curl", "Curl must be within [0, 8] or CURL_UNSET");
            if (!Double.isFinite(shellThickness) || shellThickness < 0.01 || shellThickness > 4)
                throw new CoreException("CORE_VOLUME_FIELD", "shell_thickness", "Shell thickness must be within [0.01, 4]");
            if (!Double.isFinite(baseFalloff) || baseFalloff < 0 || baseFalloff > 1)
                throw new CoreException("CORE_VOLUME_FIELD", "base_falloff", "Base falloff must be within [0, 1]");
            if (!Double.isFinite(topFalloff) || topFalloff < 0 || topFalloff > 1)
                throw new CoreException("CORE_VOLUME_FIELD", "top_falloff", "Top falloff must be within [0, 1]");
            if (!Double.isFinite(envelopeWarp) || envelopeWarp < 0 || envelopeWarp > 1)
                throw new CoreException("CORE_VOLUME_FIELD", "envelope_warp", "Envelope warp must be within [0, 1]");
        }
    }
    public record ElectricArcFieldGeometry(
            ElectricArcDistribution distribution,
            int arcCount,
            int segments,
            double minRadius,
            double maxRadius,
            double width,
            double glowWidth,
            double coreRatio,
            double jitter,
            double forkChance,
            double pulseFrequency,
            long seed,
            boolean surfaceFollow,
            double surfaceSpan
    ) implements GeometrySpec {
        public ElectricArcFieldGeometry(ElectricArcDistribution distribution, int arcCount, int segments,
                double minRadius, double maxRadius, double width, double glowWidth, double coreRatio,
                double jitter, double forkChance, double pulseFrequency, long seed) {
            this(distribution, arcCount, segments, minRadius, maxRadius, width, glowWidth, coreRatio,
                    jitter, forkChance, pulseFrequency, seed, false, 1.35);
        }
        public ElectricArcFieldGeometry {
            Objects.requireNonNull(distribution, "distribution");
            if (surfaceFollow && distribution != ElectricArcDistribution.SPHERE)
                throw new CoreException("CORE_ELECTRIC_ARC_FIELD", "surface_follow", "Surface-following arcs require SPHERE distribution");
            if (arcCount < 1 || arcCount > 256)
                throw new CoreException("CORE_ELECTRIC_ARC_FIELD", "arc_count", "Arc count must be within [1, 256]");
            if (segments < 1 || segments > 64)
                throw new CoreException("CORE_ELECTRIC_ARC_FIELD", "segments", "Segments must be within [1, 64]");
            if (!Double.isFinite(minRadius) || minRadius < 0)
                throw new CoreException("CORE_ELECTRIC_ARC_FIELD", "min_radius", "Minimum radius must be >= 0 and finite");
            if (!Double.isFinite(maxRadius) || maxRadius <= minRadius)
                throw new CoreException("CORE_ELECTRIC_ARC_FIELD", "max_radius", "Maximum radius must be > min_radius and finite");
            if (!Double.isFinite(width) || width <= 0 || width > 1)
                throw new CoreException("CORE_ELECTRIC_ARC_FIELD", "width", "Width must be within (0, 1]");
            if (!Double.isFinite(glowWidth) || glowWidth < 1 || glowWidth > 16)
                throw new CoreException("CORE_ELECTRIC_ARC_FIELD", "glow_width", "Glow width multiplier must be within [1, 16]");
            if (!Double.isFinite(coreRatio) || coreRatio <= 0 || coreRatio > 1)
                throw new CoreException("CORE_ELECTRIC_ARC_FIELD", "core_ratio", "Core ratio must be within (0, 1]");
            if (!Double.isFinite(jitter) || jitter < 0 || jitter > 4)
                throw new CoreException("CORE_ELECTRIC_ARC_FIELD", "jitter", "Jitter must be within [0, 4]");
            if (!Double.isFinite(forkChance) || forkChance < 0 || forkChance > 1)
                throw new CoreException("CORE_ELECTRIC_ARC_FIELD", "fork_chance", "Fork chance must be within [0, 1]");
            if (!Double.isFinite(pulseFrequency) || pulseFrequency < 0 || pulseFrequency > 120)
                throw new CoreException("CORE_ELECTRIC_ARC_FIELD", "pulse_frequency", "Pulse frequency must be within [0, 120]");
            if (!Double.isFinite(surfaceSpan) || surfaceSpan <= 0 || surfaceSpan > 2.0 * Math.PI)
                throw new CoreException("CORE_ELECTRIC_ARC_FIELD", "surface_span", "Surface span must be within (0, 2π]");
        }
    }
    public record CustomMeshGeometry(String resource) implements GeometrySpec {
        public CustomMeshGeometry {
            // P6: shared resource-identifier rules live in geometry.ResourceIdentifiers.
            dev.archetype.vfx.core.geometry.ResourceIdentifiers.requireText(resource, "CORE_CUSTOM_MESH", "resource", "Non-empty mesh resource required");
            dev.archetype.vfx.core.geometry.ResourceIdentifiers.requireResourceFormat(resource, "CORE_CUSTOM_MESH", "resource", "mesh resource identifier");
            if (!resource.endsWith(".obj")) {
                throw new CoreException("CORE_CUSTOM_MESH", "resource", "Invalid mesh resource identifier: " + resource);
            }
        }
    }

    public record ScalarCurve(List<ScalarKey> keyframes, Interpolation interpolation, float[] lut) {
        public static final int LUT_SIZE = 64;
        public ScalarCurve {
            var sorted = new ArrayList<>(keyframes != null ? keyframes : List.<ScalarKey>of());
            sorted.sort(Comparator.comparingDouble(ScalarKey::time));
            keyframes = List.copyOf(sorted);
            if (interpolation == null) interpolation = Interpolation.SMOOTH_STEP;
            if (lut == null || lut.length != LUT_SIZE) {
                lut = compileLut(keyframes, interpolation, LUT_SIZE);
            } else {
                lut = lut.clone();
            }
        }
        @Override
        public float[] lut() {
            return lut.clone();
        }
        public ScalarCurve(List<ScalarKey> keyframes, float[] lut) {
            this(keyframes, Interpolation.SMOOTH_STEP, lut);
        }

        public static ScalarCurve constant(double value) {
            float[] lut = new float[LUT_SIZE];
            Arrays.fill(lut, (float) value);
            return new ScalarCurve(List.of(new ScalarKey(0.0, value), new ScalarKey(1.0, value)), lut);
        }

        public static float[] compileLut(List<ScalarKey> keys, int size) {
            return compileLut(keys, Interpolation.SMOOTH_STEP, size);
        }

        public static float[] compileLut(List<ScalarKey> keys, Interpolation interpolation, int size) {
            return CurveSampling.compileScalarLut(keys, interpolation, size);
        }

        public float sample(float normalizedAge) {
            return CurveSampling.sampleScalar(keyframes, interpolation, lut, normalizedAge);
        }
    }

    public record GradientKey(double time, double r, double g, double b, double a) {
        public GradientKey {
            if (!Double.isFinite(time) || time < 0 || time > 1)
                throw new CoreException("CORE_GRADIENT", "time", "Gradient time must be in [0, 1]");
            if (!Double.isFinite(r) || r < 0 || r > 1 ||
                !Double.isFinite(g) || g < 0 || g > 1 ||
                !Double.isFinite(b) || b < 0 || b > 1 ||
                !Double.isFinite(a) || a < 0 || a > 1)
                throw new CoreException("CORE_GRADIENT", "color", "Gradient color channels must be in [0, 1]");
        }
    }

    public record ColorGradient(List<GradientKey> keyframes, Interpolation interpolation, float[] lut) {
        public static final int LUT_SIZE = 64;
        public ColorGradient {
            var sorted = new ArrayList<>(keyframes != null ? keyframes : List.<GradientKey>of());
            sorted.sort(Comparator.comparingDouble(GradientKey::time));
            keyframes = List.copyOf(sorted);
            if (interpolation == null) interpolation = Interpolation.LINEAR;
            if (lut == null || lut.length != LUT_SIZE * 4) {
                lut = compileLut(keyframes, interpolation, LUT_SIZE);
            } else {
                lut = lut.clone();
            }
        }
        @Override
        public float[] lut() {
            return lut.clone();
        }
        public ColorGradient(List<GradientKey> keyframes, float[] lut) {
            this(keyframes, Interpolation.LINEAR, lut);
        }

        public static ColorGradient constant(double r, double g, double b, double a) {
            float[] lut = new float[LUT_SIZE * 4];
            for (int i = 0; i < LUT_SIZE; i++) {
                lut[i * 4] = (float) r;
                lut[i * 4 + 1] = (float) g;
                lut[i * 4 + 2] = (float) b;
                lut[i * 4 + 3] = (float) a;
            }
            return new ColorGradient(List.of(new GradientKey(0.0, r, g, b, a), new GradientKey(1.0, r, g, b, a)), lut);
        }

        public static float[] compileLut(List<GradientKey> keys, int size) {
            return compileLut(keys, Interpolation.LINEAR, size);
        }

        public static float[] compileLut(List<GradientKey> keys, Interpolation interpolation, int size) {
            return CurveSampling.compileGradientLut(keys, interpolation, size);
        }

        public void sample(float normalizedAge, float[] outRgba, int offset) {
            CurveSampling.sampleGradient(keyframes, interpolation, lut, normalizedAge, outRgba, offset);
        }
    }

    public record GpuParticleGeometry(
            int capacity,
            ParticleSpawnShape spawnShape,
            ParticleFacing facing,
            double lifetimeMin,
            double lifetimeMax,
            Vec3 initialVelocity,
            Vec3 velocityVariance,
            Vec3 acceleration,
            double drag,
            double curlScale,
            double curlStrength,
            double curlSpeed,
            ScalarCurve sizeOverLife,
            ScalarCurve opacityOverLife,
            ColorGradient colorOverLife,
              long seed,
              ParticleSilhouette particleShape,
              SphFluidSpec fluid,
              SplineFlowSpec flowField,BoidsSpec boids,ToroidalVortexSpec toroidalVortex,SurfaceFlowSpec surfaceFlow,
              List<AnalyticalCollider> colliders,
              List<ParticleForceField> forceFields
      ) implements GeometrySpec {
          public GpuParticleGeometry(int capacity,ParticleSpawnShape spawnShape,ParticleFacing facing,double lifetimeMin,double lifetimeMax,Vec3 initialVelocity,Vec3 velocityVariance,Vec3 acceleration,double drag,double curlScale,double curlStrength,double curlSpeed,ScalarCurve sizeOverLife,ScalarCurve opacityOverLife,ColorGradient colorOverLife,long seed,ParticleSilhouette particleShape,SphFluidSpec fluid,SplineFlowSpec flowField,BoidsSpec boids,ToroidalVortexSpec toroidalVortex,SurfaceFlowSpec surfaceFlow,List<AnalyticalCollider> colliders) {
              this(capacity,spawnShape,facing,lifetimeMin,lifetimeMax,initialVelocity,velocityVariance,acceleration,drag,curlScale,curlStrength,curlSpeed,sizeOverLife,opacityOverLife,colorOverLife,seed,particleShape,fluid,flowField,boids,toroidalVortex,surfaceFlow,colliders,List.of());
          }
          public GpuParticleGeometry(int capacity,ParticleSpawnShape spawnShape,ParticleFacing facing,double lifetimeMin,double lifetimeMax,Vec3 initialVelocity,Vec3 velocityVariance,Vec3 acceleration,double drag,double curlScale,double curlStrength,double curlSpeed,ScalarCurve sizeOverLife,ScalarCurve opacityOverLife,ColorGradient colorOverLife,long seed,ParticleSilhouette particleShape,SphFluidSpec fluid,SplineFlowSpec flowField,BoidsSpec boids) {
              this(capacity,spawnShape,facing,lifetimeMin,lifetimeMax,initialVelocity,velocityVariance,acceleration,drag,curlScale,curlStrength,curlSpeed,sizeOverLife,opacityOverLife,colorOverLife,seed,particleShape,fluid,flowField,boids,null,null,List.of());
          }
          public GpuParticleGeometry(int capacity,ParticleSpawnShape spawnShape,ParticleFacing facing,double lifetimeMin,double lifetimeMax,Vec3 initialVelocity,Vec3 velocityVariance,Vec3 acceleration,double drag,double curlScale,double curlStrength,double curlSpeed,ScalarCurve sizeOverLife,ScalarCurve opacityOverLife,ColorGradient colorOverLife,long seed,ParticleSilhouette particleShape,SphFluidSpec fluid,SplineFlowSpec flowField,BoidsSpec boids,ToroidalVortexSpec toroidalVortex,SurfaceFlowSpec surfaceFlow) {
              this(capacity,spawnShape,facing,lifetimeMin,lifetimeMax,initialVelocity,velocityVariance,acceleration,drag,curlScale,curlStrength,curlSpeed,sizeOverLife,opacityOverLife,colorOverLife,seed,particleShape,fluid,flowField,boids,toroidalVortex,surfaceFlow,List.of());
          }
          public GpuParticleGeometry {
            Objects.requireNonNull(spawnShape, "spawnShape");
            Objects.requireNonNull(facing, "facing");
            if (fluid != null && capacity > SphFluidSpec.MAX_CAPACITY)
                throw new CoreException("CORE_FLUID", "capacity", "SPH capacity must be <= " + SphFluidSpec.MAX_CAPACITY);
            if((flowField!=null||boids!=null||toroidalVortex!=null||surfaceFlow!=null)&&capacity>4096)
                throw new CoreException("CORE_PARTICLE_DYNAMICS","capacity","Flow and boids capacity must be <= 4096");
            colliders=List.copyOf(colliders==null?List.of():colliders);
            forceFields=List.copyOf(forceFields==null?List.of():forceFields);
            if(forceFields.size()>32) throw new CoreException("CORE_PARTICLE_FORCE","force_fields","At most 32 force fields supported");
            if(colliders.size()>32)
                throw new CoreException("CORE_COLLIDER","colliders","At most 32 colliders supported");
            if (capacity < 1 || capacity > 65536)
                throw new CoreException("CORE_GPU_PARTICLE", "capacity", "Capacity must be within [1, 65536]");
            if (!Double.isFinite(lifetimeMin) || lifetimeMin <= 0)
                throw new CoreException("CORE_GPU_PARTICLE", "lifetime_min", "Lifetime min must be > 0 and finite");
            if (!Double.isFinite(lifetimeMax) || lifetimeMax < lifetimeMin)
                throw new CoreException("CORE_GPU_PARTICLE", "lifetime_max", "Lifetime max must be >= lifetime_min and finite");
            if (!Double.isFinite(drag) || drag < 0)
                throw new CoreException("CORE_GPU_PARTICLE", "drag", "Drag must be >= 0 and finite");
            if (!Double.isFinite(curlScale) || curlScale < 0)
                throw new CoreException("CORE_GPU_PARTICLE", "curl_scale", "Curl scale must be >= 0 and finite");
            if (!Double.isFinite(curlStrength) || curlStrength < 0)
                throw new CoreException("CORE_GPU_PARTICLE", "curl_strength", "Curl strength must be >= 0 and finite");
            if (!Double.isFinite(curlSpeed) || curlSpeed < 0)
                throw new CoreException("CORE_GPU_PARTICLE", "curl_speed", "Curl speed must be >= 0 and finite");
            if (sizeOverLife == null) sizeOverLife = ScalarCurve.constant(0.2);
            if (opacityOverLife == null) opacityOverLife = ScalarCurve.constant(1.0);
              if (colorOverLife == null) colorOverLife = ColorGradient.constant(1.0, 1.0, 1.0, 1.0);
              if (particleShape == null) particleShape = ParticleSilhouette.TEXTURE;
              if (initialVelocity == null) initialVelocity = new Vec3(0, 0, 0);
            if (velocityVariance == null) velocityVariance = new Vec3(0, 0, 0);
            if (acceleration == null) acceleration = new Vec3(0, 0, 0);
          }
          public GpuParticleGeometry(
                  int capacity, ParticleSpawnShape spawnShape, ParticleFacing facing,
                  double lifetimeMin,double lifetimeMax,Vec3 initialVelocity,Vec3 velocityVariance,Vec3 acceleration,double drag,
                  double curlScale,double curlStrength,double curlSpeed,ScalarCurve sizeOverLife,ScalarCurve opacityOverLife,
                  ColorGradient colorOverLife,long seed,ParticleSilhouette particleShape,SphFluidSpec fluid
          ) {
              this(capacity,spawnShape,facing,lifetimeMin,lifetimeMax,initialVelocity,velocityVariance,acceleration,drag,
                      curlScale,curlStrength,curlSpeed,sizeOverLife,opacityOverLife,colorOverLife,seed,particleShape,fluid,null,null,null,null,List.of());
          }
          public GpuParticleGeometry(
                  int capacity, ParticleSpawnShape spawnShape, ParticleFacing facing,
                  double lifetimeMin, double lifetimeMax, Vec3 initialVelocity,
                  Vec3 velocityVariance, Vec3 acceleration, double drag,
                  double curlScale, double curlStrength, double curlSpeed,
                  ScalarCurve sizeOverLife, ScalarCurve opacityOverLife,
                  ColorGradient colorOverLife, long seed, ParticleSilhouette particleShape
          ) {
              this(capacity, spawnShape, facing, lifetimeMin, lifetimeMax, initialVelocity,
                      velocityVariance, acceleration, drag, curlScale, curlStrength, curlSpeed,
                      sizeOverLife, opacityOverLife, colorOverLife, seed, particleShape, null);
          }
          public GpuParticleGeometry(
                  int capacity, ParticleSpawnShape spawnShape, ParticleFacing facing,
                  double lifetimeMin, double lifetimeMax, Vec3 initialVelocity,
                  Vec3 velocityVariance, Vec3 acceleration, double drag,
                  double curlScale, double curlStrength, double curlSpeed,
                  ScalarCurve sizeOverLife, ScalarCurve opacityOverLife,
                  ColorGradient colorOverLife, long seed
          ) {
              this(capacity, spawnShape, facing, lifetimeMin, lifetimeMax, initialVelocity,
                      velocityVariance, acceleration, drag, curlScale, curlStrength,
                      curlSpeed, sizeOverLife, opacityOverLife, colorOverLife, seed,
                      ParticleSilhouette.TEXTURE);
          }
      }

    public record RibbonGeometry(
            int maxPoints,
            double pointSpacing,
            double lifetime,
            RibbonFacing facing,
            ScalarCurve widthOverLife,
            ColorGradient colorOverLife,
            boolean smooth,RodSpec rod
    ) implements GeometrySpec {
        public RibbonGeometry(int maxPoints,double pointSpacing,double lifetime,RibbonFacing facing,ScalarCurve widthOverLife,ColorGradient colorOverLife,boolean smooth){this(maxPoints,pointSpacing,lifetime,facing,widthOverLife,colorOverLife,smooth,null);}
        public RibbonGeometry {
            if(rod!=null&&rod.nodes()>maxPoints)throw new CoreException("CORE_ROD","nodes","Rod nodes exceed ribbon capacity");
            Objects.requireNonNull(facing, "facing");
            if (maxPoints < 2 || maxPoints > 8192)
                throw new CoreException("CORE_RIBBON", "max_points", "Max points must be within [2, 8192]");
            if (!Double.isFinite(pointSpacing) || pointSpacing <= 0)
                throw new CoreException("CORE_RIBBON", "point_spacing", "Point spacing must be > 0 and finite");
            if (!Double.isFinite(lifetime) || lifetime <= 0)
                throw new CoreException("CORE_RIBBON", "lifetime", "Lifetime must be > 0 and finite");
            if (widthOverLife == null) widthOverLife = ScalarCurve.constant(0.3);
            if (colorOverLife == null) colorOverLife = ColorGradient.constant(1.0, 1.0, 1.0, 1.0);
        }
    }

    public record ClothGeometry(ClothSpec cloth) implements GeometrySpec {
        public ClothGeometry {
            Objects.requireNonNull(cloth, "cloth");
            // Same contract as RodGeometry below. Before this guard a CLOTH geometry authored
            // without "v2" was accepted (ClothSpec.parse defaults the flag to false) and then
            // simulated by V2ClothInstance anyway, so the data claimed one solver and the engine
            // ran another. There is no legacy cloth playback path to fall back to.
            if (!cloth.v2()) throw new CoreException("CORE_CLOTH", "cloth.v2",
                    "CLOTH geometry requires v2=true; the legacy XpbdClothSolver is a standalone API without a playback route");
        }
    }

    public record RodGeometry(RodSpec rod) implements GeometrySpec {
        public RodGeometry {
            Objects.requireNonNull(rod, "rod");
            if (!rod.v2()) throw new CoreException("CORE_ROD", "rod.v2", "ROD geometry requires v2=true; use RIBBON for legacy torsion/Cosserat rods");
        }
    }

    /** Authoring/display sRGB channels; alpha is linear coverage, never gamma encoded. */
    public record Color(double red, double green, double blue, double alpha) {}
    public record MaterialEmission(double intensity) {}
    public record MaterialFresnel(boolean enabled, double power, double intensity, boolean opacityMask) {
        public MaterialFresnel(boolean enabled, double power, double intensity) {
            this(enabled, power, intensity, false);
        }
    }
    public record MaterialNoise(boolean enabled, double scale, double strength, double speed, long seed) {}
    public record MaterialDissolve(double amount, double softness, double edgeWidth, double edgeIntensity) {}
    public record TextureSet(
            String color,
            String normal,
            String mask,
            String flow,
            String distortion
    ) {


        public TextureSet {
            validateChannel("color", color);
            validateChannel("normal", normal);
            validateChannel("mask", mask);
            validateChannel("flow", flow);
            validateChannel("distortion", distortion);
        }

        private static void validateChannel(String channel, String path) {
            // P6: shared resource-identifier rules live in geometry.ResourceIdentifiers.
            if (path == null) return;
            dev.archetype.vfx.core.geometry.ResourceIdentifiers.requireText(path, "CORE_TEXTURE_SET", "textures." + channel, "Texture identifier");
            dev.archetype.vfx.core.geometry.ResourceIdentifiers.requireResourceFormat(path, "CORE_TEXTURE_SET", "textures." + channel, "texture identifier");
        }

        public int channelMask() {
            int mask = 0;
            if (color != null) mask |= 1;
            if (normal != null) mask |= (1 << 1);
            if (this.mask != null) mask |= (1 << 2);
            if (flow != null) mask |= (1 << 3);
            if (distortion != null) mask |= (1 << 4);
            return mask;
        }
    }

    public record FlipbookSpec(int columns, int rows, double fps, boolean interpolateFrames) {
        public FlipbookSpec {
            if (columns < 1 || columns > 32)
                throw new CoreException("CORE_FLIPBOOK", "columns", "Columns must be in [1, 32]");
            if (rows < 1 || rows > 32)
                throw new CoreException("CORE_FLIPBOOK", "rows", "Rows must be in [1, 32]");
            if (columns * rows > 256)
                throw new CoreException("CORE_FLIPBOOK", "total_frames", "Total frames (columns * rows) cannot exceed 256");
            if (!Double.isFinite(fps) || fps <= 0.0 || fps > 120.0)
                throw new CoreException("CORE_FLIPBOOK", "fps", "FPS must be finite and within (0, 120]");
        }
        public int frameCount() { return columns * rows; }
        public float invColumns() { return 1.0f / (float) columns; }
        public float invRows() { return 1.0f / (float) rows; }
    }

    public record UvTransform(Vec2 scale, Vec2 offset, double rotation, Vec2 velocity, UvProjection projection,
                              ScalarProgram scaleXProgram, ScalarProgram scaleYProgram,
                              ScalarProgram offsetXProgram, ScalarProgram offsetYProgram, ScalarProgram rotationProgram) {
        public UvTransform(Vec2 scale, Vec2 offset, double rotation, Vec2 velocity, UvProjection projection) {
            this(scale,offset,rotation,velocity,projection,null,null,null,null,null);
        }
        public UvTransform {
            if (scale == null) scale = Vec2.ONE;
            if (offset == null) offset = Vec2.ZERO;
            if (velocity == null) velocity = Vec2.ZERO;
            if (projection == null) projection = UvProjection.UV;
            if (!Double.isFinite(rotation))
                throw new CoreException("CORE_UV_TRANSFORM", "rotation", "Rotation must be finite");
        }
        public UvTransform(Vec2 scale, Vec2 offset, double rotation, Vec2 velocity) {
            this(scale, offset, rotation, velocity, UvProjection.UV);
        }
        public static final UvTransform IDENTITY = new UvTransform(Vec2.ONE, Vec2.ZERO, 0.0, Vec2.ZERO, UvProjection.UV);
    }

    public record FlowSpec(double strength, Vec2 direction, double speed, ScalarProgram strengthProgram, ScalarProgram phaseProgram) {
        public FlowSpec(double strength, Vec2 direction, double speed) { this(strength,direction,speed,null,null); }
        public FlowSpec {
            if (!Double.isFinite(strength) || strength < 0.0 || strength > 4.0)
                throw new CoreException("CORE_FLOW", "strength", "Strength must be within [0, 4]");
            if (!Double.isFinite(speed) || speed < -8.0 || speed > 8.0)
                throw new CoreException("CORE_FLOW", "speed", "Speed must be within [-8, 8]");
            if (direction == null) direction = Vec2.ZERO;
        }
    }

    public record DepthFadeSpec(boolean enabled, double distance) {
        public DepthFadeSpec {
            if (!Double.isFinite(distance) || distance < 0.0 || distance > 10.0)
                throw new CoreException("CORE_DEPTH_FADE", "distance", "Fade distance must be within [0, 10]");
        }
        public static final DepthFadeSpec DISABLED = new DepthFadeSpec(false, 0.35);
    }

    public record SurfaceMaterial(
            TextureSet textures,
            UvTransform uv,
            FlowSpec flow,
            FlipbookSpec flipbook,
            double roughness,
            double normalStrength,
            double emission,
            double alphaCutoff,
            DepthFadeSpec depthFade,
            MaterialFresnel fresnel,
            MaterialNoise noise,
            MaterialDissolve dissolve,
            ScalarProgram roughnessProgram,
            ScalarProgram normalStrengthProgram,
            ScalarProgram alphaCutoffProgram,
            CullMode cullMode
    ) {
        public SurfaceMaterial {
            if (roughnessProgram == null) roughnessProgram = ScalarProgram.constant(roughness);
            if (normalStrengthProgram == null) normalStrengthProgram = ScalarProgram.constant(normalStrength);
            if (alphaCutoffProgram == null) alphaCutoffProgram = ScalarProgram.constant(alphaCutoff);
            if (!Double.isFinite(roughness) || roughness < 0.0 || roughness > 1.0)
                throw new CoreException("CORE_SURFACE_MATERIAL", "roughness", "Roughness must be within [0, 1]");
            if (!Double.isFinite(normalStrength) || normalStrength < 0.0 || normalStrength > 4.0)
                throw new CoreException("CORE_SURFACE_MATERIAL", "normal_strength", "Normal strength must be within [0, 4]");
            if (!Double.isFinite(emission) || emission < 0.0 || emission > 32.0)
                throw new CoreException("CORE_SURFACE_MATERIAL", "emission", "Emission must be within [0, 32]");
            if (!Double.isFinite(alphaCutoff) || alphaCutoff < 0.0 || alphaCutoff > 1.0)
                throw new CoreException("CORE_SURFACE_MATERIAL", "alpha_cutoff", "Alpha cutoff must be within [0, 1]");
            if (depthFade == null) depthFade = DepthFadeSpec.DISABLED;
            if (uv == null) uv = UvTransform.IDENTITY;
            if (cullMode == null) cullMode = CullMode.NONE;
            if (uv.projection() == UvProjection.TRIPLANAR) {
                if (flow != null)
                    throw new CoreException("CORE_UV_PROJECTION", "uv.projection", "TRIPLANAR supports static textures and flipbook; flow requires UV projection");
                if (textures != null && (textures.normal() != null || textures.flow() != null
                        || textures.distortion() != null))
                    throw new CoreException("CORE_UV_PROJECTION", "uv.projection", "TRIPLANAR supports color, mask, and flipbook textures; normal, flow, and distortion maps require UV projection");
            }
        }
        /** Compatibility overload for the original scalar-program SurfaceMaterial contract. */
        public SurfaceMaterial(
                TextureSet textures,
                UvTransform uv,
                FlowSpec flow,
                FlipbookSpec flipbook,
                double roughness,
                double normalStrength,
                double emission,
                double alphaCutoff,
                DepthFadeSpec depthFade,
                MaterialFresnel fresnel,
                MaterialNoise noise,
                MaterialDissolve dissolve,
                ScalarProgram roughnessProgram,
                ScalarProgram normalStrengthProgram,
                ScalarProgram alphaCutoffProgram
        ) {
            this(textures, uv, flow, flipbook, roughness, normalStrength, emission, alphaCutoff, depthFade,
                    fresnel, noise, dissolve, roughnessProgram, normalStrengthProgram, alphaCutoffProgram, CullMode.NONE);
        }
        public SurfaceMaterial(
                TextureSet textures,
                UvTransform uv,
                FlowSpec flow,
                FlipbookSpec flipbook,
                double roughness,
                double normalStrength,
                double emission,
                double alphaCutoff,
                DepthFadeSpec depthFade,
                MaterialFresnel fresnel,
                MaterialNoise noise,
                MaterialDissolve dissolve
        ) {
            this(textures, uv, flow, flipbook, roughness, normalStrength, emission, alphaCutoff, depthFade,
                    fresnel, noise, dissolve, null, null, null, CullMode.NONE);
        }

        public int textureChannelMask() {
            return textures != null ? textures.channelMask() : 0;
        }

        public int flipbookFrameCount() {
            return flipbook != null ? flipbook.frameCount() : 0;
        }

        public float flipbookInvCol() {
            return flipbook != null ? flipbook.invColumns() : 1.0f;
        }

        public float flipbookInvRow() {
            return flipbook != null ? flipbook.invRows() : 1.0f;
        }
    }

    public record MaterialSpec(
            Color color,
            Blend blend,
            Lighting lighting,
            String texture,
            SurfaceMaterial surface,
            Vec3 uvScroll,
            SmokeMaterial smoke
    ) {
        public MaterialSpec {
            if (smoke != null && (surface != null || blend == null || blend == Blend.OPAQUE))
                throw new CoreException("CORE_MATERIAL_CONFLICT", "materials.smoke",
                        "Smoke requires ALPHA or ADDITIVE blending and cannot be combined with surface");
        }
        public MaterialSpec(Color color, Blend blend, Lighting lighting, String texture, SurfaceMaterial surface, Vec3 uvScroll) {
            this(color, blend, lighting, texture, surface, uvScroll, null);
        }
        public MaterialSpec(Color color, Blend blend, Lighting lighting, String texture, SurfaceMaterial surface) {
            this(color, blend, lighting, texture, surface, Vec3.ZERO, null);
        }
    }
    public record Geometry(String id, String kind, String json, GeometrySpec spec) {
        public Geometry(String id, String kind, String json) { this(id,kind,json,null); }
    }
    public record Material(
            String id,
            double opacity,
            double dissolve,
            boolean materialV4,
            String json,
            MaterialSpec spec,
            ScalarProgram opacityProgram,
            ScalarProgram dissolveProgram,
            VectorProgram colorProgram,
            ScalarProgram emissionProgram
    ) {
        public Material {
            if (opacityProgram == null) opacityProgram = ScalarProgram.constant(opacity);
            if (dissolveProgram == null) dissolveProgram = ScalarProgram.constant(dissolve);
            if (colorProgram == null) {
                var c = spec != null && spec.color() != null ? spec.color() : new Color(1,1,1,1);
                colorProgram = VectorProgram.constant(new Vec3(c.red(), c.green(), c.blue()));
            }
            if (emissionProgram == null) {
                double em = spec != null && spec.surface() != null ? spec.surface().emission() : 0.0;
                emissionProgram = ScalarProgram.constant(em);
            }
        }
        public Material(String id, double opacity, double dissolve, boolean materialV4, String json, MaterialSpec spec) {
            this(id, opacity, dissolve, materialV4, json, spec, null, null, null, null);
        }
        public Material(String id, double opacity, double dissolve, boolean materialV4, String json) {
            this(id, opacity, dissolve, materialV4, json, null);
        }
    }
    /** Optional typed particle motion contract. Adapters may approximate unsupported fields explicitly. */
    public record ParticleMotion(
            SpawnShape spawnShape, Vec3 dimensions, Vec3 velocity, Vec3 velocityVariation,
            Vec3 acceleration, double drag, long seed, String particleType,
            VectorProgram dimensionsProgram, ScalarProgram dragProgram, double radialSpeed,
            double initialRotationRadians, double initialRotationVariationRadians,
            double angularVelocityRadiansPerSecond, double angularVelocityVariationRadiansPerSecond,
            VectorProgram velocityProgram, VectorProgram accelerationProgram, SplineSpawnSpec spline,
            GeometrySurfaceSpawnSpec surface
    ) {
        public ParticleMotion {
            if (surface != null && spawnShape != SpawnShape.GEOMETRY_SURFACE)
                throw new CoreException("CORE_GEOMETRY_SPAWN", "emission.motion.surface", "Surface controls require GEOMETRY_SURFACE");
            if((spawnShape==SpawnShape.SPLINE)!=(spline!=null))
                throw new CoreException("CORE_SPLINE_SPAWN","emission.motion.spline","SPLINE spawn requires spline settings; other shapes cannot use them");
            if (dimensionsProgram == null) dimensionsProgram = VectorProgram.constant(dimensions != null ? dimensions : Vec3.ZERO);
            if (dragProgram == null) dragProgram = ScalarProgram.constant(drag);
            if (velocityProgram == null) velocityProgram = VectorProgram.constant(velocity != null ? velocity : Vec3.ZERO);
            if (accelerationProgram == null) accelerationProgram = VectorProgram.constant(acceleration != null ? acceleration : Vec3.ZERO);
            if(spline!=null && spline.follow()!=null && (!velocityProgram.isConstant() || !velocityProgram.constantValue().equals(Vec3.ZERO)
                    || !accelerationProgram.isConstant() || !accelerationProgram.constantValue().equals(Vec3.ZERO)
                    || !Vec3.ZERO.equals(velocityVariation) || !dragProgram.isConstant() || dragProgram.constantValue()!=0
                    || radialSpeed!=0 || spline.tangentSpeed()!=0))
                throw new CoreException("CORE_SPLINE_FOLLOW","emission.motion","Follow mode requires zero velocity, acceleration, variation, drag, radial and tangent launch speed");
            if (!Double.isFinite(initialRotationRadians) || Math.abs(initialRotationRadians)>1_000_000.0)
                throw new CoreException("CORE_PARTICLE_ROTATION", "emission.motion.initial_rotation_radians", "Initial rotation must be finite and within [-1000000, 1000000]");
            if (!Double.isFinite(initialRotationVariationRadians) || initialRotationVariationRadians<0 || initialRotationVariationRadians>Math.PI*2)
                throw new CoreException("CORE_PARTICLE_ROTATION", "emission.motion.initial_rotation_variation_radians", "Initial rotation variation must be within [0, 2*pi]");
            if (!Double.isFinite(angularVelocityRadiansPerSecond) || Math.abs(angularVelocityRadiansPerSecond)>1000.0)
                throw new CoreException("CORE_PARTICLE_ROTATION", "emission.motion.angular_velocity_radians_per_second", "Angular velocity must be finite and within [-1000, 1000]");
            if (!Double.isFinite(angularVelocityVariationRadiansPerSecond) || angularVelocityVariationRadiansPerSecond<0 || angularVelocityVariationRadiansPerSecond>1000.0)
                throw new CoreException("CORE_PARTICLE_ROTATION", "emission.motion.angular_velocity_variation_radians_per_second", "Angular velocity variation must be within [0, 1000]");
        }
        public ParticleMotion(SpawnShape spawnShape, Vec3 dimensions, Vec3 velocity, Vec3 velocityVariation,
                Vec3 acceleration, double drag, long seed, String particleType,
                VectorProgram dimensionsProgram, ScalarProgram dragProgram, double radialSpeed,
                double initialRotationRadians, double initialRotationVariationRadians,
                double angularVelocityRadiansPerSecond, double angularVelocityVariationRadiansPerSecond,
                VectorProgram velocityProgram, VectorProgram accelerationProgram, SplineSpawnSpec spline) {
            this(spawnShape, dimensions, velocity, velocityVariation, acceleration, drag, seed, particleType,
                    dimensionsProgram, dragProgram, radialSpeed, initialRotationRadians, initialRotationVariationRadians,
                    angularVelocityRadiansPerSecond, angularVelocityVariationRadiansPerSecond,
                    velocityProgram, accelerationProgram, spline, null);
        }
        public ParticleMotion(SpawnShape spawnShape, Vec3 dimensions, Vec3 velocity, Vec3 velocityVariation,
                Vec3 acceleration,double drag,long seed,String particleType,VectorProgram dimensionsProgram,ScalarProgram dragProgram,
                double radialSpeed,double initialRotationRadians,double initialRotationVariationRadians,
                double angularVelocityRadiansPerSecond,double angularVelocityVariationRadiansPerSecond,
                VectorProgram velocityProgram,VectorProgram accelerationProgram) {
            this(spawnShape,dimensions,velocity,velocityVariation,acceleration,drag,seed,particleType,dimensionsProgram,dragProgram,
                    radialSpeed,initialRotationRadians,initialRotationVariationRadians,angularVelocityRadiansPerSecond,
                    angularVelocityVariationRadiansPerSecond,velocityProgram,accelerationProgram,null);
        }
        public ParticleMotion(
                SpawnShape spawnShape, Vec3 dimensions, Vec3 velocity, Vec3 velocityVariation,
                Vec3 acceleration, double drag, long seed, String particleType,
                VectorProgram dimensionsProgram, ScalarProgram dragProgram, double radialSpeed
        ) {
            this(spawnShape,dimensions,velocity,velocityVariation,acceleration,drag,seed,particleType,
                    dimensionsProgram,dragProgram,radialSpeed,0.0,0.0,0.0,0.0,null,null);
        }
        public ParticleMotion(
                SpawnShape spawnShape, Vec3 dimensions, Vec3 velocity, Vec3 velocityVariation,
                Vec3 acceleration, double drag, long seed, String particleType,
                VectorProgram dimensionsProgram, ScalarProgram dragProgram, double radialSpeed,
                double initialRotationRadians, double initialRotationVariationRadians,
                double angularVelocityRadiansPerSecond, double angularVelocityVariationRadiansPerSecond
        ) {
            this(spawnShape,dimensions,velocity,velocityVariation,acceleration,drag,seed,particleType,
                    dimensionsProgram,dragProgram,radialSpeed,initialRotationRadians,initialRotationVariationRadians,
                    angularVelocityRadiansPerSecond,angularVelocityVariationRadiansPerSecond,null,null);
        }
        public ParticleMotion(
                SpawnShape spawnShape, Vec3 dimensions, Vec3 velocity, Vec3 velocityVariation,
                Vec3 acceleration, double drag, long seed, String particleType
        ) {
            this(spawnShape, dimensions, velocity, velocityVariation, acceleration, drag, seed, particleType, null, null, 0.0);
        }
        public ParticleMotion(
                SpawnShape spawnShape, Vec3 dimensions, Vec3 velocity, Vec3 velocityVariation,
                Vec3 acceleration, double drag, long seed, String particleType,
                VectorProgram dimensionsProgram, ScalarProgram dragProgram
        ) {
            this(spawnShape, dimensions, velocity, velocityVariation, acceleration, drag, seed, particleType, dimensionsProgram, dragProgram, 0.0);
        }
        public ParticleMotion(
                SpawnShape spawnShape, Vec3 dimensions, Vec3 velocity, Vec3 velocityVariation,
                Vec3 acceleration, double drag, long seed
        ) {
            this(spawnShape, dimensions, velocity, velocityVariation, acceleration, drag, seed, DEFAULT_PARTICLE_TYPE_ID, null, null);
        }
    }
    public enum ParticleOverflowPolicy { DROP_NEWEST, DROP_OLDEST }
    public enum ParticleFlipbookMode { LOOP, HOLD_LAST }
    public record ParticleFlipbookSpec(ParticleFlipbookMode mode, boolean randomStart) {
        public ParticleFlipbookSpec {
            if(mode==null)mode=ParticleFlipbookMode.LOOP;
        }
    }
    /** Bounded history sampled from a live particle's trajectory. */
    public record ParticleTrailSpec(double lifetimeSeconds, double sampleSpacingSeconds, int maxPoints,
                                    ScalarCurve widthOverLife, ColorGradient colorOverLife) {
        public ParticleTrailSpec {
            if (!Double.isFinite(lifetimeSeconds) || lifetimeSeconds <= 0 || lifetimeSeconds > 3600)
                throw new CoreException("CORE_PARTICLE_TRAIL", "emission.particle_simulation.trail.lifetime_seconds", "Trail lifetime must be within (0, 3600]");
            if (!Double.isFinite(sampleSpacingSeconds) || sampleSpacingSeconds <= 0 || sampleSpacingSeconds > 3600)
                throw new CoreException("CORE_PARTICLE_TRAIL", "emission.particle_simulation.trail.sample_spacing_seconds", "Trail sample spacing must be within (0, 3600]");
            if (maxPoints < 2 || maxPoints > 128 || Math.ceil(lifetimeSeconds / sampleSpacingSeconds) + 1 > maxPoints)
                throw new CoreException("CORE_PARTICLE_TRAIL", "emission.particle_simulation.trail.max_points", "max_points must be within [2, 128] and large enough for the configured trail lifetime and sample spacing");
            if (widthOverLife == null) widthOverLife = ScalarCurve.constant(1.0);
            if (colorOverLife == null) colorOverLife = ColorGradient.constant(1, 1, 1, 1);
        }
    }
    /** Optional adapter-owned effects requested when a particle lifecycle event occurs. */
    public record ParticleSubEmitters(String onBirth, String onDeath, String onCollision,
                                      String onSpeedBelow,double speedBelowThreshold,
                                      String onDistanceStep,double distanceStep) {
        public static final ParticleSubEmitters NONE = new ParticleSubEmitters(null,null,null,null,0,null,0);
        public ParticleSubEmitters(String onBirth,String onDeath,String onCollision) {
            this(onBirth,onDeath,onCollision,null,0,null,0);
        }
        public ParticleSubEmitters {
            if((onSpeedBelow==null&&speedBelowThreshold!=0)||!Double.isFinite(speedBelowThreshold)
                    ||speedBelowThreshold<0||speedBelowThreshold>4096)
                throw new CoreException("CORE_PARTICLE_EVENT","emission.particle_simulation.sub_emitters.on_speed_below","Speed threshold requires an event ID and must be within [0, 4096]");
            if((onDistanceStep==null&&distanceStep!=0)||!Double.isFinite(distanceStep)
                    ||onDistanceStep!=null&&(distanceStep<=0||distanceStep>4096))
                throw new CoreException("CORE_PARTICLE_EVENT","emission.particle_simulation.sub_emitters.on_distance_step","Distance step requires an event ID and must be within (0, 4096]");
        }
        public boolean enabled() { return onBirth != null || onDeath != null || onCollision != null
                || onSpeedBelow!=null || onDistanceStep!=null; }
    }
    public enum ParticleCollisionMode { NONE, BOUNCE, SLIDE }
    public enum ParticleSimulationSpace { WORLD, LOCAL }
    public enum ParticleForceFieldType { ATTRACT, REPEL, VORTEX, WIND, TURBULENCE, RIFT_SUCTION, SUPERSONIC_WAKE }
    /** Spatially bounded acceleration evaluated during fixed-step particle integration. */
    public record ParticleForceField(ParticleForceFieldType type, Vec3 position, Vec3 axis,
                                     double radius, double strength, double frequency,
                                     double temporalSpeed, int seed) {
        public ParticleForceField {
            if (type == null) type = ParticleForceFieldType.ATTRACT;
            if (position == null) position = Vec3.ZERO;
            if (axis == null) axis = new Vec3(0, 1, 0);
            if (!Double.isFinite(radius) || radius <= 0 || radius > 4096)
                throw new CoreException("CORE_PARTICLE_FORCE", "emission.particle_simulation.force_fields.radius", "Force-field radius must be within (0, 4096]");
            if (!Double.isFinite(strength) || strength < 0 || strength > 4096)
                throw new CoreException("CORE_PARTICLE_FORCE", "emission.particle_simulation.force_fields.strength", "Force-field strength must be within [0, 4096]");
            if (!Double.isFinite(frequency) || frequency < 0.01 || frequency > 8.0)
                throw new CoreException("CORE_PARTICLE_FORCE", "emission.particle_simulation.force_fields.frequency", "Field frequency must be within [0.01, 8]");
            if (!Double.isFinite(temporalSpeed) || temporalSpeed < 0 || temporalSpeed > 8.0)
                throw new CoreException("CORE_PARTICLE_FORCE", "emission.particle_simulation.force_fields.temporal_speed", "Temporal speed must be within [0, 8]");
            if (type == ParticleForceFieldType.VORTEX || type == ParticleForceFieldType.WIND || type == ParticleForceFieldType.RIFT_SUCTION || type == ParticleForceFieldType.SUPERSONIC_WAKE) {
                double axisLength=axis.length();
                if(axisLength<1e-12)throw new CoreException("CORE_PARTICLE_FORCE", "emission.particle_simulation.force_fields.axis", "Vortex and wind axes must be nonzero");
                axis=axis.scale(1.0/axisLength);
            }
        }
        public ParticleForceField(ParticleForceFieldType type, Vec3 position, Vec3 axis,
                                  double radius, double strength) {
            this(type, position, axis, radius, strength, 0.5, 0.0, 0);
        }
    }
    /** Core-side response applied to collision facts supplied by the target adapter. */
    public record ParticleCollisionResponse(ParticleCollisionMode mode, double restitution, double friction) {
        public static final ParticleCollisionResponse NONE = new ParticleCollisionResponse(ParticleCollisionMode.NONE, 0.0, 0.0);
        public ParticleCollisionResponse {
            if (mode == null) mode = ParticleCollisionMode.NONE;
            if (!Double.isFinite(restitution) || restitution < 0.0 || restitution > 1.0)
                throw new CoreException("CORE_PARTICLE_COLLISION", "emission.particle_simulation.collision_response.restitution", "Restitution must be within [0, 1]");
            if (!Double.isFinite(friction) || friction < 0.0 || friction > 1.0)
                throw new CoreException("CORE_PARTICLE_COLLISION", "emission.particle_simulation.collision_response.friction", "Friction must be within [0, 1]");
        }
        public boolean enabled() { return mode != ParticleCollisionMode.NONE; }
    }
    /** Opt-in bounded per-particle simulation. Legacy emitters keep component-count behavior only. */
    public record ParticleSimulationSpec(int capacity, ParticleOverflowPolicy overflowPolicy,
                                         ScalarCurve sizeOverLife, ScalarCurve opacityOverLife, ColorGradient colorOverLife,
                                         double particleLifetimeSeconds, double particleLifetimeVariation,
                                         ParticleSubEmitters subEmitters, ParticleCollisionResponse collisionResponse,
                                         ParticleFlipbookSpec flipbook, ParticleTrailSpec trail,
                                         ParticleSimulationSpace simulationSpace, boolean inheritEmitterVelocity,
                                         List<ParticleForceField> forceFields, SphFluidSpec fluid) {
        public ParticleSimulationSpec {
            if (capacity < 1 || capacity > 4096)
                throw new CoreException("CORE_PARTICLE_CAPACITY", "emission.particle_simulation.capacity", "Capacity must be within [1, 4096]");
            if (overflowPolicy == null) overflowPolicy = ParticleOverflowPolicy.DROP_OLDEST;
            if (sizeOverLife == null) sizeOverLife = ScalarCurve.constant(1.0);
            if (opacityOverLife == null) opacityOverLife = ScalarCurve.constant(1.0);
            if (colorOverLife == null) colorOverLife = ColorGradient.constant(1, 1, 1, 1);
            if (!Double.isFinite(particleLifetimeSeconds) || particleLifetimeSeconds < -1 || particleLifetimeSeconds > 3600)
                throw new CoreException("CORE_PARTICLE_LIFETIME", "emission.particle_simulation.particle_lifetime_seconds", "Lifetime must be -1 (inherit emitter lifetime) or within [0, 3600]");
            if (!Double.isFinite(particleLifetimeVariation) || particleLifetimeVariation < 0 || particleLifetimeVariation > 1)
                throw new CoreException("CORE_PARTICLE_LIFETIME", "emission.particle_simulation.particle_lifetime_variation", "Lifetime variation must be within [0, 1]");
            if (subEmitters == null) subEmitters = ParticleSubEmitters.NONE;
            if (collisionResponse == null) collisionResponse = ParticleCollisionResponse.NONE;
            if (simulationSpace == null) simulationSpace = ParticleSimulationSpace.WORLD;
            forceFields = forceFields == null ? List.of() : List.copyOf(forceFields);
            if (forceFields.size() > 32)
                throw new CoreException("CORE_PARTICLE_FORCE", "emission.particle_simulation.force_fields", "At most 32 force fields are allowed");
        }
        public ParticleSimulationSpec(int capacity, ParticleOverflowPolicy overflowPolicy,
                                      ScalarCurve sizeOverLife, ScalarCurve opacityOverLife, ColorGradient colorOverLife,
                                      double particleLifetimeSeconds, double particleLifetimeVariation,
                                      ParticleSubEmitters subEmitters, ParticleCollisionResponse collisionResponse,
                                      ParticleFlipbookSpec flipbook, ParticleTrailSpec trail,
                                      ParticleSimulationSpace simulationSpace, boolean inheritEmitterVelocity,
                                      List<ParticleForceField> forceFields) {
            this(capacity, overflowPolicy, sizeOverLife, opacityOverLife, colorOverLife, particleLifetimeSeconds,
                    particleLifetimeVariation, subEmitters, collisionResponse, flipbook, trail, simulationSpace, inheritEmitterVelocity, forceFields, null);
        }
        public ParticleSimulationSpec(int capacity, ParticleOverflowPolicy overflowPolicy,
                                      ScalarCurve sizeOverLife, ScalarCurve opacityOverLife, ColorGradient colorOverLife,
                                      double particleLifetimeSeconds, double particleLifetimeVariation,
                                      ParticleSubEmitters subEmitters, ParticleCollisionResponse collisionResponse,
                                      ParticleFlipbookSpec flipbook, ParticleTrailSpec trail) {
            this(capacity,overflowPolicy,sizeOverLife,opacityOverLife,colorOverLife,particleLifetimeSeconds,
                    particleLifetimeVariation,subEmitters,collisionResponse,flipbook,trail,ParticleSimulationSpace.WORLD,false,List.of());
        }
        public ParticleSimulationSpec(int capacity, ParticleOverflowPolicy overflowPolicy,
                                      ScalarCurve sizeOverLife, ScalarCurve opacityOverLife, ColorGradient colorOverLife,
                                      double particleLifetimeSeconds, double particleLifetimeVariation,
                                      ParticleSubEmitters subEmitters, ParticleCollisionResponse collisionResponse) {
            this(capacity,overflowPolicy,sizeOverLife,opacityOverLife,colorOverLife,particleLifetimeSeconds,
                    particleLifetimeVariation,subEmitters,collisionResponse,null,null);
        }
        public ParticleSimulationSpec(int capacity, ParticleOverflowPolicy overflowPolicy,
                                      ScalarCurve sizeOverLife, ScalarCurve opacityOverLife, ColorGradient colorOverLife,
                                      double particleLifetimeSeconds, double particleLifetimeVariation,
                                      ParticleSubEmitters subEmitters, ParticleCollisionResponse collisionResponse,
                                      ParticleFlipbookSpec flipbook) {
            this(capacity,overflowPolicy,sizeOverLife,opacityOverLife,colorOverLife,particleLifetimeSeconds,
                    particleLifetimeVariation,subEmitters,collisionResponse,flipbook,null);
        }
        public ParticleSimulationSpec(int capacity, ParticleOverflowPolicy overflowPolicy,
                                      ScalarCurve sizeOverLife, ScalarCurve opacityOverLife, ColorGradient colorOverLife,
                                      double particleLifetimeSeconds, double particleLifetimeVariation,
                                      ParticleSubEmitters subEmitters) {
            this(capacity, overflowPolicy, sizeOverLife, opacityOverLife, colorOverLife, particleLifetimeSeconds,
                    particleLifetimeVariation, subEmitters, ParticleCollisionResponse.NONE);
        }
        public ParticleSimulationSpec(int capacity, ParticleOverflowPolicy overflowPolicy,
                                      ScalarCurve sizeOverLife, ScalarCurve opacityOverLife, ColorGradient colorOverLife) {
            this(capacity, overflowPolicy, sizeOverLife, opacityOverLife, colorOverLife, -1, 0.0, ParticleSubEmitters.NONE, ParticleCollisionResponse.NONE);
        }
        public ParticleSimulationSpec(int capacity, ParticleOverflowPolicy overflowPolicy,
                                      ScalarCurve sizeOverLife, ScalarCurve opacityOverLife, ColorGradient colorOverLife,
                                      double particleLifetimeSeconds) {
            this(capacity, overflowPolicy, sizeOverLife, opacityOverLife, colorOverLife, particleLifetimeSeconds, 0.0, ParticleSubEmitters.NONE, ParticleCollisionResponse.NONE);
        }
        public ParticleSimulationSpec(int capacity, ParticleOverflowPolicy overflowPolicy,
                                      ScalarCurve sizeOverLife, ScalarCurve opacityOverLife, ColorGradient colorOverLife,
                                      double particleLifetimeSeconds, double particleLifetimeVariation) {
            this(capacity, overflowPolicy, sizeOverLife, opacityOverLife, colorOverLife, particleLifetimeSeconds, particleLifetimeVariation, ParticleSubEmitters.NONE, ParticleCollisionResponse.NONE);
        }
        public ParticleSimulationSpec(int capacity, ParticleOverflowPolicy overflowPolicy) { this(capacity, overflowPolicy, null, null, null, -1, 0.0, ParticleSubEmitters.NONE, ParticleCollisionResponse.NONE); }
        public ParticleSimulationSpec(int capacity) { this(capacity, ParticleOverflowPolicy.DROP_OLDEST, null, null, null, -1, 0.0, ParticleSubEmitters.NONE, ParticleCollisionResponse.NONE); }
    }
    public record Emission(long burstCount, double ratePerSecond, double elementLifetimeSeconds, ParticleMotion motion,
                           ScalarProgram rateProgram, ScalarProgram lifetimeProgram, ParticleSimulationSpec particleSimulation) {
        public Emission {
            if(motion!=null && motion.spline()!=null && particleSimulation==null)
                throw new CoreException("CORE_SPLINE_SPAWN","emission.particle_simulation","Spline emission requires Core particle simulation");
            if(motion!=null && motion.spline()!=null && motion.spline().follow()!=null
                    && (particleSimulation.inheritEmitterVelocity() || !particleSimulation.forceFields().isEmpty()
                        || particleSimulation.collisionResponse().enabled() || particleSimulation.trail()!=null
                        || particleSimulation.simulationSpace()!=ParticleSimulationSpace.WORLD))
                throw new CoreException("CORE_SPLINE_FOLLOW","emission.particle_simulation","Follow requires WORLD presentation, no forces, inherited velocity, collision response or sampled trail");
            if (rateProgram == null) rateProgram = ScalarProgram.constant(ratePerSecond);
            if (lifetimeProgram == null) lifetimeProgram = ScalarProgram.constant(elementLifetimeSeconds);
        }
        public Emission(long burstCount, double ratePerSecond, double elementLifetimeSeconds, ParticleMotion motion,
                        ScalarProgram rateProgram, ScalarProgram lifetimeProgram) {
            this(burstCount, ratePerSecond, elementLifetimeSeconds, motion, rateProgram, lifetimeProgram, null);
        }
        public Emission(long burstCount, double ratePerSecond, double elementLifetimeSeconds, ParticleMotion motion) {
            this(burstCount, ratePerSecond, elementLifetimeSeconds, motion, null, null, null);
        }
        public Emission(long burstCount, double ratePerSecond, double elementLifetimeSeconds) {
            this(burstCount, ratePerSecond, elementLifetimeSeconds, null, null, null, null);
        }
    }
    /** Opt-in basis contract. Null space follows the path; a plane normal constrains final rotation. */
    public record OrientationFrame(Space space, Vec3 planeNormal, String normalAxis) {
        public OrientationFrame {
            if (normalAxis == null) normalAxis = "Y";
            if (!Set.of("X", "Y", "Z").contains(normalAxis))
                throw new CoreException("CORE_ORIENTATION_FRAME", "normal_axis", "Expected X, Y or Z");
            if (planeNormal != null) {
                double length = Math.hypot(Math.hypot(planeNormal.x(), planeNormal.y()), planeNormal.z());
                if (!Double.isFinite(length) || length < 1e-9)
                    throw new CoreException("CORE_ORIENTATION_FRAME", "plane_normal", "Plane normal must be finite and nonzero");
                planeNormal = new Vec3(planeNormal.x()/length, planeNormal.y()/length, planeNormal.z()/length);
            }
        }
    }
    public record Component(String id, String role, String geometry, String material, String path,
                            double activationSeconds, Emission emission, List<Driver> drivers,
                            String parentComponent, OrientationMode orientation,
                            PerspectivePolicy perspectivePolicy, double fppConeCosine, double fppNearClip,
                            Vec3 staticOffset, Vec3 staticScale, Vec3 staticRotation, PresentationRole presentationRole,
                            Set<TransformChannel> inheritTransform, OffsetSpace offsetSpace,
                            VectorProgram offsetProgram, VectorProgram scaleProgram, VectorProgram rotationProgram,
                            OrientationFrame orientationFrame, AerodynamicsSpec aerodynamics) {
        public Component {
            drivers = List.copyOf(drivers);
            if (presentationRole == null) presentationRole = PresentationRole.DEFAULT;
            if (perspectivePolicy == null) perspectivePolicy = PerspectivePolicy.ALL;
            if (staticOffset == null) staticOffset = Vec3.ZERO;
            if (staticScale == null) staticScale = new Vec3(1, 1, 1);
            if (staticRotation == null) staticRotation = Vec3.ZERO;
            if (offsetProgram == null) offsetProgram = VectorProgram.constant(staticOffset);
            if (scaleProgram == null) scaleProgram = VectorProgram.constant(staticScale);
            if (rotationProgram == null) rotationProgram = VectorProgram.constant(staticRotation);
            inheritTransform = inheritTransform == null ? Set.of(TransformChannel.POSITION) : Set.copyOf(inheritTransform);
            if (offsetSpace == null) offsetSpace = OffsetSpace.WORLD;
            if (!Double.isFinite(fppConeCosine) || fppConeCosine < -1.0 || fppConeCosine > 1.0)
                throw new CoreException("CORE_COMPONENT", "fpp_cone_cosine", "fpp_cone_cosine must be within [-1, 1]");
            if (!Double.isFinite(fppNearClip) || fppNearClip < 0.0)
                throw new CoreException("CORE_COMPONENT", "fpp_near_clip", "fpp_near_clip must be >= 0 and finite");
            if (aerodynamics == null) aerodynamics = AerodynamicsSpec.DISABLED;
        }
        @Deprecated
        public double fppConeAngle() { return Math.acos(Math.clamp(fppConeCosine, -1.0, 1.0)); }

        public Component(String id, String role, String geometry, String material, String path,
                         double activationSeconds, Emission emission, List<Driver> drivers,
                         String parentComponent, OrientationMode orientation,
                         PerspectivePolicy perspectivePolicy, double fppConeCosine, double fppNearClip,
                         Vec3 staticOffset, Vec3 staticScale, Vec3 staticRotation, PresentationRole presentationRole,
                         Set<TransformChannel> inheritTransform, OffsetSpace offsetSpace,
                         VectorProgram offsetProgram, VectorProgram scaleProgram, VectorProgram rotationProgram,
                         OrientationFrame orientationFrame) {
            this(id, role, geometry, material, path, activationSeconds, emission, drivers, parentComponent, orientation,
                    perspectivePolicy, fppConeCosine, fppNearClip, staticOffset, staticScale, staticRotation, presentationRole,
                    inheritTransform, offsetSpace, offsetProgram, scaleProgram, rotationProgram, orientationFrame, AerodynamicsSpec.DISABLED);
        }

        public Component(String id, String role, String geometry, String material, String path,
                         double activationSeconds, Emission emission, List<Driver> drivers,
                         String parentComponent, OrientationMode orientation,
                         PerspectivePolicy perspectivePolicy, double fppConeCosine, double fppNearClip,
                         Vec3 staticOffset, Vec3 staticScale, Vec3 staticRotation, PresentationRole presentationRole,
                         Set<TransformChannel> inheritTransform, OffsetSpace offsetSpace,
                         VectorProgram offsetProgram, VectorProgram scaleProgram, VectorProgram rotationProgram) {
            this(id,role,geometry,material,path,activationSeconds,emission,drivers,parentComponent,orientation,
                    perspectivePolicy,fppConeCosine,fppNearClip,staticOffset,staticScale,staticRotation,presentationRole,
                    inheritTransform,offsetSpace,offsetProgram,scaleProgram,rotationProgram,null);
        }

        public Component(String id, String role, String geometry, String material, String path,
                         double activationSeconds, Emission emission, List<Driver> drivers,
                         String parentComponent, OrientationMode orientation,
                         PerspectivePolicy perspectivePolicy, double fppConeCosine, double fppNearClip,
                         Vec3 staticOffset, Vec3 staticScale, Vec3 staticRotation, PresentationRole presentationRole,
                         Set<TransformChannel> inheritTransform, OffsetSpace offsetSpace) {
            this(id, role, geometry, material, path, activationSeconds, emission, drivers, parentComponent, orientation,
                    perspectivePolicy, fppConeCosine, fppNearClip, staticOffset, staticScale, staticRotation, presentationRole,
                    inheritTransform, offsetSpace, null, null, null);
        }
        public Component(String id, String role, String geometry, String material, String path,
                         double activationSeconds, Emission emission, List<Driver> drivers,
                         String parentComponent, OrientationMode orientation,
                         PerspectivePolicy perspectivePolicy, double fppConeCosine, double fppNearClip,
                         Vec3 staticOffset, Vec3 staticScale, Vec3 staticRotation, PresentationRole presentationRole) {
            this(id, role, geometry, material, path, activationSeconds, emission, drivers, parentComponent, orientation,
                    perspectivePolicy, fppConeCosine, fppNearClip, staticOffset, staticScale, staticRotation, presentationRole,
                    Set.of(TransformChannel.POSITION), OffsetSpace.WORLD, null, null, null);
        }
        public Component(String id, String role, String geometry, String material, String path,
                         double activationSeconds, Emission emission, List<Driver> drivers,
                         String parentComponent, OrientationMode orientation,
                         PerspectivePolicy perspectivePolicy, double fppConeCosine, double fppNearClip,
                         Vec3 staticOffset, Vec3 staticScale, Vec3 staticRotation) {
            this(id, role, geometry, material, path, activationSeconds, emission, drivers, parentComponent, orientation, perspectivePolicy, fppConeCosine, fppNearClip, staticOffset, staticScale, staticRotation, PresentationRole.DEFAULT);
        }
        public Component(String id, String role, String geometry, String material, String path,
                         double activationSeconds, Emission emission, List<Driver> drivers,
                         String parentComponent, OrientationMode orientation,
                         PerspectivePolicy perspectivePolicy, double fppConeCosine, double fppNearClip) {
            this(id, role, geometry, material, path, activationSeconds, emission, drivers, parentComponent, orientation, perspectivePolicy, fppConeCosine, fppNearClip, Vec3.ZERO, new Vec3(1, 1, 1), Vec3.ZERO, PresentationRole.DEFAULT);
        }
        public Component(String id, String role, String geometry, String material, String path,
                         double activationSeconds, Emission emission, List<Driver> drivers,
                         String parentComponent, OrientationMode orientation) {
            this(id, role, geometry, material, path, activationSeconds, emission, drivers, parentComponent, orientation, PerspectivePolicy.ALL, 0.40, 0.70);
        }
        public Component(String id, String role, String geometry, String material, String path,
                         double activationSeconds, Emission emission, List<Driver> drivers) {
            this(id, role, geometry, material, path, activationSeconds, emission, drivers, null, OrientationMode.FIXED, PerspectivePolicy.ALL, 0.40, 0.70);
        }
    }
    public record AerodynamicsSpec(
            boolean explicit,
            boolean enabled,
            String preset,
            double soundSpeed,
            double bluntness,
            double coneHalfAngleDeg,
            double scaleRadius,
            double scaleLength,
            double pulseIntervalDistance,
            double pulseSpacingBodyFactor,
            double rimBrightness,
            double edgeSharpness,
            AirTunnelSpec airTunnel
    ) {
        public static final AerodynamicsSpec DISABLED = new AerodynamicsSpec(
                false, false, "none", Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, null);

        public AerodynamicsSpec {
            if (preset == null || preset.isBlank()) preset = "none";
            if (airTunnel != null) {
                if (dev.archetype.vfx.core.wake.AerodynamicStylePreset.get(preset) != dev.archetype.vfx.core.wake.AerodynamicStylePreset.AIR_TUNNEL) {
                    throw new CoreException("CORE_AERODYNAMICS_VALIDATION", "air_tunnel", "air_tunnel overrides require air_tunnel preset");
                }
            }
            if (!Double.isNaN(soundSpeed) && (!Double.isFinite(soundSpeed) || soundSpeed <= 0)) {
                throw new CoreException("CORE_RANGE", "sound_speed", "sound_speed must be positive and finite");
            }
            if (!Double.isNaN(bluntness) && (!Double.isFinite(bluntness) || bluntness < 0)) {
                throw new CoreException("CORE_RANGE", "bluntness", "bluntness must be nonnegative and finite");
            }
            if (!Double.isNaN(coneHalfAngleDeg) && (!Double.isFinite(coneHalfAngleDeg) || coneHalfAngleDeg <= 0 || coneHalfAngleDeg > 90)) {
                throw new CoreException("CORE_RANGE", "cone_half_angle_deg", "cone_half_angle_deg must be in (0, 90]");
            }
            if (!Double.isNaN(scaleRadius) && (!Double.isFinite(scaleRadius) || scaleRadius <= 0)) {
                throw new CoreException("CORE_RANGE", "scale_radius", "scale_radius must be positive and finite");
            }
            if (!Double.isNaN(scaleLength) && (!Double.isFinite(scaleLength) || scaleLength <= 0)) {
                throw new CoreException("CORE_RANGE", "scale_length", "scale_length must be positive and finite");
            }
            if (!Double.isNaN(pulseIntervalDistance) && (!Double.isFinite(pulseIntervalDistance) || pulseIntervalDistance < 0)) {
                throw new CoreException("CORE_RANGE", "pulse_interval_distance", "pulse_interval_distance must be nonnegative and finite");
            }
            if (!Double.isNaN(pulseSpacingBodyFactor) && (!Double.isFinite(pulseSpacingBodyFactor) || pulseSpacingBodyFactor <= 0)) {
                throw new CoreException("CORE_RANGE", "pulse_spacing_body_factor", "pulse_spacing_body_factor must be positive and finite");
            }
            if (!Double.isNaN(rimBrightness) && (!Double.isFinite(rimBrightness) || rimBrightness < 0)) {
                throw new CoreException("CORE_RANGE", "rim_brightness", "rim_brightness must be nonnegative and finite");
            }
            if (!Double.isNaN(edgeSharpness) && (!Double.isFinite(edgeSharpness) || edgeSharpness < 0)) {
                throw new CoreException("CORE_RANGE", "edge_sharpness", "edge_sharpness must be nonnegative and finite");
            }
        }

        public AerodynamicsSpec(
                boolean explicit,
                boolean enabled,
                String preset,
                double soundSpeed,
                double bluntness,
                double coneHalfAngleDeg,
                double scaleRadius,
                double scaleLength,
                double pulseIntervalDistance,
                double pulseSpacingBodyFactor,
                double rimBrightness,
                double edgeSharpness
        ) {
            this(explicit, enabled, preset, soundSpeed, bluntness, coneHalfAngleDeg, scaleRadius, scaleLength,
                    pulseIntervalDistance, pulseSpacingBodyFactor, rimBrightness, edgeSharpness, null);
        }

        public AerodynamicsSpec(boolean enabled, String preset, double soundSpeed, double bluntness,
                                double coneHalfAngleDeg, double scaleRadius, double scaleLength,
                                double pulseIntervalDistance, double pulseSpacingBodyFactor,
                                double rimBrightness, double edgeSharpness) {
            this(true, enabled, preset, soundSpeed, bluntness, coneHalfAngleDeg, scaleRadius, scaleLength,
                    pulseIntervalDistance, pulseSpacingBodyFactor, rimBrightness, edgeSharpness, null);
        }

        public AerodynamicsSpec(boolean enabled, String preset, double soundSpeed, double bluntness,
                                double coneHalfAngleDeg, double scaleRadius, double scaleLength,
                                double pulseIntervalDistance, double pulseSpacingBodyFactor,
                                double rimBrightness, double edgeSharpness, AirTunnelSpec airTunnel) {
            this(true, enabled, preset, soundSpeed, bluntness, coneHalfAngleDeg, scaleRadius, scaleLength,
                    pulseIntervalDistance, pulseSpacingBodyFactor, rimBrightness, edgeSharpness, airTunnel);
        }

        public boolean hasAirTunnel() { return airTunnel != null; }

        public boolean hasSoundSpeedOverride() { return !Double.isNaN(soundSpeed); }
        public boolean hasBluntnessOverride() { return !Double.isNaN(bluntness); }
        public boolean hasConeHalfAngleOverride() { return !Double.isNaN(coneHalfAngleDeg); }
        public boolean hasScaleRadiusOverride() { return !Double.isNaN(scaleRadius); }
        public boolean hasScaleLengthOverride() { return !Double.isNaN(scaleLength); }
        public boolean hasPulseIntervalDistanceOverride() { return !Double.isNaN(pulseIntervalDistance); }
        public boolean hasPulseSpacingBodyFactorOverride() { return !Double.isNaN(pulseSpacingBodyFactor); }
        public boolean hasRimBrightnessOverride() { return !Double.isNaN(rimBrightness); }
        public boolean hasEdgeSharpnessOverride() { return !Double.isNaN(edgeSharpness); }

        public double soundSpeedOr(double fallback) { return hasSoundSpeedOverride() ? soundSpeed : fallback; }
        public double bluntnessOr(double fallback) { return hasBluntnessOverride() ? bluntness : fallback; }
        public double coneHalfAngleDegOr(double fallback) { return hasConeHalfAngleOverride() ? coneHalfAngleDeg : fallback; }
        public double scaleRadiusOr(double fallback) { return hasScaleRadiusOverride() ? scaleRadius : fallback; }
        public double scaleLengthOr(double fallback) { return hasScaleLengthOverride() ? scaleLength : fallback; }
        public double pulseIntervalDistanceOr(double fallback) { return hasPulseIntervalDistanceOverride() ? pulseIntervalDistance : fallback; }
        public double pulseSpacingBodyFactorOr(double fallback) { return hasPulseSpacingBodyFactorOverride() ? pulseSpacingBodyFactor : fallback; }
        public double rimBrightnessOr(double fallback) { return hasRimBrightnessOverride() ? rimBrightness : fallback; }
        public double edgeSharpnessOr(double fallback) { return hasEdgeSharpnessOverride() ? edgeSharpness : fallback; }
    }
    public record SoundSpec(
            String id,
            String trigger,
            boolean loop,
            double delay,
            double volume,
            double pitch,
            double pitchVariation,
            double attenuationDistance
    ) {
        public SoundSpec {
            Objects.requireNonNull(id, "id");
            if (id.isBlank()) throw new CoreException("CORE_SOUND", "id", "Sound id cannot be blank");
            if (trigger == null || trigger.isBlank()) trigger = "PHASE_START";
            if (!Double.isFinite(delay) || delay < 0) throw new CoreException("CORE_SOUND", "delay", "Delay must be nonnegative and finite");
            if (!Double.isFinite(volume) || volume < 0) throw new CoreException("CORE_SOUND", "volume", "Volume must be nonnegative and finite");
            if (!Double.isFinite(pitch) || pitch <= 0) throw new CoreException("CORE_SOUND", "pitch", "Pitch must be positive and finite");
            if (!Double.isFinite(pitchVariation) || pitchVariation < 0) throw new CoreException("CORE_SOUND", "pitch_variation", "Pitch variation must be nonnegative and finite");
            if (!Double.isFinite(attenuationDistance) || attenuationDistance <= 0) throw new CoreException("CORE_SOUND", "attenuation_distance", "Attenuation distance must be positive and finite");
        }
        public SoundSpec(String id, String trigger, boolean loop, double delay, double volume, double pitch) {
            this(id, trigger, loop, delay, volume, pitch, 0.0, 32.0);
        }
    }
    public record Phase(String id, List<String> components, String completionKind, String completionComponent, List<SoundSpec> sounds) {
        public Phase {
            components = List.copyOf(components);
            sounds = sounds == null ? List.of() : List.copyOf(sounds);
        }
        public Phase(String id, List<String> components, String completionKind, String completionComponent) {
            this(id, components, completionKind, completionComponent, List.of());
        }
    }
    public record Transition(String id, String from, String to, String trigger, double seconds,
                             String signal, String anchorComponent, String anchorPose,
                             ScalarProgram secondsProgram) {
        public Transition(String id, String from, String to, String trigger, double seconds,
                          String signal, String anchorComponent, String anchorPose) {
            this(id, from, to, trigger, seconds, signal, anchorComponent, anchorPose, null);
        }
    }
    public record Properties(
            Vec3 scale, Vec3 rotation, Vec3 right, Vec3 up, Vec3 forward,
            double opacity, double dissolve, double emissionRate,
            Vec3 color, double emission,
            double roughness, double normalStrength, double alphaCutoff,
            Vec3 motionDimensions, double motionDrag,
            double geomParam0, double geomParam1,
            PresentationValues presentation, SplineControlValues splineControlPoints
    ) {
        public Properties(Vec3 scale,Vec3 rotation,Vec3 right,Vec3 up,Vec3 forward,
                double opacity,double dissolve,double emissionRate,Vec3 color,double emission,
                double roughness,double normalStrength,double alphaCutoff,Vec3 motionDimensions,double motionDrag,
                double geomParam0,double geomParam1,PresentationValues presentation) {
            this(scale,rotation,right,up,forward,opacity,dissolve,emissionRate,color,emission,roughness,normalStrength,
                    alphaCutoff,motionDimensions,motionDrag,geomParam0,geomParam1,presentation,SplineControlValues.EMPTY);
        }
        public Properties(Vec3 scale, Vec3 rotation, Vec3 right, Vec3 up, Vec3 forward,
                double opacity, double dissolve, double emissionRate, Vec3 color, double emission,
                double roughness, double normalStrength, double alphaCutoff, Vec3 motionDimensions,
                double motionDrag, double geomParam0, double geomParam1) {
            this(scale,rotation,right,up,forward,opacity,dissolve,emissionRate,color,emission,roughness,
                    normalStrength,alphaCutoff,motionDimensions,motionDrag,geomParam0,geomParam1,PresentationValues.DEFAULT);
        }
        public Properties(Vec3 scale, Vec3 rotation, Vec3 right, Vec3 up, Vec3 forward,
                          double opacity, double dissolve, double emissionRate,
                          Vec3 color, double emission) {
            this(scale, rotation, right, up, forward, opacity, dissolve, emissionRate, color, emission, 0.5, 1.0, 0.0, Vec3.ZERO, 0.0, 0.0, 0.0);
        }
        public Properties(Vec3 scale,Vec3 rotation,Vec3 forward,double opacity,double dissolve,double emissionRate,Vec3 color,double emission) {
            this(scale,rotation,new Vec3(1,0,0),Vec3.UP,forward,opacity,dissolve,emissionRate,color,emission);
        }
        public Properties(Vec3 scale,Vec3 rotation,Vec3 forward,double opacity,double dissolve,double emissionRate) {
            this(scale,rotation,forward,opacity,dissolve,emissionRate,new Vec3(1,1,1),1.0);
        }
        public Properties(Vec3 scale,double opacity,double dissolve,double emissionRate) {
            this(scale,Vec3.ZERO,new Vec3(0,0,1),opacity,dissolve,emissionRate,new Vec3(1,1,1),1.0);
        }
    }
    public record ComponentSnapshot(String id, ComponentStatus status, double localAgeSeconds,
                                    double pathProgress, Vec3 worldPosition, Vec3 terminalPosition,
                                    long emittedCount, Properties properties) {}
    public record Snapshot(String definitionId, EffectStatus status, double effectTimeSeconds,
                           String phaseId, double phaseTimeSeconds, Vec3 phaseAnchor,
                           List<String> transitionsTaken, List<ComponentSnapshot> components) {
        public Snapshot { transitionsTaken = List.copyOf(transitionsTaken); components = List.copyOf(components); }
    }
    /** Immutable definition data; loader and rebinding code supply validated inputs. */
    public static final class Definition {
        private final String id, initialPhase, json, authoredJson;
        private final Map<String, Path> paths;
        private final Map<String, Geometry> geometries;
        private final Map<String, Material> materials;
        private final Map<String, Component> components;
        private final Map<String, Phase> phases;
        private final List<Transition> transitions;
        private final EffectMetadata metadata;
        private final Map<String, ParameterSpec> parameterSpecs;
        private final Map<String, Double> defaultParameters;
        private final Set<String> dynamicParameters;
        private final ParameterLayout parameterLayout;

        /** Supports definition decoding and rebinding across Core packages, copying supplied collections. */
        public Definition(String id, String initialPhase, String json, String authoredJson, Map<String, Path> paths,
                   Map<String, Geometry> geometries, Map<String, Material> materials,
                   Map<String, Component> components, Map<String, Phase> phases, List<Transition> transitions,
                   EffectMetadata metadata, Map<String, ParameterSpec> parameterSpecs, Map<String, Double> defaultParameters,
                   Set<String> dynamicParameters, ParameterLayout parameterLayout) {
            this.id=id; this.initialPhase=initialPhase; this.json=json; this.authoredJson=authoredJson;
            this.paths=immutable(paths); this.geometries=immutable(geometries);
            this.materials=immutable(materials); this.components=immutable(components);
            this.phases=immutable(phases); this.transitions=List.copyOf(transitions);
            this.metadata = metadata != null ? metadata : EffectMetadata.EMPTY;
            this.parameterSpecs = parameterSpecs != null ? Collections.unmodifiableMap(new LinkedHashMap<>(parameterSpecs)) : Map.of();
            this.defaultParameters = defaultParameters != null ? Collections.unmodifiableMap(new LinkedHashMap<>(defaultParameters)) : Map.of();
            this.dynamicParameters = dynamicParameters != null ? Set.copyOf(dynamicParameters) : Set.of();
            this.parameterLayout = parameterLayout != null ? parameterLayout : ParameterLayout.of(parameterSpecs, null, defaultParameters);
        }
        Definition(String id, String initialPhase, String json, String authoredJson, Map<String, Path> paths,
                   Map<String, Geometry> geometries, Map<String, Material> materials,
                   Map<String, Component> components, Map<String, Phase> phases, List<Transition> transitions,
                   EffectMetadata metadata, Map<String, ParameterSpec> parameterSpecs, Map<String, Double> defaultParameters,
                   Set<String> dynamicParameters) {
            this(id, initialPhase, json, authoredJson, paths, geometries, materials, components, phases, transitions, metadata, parameterSpecs, defaultParameters, dynamicParameters, null);
        }
        Definition(String id, String initialPhase, String json, String authoredJson, Map<String, Path> paths,
                   Map<String, Geometry> geometries, Map<String, Material> materials,
                   Map<String, Component> components, Map<String, Phase> phases, List<Transition> transitions,
                   EffectMetadata metadata, Map<String, ParameterSpec> parameterSpecs, Map<String, Double> defaultParameters) {
            this(id, initialPhase, json, authoredJson, paths, geometries, materials, components, phases, transitions, metadata, parameterSpecs, defaultParameters, Set.of(), null);
        }
        Definition(String id, String initialPhase, String json, String authoredJson, Map<String, Path> paths,
                   Map<String, Geometry> geometries, Map<String, Material> materials,
                   Map<String, Component> components, Map<String, Phase> phases, List<Transition> transitions,
                   EffectMetadata metadata, Map<String, Double> defaultParameters) {
            this(id, initialPhase, json, authoredJson, paths, geometries, materials, components, phases, transitions, metadata, null, defaultParameters, Set.of(), null);
        }
        Definition(String id, String initialPhase, String json, String authoredJson, Map<String, Path> paths,
                   Map<String, Geometry> geometries, Map<String, Material> materials,
                   Map<String, Component> components, Map<String, Phase> phases, List<Transition> transitions) {
            this(id, initialPhase, json, authoredJson, paths, geometries, materials, components, phases, transitions, EffectMetadata.EMPTY, Map.of(), Map.of(), Set.of(), null);
        }
        private static <T> Map<String,T> immutable(Map<String,T> map) {
            return Collections.unmodifiableMap(new LinkedHashMap<>(map));
        }
        public String id() { return id; }
        public String initialPhase() { return initialPhase; }
        public String toVdfJson() { return authoredJson; }
        /** Executable document retained for Core compilation and immutable parameter rebinding. */
        public String executableJson() { return json; }
        public Map<String, Path> paths() { return paths; }
        public Map<String, Geometry> geometries() { return geometries; }
        public Map<String, Material> materials() { return materials; }
        public Map<String, Component> components() { return components; }
        public Map<String, Phase> phases() { return phases; }
        public List<Transition> transitions() { return transitions; }
        public EffectMetadata metadata() { return metadata; }
        public Map<String, ParameterSpec> parameterSpecs() { return parameterSpecs; }
        public Map<String, Double> defaultParameters() { return defaultParameters; }
        public Set<String> dynamicParameters() { return dynamicParameters; }
        public ParameterLayout parameterLayout() { return parameterLayout; }
    }
}
