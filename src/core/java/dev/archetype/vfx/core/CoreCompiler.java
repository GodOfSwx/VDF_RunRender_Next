package dev.archetype.vfx.core;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.VdfLoader.*;

/** Exports versioned Core IR and reports target limitations without dropping data. */
public final class CoreCompiler {
    public static final long DEFAULT_SDF_MORPH_WORK_BUDGET_UNITS = 1_500_000L;
    private static final Set<String> EXTENDED_MATH_OPERATORS = Set.of("sin", "cos", "pow", "sqrt", "mod", "modulo", "lt", "le", "gt", "ge", "eq", "select");
    private static final Set<String> SDF_OPERATOR_CAPABILITY_NAMES = Set.of("SDF_PRIMITIVES", "SDF_CSG",
            "SHELL", "RADIAL_REPEAT_Y", "RADIAL_REPEAT", "MIRROR", "PLANE_MIRROR", "PLANE_CUT", "TRANSLATE", "TWIST", "TWIST_Y",
            "TAPER_Y", "BEND_Y", "BEND", "SPLINE_BEND", "SPLINE_REPEAT", "NOISE_DISPLACE", "GYROID_CUT", "VORONOI_CUT", "OFFSET", "ROTATE", "SHEAR", "SCALE", "OCTAHEDRON", "STAR_PRISM", "BEZIER_TUBE", "FIELD_MORPH", "SDF_NORMALS", "SDF_PRIMITIVE_ANIMATION");
    private CoreCompiler() {}
    public record Capabilities(String target,List<String> nativePathKinds,List<String> spaces,List<String> geometryKinds,
                               List<String> propertyDrivers,boolean phaseTransitions,boolean terminalPoseHandoff,
                               int irVersion,boolean particleMotion,boolean uvScroll,boolean easing,
                               boolean arcLength,boolean componentParenting,boolean pathTangent,
                               boolean geometryPlane,boolean geometryPivot,List<String> perspectivePolicies,
                               boolean smoke,boolean phaseSounds,boolean materialV4,boolean volumeFieldV2,
                               boolean hdrCompositor,boolean bloomPyramid,boolean distortionVectorBuffer,
                               boolean temporalExpressions,boolean dynamicPathControlPoints,boolean particleSimulation,
                               Map<String,Integer> sdfOperatorVersions,long sdfMorphWorkBudgetUnits) {
        public Capabilities(String target,List<String> nativePathKinds,List<String> spaces,List<String> geometryKinds,
                            List<String> propertyDrivers,boolean phaseTransitions,boolean terminalPoseHandoff) {
            this(target,nativePathKinds,spaces,geometryKinds,propertyDrivers,phaseTransitions,terminalPoseHandoff,1,false,false,false,false,false,false,false,false,List.of("ALL"),false,false,false,false,false,false,false,false,false);
        }
        public Capabilities(String target,List<String> nativePathKinds,List<String> spaces,List<String> geometryKinds,
                            List<String> propertyDrivers,boolean phaseTransitions,boolean terminalPoseHandoff,int irVersion) {
            this(target,nativePathKinds,spaces,geometryKinds,propertyDrivers,phaseTransitions,terminalPoseHandoff,irVersion,false,false,false,false,false,false,false,false,List.of("ALL"),false,false,false,false,false,false,false,false,false);
        }
        public Capabilities(String target,List<String> nativePathKinds,List<String> spaces,List<String> geometryKinds,
                            List<String> propertyDrivers,boolean phaseTransitions,boolean terminalPoseHandoff,
                            int irVersion,boolean particleMotion,boolean uvScroll,boolean easing,
                            boolean arcLength,boolean componentParenting,boolean pathTangent,
                            boolean geometryPlane,boolean geometryPivot,List<String> perspectivePolicies) {
            this(target,nativePathKinds,spaces,geometryKinds,propertyDrivers,phaseTransitions,terminalPoseHandoff,irVersion,particleMotion,uvScroll,easing,arcLength,componentParenting,pathTangent,geometryPlane,geometryPivot,perspectivePolicies,false,false,false,false,false,false,false,false,false);
        }
        public Capabilities(String target,List<String> nativePathKinds,List<String> spaces,List<String> geometryKinds,
                            List<String> propertyDrivers,boolean phaseTransitions,boolean terminalPoseHandoff,
                            int irVersion,boolean particleMotion,boolean uvScroll,boolean easing,
                            boolean arcLength,boolean componentParenting,boolean pathTangent,
                            boolean geometryPlane,boolean geometryPivot,List<String> perspectivePolicies,
                            boolean smoke,boolean phaseSounds) {
            this(target,nativePathKinds,spaces,geometryKinds,propertyDrivers,phaseTransitions,terminalPoseHandoff,irVersion,particleMotion,uvScroll,easing,arcLength,componentParenting,pathTangent,geometryPlane,geometryPivot,perspectivePolicies,smoke,phaseSounds,false,false,false,false,false,false,false);
        }
        public Capabilities(String target,List<String> nativePathKinds,List<String> spaces,List<String> geometryKinds,
                            List<String> propertyDrivers,boolean phaseTransitions,boolean terminalPoseHandoff,
                            int irVersion,boolean particleMotion,boolean uvScroll,boolean easing,
                            boolean arcLength,boolean componentParenting,boolean pathTangent,
                            boolean geometryPlane,boolean geometryPivot,List<String> perspectivePolicies,
                            boolean smoke,boolean phaseSounds,boolean materialV4) {
            this(target,nativePathKinds,spaces,geometryKinds,propertyDrivers,phaseTransitions,terminalPoseHandoff,irVersion,particleMotion,uvScroll,easing,arcLength,componentParenting,pathTangent,geometryPlane,geometryPivot,perspectivePolicies,smoke,phaseSounds,materialV4,false,false,false,false,false,false);
        }
        public Capabilities(String target,List<String> nativePathKinds,List<String> spaces,List<String> geometryKinds,
                            List<String> propertyDrivers,boolean phaseTransitions,boolean terminalPoseHandoff,
                            int irVersion,boolean particleMotion,boolean uvScroll,boolean easing,
                            boolean arcLength,boolean componentParenting,boolean pathTangent,
                            boolean geometryPlane,boolean geometryPivot,List<String> perspectivePolicies,
                            boolean smoke,boolean phaseSounds,boolean materialV4,boolean volumeFieldV2) {
            this(target,nativePathKinds,spaces,geometryKinds,propertyDrivers,phaseTransitions,terminalPoseHandoff,irVersion,particleMotion,uvScroll,easing,arcLength,componentParenting,pathTangent,geometryPlane,geometryPivot,perspectivePolicies,smoke,phaseSounds,materialV4,volumeFieldV2,false,false,false,false,false);
        }
        public Capabilities(String target,List<String> nativePathKinds,List<String> spaces,List<String> geometryKinds,
                            List<String> propertyDrivers,boolean phaseTransitions,boolean terminalPoseHandoff,
                            int irVersion,boolean particleMotion,boolean uvScroll,boolean easing,
                            boolean arcLength,boolean componentParenting,boolean pathTangent,
                            boolean geometryPlane,boolean geometryPivot,List<String> perspectivePolicies,
                            boolean smoke,boolean phaseSounds,boolean materialV4,boolean volumeFieldV2,
                            boolean hdrCompositor,boolean bloomPyramid,boolean distortionVectorBuffer) {
            this(target,nativePathKinds,spaces,geometryKinds,propertyDrivers,phaseTransitions,terminalPoseHandoff,irVersion,particleMotion,uvScroll,easing,arcLength,componentParenting,pathTangent,geometryPlane,geometryPivot,perspectivePolicies,smoke,phaseSounds,materialV4,volumeFieldV2,hdrCompositor,bloomPyramid,distortionVectorBuffer,false,false);
        }
        public Capabilities(String target,List<String> nativePathKinds,List<String> spaces,List<String> geometryKinds,
                            List<String> propertyDrivers,boolean phaseTransitions,boolean terminalPoseHandoff,
                            int irVersion,boolean particleMotion,boolean uvScroll,boolean easing,
                            boolean arcLength,boolean componentParenting,boolean pathTangent,
                            boolean geometryPlane,boolean geometryPivot,List<String> perspectivePolicies,
                            boolean smoke,boolean phaseSounds,boolean materialV4,boolean volumeFieldV2,
                            boolean hdrCompositor,boolean bloomPyramid,boolean distortionVectorBuffer,
                            boolean temporalExpressions) {
            this(target,nativePathKinds,spaces,geometryKinds,propertyDrivers,phaseTransitions,terminalPoseHandoff,irVersion,particleMotion,uvScroll,easing,arcLength,componentParenting,pathTangent,geometryPlane,geometryPivot,perspectivePolicies,smoke,phaseSounds,materialV4,volumeFieldV2,hdrCompositor,bloomPyramid,distortionVectorBuffer,temporalExpressions,false);
        }
        public Capabilities(String target,List<String> nativePathKinds,List<String> spaces,List<String> geometryKinds,
                            List<String> propertyDrivers,boolean phaseTransitions,boolean terminalPoseHandoff,
                            int irVersion,boolean particleMotion,boolean uvScroll,boolean easing,
                            boolean arcLength,boolean componentParenting,boolean pathTangent,
                            boolean geometryPlane,boolean geometryPivot,List<String> perspectivePolicies,
                            boolean smoke,boolean phaseSounds,boolean materialV4,boolean volumeFieldV2,
                            boolean hdrCompositor,boolean bloomPyramid,boolean distortionVectorBuffer,
                            boolean temporalExpressions,boolean dynamicPathControlPoints) {
            this(target,nativePathKinds,spaces,geometryKinds,propertyDrivers,phaseTransitions,terminalPoseHandoff,irVersion,particleMotion,uvScroll,easing,arcLength,componentParenting,pathTangent,geometryPlane,geometryPivot,perspectivePolicies,smoke,phaseSounds,materialV4,volumeFieldV2,hdrCompositor,bloomPyramid,distortionVectorBuffer,temporalExpressions,dynamicPathControlPoints,false,Map.of(),DEFAULT_SDF_MORPH_WORK_BUDGET_UNITS);
        }
        public Capabilities(String target,List<String> nativePathKinds,List<String> spaces,List<String> geometryKinds,
                            List<String> propertyDrivers,boolean phaseTransitions,boolean terminalPoseHandoff,
                            int irVersion,boolean particleMotion,boolean uvScroll,boolean easing,
                            boolean arcLength,boolean componentParenting,boolean pathTangent,
                            boolean geometryPlane,boolean geometryPivot,List<String> perspectivePolicies,
                            boolean smoke,boolean phaseSounds,boolean materialV4,boolean volumeFieldV2,
                            boolean hdrCompositor,boolean bloomPyramid,boolean distortionVectorBuffer,
                            boolean temporalExpressions,boolean dynamicPathControlPoints,boolean particleSimulation,
                            Map<String,Integer> sdfOperatorVersions) {
            this(target,nativePathKinds,spaces,geometryKinds,propertyDrivers,phaseTransitions,terminalPoseHandoff,
                    irVersion,particleMotion,uvScroll,easing,arcLength,componentParenting,pathTangent,geometryPlane,
                    geometryPivot,perspectivePolicies,smoke,phaseSounds,materialV4,volumeFieldV2,hdrCompositor,
                    bloomPyramid,distortionVectorBuffer,temporalExpressions,dynamicPathControlPoints,particleSimulation,
                    sdfOperatorVersions,DEFAULT_SDF_MORPH_WORK_BUDGET_UNITS);
        }
        public Capabilities {
            nativePathKinds=List.copyOf(nativePathKinds);
            spaces=List.copyOf(spaces);
            geometryKinds=List.copyOf(geometryKinds);
            propertyDrivers=List.copyOf(propertyDrivers);
            perspectivePolicies=List.copyOf(perspectivePolicies);
            sdfOperatorVersions=Collections.unmodifiableMap(new TreeMap<>(sdfOperatorVersions == null ? Map.of() : sdfOperatorVersions));
            if (sdfMorphWorkBudgetUnits < 1 || sdfMorphWorkBudgetUnits > 1_000_000_000_000L)
                throw new CoreException("CORE_CAPABILITY", "$.sdfMorphWorkBudgetUnits",
                        "SDF morph work budget must be within [1, 1000000000000]");
        }
        public boolean smokeMaterials() { return smoke; }
        public Capabilities withDistortionVectorBuffer(boolean enabled) {
            return new Capabilities(target, nativePathKinds, spaces, geometryKinds, propertyDrivers, phaseTransitions, terminalPoseHandoff,
                    irVersion, particleMotion, uvScroll, easing, arcLength, componentParenting, pathTangent, geometryPlane, geometryPivot,
                    perspectivePolicies, smoke, phaseSounds, materialV4, volumeFieldV2, hdrCompositor, bloomPyramid, enabled,
                    temporalExpressions, dynamicPathControlPoints, particleSimulation, sdfOperatorVersions, sdfMorphWorkBudgetUnits);
        }
        public Capabilities withGeometryKind(String kind) {
            if (geometryKinds.contains(kind)) return this;
            var list = new ArrayList<>(geometryKinds);
            list.add(kind);
            return new Capabilities(target, nativePathKinds, spaces, list, propertyDrivers, phaseTransitions, terminalPoseHandoff,
                    irVersion, particleMotion, uvScroll, easing, arcLength, componentParenting, pathTangent, geometryPlane, geometryPivot,
                    perspectivePolicies, smoke, phaseSounds, materialV4, volumeFieldV2, hdrCompositor, bloomPyramid, distortionVectorBuffer,
                    temporalExpressions, dynamicPathControlPoints, particleSimulation, sdfOperatorVersions, sdfMorphWorkBudgetUnits);
        }
    }
    /**
     * One adapter compatibility result. {@code location} is a JSONPath-style selector into the source VDF;
     * {@code $} identifies a definition-wide requirement that does not belong to one source field.
     */
    public record CapabilityEntry(String feature,String status,String reason,String location) {
        /** Preserves the original constructor while adding a best-effort source location. */
        public CapabilityEntry(String feature,String status,String reason) {
            this(feature,status,reason,inferVdfLocation(feature));
        }
        public CapabilityEntry {
            location=location==null||location.isBlank()?"$":location;
        }
        private static String inferVdfLocation(String feature) {
            if(feature==null||feature.isBlank())return "$";
            String[] parts=feature.split(":",-1);
            String id=parts.length>1?parts[1]:null;
            return switch(parts[0]) {
                case "path" -> selectedVdfEntry("paths",id)+switch(parts.length>2?parts[2]:"") {
                    case "arc-length" -> ".parameterization";
                    case "dynamic-control-points", "" -> "";
                    default -> ".kind";
                };
                case "space" -> selectedVdfEntry("paths",id)+".space";
                case "geometry" -> selectedVdfEntry("geometries",id)+switch(parts.length>2?parts[2]:"") {
                    case "plane" -> ".plane";
                    case "pivot" -> ".pivot";
                    case "sdf-operator", "sdf-work-budget" -> ".expression";
                    case "distortionVectorBuffer" -> "";
                    case "BILLBOARD", "ANNULUS", "ARC_BLADE", "DIRECTIONAL_HULL", "SPLINE_MESH", "METABALL_MESH", "SDF_MESH",
                            "SPHERE", "CUBE", "PYRAMID", "CONE", "PARTICLE_FIELD", "DISTORTION_WAVE", "CUSTOM_MESH",
                            "VOLUME_FIELD", "ELECTRIC_ARC_FIELD", "GPU_PARTICLE", "RIBBON", "CLOTH", "ROD" -> ".kind";
                    default -> "";
                };
                case "material" -> selectedVdfEntry("materials",id)+switch(parts.length>2?parts[2]:"") {
                    case "uv-scroll" -> ".uv_scroll";
                    case "smoke" -> ".smoke";
                    case "" -> "";
                    default -> "";
                };
                case "emission" -> selectedVdfEntry("components",id)+".emission"+switch(parts.length>2?parts[2]:"") {
                    case "particle-motion" -> ".motion";
                    case "particle-simulation" -> ".particle_simulation";
                    default -> "";
                };
                case "driver" -> "$.components[*].drivers[?(@.property == "
                        +new JsonPrimitive(feature.substring("driver:".length()))+")]";
                case "composition" -> switch(parts.length>1?parts[1]:"") {
                    case "phase-transitions" -> "$.composition.transitions";
                    case "phase-sounds" -> "$.composition.phases[*].sounds";
                    case "terminal-pose-handoff" -> "$.composition.transitions[*].anchor_pose";
                    default -> "$.composition";
                };
                case "easing" -> selectedVdfEntry("components",id)+".drivers";
                case "parent" -> selectedVdfEntry("components",id)+".parent_component";
                case "orientation" -> selectedVdfEntry("components",id)+".orientation";
                case "perspective" -> selectedVdfEntry("components",id)+".perspective_policy";
                case "expression" -> switch(parts.length>2?parts[2]:"") {
                    case "motion" -> selectedVdfEntry("components",id)+".emission.motion";
                    case "surface" -> selectedVdfEntry("materials",id)+".surface";
                    case "geometry" -> selectedVdfEntry("geometries",id);
                    default -> "$";
                };
                default -> "$";
            };
        }
        private static String selectedVdfEntry(String collection,String id) {
            return id==null||id.isBlank()?"$."+collection
                    :"$."+collection+"[?(@.id == "+new JsonPrimitive(id)+")]";
        }
    }
    public static Capabilities loadCapabilities(String json) {
        var o=object(parse(json),"$","target","nativePathKinds","spaces","geometryKinds","propertyDrivers","phaseTransitions","terminalPoseHandoff","irVersion","particleMotion","uvScroll","easing","arcLength","componentParenting","pathTangent","geometryPlane","geometryPivot","perspectivePolicies","smoke","smokeMaterials","phaseSounds","materialV4","volumeFieldV2","hdrCompositor","bloomPyramid","distortionVectorBuffer","temporalExpressions","dynamicPathControlPoints","particleSimulation","sdfOperatorVersions","sdfMorphWorkBudgetUnits");
        boolean smoke=(o.has("smoke")&&bool(o,"smoke"))||(o.has("smokeMaterials")&&bool(o,"smokeMaterials"));
        boolean phaseSounds=o.has("phaseSounds")&&bool(o,"phaseSounds");
        boolean materialV4=o.has("materialV4")&&bool(o,"materialV4");
        boolean volumeFieldV2=o.has("volumeFieldV2")&&bool(o,"volumeFieldV2");
        boolean hdrCompositor=o.has("hdrCompositor")&&bool(o,"hdrCompositor");
        boolean bloomPyramid=o.has("bloomPyramid")&&bool(o,"bloomPyramid");
        boolean distortionVectorBuffer=o.has("distortionVectorBuffer")&&bool(o,"distortionVectorBuffer");
        boolean temporalExpressions=o.has("temporalExpressions")&&bool(o,"temporalExpressions");
        return new Capabilities(text(o,"target"),tokens(o,"nativePathKinds","LINEAR","CUBIC_BEZIER","SPIRAL","HELIX","ORBIT"),tokens(o,"spaces","WORLD","LOCAL","PARENT_ATTACHMENT"),tokens(o,"geometryKinds","BILLBOARD","ANNULUS","ARC_BLADE","RING_SHELL","DIRECTIONAL_HULL","SPLINE_MESH","METABALL_MESH","SDF_MESH","SPHERE","CUBE","PYRAMID","CONE","PARTICLE_FIELD","DISTORTION_WAVE","CUSTOM_MESH","VOLUME_FIELD","ELECTRIC_ARC_FIELD","GPU_PARTICLE","RIBBON","CLOTH","ROD"),tokens(o,"propertyDrivers","transform.scale","transform.rotation","transform.position","material.opacity","material.dissolve","material.color","material.emission","emission.rate"),bool(o,"phaseTransitions"),bool(o,"terminalPoseHandoff"),o.has("irVersion")?(int)integer(o,"irVersion",1,45):1,o.has("particleMotion")&&bool(o,"particleMotion"),o.has("uvScroll")&&bool(o,"uvScroll"),o.has("easing")&&bool(o,"easing"),o.has("arcLength")&&bool(o,"arcLength"),o.has("componentParenting")&&bool(o,"componentParenting"),o.has("pathTangent")&&bool(o,"pathTangent"),o.has("geometryPlane")&&bool(o,"geometryPlane"),o.has("geometryPivot")&&bool(o,"geometryPivot"),o.has("perspectivePolicies")?tokens(o,"perspectivePolicies","ALL","FIRST_PERSON_ONLY","THIRD_PERSON_ONLY","FPP_CONE_CULL"):List.of("ALL"),smoke,phaseSounds,materialV4,volumeFieldV2,hdrCompositor,bloomPyramid,distortionVectorBuffer,temporalExpressions,o.has("dynamicPathControlPoints")&&bool(o,"dynamicPathControlPoints"),o.has("particleSimulation")&&bool(o,"particleSimulation"),parseSdfOperatorVersions(o.get("sdfOperatorVersions")),o.has("sdfMorphWorkBudgetUnits")?integer(o,"sdfMorphWorkBudgetUnits",1,1_000_000_000_000L):DEFAULT_SDF_MORPH_WORK_BUDGET_UNITS);
    }
    private static Map<String,Integer> parseSdfOperatorVersions(JsonElement value) {
        if (value == null) return Map.of();
        if (!value.isJsonObject()) throw new CoreException("CORE_CAPABILITY", "$.sdfOperatorVersions", "Expected an object mapping SDF operator names to positive integer versions");
        var versions = new TreeMap<String,Integer>();
        for (var entry : value.getAsJsonObject().entrySet()) {
            String name = entry.getKey();
            JsonElement rawVersion = entry.getValue();
            if (!SDF_OPERATOR_CAPABILITY_NAMES.contains(name))
                throw new CoreException("CORE_CAPABILITY", "$.sdfOperatorVersions." + name, "Unknown SDF operator capability");
            if (!rawVersion.isJsonPrimitive() || !rawVersion.getAsJsonPrimitive().isNumber())
                throw new CoreException("CORE_CAPABILITY", "$.sdfOperatorVersions." + name, "SDF operator version must be an integer in [1, 255]");
            double numericVersion = rawVersion.getAsDouble();
            if (!Double.isFinite(numericVersion) || numericVersion < 1 || numericVersion > 255 || numericVersion != Math.rint(numericVersion))
                throw new CoreException("CORE_CAPABILITY", "$.sdfOperatorVersions." + name, "SDF operator version must be an integer in [1, 255]");
            versions.put(name, (int)numericVersion);
        }
        return Collections.unmodifiableMap(versions);
    }
    private static List<String> tokens(JsonObject o,String name,String... allowed) {
        var values=strings(array(o,name),name); for(var v:values) require(Set.of(allowed).contains(v),"CORE_TOKEN",name,"Unknown capability "+v); return values;
    }
    public static List<CapabilityEntry> analyze(Definition d,Capabilities target) {
        var entries=new ArrayList<CapabilityEntry>();
        if(requiresV25(d)&&target.irVersion()<25)entries.add(new CapabilityEntry("ir:v25","UNSUPPORTED","Spline-distance particle spawning requires Core IR v25"));
        if(requiresV26(d)&&target.irVersion()<26)entries.add(new CapabilityEntry("ir:v26","UNSUPPORTED","Spline section and tangent launch controls require Core IR v26"));
        if(requiresV27(d)&&target.irVersion()<27)entries.add(new CapabilityEntry("ir:v27","UNSUPPORTED","Spline-bound particle motion requires Core IR v27"));
        if(requiresV28(d)&&target.irVersion()<28)entries.add(new CapabilityEntry("ir:v28","UNSUPPORTED","Spline particle orbit controls require Core IR v28"));
        if(requiresV29(d)&&target.irVersion()<29)entries.add(new CapabilityEntry("ir:v29","UNSUPPORTED","Spline particle filament controls require Core IR v29"));
        if(requiresV30(d)&&target.irVersion()<30)entries.add(new CapabilityEntry("ir:v30","UNSUPPORTED","Spline emission radius profiles require Core IR v30"));
        if(requiresV33(d)&&target.irVersion()<33)entries.add(new CapabilityEntry("ir:v33","UNSUPPORTED","Adaptive spline sampling requires Core IR v33"));
        if(requiresV34(d)&&target.irVersion()<34)entries.add(new CapabilityEntry("ir:v34","UNSUPPORTED","Spline texture distance selection requires Core IR v34"));
        if(requiresV35(d)&&target.irVersion()<35)entries.add(new CapabilityEntry("ir:v35","UNSUPPORTED","Adaptive spline twist-step control requires Core IR v35"));
        if(requiresV45(d)&&target.irVersion()<45)entries.add(new CapabilityEntry("ir:v45","UNSUPPORTED","Geometry surface frames and oriented launches require Core IR v45"));
        if(requiresV44(d)&&target.irVersion()<44)entries.add(new CapabilityEntry("ir:v44","UNSUPPORTED","Primitive geometry-surface particle emission requires Core IR v44"));
        if(requiresV43(d)&&target.irVersion()<43)entries.add(new CapabilityEntry("ir:v43","UNSUPPORTED","Area surface distribution, surface morph and ping-pong follow require Core IR v43"));
        if(requiresV42(d)&&target.irVersion()<42)entries.add(new CapabilityEntry("ir:v42","UNSUPPORTED","Post-wave spline mesh surface particles require Core IR v42"));
        if(requiresV41(d)&&target.irVersion()<41)entries.add(new CapabilityEntry("ir:v41","UNSUPPORTED","Animated spline mesh surface particles require Core IR v41"));
        if(requiresV40(d)&&target.irVersion()<40)entries.add(new CapabilityEntry("ir:v40","UNSUPPORTED","Spline mesh surface particles require Core IR v40"));
        if(requiresV39(d)&&target.irVersion()<39)entries.add(new CapabilityEntry("ir:v39","UNSUPPORTED","Angular spline section sampling requires Core IR v39"));
        if(requiresV38(d)&&target.irVersion()<38)entries.add(new CapabilityEntry("ir:v38","UNSUPPORTED","Post-wave spline texture metrics require Core IR v38"));
        if(requiresV37(d)&&target.irVersion()<37)entries.add(new CapabilityEntry("ir:v37","UNSUPPORTED","Wave-aware spline sampling requires Core IR v37"));
        if(requiresV36(d)&&target.irVersion()<36)entries.add(new CapabilityEntry("ir:v36","UNSUPPORTED","SURFACE spline waves require separate coordinates in Core IR v36"));
        if(requiresV32(d)&&target.irVersion()<32)entries.add(new CapabilityEntry("ir:v32","UNSUPPORTED","Spline distance travel requires Core IR v32"));
        if(requiresV31(d)&&target.irVersion()<31)entries.add(new CapabilityEntry("ir:v31","UNSUPPORTED","Spline metric winding requires Core IR v31"));
        if(requiresV24(d)&&target.irVersion()<24)entries.add(new CapabilityEntry("ir:v24","UNSUPPORTED","Metric spline texture requires Core IR v24"));
        if(requiresV23(d)&&target.irVersion()<23)entries.add(new CapabilityEntry("ir:v23","UNSUPPORTED","Animated spline control points require Core IR v23"));
        if(requiresV22(d)&&target.irVersion()<22)entries.add(new CapabilityEntry("ir:v22","UNSUPPORTED","Dynamic spline dimensions and twist require Core IR v22"));
        if(requiresV21(d)&&target.irVersion()<21)entries.add(new CapabilityEntry("ir:v21","UNSUPPORTED","Animated spline waves, UV transforms and flow phases require Core IR v21"));
        if(!target.temporalExpressions() && presentationPrograms(d).stream().anyMatch(CoreCompiler::hasTemporalOrMath))
            entries.add(new CapabilityEntry("expression:presentation","UNSUPPORTED","Temporal presentation expressions unavailable in target"));
        if(requiresV20(d)&&target.irVersion()<20)entries.add(new CapabilityEntry("ir:v20","UNSUPPORTED","Advanced soft dynamics, coupled fluid surfaces and branching flow require Core IR v20"));
        if(requiresV19(d)&&target.irVersion()<19)entries.add(new CapabilityEntry("ir:v19","UNSUPPORTED","XPBD 2D cloth simulation requires Core IR v19"));
        if(requiresV18(d)&&target.irVersion()<18)entries.add(new CapabilityEntry("ir:v18","UNSUPPORTED","Analytical colliders require Core IR v18"));
        if(requiresV2(d)&&target.irVersion()<2)entries.add(new CapabilityEntry("ir:v2","UNSUPPORTED","Target declares only Core IR v1; upgrade adapter or explicitly bake extended features"));
        if(requiresV3(d)&&target.irVersion()<3)entries.add(new CapabilityEntry("ir:v3","UNSUPPORTED","Target declares Core IR v1/v2; per-particle simulation requires Core IR v3"));
        if(requiresV4(d)&&target.irVersion()<4)entries.add(new CapabilityEntry("ir:v4","UNSUPPORTED","Target declares Core IR v1-v3; advanced particle spawn distributions, radial velocity, or lifetime variation require Core IR v4"));
        if(requiresV5(d)&&target.irVersion()<5)entries.add(new CapabilityEntry("ir:v5","UNSUPPORTED","Target declares Core IR v1-v4; particle sub-emitter event routes require Core IR v5"));
        if(requiresV6(d)&&target.irVersion()<6)entries.add(new CapabilityEntry("ir:v6","UNSUPPORTED","Target declares Core IR v1-v5; adapter-reported particle collision response requires Core IR v6"));
        if(requiresV7(d)&&target.irVersion()<7)entries.add(new CapabilityEntry("ir:v7","UNSUPPORTED","Target declares Core IR v1-v6; per-particle rotation and angular velocity require Core IR v7"));
        if(requiresV8(d)&&target.irVersion()<8)entries.add(new CapabilityEntry("ir:v8","UNSUPPORTED","Target declares Core IR v1-v7; per-particle age-based flipbook playback requires Core IR v8"));
        if(requiresV9(d)&&target.irVersion()<9)entries.add(new CapabilityEntry("ir:v9","UNSUPPORTED","Target declares Core IR v1-v8; selectable over-life curve interpolation requires Core IR v9"));
        if(requiresV10(d)&&target.irVersion()<10)entries.add(new CapabilityEntry("ir:v10","UNSUPPORTED","Target declares Core IR v1-v9; bounded particle trail history requires Core IR v10"));
        if(requiresV11(d)&&target.irVersion()<11)entries.add(new CapabilityEntry("ir:v11","UNSUPPORTED","Target declares Core IR v1-v10; particle motion expressions, local simulation space, emitter velocity inheritance, and force fields require Core IR v11"));
        if(requiresV12(d)&&target.irVersion()<12)entries.add(new CapabilityEntry("ir:v12","UNSUPPORTED","Target declares Core IR v1-v11; versioned SDF expression operators require Core IR v12"));
        if(requiresV17(d)&&target.irVersion()<17)entries.add(new CapabilityEntry("ir:v17","UNSUPPORTED","RMF, procedural math and soft dynamics require Core IR v17"));
        if(requiresV16(d)&&target.irVersion()<16)entries.add(new CapabilityEntry("ir:v16","UNSUPPORTED","Spline flow, boids and advanced fluids require Core IR v16"));
        if(requiresV15(d)&&target.irVersion()<15)entries.add(new CapabilityEntry("ir:v15","UNSUPPORTED","Orientation frames require Core IR v15"));
        if(requiresV14(d)&&target.irVersion()<14)entries.add(new CapabilityEntry("ir:v14","UNSUPPORTED","SPH fluid geometry requires Core IR v14"));
        if(requiresV13(d)&&target.irVersion()<13)entries.add(new CapabilityEntry("ir:v13","UNSUPPORTED","Target declares Core IR v1-v12; directional wind and curl-noise particle force fields require Core IR v13"));
        for(var p:d.paths().values()) {
            boolean nativePath=target.nativePathKinds().contains(p.kind());
            entries.add(new CapabilityEntry("path:"+p.id()+":"+p.kind(),nativePath?"SUPPORTED":"APPROXIMATION_REQUIRED",nativePath?"Native path supported":"Adapter must sample the path"));
            if(!target.spaces().contains(p.space().name())) entries.add(new CapabilityEntry("space:"+p.id()+":"+p.space(),"UNSUPPORTED","Coordinate resolver unavailable"));
        }
        for(var g:d.geometries().values()) {
            if(!target.geometryKinds().contains(g.kind())) entries.add(new CapabilityEntry("geometry:"+g.id()+":"+g.kind(),"UNSUPPORTED","Geometry renderer unavailable"));
            if(g.spec() instanceof DistortionWaveGeometry && !target.distortionVectorBuffer()) entries.add(new CapabilityEntry("geometry:"+g.id()+":distortionVectorBuffer","UNSUPPORTED","Distortion wave requires distortionVectorBuffer capability"));
            if((g.spec() instanceof AnnulusGeometry a&&a.plane()!=GeometryPlane.XY || g.spec() instanceof ArcBladeGeometry ab&&ab.plane()!=GeometryPlane.XY || g.spec() instanceof RingShellGeometry rs&&rs.plane()!=GeometryPlane.XY)&&!target.geometryPlane()) entries.add(new CapabilityEntry("geometry:"+g.id()+":plane","UNSUPPORTED","Explicit geometry plane unavailable"));
            if(g.spec() instanceof DirectionalHullGeometry h&&h.pivot()!=GeometryPivot.START&&!target.geometryPivot()) entries.add(new CapabilityEntry("geometry:"+g.id()+":pivot","UNSUPPORTED","Explicit geometry pivot unavailable"));
            if(g.spec() instanceof VolumeFieldGeometry vf&&vf.isV2()&&!target.volumeFieldV2()) entries.add(new CapabilityEntry("geometry:"+g.id()+":volumeFieldV2","UNSUPPORTED","Volume Field V2 features require volumeFieldV2 capability"));
            if(g.spec() instanceof SdfMeshGeometry sdf) {
                for (var required : requiredSdfOperatorVersions(sdf).entrySet()) {
                    int supported = target.sdfOperatorVersions().getOrDefault(required.getKey(), 0);
                    if (supported < required.getValue()) entries.add(new CapabilityEntry(
                            "geometry:" + g.id() + ":sdf-operator:" + required.getKey(), "UNSUPPORTED",
                            "SDF operator " + required.getKey() + " requires version " + required.getValue()
                                    + "; target declares " + (supported == 0 ? "no support" : "version " + supported)));
                }
                if (sdf.hasAnimatedDeformation()) {
                    long estimatedWork = estimateSdfMorphWorkUnits(sdf);
                    if (estimatedWork > target.sdfMorphWorkBudgetUnits()) entries.add(new CapabilityEntry(
                            "geometry:" + g.id() + ":sdf-work-budget", "APPROXIMATION_REQUIRED",
                            "Estimated animated SDF work " + estimatedWork + " exceeds target budget "
                                    + target.sdfMorphWorkBudgetUnits() + "; reduce resolution or field complexity to retain morph remeshing"));
                }
            }
        }
        for(var m:d.materials().values()) {
            if(m.materialV4()&&!target.materialV4()) entries.add(new CapabilityEntry("material:"+m.id()+":V4","UNSUPPORTED","Material V4 renderer unavailable"));
            if(!Model.Vec3.ZERO.equals(m.spec().uvScroll())&&!target.uvScroll()) entries.add(new CapabilityEntry("material:"+m.id()+":uv-scroll","APPROXIMATION_REQUIRED","UV scrolling unavailable"));
            if(m.spec().smoke()!=null&&!target.smoke()) entries.add(new CapabilityEntry("material:"+m.id()+":smoke","UNSUPPORTED","Smoke material shader unavailable"));
        }
        for(var c:d.components().values()) if(c.emission().motion()!=null&&!target.particleMotion())
            entries.add(new CapabilityEntry("emission:"+c.id()+":particle-motion","APPROXIMATION_REQUIRED","Particle motion unavailable"));
        for(var c:d.components().values()) if(c.emission().particleSimulation()!=null&&!target.particleSimulation())
            entries.add(new CapabilityEntry("emission:"+c.id()+":particle-simulation","UNSUPPORTED","Target does not declare the Core per-particle simulation buffer contract"));
        var properties=new LinkedHashSet<String>(); for(var c:d.components().values()) for(var driver:c.drivers()) properties.add(driver.property());
        for(var property:properties) if(!target.propertyDrivers().contains(property)) entries.add(new CapabilityEntry("driver:"+property,"APPROXIMATION_REQUIRED","Adapter must bake driver values"));
        if(d.phases().size()>1&&!target.phaseTransitions()) entries.add(new CapabilityEntry("composition:phase-transitions","UNSUPPORTED","Phase transitions unavailable"));
        if(d.phases().values().stream().anyMatch(p->!p.sounds().isEmpty())&&!target.phaseSounds())
            entries.add(new CapabilityEntry("composition:phase-sounds","UNSUPPORTED","Phase sounds playback unavailable"));
        if(d.transitions().stream().anyMatch(t->"TERMINAL".equals(t.anchorPose()))&&!target.terminalPoseHandoff()) entries.add(new CapabilityEntry("composition:terminal-pose-handoff","UNSUPPORTED","Terminal handoff unavailable"));
        for(var c:d.components().values()) for(var driver:c.drivers())
            if(driver.interpolation()!=Interpolation.LINEAR&&driver.interpolation()!=Interpolation.CONSTANT&&!target.easing())
                entries.add(new CapabilityEntry("easing:"+c.id()+":"+driver.interpolation(),"APPROXIMATION_REQUIRED","Adapter must evaluate or bake easing"));
        for(var c:d.components().values()) {
            if(c.parentComponent()!=null&&!target.componentParenting())entries.add(new CapabilityEntry("parent:"+c.id(),"APPROXIMATION_REQUIRED","Adapter must preserve live component parenting"));
            if((c.orientation()==OrientationMode.PATH_TANGENT||c.orientation()==OrientationMode.PATH_FRAME)&&!target.pathTangent())
                entries.add(new CapabilityEntry("orientation:"+c.id()+":"+c.orientation(),"APPROXIMATION_REQUIRED","Adapter must consume the Core path orientation basis"));
        }
        for(var p: d.paths().values()) {
            if(p.arcLength() && !target.arcLength())
                entries.add(new CapabilityEntry("path:" + p.id() + ":arc-length", "APPROXIMATION_REQUIRED", "Adapter must preserve distance parameterization for path '" + p.id() + "'"));
            if(p.hasDynamicControlPoints()&&!target.dynamicPathControlPoints())
                entries.add(new CapabilityEntry("path:" + p.id() + ":dynamic-control-points", "APPROXIMATION_REQUIRED", "Adapter must reevaluate parameterized control points and rebuild path caches when parameters change"));
        }
        for(var c:d.components().values()) {
            if(!target.perspectivePolicies().contains(c.perspectivePolicy().name()))
                entries.add(new CapabilityEntry("perspective:"+c.id()+":"+c.perspectivePolicy(),"UNSUPPORTED","Perspective policy unavailable in target"));
        }
        if(!target.temporalExpressions()) {
            for(var c:d.components().values()) {
                if(hasTemporalOrMath(c.offsetProgram()) || hasTemporalOrMath(c.scaleProgram())
                        || hasTemporalOrMath(c.rotationProgram())
                        || hasTemporalOrMath(c.emission().rateProgram())
                        || hasTemporalOrMath(c.emission().lifetimeProgram())) {
                    entries.add(new CapabilityEntry("expression:"+c.id()+":temporal","UNSUPPORTED","Temporal or extended math expressions unavailable in target",
                            CapabilityEntry.selectedVdfEntry("components",c.id())));
                }
                if(c.emission().motion() != null && (hasTemporalOrMath(c.emission().motion().dimensionsProgram()) || hasTemporalOrMath(c.emission().motion().dragProgram()))) {
                    entries.add(new CapabilityEntry("expression:"+c.id()+":motion","UNSUPPORTED","Extended math expressions in motion unavailable in target"));
                }
            }
            for(var m:d.materials().values()) {
                if(hasTemporalOrMath(m.opacityProgram()) || hasTemporalOrMath(m.dissolveProgram())
                        || hasTemporalOrMath(m.colorProgram()) || hasTemporalOrMath(m.emissionProgram())) {
                    entries.add(new CapabilityEntry("expression:"+m.id()+":temporal","UNSUPPORTED","Temporal or extended math expressions unavailable in target",
                            CapabilityEntry.selectedVdfEntry("materials",m.id())));
                }
                if(m.spec() != null && m.spec().surface() != null) {
                    var s = m.spec().surface();
                    if(hasTemporalOrMath(s.roughnessProgram()) || hasTemporalOrMath(s.normalStrengthProgram()) || hasTemporalOrMath(s.alphaCutoffProgram())) {
                        entries.add(new CapabilityEntry("expression:"+m.id()+":surface","UNSUPPORTED","Extended math expressions in surface material unavailable in target"));
                    }
                }
            }
            for(var g:d.geometries().values()) {
                if(g.spec() instanceof BillboardGeometry bg && (hasTemporalOrMath(bg.widthProgram()) || hasTemporalOrMath(bg.heightProgram()))) {
                    entries.add(new CapabilityEntry("expression:"+g.id()+":geometry","UNSUPPORTED","Extended math expressions in geometry unavailable in target"));
                } else if(g.spec() instanceof AnnulusGeometry ag && (hasTemporalOrMath(ag.innerRadiusProgram()) || hasTemporalOrMath(ag.outerRadiusProgram()))) {
                    entries.add(new CapabilityEntry("expression:"+g.id()+":geometry","UNSUPPORTED","Extended math expressions in geometry unavailable in target"));
                } else if(g.spec() instanceof ArcBladeGeometry ab && (hasTemporalOrMath(ab.centerlineRadiusProgram()) || hasTemporalOrMath(ab.widthProgram()))) {
                    entries.add(new CapabilityEntry("expression:"+g.id()+":geometry","UNSUPPORTED","Extended math expressions in geometry unavailable in target"));
                } else if(g.spec() instanceof RingShellGeometry rs && (hasTemporalOrMath(rs.centerlineRadiusProgram()) || hasTemporalOrMath(rs.widthProgram()))) {
                    entries.add(new CapabilityEntry("expression:"+g.id()+":geometry","UNSUPPORTED","Extended math expressions in geometry unavailable in target"));
                } else if(g.spec() instanceof DirectionalHullGeometry dh && (hasTemporalOrMath(dh.lengthProgram()) || hasTemporalOrMath(dh.radialScaleProgram()))) {
                    entries.add(new CapabilityEntry("expression:"+g.id()+":geometry","UNSUPPORTED","Extended math expressions in geometry unavailable in target"));
                } else if(g.spec() instanceof SphereGeometry sg && hasTemporalOrMath(sg.radiusProgram())) {
                    entries.add(new CapabilityEntry("expression:"+g.id()+":geometry","UNSUPPORTED","Extended math expressions in geometry unavailable in target"));
                } else if(g.spec() instanceof ConeGeometry cg && (hasTemporalOrMath(cg.radiusProgram()) || hasTemporalOrMath(cg.heightProgram()))) {
                    entries.add(new CapabilityEntry("expression:"+g.id()+":geometry","UNSUPPORTED","Extended math expressions in geometry unavailable in target"));
                } else if(g.spec() instanceof CubeGeometry cg && hasTemporalOrMath(cg.sizeProgram())) {
                    entries.add(new CapabilityEntry("expression:"+g.id()+":geometry","UNSUPPORTED","Extended math expressions in geometry unavailable in target"));
                } else if(g.spec() instanceof PyramidGeometry pg && (hasTemporalOrMath(pg.baseSizeProgram()) || hasTemporalOrMath(pg.heightProgram()))) {
                    entries.add(new CapabilityEntry("expression:"+g.id()+":geometry","UNSUPPORTED","Extended math expressions in geometry unavailable in target"));
                }
            }
            if (hasExtendedMathSyntax(parse(d.executableJson()))
                    && entries.stream().noneMatch(entry -> entry.feature().startsWith("expression:"))) {
                entries.add(new CapabilityEntry("expression:extended-math", "UNSUPPORTED",
                        "Target cannot consume extended expression syntax preserved in the Core IR"));
            }
        }
        return List.copyOf(entries);
    }
    public static String toIrJson(Definition definition) {
        var vdf=parse(definition.executableJson()).getAsJsonObject();
        bakeRepeatedComponents(vdf,definition);
        var ir=new JsonObject(); ir.addProperty("irVersion",requiresV45(definition)?45:requiresV44(definition)?44:requiresV43(definition)?43:requiresV42(definition)?42:requiresV41(definition)?41:requiresV40(definition)?40:requiresV39(definition)?39:requiresV38(definition)?38:requiresV37(definition)?37:requiresV36(definition)?36:requiresV35(definition)?35:requiresV34(definition)?34:requiresV33(definition)?33:requiresV32(definition)?32:requiresV31(definition)?31:requiresV30(definition)?30:requiresV29(definition)?29:requiresV28(definition)?28:requiresV27(definition)?27:requiresV26(definition)?26:requiresV25(definition)?25:requiresV24(definition)?24:requiresV23(definition)?23:requiresV22(definition)?22:requiresV21(definition)?21:requiresV20(definition)?20:requiresV19(definition)?19:requiresV18(definition)?18:requiresV17(definition)?17:requiresV16(definition)?16:requiresV15(definition)?15:requiresV14(definition)?14:requiresV13(definition)?13:requiresV12(definition)?12:requiresV11(definition)?11:requiresV10(definition)?10:requiresV9(definition)?9:requiresV8(definition)?8:requiresV7(definition)?7:requiresV6(definition)?6:requiresV5(definition)?5:requiresV4(definition)?4:requiresV3(definition)?3:requiresV2(definition)?2:IR_VERSION); ir.addProperty("sourceVdfVersion",VDF_VERSION); ir.addProperty("id",definition.id());
        for(var collection:List.of("paths","geometries","materials","components")) {
            var indexed=new JsonObject(); for(var entry:vdf.getAsJsonArray(collection)) indexed.add(entry.getAsJsonObject().get("id").getAsString(),camel(entry)); ir.add(collection,indexed);
        }
        if(vdf.has("metadata"))ir.add("metadata",camel(vdf.get("metadata")));
        var sdfOperatorVersions = requiredSdfOperatorVersions(definition);
        if (!sdfOperatorVersions.isEmpty()) {
            var featureVersions = new JsonObject();
            var sdfOperators = new JsonObject();
            sdfOperatorVersions.forEach(sdfOperators::addProperty);
            featureVersions.add("sdfOperators", sdfOperators);
            ir.add("featureVersions", featureVersions);
        }
        if(!definition.parameterSpecs().isEmpty()) {
            var parameters=new JsonObject();
            for(var entry:definition.parameterSpecs().entrySet()) {
                var spec=entry.getValue();
                var value=new JsonObject();
                value.addProperty("default",definition.defaultParameters().getOrDefault(entry.getKey(),spec.defaultValue()));
                value.addProperty("min",spec.min());
                value.addProperty("max",spec.max());
                value.addProperty("dynamic",definition.dynamicParameters().contains(entry.getKey()));
                parameters.add(entry.getKey(),value);
            }
            ir.add("parameters",parameters);
        }
        ir.add("composition",camel(vdf.get("composition")));
        return new GsonBuilder().setPrettyPrinting().create().toJson(ir)+"\n";
    }
    private static List<ScalarProgram> presentationPrograms(Definition definition) {
        var result=new ArrayList<ScalarProgram>();
        for(var geometry:definition.geometries().values()) result.addAll(PresentationChannels.programs(geometry.spec(),null));
        for(var material:definition.materials().values()) if(material.spec()!=null)
            result.addAll(PresentationChannels.programs(null,material.spec().surface()));
        return result;
    }
    private static boolean requiresV23(Definition definition) {
        return definition.geometries().values().stream().anyMatch(g->g.spec() instanceof SplineMeshGeometry s&&s.hasDynamicControlPoints());
    }
    private static boolean requiresV24(Definition definition) {
        return definition.geometries().values().stream().anyMatch(g->g.spec() instanceof SplineMeshGeometry s&&s.hasMetricTexture());
    }
    private static boolean requiresV25(Definition definition) {
        return definition.components().values().stream().anyMatch(c->c.emission().motion()!=null&&c.emission().motion().spline()!=null);
    }
    private static boolean requiresV26(Definition definition) {
        if(definition.components().values().stream().anyMatch(c->c.emission().motion()!=null&&c.emission().motion().spline()!=null&&c.emission().motion().spline().requiresFrame()))return true;
        // Even explicit no-op controls introduce schema keys an IR 25 adapter cannot parse.
        for(var element:parse(definition.executableJson()).getAsJsonObject().getAsJsonArray("components")) {
            var emission=element.getAsJsonObject().getAsJsonObject("emission");
            if(!emission.has("motion"))continue;
            var motion=emission.getAsJsonObject("motion");if(!motion.has("spline"))continue;
            var spline=motion.getAsJsonObject("spline");
            if(spline.has("section")||spline.has("radius")||spline.has("inner_radius")||spline.has("tangent_speed"))return true;
        }
        return false;
    }
    private static boolean requiresV27(Definition definition) {
        return definition.components().values().stream().anyMatch(c->c.emission().motion()!=null && c.emission().motion().spline()!=null && c.emission().motion().spline().follow()!=null);
    }
    private static boolean requiresV28(Definition definition) {
        if(definition.components().values().stream().anyMatch(c->c.emission().motion()!=null && c.emission().motion().spline()!=null
                && c.emission().motion().spline().follow()!=null && c.emission().motion().spline().follow().hasOrbit()))return true;
        // Even explicitly zero settings introduce keys unavailable to IR 27 adapters.
        for(var element:parse(definition.executableJson()).getAsJsonObject().getAsJsonArray("components")) {
            var emission=element.getAsJsonObject().getAsJsonObject("emission");if(!emission.has("motion"))continue;
            var motion=emission.getAsJsonObject("motion");if(!motion.has("spline"))continue;
            var spline=motion.getAsJsonObject("spline");if(!spline.has("follow"))continue;
            var follow=spline.getAsJsonObject("follow");
            if(follow.has("orbit_degrees_per_second")||follow.has("orbit_phase_degrees"))return true;
        }
        return false;
    }
    private static boolean requiresV29(Definition definition) {
        if(definition.components().values().stream().anyMatch(c->c.emission().motion()!=null && c.emission().motion().spline()!=null
                && c.emission().motion().spline().follow()!=null && c.emission().motion().spline().follow().hasFilament()))return true;
        // Explicit defaults still introduce keys that older adapters cannot parse.
        for(var element:parse(definition.executableJson()).getAsJsonObject().getAsJsonArray("components")) {
            var emission=element.getAsJsonObject().getAsJsonObject("emission");if(!emission.has("motion"))continue;
            var motion=emission.getAsJsonObject("motion");if(!motion.has("spline"))continue;
            var spline=motion.getAsJsonObject("spline");if(!spline.has("follow"))continue;
            var follow=spline.getAsJsonObject("follow");
            if(follow.has("angle_spread_degrees")||follow.has("turns_along_spline"))return true;
        }
        return false;
    }
    private static boolean requiresV30(Definition definition) {
        return definition.components().values().stream().anyMatch(c->c.emission().motion()!=null && c.emission().motion().spline()!=null
                && !c.emission().motion().spline().radiusProfile().isEmpty());
    }
    private static boolean requiresV43(Definition definition) {
        return definition.components().values().stream().anyMatch(c->{
            if(c.emission().motion()==null || c.emission().motion().spline()==null)return false;
            var s=c.emission().motion().spline();
            return s.surfaceDistribution()==SplineSurfaceDistribution.AREA || s.follow()!=null && s.follow().endMode()==SplineFollowEnd.PING_PONG
                || s.section()==SplineSpawnSection.MESH_SURFACE && !((SplineMeshGeometry)definition.geometries().get(s.geometry()).spec()).sectionMorph().isEmpty();
        });
    }
    private static boolean requiresV45(Definition definition) {
        return definition.components().values().stream().anyMatch(c -> c.emission().motion() != null && c.emission().motion().surface() != null);
    }
    private static boolean requiresV44(Definition definition) {
        return definition.components().values().stream().anyMatch(c -> c.emission().motion() != null
                && c.emission().motion().spawnShape() == SpawnShape.GEOMETRY_SURFACE);
    }
    private static boolean requiresV42(Definition definition) {
        return definition.components().values().stream().anyMatch(c->c.emission().motion()!=null
                && c.emission().motion().spline()!=null && c.emission().motion().spline().section()==SplineSpawnSection.MESH_SURFACE
                && (((SplineMeshGeometry)definition.geometries().get(c.emission().motion().spline().geometry()).spec()).waveAmplitude()!=0
                || ((SplineMeshGeometry)definition.geometries().get(c.emission().motion().spline().geometry()).spec()).waveAmplitudeProgram()!=null));
    }
    private static boolean requiresV41(Definition definition) {
        return definition.components().values().stream().anyMatch(c->c.emission().motion()!=null
                && c.emission().motion().spline()!=null && c.emission().motion().spline().section()==SplineSpawnSection.MESH_SURFACE
                && ((SplineMeshGeometry)definition.geometries().get(c.emission().motion().spline().geometry()).spec()).hasDynamicControlPoints());
    }
    private static boolean requiresV40(Definition definition) {
        return definition.components().values().stream().anyMatch(c->c.emission().motion()!=null
                && c.emission().motion().spline()!=null && c.emission().motion().spline().section()==SplineSpawnSection.MESH_SURFACE);
    }
    private static boolean requiresV39(Definition definition) {
        return definition.geometries().values().stream().anyMatch(g->g.spec() instanceof SplineMeshGeometry s
                && s.adaptiveSampling()!=null && s.adaptiveSampling().maxSectionStepDegrees()>0);
    }
    private static boolean requiresV38(Definition definition) {
        return definition.geometries().values().stream().anyMatch(g->g.spec() instanceof SplineMeshGeometry s && s.hasPostWaveTexture());
    }
    private static boolean requiresV37(Definition definition) {
        return definition.geometries().values().stream().anyMatch(g->g.spec() instanceof SplineMeshGeometry s
                && s.adaptiveSampling()!=null && s.adaptiveSampling().maxWaveStepDegrees()>0);
    }
    private static boolean requiresV36(Definition definition) {
        return definition.geometries().values().stream().anyMatch(g->g.spec() instanceof SplineMeshGeometry s
                && s.textureDistance()==SplineTextureDistance.SURFACE && (s.waveAmplitude()!=0 || s.waveAmplitudeProgram()!=null));
    }
    private static boolean requiresV35(Definition definition) {
        return definition.geometries().values().stream().anyMatch(g->g.spec() instanceof SplineMeshGeometry s&&s.adaptiveSampling()!=null&&s.adaptiveSampling().maxTwistStepDegrees()>0);
    }
    private static boolean requiresV34(Definition definition) {
        if(definition.geometries().values().stream().anyMatch(g->g.spec() instanceof SplineMeshGeometry s&&s.textureDistance()==SplineTextureDistance.SURFACE))return true;
        // An explicit default is also a schema key unknown to older adapters.
        for(var element:parse(definition.executableJson()).getAsJsonObject().getAsJsonArray("geometries"))
            if(element.getAsJsonObject().has("texture_distance"))return true;
        return false;
    }
    private static boolean requiresV33(Definition definition) {
        return definition.geometries().values().stream().anyMatch(g->g.spec() instanceof SplineMeshGeometry s&&s.adaptiveSampling()!=null);
    }
    private static boolean requiresV32(Definition definition) {
        return definition.components().values().stream().anyMatch(c->c.emission().motion()!=null && c.emission().motion().spline()!=null
                && c.emission().motion().spline().follow()!=null && c.emission().motion().spline().follow().hasDistanceFollow());
    }
    private static boolean requiresV31(Definition definition) {
        if(definition.components().values().stream().anyMatch(c->c.emission().motion()!=null && c.emission().motion().spline()!=null
                && c.emission().motion().spline().follow()!=null && c.emission().motion().spline().follow().hasMetricWinding()))return true;
        for(var element:parse(definition.executableJson()).getAsJsonObject().getAsJsonArray("components")) {
            var emission=element.getAsJsonObject().getAsJsonObject("emission");if(!emission.has("motion"))continue;
            var motion=emission.getAsJsonObject("motion");if(!motion.has("spline"))continue;
            var spline=motion.getAsJsonObject("spline");if(!spline.has("follow"))continue;
            if(spline.getAsJsonObject("follow").has("turns_per_unit"))return true;
        }
        return false;
    }
    private static boolean requiresV22(Definition definition) {
        return definition.geometries().values().stream().anyMatch(g->g.spec() instanceof SplineMeshGeometry s && s.hasDynamicDimensions());
    }
    private static boolean requiresV21(Definition definition) { return !presentationPrograms(definition).isEmpty(); }
    private static boolean requiresV20(Definition definition) {
        for(var g:definition.geometries().values()){
            if(g.spec() instanceof DistortionWaveGeometry wave&&wave.solver()!=null)return true;
            if(g.spec() instanceof GpuParticleGeometry p&&!p.forceFields().isEmpty())return true;
            if(g.spec() instanceof ClothGeometry c&&c.cloth().softBody().enabled())return true;
            if(g.spec() instanceof RibbonGeometry r&&r.rod()!=null&&(r.rod().cosserat()!=null||r.rod().softBody().enabled()||r.rod().v2()))return true;
            if(g.spec() instanceof RodGeometry r&&(r.rod().cosserat()!=null||r.rod().softBody().enabled()||r.rod().v2()))return true;
            if(g.spec() instanceof GpuParticleGeometry p&&(p.flowField()!=null&&!p.flowField().branches().isEmpty()||p.fluid()!=null&&(p.fluid().coupling()!=null||p.fluid().surface()!=null)))return true;
        }
        return containsAdvancedDynamics(parse(definition.executableJson()));
    }
    private static boolean containsAdvancedDynamics(JsonElement value){
        if(value.isJsonObject())for(var e:value.getAsJsonObject().entrySet()){
            if(Set.of("soft_body","cosserat","coupling","surface","branches").contains(e.getKey())&&e.getValue().isJsonObject()&&Set.of("soft_body","cosserat","coupling").contains(e.getKey()))return true;
            if(e.getKey().equals("fluid")&&e.getValue().isJsonObject()&&e.getValue().getAsJsonObject().has("surface"))return true;
            if(e.getKey().equals("flow_field")&&e.getValue().isJsonObject()&&e.getValue().getAsJsonObject().has("branches"))return true;
            if(containsAdvancedDynamics(e.getValue()))return true;
        }else if(value.isJsonArray())for(var child:value.getAsJsonArray())if(containsAdvancedDynamics(child))return true;return false;
    }
    private static boolean requiresV19(Definition definition) {
        for (var g : definition.geometries().values()) {
            if (g.spec() instanceof ClothGeometry) return true;
        }
        return containsCloth(parse(definition.executableJson()));
    }
    private static boolean containsCloth(JsonElement e) {
        if (e.isJsonObject()) {
            for (var entry : e.getAsJsonObject().entrySet()) {
                if ("cloth".equals(entry.getKey())) return true;
                if ("kind".equals(entry.getKey()) && "CLOTH".equalsIgnoreCase(entry.getValue().getAsString())) return true;
                if (containsCloth(entry.getValue())) return true;
            }
        } else if (e.isJsonArray()) {
            for (var child : e.getAsJsonArray()) if (containsCloth(child)) return true;
        }
        return false;
    }
    private static boolean requiresV12(Definition definition) {
        return !requiredSdfOperatorVersions(definition).isEmpty();
    }
    private static boolean requiresV14(Definition definition) {
        return definition.geometries().values().stream().anyMatch(g ->
                g.spec() instanceof GpuParticleGeometry particles && particles.fluid() != null);
    }
    private static boolean requiresV15(Definition definition) {
        return definition.components().values().stream().anyMatch(c -> c.orientationFrame()!=null);
    }
    private static boolean requiresV18(Definition definition) {
        for (var g : definition.geometries().values()) {
            if (g.spec() instanceof GpuParticleGeometry p && !p.colliders().isEmpty()) return true;
            if (g.spec() instanceof RibbonGeometry r && r.rod() != null && !r.rod().colliders().isEmpty()) return true;
            if (g.spec() instanceof RodGeometry r && !r.rod().colliders().isEmpty()) return true;
        }
        return containsColliders(parse(definition.executableJson()));
    }
    private static boolean containsColliders(JsonElement e) {
        if (e.isJsonObject()) {
            for (var entry : e.getAsJsonObject().entrySet()) {
                if ("colliders".equals(entry.getKey()) && entry.getValue().isJsonArray() && !entry.getValue().getAsJsonArray().isEmpty()) return true;
                if (containsColliders(entry.getValue())) return true;
            }
        } else if (e.isJsonArray()) {
            for (var child : e.getAsJsonArray()) if (containsColliders(child)) return true;
        }
        return false;
    }
    private static boolean requiresV17(Definition definition) {
        return definition.paths().values().stream().anyMatch(p->p.rotationMinimizingFrames()||p.closed()) || containsNewDynamics(parse(definition.executableJson()));
    }
    private static boolean containsNewDynamics(JsonElement e) {
        if(e.isJsonObject())for(var entry:e.getAsJsonObject().entrySet()){
            if(Set.of("triangle","sawtooth","square","damped_bounce","noise1d","noise2d","rod","toroidal_vortex","surface_flow").contains(entry.getKey()))return true;
            if(containsNewDynamics(entry.getValue()))return true;
        }else if(e.isJsonArray())for(var child:e.getAsJsonArray())if(containsNewDynamics(child))return true;
        return false;
    }
    private static boolean requiresV16(Definition definition) {
        return definition.geometries().values().stream().anyMatch(g->g.spec() instanceof GpuParticleGeometry p
                &&(p.flowField()!=null||p.boids()!=null||p.fluid()!=null&&(p.fluid().solver()==SphFluidSpec.Solver.PBF||p.fluid().surfaceTension()>0)));
    }
    private static boolean requiresV13(Definition definition) {
        return definition.components().values().stream().anyMatch(component -> {
            var simulation=component.emission().particleSimulation();
            return simulation!=null&&simulation.forceFields().stream().anyMatch(field ->
                    field.type()==ParticleForceFieldType.WIND||field.type()==ParticleForceFieldType.TURBULENCE||field.type()==ParticleForceFieldType.RIFT_SUCTION||field.type()==ParticleForceFieldType.SUPERSONIC_WAKE);
        });
    }
    private static Map<String,Integer> requiredSdfOperatorVersions(Definition definition) {
        var required = new TreeMap<String,Integer>();
        for (var geometry : definition.geometries().values())
            if (geometry.spec() instanceof SdfMeshGeometry sdf)
                requiredSdfOperatorVersions(sdf).forEach((name, version) -> required.merge(name, version, Math::max));
        return Collections.unmodifiableMap(required);
    }
    private static Map<String,Integer> requiredSdfOperatorVersions(SdfMeshGeometry geometry) {
        var required = new TreeMap<String,Integer>();
        if (geometry.normalMode() == SdfNormalMode.FLAT) requireSdfOperator(required, "SDF_NORMALS");
        collectSdfOperatorVersions(geometry.expressionTree(), required);
        return Collections.unmodifiableMap(required);
    }
    private static void collectSdfOperatorVersions(SdfNode node, Map<String,Integer> required) {
        if (node instanceof SdfPrimitiveAnimationNode animation) {
            requireSdfOperator(required, "SDF_PRIMITIVE_ANIMATION");
            collectSdfOperatorVersions(animation.primitive(), required);
        } else if (node instanceof SdfOctahedron) {
            requireSdfOperator(required, "OCTAHEDRON");
        } else if (node instanceof SdfStarPrism) {
            requireSdfOperator(required, "STAR_PRISM");
        } else if (node instanceof SdfBezierTube tube) {
            required.merge("BEZIER_TUBE", tube.requiredOperatorVersion(), Math::max);
        } else if (node instanceof SdfFieldMorphNode morph) {
            requireSdfOperator(required, "FIELD_MORPH");
            collectSdfOperatorVersions(morph.from(), required);
            collectSdfOperatorVersions(morph.to(), required);
        } else if (node instanceof SdfCsgNode csg) {
            required.merge("SDF_CSG", csg.operation().animated() ? 2 : 1, Math::max);
            collectSdfOperatorVersions(csg.left(), required);
            collectSdfOperatorVersions(csg.right(), required);
        } else if (node instanceof SdfShellNode shell) {
            requireSdfOperator(required, "SHELL"); collectSdfOperatorVersions(shell.child(), required);
        } else if (node instanceof SdfRadialRepeatYNode repeat) {
            requireSdfOperator(required, "RADIAL_REPEAT_Y"); collectSdfOperatorVersions(repeat.child(), required);
        } else if (node instanceof SdfRadialRepeatNode repeat) {
            requireSdfOperator(required, "RADIAL_REPEAT"); collectSdfOperatorVersions(repeat.child(), required);
        } else if (node instanceof SdfMirrorNode mirror) {
            requireSdfOperator(required, "MIRROR"); collectSdfOperatorVersions(mirror.child(), required);
        } else if (node instanceof SdfPlaneMirrorNode mirror) {
            requireSdfOperator(required, "PLANE_MIRROR"); collectSdfOperatorVersions(mirror.child(), required);
        } else if (node instanceof SdfPlaneCutNode cut) {
            requireSdfOperator(required, "PLANE_CUT"); collectSdfOperatorVersions(cut.child(), required);
        } else if (node instanceof SdfTranslateNode translate) {
            requireSdfOperator(required, "TRANSLATE"); collectSdfOperatorVersions(translate.child(), required);
        } else if (node instanceof SdfRotateNode rotate) {
            requireSdfOperator(required, "ROTATE"); collectSdfOperatorVersions(rotate.child(), required);
        } else if (node instanceof SdfShearNode shear) {
            requireSdfOperator(required, "SHEAR"); collectSdfOperatorVersions(shear.child(), required);
        } else if (node instanceof SdfScaleNode scale) {
            requireSdfOperator(required, "SCALE"); collectSdfOperatorVersions(scale.child(), required);
        } else if (node instanceof SdfTwistNode twist) {
            required.merge("TWIST", twist.requiredOperatorVersion(), Math::max);
            collectSdfOperatorVersions(twist.child(), required);
        } else if (node instanceof SdfTwistYNode twist) {
            requireSdfOperator(required, "TWIST_Y"); collectSdfOperatorVersions(twist.child(), required);
        } else if (node instanceof SdfTaperYNode taper) {
            requireSdfOperator(required, "TAPER_Y"); collectSdfOperatorVersions(taper.child(), required);
        } else if (node instanceof SdfBendYNode bend) {
            requireSdfOperator(required, "BEND_Y"); collectSdfOperatorVersions(bend.child(), required);
        } else if (node instanceof SdfBendNode bend) {
            requireSdfOperator(required, "BEND"); collectSdfOperatorVersions(bend.child(), required);
        } else if (node instanceof SdfSplineBendNode bend) {
            requireSdfOperator(required, "SPLINE_BEND"); collectSdfOperatorVersions(bend.child(), required);
        } else if (node instanceof SdfSplineRepeatNode repeat) {
            requireSdfOperator(required, "SPLINE_REPEAT"); collectSdfOperatorVersions(repeat.child(), required);
        } else if (node instanceof SdfNoiseDisplaceNode noise) {
            requireSdfOperator(required, "NOISE_DISPLACE"); collectSdfOperatorVersions(noise.child(), required);
        } else if (node instanceof SdfGyroidCutNode gyroid) {
            requireSdfOperator(required, "GYROID_CUT"); collectSdfOperatorVersions(gyroid.child(), required);
        } else if (node instanceof SdfVoronoiCutNode voronoi) {
            requireSdfOperator(required, "VORONOI_CUT"); collectSdfOperatorVersions(voronoi.child(), required);
        } else if (node instanceof SdfOffsetNode offset) {
            requireSdfOperator(required, "OFFSET"); collectSdfOperatorVersions(offset.child(), required);
        }
    }
    private static void requireSdfOperator(Map<String,Integer> required, String name) {
        required.merge(name, 1, Math::max);
    }
    /**
     * Estimates animated SDF meshing work as six tetrahedra per voxel times primitive-equivalent
     * field evaluations. CSG branches add their evaluations; noise adds two units for its extra
     * scalar-field sampling, gyroid adds six for its trigonometric field, and Voronoi adds 32
     * for the 27 jittered sites plus nearest-boundary distance work. Coordinate-only
     * modifiers and nearest-sector radial repeats keep one child evaluation; spline repeats
     * multiply work by their number of copies.
     */
    public static long estimateSdfMorphWorkUnits(SdfMeshGeometry geometry) {
        Objects.requireNonNull(geometry, "geometry");
        long resolution = Math.max(4, geometry.resolution());
        long voxelWork = resolution * resolution * resolution * 6L;
        return saturatedMultiply(voxelWork, sdfEvaluationWeight(geometry.expressionTree()));
    }
    private static long saturatedAdd(long left, long right) {
        return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }
    private static long saturatedMultiply(long left, long right) {
        return left != 0 && right > Long.MAX_VALUE / left ? Long.MAX_VALUE : left * right;
    }
    public static long sdfEvaluationWeight(SdfNode node) {
        if (node instanceof SdfPrimitiveAnimationNode animation)
            return sdfEvaluationWeight(animation.primitive());
        if (node instanceof SdfStarPrism star) return star.points() * 2L;
        if (node instanceof SdfBezierTube tube) return tube.segments();
        if (node instanceof SdfPrimitive) return 1L;
        if (node instanceof SdfFieldMorphNode morph)
            return saturatedAdd(sdfEvaluationWeight(morph.from()), sdfEvaluationWeight(morph.to()));
        if (node instanceof SdfCsgNode csg)
            return saturatedAdd(sdfEvaluationWeight(csg.left()), sdfEvaluationWeight(csg.right()));
        if (node instanceof SdfShellNode shell) return sdfEvaluationWeight(shell.child());
        if (node instanceof SdfRadialRepeatYNode repeat) return sdfEvaluationWeight(repeat.child());
        if (node instanceof SdfRadialRepeatNode repeat) return sdfEvaluationWeight(repeat.child());
        if (node instanceof SdfMirrorNode mirror) return sdfEvaluationWeight(mirror.child());
        if (node instanceof SdfPlaneMirrorNode mirror) return sdfEvaluationWeight(mirror.child());
        if (node instanceof SdfPlaneCutNode cut) return sdfEvaluationWeight(cut.child());
        if (node instanceof SdfTranslateNode translate) return sdfEvaluationWeight(translate.child());
        if (node instanceof SdfRotateNode rotate) return sdfEvaluationWeight(rotate.child());
        if (node instanceof SdfShearNode shear) return sdfEvaluationWeight(shear.child());
        if (node instanceof SdfScaleNode scale) return sdfEvaluationWeight(scale.child());
        if (node instanceof SdfTwistNode twist) return sdfEvaluationWeight(twist.child());
        if (node instanceof SdfTwistYNode twist) return sdfEvaluationWeight(twist.child());
        if (node instanceof SdfTaperYNode taper) return sdfEvaluationWeight(taper.child());
        if (node instanceof SdfBendYNode bend) return sdfEvaluationWeight(bend.child());
        if (node instanceof SdfBendNode bend) return sdfEvaluationWeight(bend.child());
        if (node instanceof SdfSplineBendNode bend) return saturatedMultiply(bend.segments() + 1L, sdfEvaluationWeight(bend.child()));
        if (node instanceof SdfSplineRepeatNode repeat) return saturatedMultiply(repeat.count(), sdfEvaluationWeight(repeat.child()));
        if (node instanceof SdfNoiseDisplaceNode noise) return saturatedAdd(2L, sdfEvaluationWeight(noise.child()));
        if (node instanceof SdfGyroidCutNode gyroid) return saturatedAdd(6L, sdfEvaluationWeight(gyroid.child()));
        if (node instanceof SdfVoronoiCutNode voronoi) return saturatedAdd(32L, sdfEvaluationWeight(voronoi.child()));
        if (node instanceof SdfOffsetNode offset) return sdfEvaluationWeight(offset.child());
        throw new IllegalArgumentException("Unsupported SDF expression node: " + node.getClass().getName());
    }
    private static boolean requiresV2(Definition d) {
        // Constant folding may reduce an authored math expression to OP_CONST, while the
        // exported IR still preserves the original expression JSON. Keep the wire version
        // aligned with the syntax that is actually emitted.
        if (hasExtendedMathSyntax(parse(d.executableJson()))) return true;
        if(!d.metadata().equals(EffectMetadata.EMPTY)||!d.parameterSpecs().isEmpty())return true;
        if(d.paths().values().stream().anyMatch(p->!Set.of("LINEAR","CUBIC_BEZIER").contains(p.kind()))) return true;
        if(d.geometries().values().stream().anyMatch(g->g.kind().equals("SPHERE")||g.kind().equals("CUBE")||g.kind().equals("PYRAMID")||g.kind().equals("CONE")||g.kind().equals("SPLINE_MESH")||g.kind().equals("METABALL_MESH")||g.kind().equals("SDF_MESH")||g.kind().equals("ARC_BLADE")||g.kind().equals("RING_SHELL")
                ||g.spec() instanceof AnnulusGeometry a&&a.plane()!=GeometryPlane.XY
                ||g.spec() instanceof ArcBladeGeometry ab&&ab.plane()!=GeometryPlane.XY
                ||g.spec() instanceof RingShellGeometry rs&&rs.plane()!=GeometryPlane.XY
                ||g.spec() instanceof DirectionalHullGeometry h&&h.pivot()!=GeometryPivot.START
                ||g.spec() instanceof BillboardGeometry bg&&(requiresV2Program(bg.widthProgram())||requiresV2Program(bg.heightProgram()))
                ||g.spec() instanceof AnnulusGeometry ag&&(requiresV2Program(ag.innerRadiusProgram())||requiresV2Program(ag.outerRadiusProgram()))
                ||g.spec() instanceof ArcBladeGeometry ab&&(requiresV2Program(ab.centerlineRadiusProgram())||requiresV2Program(ab.widthProgram()))
                ||g.spec() instanceof RingShellGeometry rs&&(requiresV2Program(rs.centerlineRadiusProgram())||requiresV2Program(rs.widthProgram()))
                ||g.spec() instanceof DirectionalHullGeometry dh&&(requiresV2Program(dh.lengthProgram())||requiresV2Program(dh.radialScaleProgram()))
                ||g.spec() instanceof SphereGeometry sg&&requiresV2Program(sg.radiusProgram())
                ||g.spec() instanceof ConeGeometry cg&&(requiresV2Program(cg.radiusProgram())||requiresV2Program(cg.heightProgram()))
                ||g.spec() instanceof CubeGeometry cg&&requiresV2Program(cg.sizeProgram())
                ||g.spec() instanceof PyramidGeometry pg&&(requiresV2Program(pg.baseSizeProgram())||requiresV2Program(pg.heightProgram()))
                ||g.spec() instanceof ParticleFieldGeometry
                ||g.spec() instanceof DistortionWaveGeometry
                ||g.spec() instanceof CustomMeshGeometry
                ||g.spec() instanceof VolumeFieldGeometry
                ||g.spec() instanceof ElectricArcFieldGeometry
                ||g.spec() instanceof GpuParticleGeometry
                ||g.spec() instanceof RibbonGeometry
                ||g.spec() instanceof ClothGeometry
                ||g.spec() instanceof RodGeometry))return true;
        if(d.materials().values().stream().anyMatch(m->!Model.Vec3.ZERO.equals(m.spec().uvScroll())||m.spec().smoke()!=null||requiresV2Material(m)))return true;
        if(d.phases().values().stream().anyMatch(p->!p.sounds().isEmpty()))return true;
        for(var c:d.components().values()) {
            if(c.perspectivePolicy()!=PerspectivePolicy.ALL)return true;
            if(c.emission().motion()!=null)return true;
            if(c.path()==null)return true;
            if(c.parentComponent()!=null||c.orientation()!=OrientationMode.FIXED)return true;
            if(!c.staticOffset().equals(Vec3.ZERO)||!c.staticScale().equals(new Vec3(1,1,1))||!c.staticRotation().equals(Vec3.ZERO))return true;
            if(requiresV2Program(c.offsetProgram())||requiresV2Program(c.scaleProgram())||requiresV2Program(c.rotationProgram()))return true;
            if(requiresV2Program(c.emission().rateProgram())||requiresV2Program(c.emission().lifetimeProgram()))return true;
            if(c.emission().motion()!=null&&(requiresV2Program(c.emission().motion().dimensionsProgram())||requiresV2Program(c.emission().motion().dragProgram())
                    ||requiresV2Program(c.emission().motion().velocityProgram())||requiresV2Program(c.emission().motion().accelerationProgram())))return true;
            for(var driver:c.drivers())if(driver.interpolation()!=Interpolation.LINEAR&&driver.interpolation()!=Interpolation.CONSTANT)return true;
            for(var driver:c.drivers())if(Set.of("transform.rotation","transform.position","material.color","material.emission").contains(driver.property()))return true;
        }
        for(var m:d.materials().values()) {
            if(requiresV2Program(m.opacityProgram())||requiresV2Program(m.dissolveProgram())||requiresV2Program(m.colorProgram())||requiresV2Program(m.emissionProgram()))return true;
            if(m.spec()!=null&&m.spec().surface()!=null) {
                var s=m.spec().surface();
                if(requiresV2Program(s.roughnessProgram())||requiresV2Program(s.normalStrengthProgram())||requiresV2Program(s.alphaCutoffProgram()))return true;
            }
        }
        for(var p: d.paths().values()) if(p.arcLength()) return true;
        var executable=parse(d.executableJson()).getAsJsonObject();
        for(var component:array(executable,"components"))if(obj(component).has("repeat_along_path"))return true;
        return false;
    }
    private static boolean requiresV3(Definition d) {
        return d.components().values().stream().anyMatch(c -> c.emission().particleSimulation() != null);
    }
    private static boolean requiresV4(Definition d) {
        for (var c : d.components().values()) {
            var motion = c.emission().motion();
            if (motion != null && (motion.spawnShape() == SpawnShape.CYLINDER || motion.spawnShape() == SpawnShape.CONE
                    || motion.spawnShape() == SpawnShape.DISC || motion.radialSpeed() != 0.0)) return true;
            var simulation = c.emission().particleSimulation();
            if (simulation != null && simulation.particleLifetimeVariation() > 0.0) return true;
        }
        return false;
    }
    private static boolean requiresV5(Definition d) {
        return d.components().values().stream().anyMatch(c->c.emission().particleSimulation()!=null
                &&c.emission().particleSimulation().subEmitters().enabled());
    }
    private static boolean requiresV6(Definition d) {
        return d.components().values().stream().anyMatch(c->c.emission().particleSimulation()!=null
                &&c.emission().particleSimulation().collisionResponse().enabled());
    }
    private static boolean requiresV7(Definition d) {
        return d.components().values().stream().map(c->c.emission().motion()).filter(Objects::nonNull).anyMatch(m->
                m.initialRotationRadians()!=0.0||m.initialRotationVariationRadians()!=0.0
                        ||m.angularVelocityRadiansPerSecond()!=0.0||m.angularVelocityVariationRadiansPerSecond()!=0.0);
    }
    private static boolean requiresV8(Definition d) {
        return d.components().values().stream().anyMatch(c->c.emission().particleSimulation()!=null
                &&c.emission().particleSimulation().flipbook()!=null);
    }
    private static boolean requiresV9(Definition d) {
        for(var component:d.components().values()) {
            var simulation=component.emission().particleSimulation();
            if(simulation!=null&&(requiresCurveInterpolationV9(simulation.sizeOverLife())
                    ||requiresCurveInterpolationV9(simulation.opacityOverLife())
                    ||requiresCurveInterpolationV9(simulation.colorOverLife())))return true;
        }
        for(var geometry:d.geometries().values()) {
            if(geometry.spec() instanceof GpuParticleGeometry particles
                    &&(requiresCurveInterpolationV9(particles.sizeOverLife())
                    ||requiresCurveInterpolationV9(particles.opacityOverLife())
                    ||requiresCurveInterpolationV9(particles.colorOverLife())))return true;
            if(geometry.spec() instanceof RibbonGeometry ribbon
                    &&(requiresCurveInterpolationV9(ribbon.widthOverLife())
                    ||requiresCurveInterpolationV9(ribbon.colorOverLife())))return true;
        }
        return false;
    }
    private static boolean requiresV10(Definition d) {
        return d.components().values().stream().anyMatch(c->c.emission().particleSimulation()!=null
                &&c.emission().particleSimulation().trail()!=null);
    }
    private static boolean requiresV11(Definition d) {
        for(var component:d.components().values()) {
            var motion=component.emission().motion();
            if(motion!=null&&(requiresV2Program(motion.velocityProgram())||requiresV2Program(motion.accelerationProgram())))return true;
            var simulation=component.emission().particleSimulation();
            if(simulation!=null&&(simulation.simulationSpace()==ParticleSimulationSpace.LOCAL
                    ||simulation.inheritEmitterVelocity()||!simulation.forceFields().isEmpty()))return true;
        }
        return false;
    }
    private static boolean requiresCurveInterpolationV9(ScalarCurve curve) {
        return curve!=null&&curve.interpolation()!=Interpolation.SMOOTH_STEP;
    }
    private static boolean requiresCurveInterpolationV9(ColorGradient gradient) {
        return gradient!=null&&gradient.interpolation()!=Interpolation.LINEAR;
    }
    private static boolean requiresV2Program(ScalarProgram program) {
        return program != null && (!program.isConstant() || program.hasTimeReference() || program.hasExtendedMath());
    }
    private static boolean requiresV2Program(VectorProgram program) {
        return program != null && (!program.isConstant() || program.hasTimeReference() || program.hasExtendedMath());
    }
    private static boolean hasTemporalOrMath(ScalarProgram program) {
        return program != null && (program.hasTimeReference() || program.hasExtendedMath());
    }
    private static boolean hasTemporalOrMath(VectorProgram program) {
        return program != null && (program.hasTimeReference() || program.hasExtendedMath());
    }
    private static boolean hasExtendedMathSyntax(JsonElement element) {
        if (element == null || element.isJsonNull()) return false;
        if (element.isJsonObject()) {
            var object = element.getAsJsonObject();
            for (var entry : object.entrySet()) {
                if (EXTENDED_MATH_OPERATORS.contains(entry.getKey())
                        || hasExtendedMathSyntax(entry.getValue())) return true;
            }
        } else if (element.isJsonArray()) {
            for (var child : element.getAsJsonArray()) if (hasExtendedMathSyntax(child)) return true;
        }
        return false;
    }
    private static boolean requiresV2Material(Material m) {
        if (m.spec() == null || m.spec().surface() == null) return false;
        var s = m.spec().surface();
        return s.textures() != null
                || s.flow() != null
                || s.flipbook() != null
                || (s.depthFade() != null && s.depthFade().enabled())
                || s.alphaCutoff() > 0.0
                || (s.uv() != null && !s.uv().equals(UvTransform.IDENTITY));
    }

    /** repeat_along_path is compact authoring syntax; Core IR carries explicit paths and components. */
    private static void bakeRepeatedComponents(JsonObject vdf,Definition definition) {
        boolean present=false;
        for(var element:array(vdf,"components"))present|=obj(element).has("repeat_along_path");
        if(!present)return;

        var bakedComponents=new JsonArray();
        for(var element:array(vdf,"components")) {
            var base=element.getAsJsonObject().deepCopy();
            var repeat=base.remove("repeat_along_path");
            bakedComponents.add(base);
            if(repeat==null)continue;
            String baseId=text(base,"id");
            int count=(int)integer(obj(repeat),"count",1,256);
            for(int i=1;i<=count;i++) {
                String id=baseId+"_"+i;
                var runtime=definition.components().get(id);
                require(runtime!=null,"CORE_REFERENCE",id,"Missing expanded repeated component");
                var clone=base.deepCopy();
                clone.addProperty("id",id);
                clone.addProperty("path",runtime.path());
                clone.addProperty("activation_seconds",runtime.activationSeconds());
                bakedComponents.add(clone);
            }
        }
        vdf.add("components",bakedComponents);

        var pathIds=new HashSet<String>();
        for(var element:array(vdf,"paths"))pathIds.add(text(obj(element),"id"));
        var bakedPaths=vdf.getAsJsonArray("paths");
        for(var path:definition.paths().values())if(pathIds.add(path.id())) {
            require(path.kind().equals("LINEAR"),"CORE_REFERENCE",path.id(),"Expanded repeat path must be linear");
            var value=new JsonObject();
            value.addProperty("id",path.id());value.addProperty("kind","LINEAR");value.addProperty("space",path.space().name());
            value.add("start",vector(path.start()));value.add("end",vector(path.end()));
            bakedPaths.add(value);
        }

        var composition=obj(vdf.get("composition"));
        for(var element:array(composition,"phases")) {
            var value=obj(element);var phase=definition.phases().get(text(value,"id"));
            var ids=new JsonArray();phase.components().forEach(ids::add);value.add("components",ids);
            if(phase.completionComponent()!=null&&value.has("completion"))value.getAsJsonObject("completion").addProperty("component",phase.completionComponent());
        }
        var transitionsById=new HashMap<String,Transition>();
        definition.transitions().forEach(t->transitionsById.put(t.id(),t));
        if(composition.has("transitions")) {
            for(var element:array(composition,"transitions")) {
                var value=obj(element);var transition=transitionsById.get(text(value,"id"));
                if(transition!=null&&transition.anchorComponent()!=null&&value.has("anchor"))value.getAsJsonObject("anchor").addProperty("component",transition.anchorComponent());
            }
        }
    }

    private static JsonArray vector(Vec3 v) {
        var a=new JsonArray(); a.add(v.x()); a.add(v.y()); a.add(v.z()); return a;
    }

    private static JsonElement camel(JsonElement element) {
        if(element.isJsonObject()) {
            var o=new JsonObject();
            for(var entry:element.getAsJsonObject().entrySet()) {
                var sb=new StringBuilder(); boolean upper=false;
                for(char c:entry.getKey().toCharArray()) {
                    if(c=='_'){upper=true;continue;}
                    sb.append(upper?Character.toUpperCase(c):c);upper=false;
                }
                o.add(sb.toString(),camel(entry.getValue()));
            }
            return o;
        }
        if(element.isJsonArray()) {
            var a=new JsonArray(); for(var child:element.getAsJsonArray()) a.add(camel(child)); return a;
        }
        return element;
    }
}
