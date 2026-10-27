package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;
import static dev.archetype.vfx.core.definition.VdfCurveDecoder.*;
import static dev.archetype.vfx.core.definition.VdfPresentationDecoder.*;
import static dev.archetype.vfx.core.definition.VdfSdfDecoder.*;

/** Decodes geometry specifications against the prepared path and parameter tables. */
final class VdfGeometryDecoder {
    private VdfGeometryDecoder() {}
    private static final int MAX_GEOMETRIES=1024;
    private static final double[] ZERO_TIME=new double[3];
    static Map<String,Geometry> decode(JsonObject root,Map<String,Model.Path> paths,ParameterLayout parameterLayout) {
        var geometries = new LinkedHashMap<String,Geometry>();
        var geometryValues=array(root,"geometries");
        require(geometryValues.size()<=MAX_GEOMETRIES,"CORE_COLLECTION_SIZE","geometries","Too many geometries");
        double[] geomStack = new double[64];
        for (JsonElement e : geometryValues) {
            var g=obj(e); String kind=token(g,"kind","BILLBOARD","ANNULUS","ARC_BLADE","RING_SHELL","DIRECTIONAL_HULL","SPLINE_MESH","METABALL_MESH","SDF_MESH","SPHERE","CUBE","PYRAMID","CONE","PARTICLE_FIELD","DISTORTION_WAVE","CUSTOM_MESH","VOLUME_FIELD","ELECTRIC_ARC_FIELD","GPU_PARTICLE","RIBBON","CLOTH","ROD");
            String geomId = text(g, "id");
            GeometrySpec spec=null;
            switch(kind) {
                case "BILLBOARD" -> {
                    exact(g,"geometries","id","kind","width","height");
                    ScalarProgram widthProg = ExpressionCompiler.compileScalarProperty(g.get("width"), parameterLayout, 1.0, true);
                    ScalarProgram heightProg = ExpressionCompiler.compileScalarProperty(g.get("height"), parameterLayout, 1.0, true);
                    double w = ExpressionEvaluator.evaluate(widthProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    double h = ExpressionEvaluator.evaluate(heightProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    require(w >= 0.000001 && Double.isFinite(w), "CORE_RANGE", "geometries." + geomId + ".width", "Width must be positive and finite");
                    require(h >= 0.000001 && Double.isFinite(h), "CORE_RANGE", "geometries." + geomId + ".height", "Height must be positive and finite");
                    spec = new BillboardGeometry(w, h, widthProg, heightProg);
                }
                case "ANNULUS" -> {
                    exact(g,"geometries","id","kind","inner_radius","outer_radius","plane");
                    ScalarProgram innerProg = ExpressionCompiler.compileScalarProperty(g.get("inner_radius"), parameterLayout, 0.0, true);
                    ScalarProgram outerProg = ExpressionCompiler.compileScalarProperty(g.get("outer_radius"), parameterLayout, 1.0, true);
                    double inner = ExpressionEvaluator.evaluate(innerProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    double outer = ExpressionEvaluator.evaluate(outerProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    require(inner >= 0 && Double.isFinite(inner), "CORE_RANGE", "geometries." + geomId + ".inner_radius", "Inner radius must be nonnegative");
                    require(outer >= inner && Double.isFinite(outer), "CORE_RANGE", "geometries." + geomId + ".outer_radius", "Outer radius must be >= inner radius");
                    var plane = g.has("plane") ? GeometryPlane.valueOf(token(g, "plane", "XY", "XZ", "YZ")) : GeometryPlane.XY;
                    spec = new AnnulusGeometry(inner, outer, plane, innerProg, outerProg);
                }
                case "ARC_BLADE" -> {
                    exact(g,"geometries","id","kind","centerline_radius","width","start_angle_degrees","arc_angle_degrees","arc_segments","width_segments","taper_start","taper_end","thickness","plane");
                    ScalarProgram radiusProg = ExpressionCompiler.compileScalarProperty(g.get("centerline_radius"), parameterLayout, 1.0, true);
                    ScalarProgram widthProg = ExpressionCompiler.compileScalarProperty(g.get("width"), parameterLayout, 0.5, true);
                    double radius = ExpressionEvaluator.evaluate(radiusProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    double width = ExpressionEvaluator.evaluate(widthProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    require(radius > 0 && Double.isFinite(radius), "CORE_RANGE", "geometries." + geomId + ".centerline_radius", "Centerline radius must be positive and finite");
                    require(width > 0 && Double.isFinite(width), "CORE_RANGE", "geometries." + geomId + ".width", "Width must be positive and finite");
                    require(width < 2.0 * radius, "CORE_RANGE", "geometries." + geomId + ".width", "Width must be strictly less than 2 * centerline_radius (inner radius must be positive)");
                    double startAngle = g.has("start_angle_degrees") ? number(g, "start_angle_degrees", -3600.0, 3600.0) : 0.0;
                    double arcAngle = g.has("arc_angle_degrees") ? number(g, "arc_angle_degrees", 0.0001, 360.0) : 90.0;
                    int arcSegments = g.has("arc_segments") ? (int) integer(g, "arc_segments", 3, 256) : 32;
                    int widthSegments = g.has("width_segments") ? (int) integer(g, "width_segments", 1, 32) : 1;
                    double taperStart = g.has("taper_start") ? number(g, "taper_start", 0.0, 0.999999) : 0.2;
                    double taperEnd = g.has("taper_end") ? number(g, "taper_end", 0.0, 0.999999) : 0.2;
                    require(taperStart + taperEnd <= 1.0, "CORE_RANGE", "geometries." + geomId + ".taper", "Sum of taper_start and taper_end must be <= 1.0");
                    double thickness = g.has("thickness") ? number(g, "thickness", 0.0, 1000.0) : 0.0;
                    var plane = g.has("plane") ? GeometryPlane.valueOf(token(g, "plane", "XY", "XZ", "YZ")) : GeometryPlane.XY;
                    spec = new ArcBladeGeometry(radius, width, startAngle, arcAngle, arcSegments, widthSegments, taperStart, taperEnd, thickness, plane, radiusProg, widthProg);
                }
                case "RING_SHELL" -> {
                    exact(g, "geometries", "id", "kind", "centerline_radius", "width", "height", "topology", "closed_bottom", "ring_segments", "profile_segments", "plane");
                    ScalarProgram radiusProg = ExpressionCompiler.compileScalarProperty(g.get("centerline_radius"), parameterLayout, 1.0, true);
                    ScalarProgram widthProg = ExpressionCompiler.compileScalarProperty(g.get("width"), parameterLayout, 0.5, true);
                    double radius = ExpressionEvaluator.evaluate(radiusProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    double width = ExpressionEvaluator.evaluate(widthProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    require(radius > 0 && Double.isFinite(radius), "CORE_RANGE", "geometries." + geomId + ".centerline_radius", "Centerline radius must be positive and finite");
                    require(width > 0 && Double.isFinite(width), "CORE_RANGE", "geometries." + geomId + ".width", "Width must be positive and finite");
                    require(width < 2.0 * radius, "CORE_RANGE", "geometries." + geomId + ".width", "Width must be strictly less than 2 * centerline_radius (inner radius must be positive)");
                    double height = g.has("height") ? number(g, "height", 0.0, 1000.0) : 0.5;
                    require(height > 0 && Double.isFinite(height), "CORE_RANGE", "geometries." + geomId + ".height", "Height must be positive and finite");
                    var topology = g.has("topology") ? Model.RingShellTopology.valueOf(token(g, "topology", "DOME", "TORUS")) : Model.RingShellTopology.DOME;
                    boolean closedBottom = g.has("closed_bottom") && bool(g, "closed_bottom");
                    int ringSegments = g.has("ring_segments") ? (int) integer(g, "ring_segments", 3, 256) : 32;
                    int profileSegments = g.has("profile_segments") ? (int) integer(g, "profile_segments", topology == Model.RingShellTopology.TORUS ? 3 : 2, 128) : 16;
                    var plane = g.has("plane") ? GeometryPlane.valueOf(token(g, "plane", "XY", "XZ", "YZ")) : GeometryPlane.XZ;
                    spec = new Model.RingShellGeometry(radius, width, height, topology, closedBottom, ringSegments, profileSegments, plane, radiusProg, widthProg);
                }
                case "DIRECTIONAL_HULL" -> {
                    exact(g,"geometries","id","kind","length","radial_scale","facets","profile","pivot");
                    ScalarProgram lengthProg = ExpressionCompiler.compileScalarProperty(g.get("length"), parameterLayout, 1.0, true);
                    ScalarProgram radialProg = ExpressionCompiler.compileScalarProperty(g.get("radial_scale"), parameterLayout, 1.0, true);
                    double length = ExpressionEvaluator.evaluate(lengthProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    double radial = ExpressionEvaluator.evaluate(radialProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    require(length >= 0.000001 && Double.isFinite(length), "CORE_RANGE", "geometries." + geomId + ".length", "Length must be positive and finite");
                    require(radial >= 0.000001 && Double.isFinite(radial), "CORE_RANGE", "geometries." + geomId + ".radial_scale", "Radial scale must be positive and finite");
                    int facets = (int) integer(g, "facets", 3, 64);
                    var keys = scalarKeys(array(g, "profile"), 0, 1);
                    require(keys.getFirst().time() == 0 && keys.getLast().time() == 1, "CORE_PROFILE_DOMAIN", "profile", "Profile must cover [0,1]");
                    var pivot = g.has("pivot") ? GeometryPivot.valueOf(token(g, "pivot", "START", "CENTER")) : GeometryPivot.START;
                    spec = new DirectionalHullGeometry(length, radial, facets, keys, pivot, lengthProg, radialProg);
                }
                case "SPLINE_MESH" -> {
                    exact(g, "geometries", "id", "kind", "control_points", "section", "section_points", "section_morph",
                            "section_sides", "width", "depth", "subdivisions", "width_profile", "depth_profile",
                            "twist_degrees", "ripple_strength", "ripple_waves", "wave_amplitude", "wave_frequency",
                            "wave_speed", "wave_phase", "seed", "capped", "texture_repeat_length", "texture_scroll_speed","adaptive_sampling","texture_distance");
                    JsonArray pointValues = array(g, "control_points");
                    require(pointValues.size() >= 2 && pointValues.size() <= 24, "CORE_SPLINE_MESH", "control_points", "Spline requires 2 to 24 control points");
                    var controlPoints = new ArrayList<Vec3>(pointValues.size());
                    var controlPrograms=new ArrayList<VectorProgram>(pointValues.size());
                    boolean dynamicControls=false;double[] controlStack=new double[256],controlValue=new double[3];
                    for(JsonElement point:pointValues) {
                        var program=ExpressionCompiler.compileVector(point,parameterLayout,true);controlPrograms.add(program);
                        dynamicControls|=!program.isConstant() || !point.isJsonArray() || point.getAsJsonArray().asList().stream().anyMatch(JsonElement::isJsonObject);
                        ExpressionEvaluator.evaluateVector(program,parameterLayout.defaultValues(),ZERO_TIME,controlStack,controlValue);
                        controlPoints.add(new Vec3(controlValue[0],controlValue[1],controlValue[2]));
                    }
                    if(!dynamicControls)controlPrograms.clear();
                    var section = SplineSection.valueOf(g.has("section")
                            ? token(g, "section", "CIRCLE", "STAR", "DIAMOND", "RIBBON", "CUSTOM")
                            : "CIRCLE");
                    var sectionPoints = new ArrayList<Vec2>();
                    if (g.has("section_points")) {
                        JsonArray values = array(g, "section_points");
                        require(values.size() <= 64, "CORE_SPLINE_MESH", "section_points", "Custom section supports at most 64 points");
                        for (JsonElement point : values) sectionPoints.add(vec2(point));
                    }
                    var sectionMorph = new ArrayList<SplineSectionKey>();
                    if (g.has("section_morph")) {
                        JsonArray keys = array(g, "section_morph");
                        require(keys.size() <= 8, "CORE_SPLINE_MESH", "section_morph", "Section morph supports at most 8 keys");
                        for (JsonElement value : keys) {
                            JsonObject key = object(value, "geometries", "time", "section");
                            sectionMorph.add(new SplineSectionKey(
                                    number(key, "time", 0, 1),
                                    SplineSection.valueOf(token(key, "section", "CIRCLE", "STAR", "DIAMOND", "RIBBON", "CUSTOM"))));
                        }
                    }
                    int maxSectionSides = section == SplineSection.STAR ? 32 : 64;
                    int sectionSides = g.has("section_sides") ? (int) integer(g, "section_sides", 3, maxSectionSides) : 12;
                    ScalarProgram widthProgram=presentationProgram(g.get("width"),parameterLayout,.25);
                    double width=presentationDefault(g.get("width"),widthProgram,parameterLayout,.25,1e-6,100,"width");
                    ScalarProgram depthProgram=g.has("depth") ? presentationProgram(g.get("depth"),parameterLayout,width) : widthProgram;
                    double depth=presentationDefault(g.get("depth"),depthProgram,parameterLayout,width,1e-6,100,"depth");
                    int subdivisions = g.has("subdivisions") ? (int) integer(g, "subdivisions", 2, 32) : 8;
                    AdaptiveSplineSampling adaptive=null;
                    if(g.has("adaptive_sampling")) {
                        require(!g.has("subdivisions"),"CORE_SPLINE_SAMPLING","adaptive_sampling","Use adaptive_sampling or subdivisions, not both");
                        var sampling=object(g.get("adaptive_sampling"),"adaptive_sampling","max_chord_error","min_subdivisions","max_subdivisions","max_twist_step_degrees","max_wave_step_degrees","max_section_step_degrees");
                        int samplingLimit=sampling.has("max_wave_step_degrees")?256:32;
                        adaptive=new AdaptiveSplineSampling(number(sampling,"max_chord_error",.0001,1),
                                sampling.has("min_subdivisions")?(int)integer(sampling,"min_subdivisions",2,samplingLimit):2,
                                sampling.has("max_subdivisions")?(int)integer(sampling,"max_subdivisions",2,samplingLimit):32,
                                sampling.has("max_twist_step_degrees")?number(sampling,"max_twist_step_degrees",5,90):0,
                                sampling.has("max_wave_step_degrees")?number(sampling,"max_wave_step_degrees",5,90):0,
                                sampling.has("max_section_step_degrees")?number(sampling,"max_section_step_degrees",5,90):0);
                    }
                    var widthProfile = g.has("width_profile")
                            ? splineProfile(g, "width_profile")
                            : List.of(new ScalarKey(0, 1), new ScalarKey(1, 1));
                    var depthProfile = g.has("depth_profile")
                            ? splineProfile(g, "depth_profile")
                            : List.of(new ScalarKey(0, 1), new ScalarKey(1, 1));
                    require(widthProfile.getFirst().time() == 0 && widthProfile.getLast().time() == 1
                                    && depthProfile.getFirst().time() == 0 && depthProfile.getLast().time() == 1,
                            "CORE_SPLINE_MESH", "profile", "Width and depth profiles must cover [0, 1]");
                    ScalarProgram twistProgram=presentationProgram(g.get("twist_degrees"),parameterLayout,0);
                    double twist=presentationDefault(g.get("twist_degrees"),twistProgram,parameterLayout,0,-720,720,"twist_degrees");
                    double ripple = g.has("ripple_strength") ? number(g, "ripple_strength", 0, 0.5) : 0;
                    int rippleWaves = g.has("ripple_waves") ? (int) integer(g, "ripple_waves", 1, 32) : 6;
                    ScalarProgram waveAmplitudeProgram=presentationProgram(g.get("wave_amplitude"),parameterLayout,0);
                    ScalarProgram waveFrequencyProgram=presentationProgram(g.get("wave_frequency"),parameterLayout,2);
                    ScalarProgram wavePhaseProgram=g.has("wave_phase") ? ExpressionCompiler.compileScalarProperty(g.get("wave_phase"),parameterLayout,0,true) : null;
                    double waveAmplitude=presentationDefault(g.get("wave_amplitude"),waveAmplitudeProgram,parameterLayout,0,0,.25,"wave_amplitude");
                    double waveFrequency=presentationDefault(g.get("wave_frequency"),waveFrequencyProgram,parameterLayout,2,0,32,"wave_frequency");
                    presentationDefault(g.get("wave_phase"),wavePhaseProgram,parameterLayout,0,-1e6,1e6,"wave_phase");
                    double waveSpeed = g.has("wave_speed") ? number(g, "wave_speed", -64, 64) : 0;
                    long seed = g.has("seed") ? integer(g, "seed", Integer.MIN_VALUE, Integer.MAX_VALUE) : 0;
                    boolean capped = !g.has("capped") || bool(g, "capped");
                    double repeatLength=g.has("texture_repeat_length")?number(g,"texture_repeat_length",.001,100):0;
                    require(!g.has("texture_scroll_speed") || repeatLength>0,"CORE_SPLINE_MESH","texture_scroll_speed","Scroll speed requires texture_repeat_length");
                    double scrollSpeed=g.has("texture_scroll_speed")?number(g,"texture_scroll_speed",-100,100):0;
                    spec = new SplineMeshGeometry(controlPoints, section, sectionPoints, sectionMorph, sectionSides, width, depth,
                            subdivisions, widthProfile, depthProfile, twist, ripple, rippleWaves,
                            waveAmplitude, waveFrequency, waveSpeed, seed, capped, waveAmplitudeProgram, waveFrequencyProgram, wavePhaseProgram, widthProgram, depthProgram, twistProgram, controlPrograms, repeatLength, scrollSpeed,adaptive,
                            g.has("texture_distance")?SplineTextureDistance.valueOf(token(g,"texture_distance","CENTERLINE","SURFACE","SURFACE_WAVE")):SplineTextureDistance.CENTERLINE);
                }
                case "METABALL_MESH" -> {
                    exact(g, "geometries", "id", "kind", "balls", "smoothness", "resolution");
                    JsonArray ballValues = array(g, "balls");
                    require(ballValues.size() >= 2 && ballValues.size() <= 16,
                            "CORE_METABALL_MESH", "balls", "Metaball mesh requires 2 to 16 balls");
                    var balls = new ArrayList<MetaballBall>(ballValues.size());
                    for (JsonElement value : ballValues) {
                        JsonObject ball = object(value, "geometries", "center", "radius");
                        balls.add(new MetaballBall(vec(ball.get("center")), number(ball, "radius", 0.01, 32)));
                    }
                    double smoothness = g.has("smoothness") ? number(g, "smoothness", 0, 4) : 0.3;
                    int resolution = g.has("resolution") ? (int) integer(g, "resolution", 8, 40) : 24;
                    spec = new MetaballMeshGeometry(balls, smoothness, resolution);
                }
                case "SDF_MESH" -> {
                    require(!(g.has("expression") && (g.has("primitives") || g.has("operations"))),
                            "CORE_SDF_MESH", "expression", "Use either expression or the flat primitives and operations fields");
                    int resolution = g.has("resolution") ? (int) integer(g, "resolution", 8, 40) : 24;
                    String normalModeToken = g.has("normal_mode")
                            ? token(g, "normal_mode", "SMOOTH", "FLAT") : "SMOOTH";
                    SdfNormalMode normalMode = normalModeToken.equals("FLAT")
                            ? SdfNormalMode.FLAT : SdfNormalMode.SMOOTH;
                    var sdfFields = new ArrayList<String>(List.of("id", "kind"));
                    if (g.has("expression")) sdfFields.add("expression");
                    else { sdfFields.add("primitives"); sdfFields.add("operations"); }
                    if (g.has("resolution")) sdfFields.add("resolution");
                    if (g.has("normal_mode")) sdfFields.add("normal_mode");
                    exact(g, "geometries", sdfFields.toArray(String[]::new));
                    if (g.has("expression")) {
                        int[] primitiveCount = {0};
                        SdfNode expression = parseSdfExpression(g.get("expression"), 0, primitiveCount);
                        spec = new SdfMeshGeometry(expression, resolution, normalMode);
                    } else {
                        JsonArray primitiveValues = array(g, "primitives");
                        require(primitiveValues.size() >= 1 && primitiveValues.size() <= 16,
                                "CORE_SDF_MESH", "primitives", "SDF mesh requires 1 to 16 primitives");
                        var primitives = new ArrayList<SdfPrimitive>(primitiveValues.size());
                        for (JsonElement value : primitiveValues) primitives.add(parseSdfPrimitive(value));
                        JsonArray operationValues = array(g, "operations");
                        require(operationValues.size() == primitiveValues.size() - 1,
                                "CORE_SDF_MESH", "operations", "Provide one operation between each pair of primitives");
                        var operations = new ArrayList<SdfOperation>(operationValues.size());
                        for (JsonElement value : operationValues) operations.add(parseSdfOperation(value, false));
                        spec = new SdfMeshGeometry(primitives, operations, resolution, null, normalMode);
                    }
                }
                case "SPHERE" -> {
                    exact(g,"geometries",g.has("facets")?new String[]{"id","kind","radius","facets"}:new String[]{"id","kind","radius"});
                    ScalarProgram radiusProg = ExpressionCompiler.compileScalarProperty(g.get("radius"), parameterLayout, 1.0, true);
                    double radius = ExpressionEvaluator.evaluate(radiusProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    require(radius >= 0.000001 && Double.isFinite(radius), "CORE_RANGE", "geometries." + geomId + ".radius", "Radius must be positive and finite");
                    int facets = g.has("facets") ? (int) integer(g, "facets", 3, 64) : 32;
                    spec = new SphereGeometry(radius, facets, radiusProg);
                }
                case "CUBE" -> {
                    exact(g,"geometries","id","kind","size");
                    ScalarProgram sizeProg = ExpressionCompiler.compileScalarProperty(g.get("size"), parameterLayout, 1.0, true);
                    double size = ExpressionEvaluator.evaluate(sizeProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    require(size >= 0.000001 && size <= 100.0 && Double.isFinite(size), "CORE_RANGE", "size", "Size must be finite and within (0, 100]");
                    spec=new CubeGeometry(size, sizeProg);
                }
                case "PYRAMID" -> {
                    exact(g,"geometries","id","kind","base_size","height");
                    ScalarProgram baseProg = ExpressionCompiler.compileScalarProperty(g.get("base_size"), parameterLayout, 1.0, true);
                    ScalarProgram heightProg = ExpressionCompiler.compileScalarProperty(g.get("height"), parameterLayout, 1.0, true);
                    double base = ExpressionEvaluator.evaluate(baseProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    double height = ExpressionEvaluator.evaluate(heightProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    require(base >= 0.000001 && base <= 100.0 && Double.isFinite(base), "CORE_RANGE", "base_size", "Base size must be finite and within (0, 100]");
                    require(height >= 0.000001 && height <= 100.0 && Double.isFinite(height), "CORE_RANGE", "height", "Height must be finite and within (0, 100]");
                    spec=new PyramidGeometry(base, height, baseProg, heightProg);
                }
                case "CONE" -> {
                    exact(g,"geometries","id","kind","radius","height","facets");
                    ScalarProgram radiusProg = ExpressionCompiler.compileScalarProperty(g.get("radius"), parameterLayout, 1.0, true);
                    ScalarProgram heightProg = ExpressionCompiler.compileScalarProperty(g.get("height"), parameterLayout, 1.0, true);
                    double radius = ExpressionEvaluator.evaluate(radiusProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    double height = ExpressionEvaluator.evaluate(heightProg, parameterLayout.defaultValues(), ZERO_TIME, geomStack);
                    require(radius >= 0.000001 && radius <= 100.0 && Double.isFinite(radius), "CORE_CONE", "radius", "Cone radius must be finite and within (0, 100]");
                    require(height >= 0.000001 && height <= 100.0 && Double.isFinite(height), "CORE_CONE", "height", "Cone height must be finite and within (0, 100]");
                    int facets = g.has("facets") ? (int) integer(g, "facets", 3, 128) : 32;
                    spec = new ConeGeometry(radius, height, facets, radiusProg, heightProg);
                }
                case "PARTICLE_FIELD" -> {
                    exact(g, "geometries", "id", "kind", "num_particles", "shape", "min_radius", "max_radius",
                            "min_height", "max_height", "speed_min", "speed_max", "trajectory",
                            "wobble_frequency", "wobble_amplitude", "tiers");
                    int numParticles = (int) integer(g, "num_particles", 1, 4096);
                    String shape = g.has("shape") ? token(g, "shape", "CYLINDER", "SPHERE", "DISC") : "CYLINDER";
                    double minRadius = nonnegative(g, "min_radius");
                    double maxRadius = number(g, "max_radius", minRadius, 100.0);
                    double minHeight = number(g, "min_height", -100.0, 100.0);
                    double maxHeight = number(g, "max_height", minHeight, 100.0);
                    double speedMin = number(g, "speed_min", -100.0, 100.0);
                    double speedMax = number(g, "speed_max", speedMin, 100.0);
                    String trajectory = g.has("trajectory") ? token(g, "trajectory", "VERTICAL_SURGE", "SPIRAL_UP", "MEANDER") : "VERTICAL_SURGE";
                    double wobbleFreq = g.has("wobble_frequency") ? nonnegative(g, "wobble_frequency") : 0.0;
                    double wobbleAmp = g.has("wobble_amplitude") ? nonnegative(g, "wobble_amplitude") : 0.0;

                    var tiersList = new ArrayList<Model.ParticleTier>();
                    if (g.has("tiers")) {
                        var tierArray = array(g, "tiers");
                        require(tierArray.size() <= 16, "CORE_COLLECTION_SIZE", "tiers", "Maximum of 16 particle tiers allowed");
                        double totalRatio = 0.0;
                        for (JsonElement tElem : tierArray) {
                            var tObj = object(tElem, "tiers", "ratio", "base_size", "size_variance", "opacity", "twinkle_speed", "color_r", "color_g", "color_b");
                            double ratio = number(tObj, "ratio", 0.0, 1.0);
                            double baseSize = number(tObj, "base_size", 0.0001, 10.0);
                            double sizeVar = nonnegative(tObj, "size_variance");
                            double opacity = number(tObj, "opacity", 0.0, 1.0);
                            double twinkle = nonnegative(tObj, "twinkle_speed");
                            double r = number(tObj, "color_r", 0.0, 1.0);
                            double gr = number(tObj, "color_g", 0.0, 1.0);
                            double b = number(tObj, "color_b", 0.0, 1.0);
                            totalRatio += ratio;
                            tiersList.add(new Model.ParticleTier(ratio, baseSize, sizeVar, opacity, twinkle, r, gr, b));
                        }
                        if (!tiersList.isEmpty()) {
                            require(Math.abs(totalRatio - 1.0) <= 0.05, "CORE_PARTICLE_TIER", "tiers", "Sum of tier ratios must equal ~1.0");
                        }
                    }
                    spec = new Model.ParticleFieldGeometry(numParticles, Model.ParticleShape.valueOf(shape), minRadius, maxRadius, minHeight, maxHeight,
                            speedMin, speedMax, Model.ParticleTrajectory.valueOf(trajectory), wobbleFreq, wobbleAmp, tiersList);
                }
                case "DISTORTION_WAVE" -> {
                    exact(g, "geometries", "id", "kind", "period", "min_radius", "max_radius", "plane", "max_alpha","solver");
                    double period = number(g, "period", 0.001, 60.0);
                    double minRadius = nonnegative(g, "min_radius");
                    double maxRadius = number(g, "max_radius", minRadius, 100.0);
                    String plane = g.has("plane") ? token(g, "plane", "HORIZONTAL_GROUND", "CAMERA_FACING") : "HORIZONTAL_GROUND";
                    double maxAlpha = number(g, "max_alpha", 0.0, 1.0);
                    spec = new Model.DistortionWaveGeometry(period, minRadius, maxRadius, Model.DistortionPlane.valueOf(plane), maxAlpha,
                            g.has("solver")?DistortionSolverSpec.parse(obj(g.get("solver"))):null);
                }
                case "CUSTOM_MESH" -> {
                    exact(g, "geometries", "id", "kind", "resource");
                    String resource = text(g, "resource");
                    spec = new Model.CustomMeshGeometry(resource);
                }
                case "VOLUME_FIELD" -> {
                    exact(g, "geometries", "id", "kind", "shape", "radius", "height", "facets", "steps",
                            "noise_scale", "absorption", "emission", "hollow", "scattering", "anisotropy",
                            "warp", "curl", "shell_thickness", "base_falloff", "top_falloff", "envelope_warp");
                    var shape = g.has("shape") ? Model.VolumeFieldShape.valueOf(token(g,"shape","SPHERE","CYLINDER","CAPSULE","CONE","AURA_SHELL")) : Model.VolumeFieldShape.SPHERE;
                    double radius = number(g,"radius",0.000001,100.0);
                    double height = g.has("height") ? number(g,"height",0.000001,200.0) : radius * 2.0;
                    int facets = g.has("facets") ? (int)integer(g,"facets",8,64) : 24;
                    int steps = g.has("steps") ? (int)integer(g,"steps",8,64) : 32;
                    double noiseScale = g.has("noise_scale") ? number(g,"noise_scale",0.000001,16.0) : 2.0;
                    double absorption = g.has("absorption") ? number(g,"absorption",0.0,12.0) : 2.2;
                    double emission = g.has("emission") ? number(g,"emission",0.0,8.0) : 0.35;
                    double hollow = g.has("hollow") ? number(g,"hollow",0.0,0.95) : 0.0;
                    double scattering = g.has("scattering") ? number(g,"scattering",0.0,16.0) : Model.VolumeFieldGeometry.DEFAULT_SCATTERING;
                    double anisotropy = g.has("anisotropy") ? number(g,"anisotropy",-0.8,0.8) : Model.VolumeFieldGeometry.DEFAULT_ANISOTROPY;
                    double warp = g.has("warp") ? number(g,"warp",0.0,8.0) : Model.VolumeFieldGeometry.WARP_UNSET;
                    double curl = g.has("curl") ? number(g,"curl",0.0,8.0) : Model.VolumeFieldGeometry.CURL_UNSET;
                    double shellThickness = g.has("shell_thickness") ? number(g,"shell_thickness",0.01,4.0) : Model.VolumeFieldGeometry.DEFAULT_SHELL_THICKNESS;
                    double baseFalloff = g.has("base_falloff") ? number(g,"base_falloff",0.0,1.0) : Model.VolumeFieldGeometry.DEFAULT_BASE_FALLOFF;
                    double topFalloff = g.has("top_falloff") ? number(g,"top_falloff",0.0,1.0) : Model.VolumeFieldGeometry.DEFAULT_TOP_FALLOFF;
                    double envelopeWarp = g.has("envelope_warp") ? number(g,"envelope_warp",0.0,1.0) : Model.VolumeFieldGeometry.DEFAULT_ENVELOPE_WARP;
                    spec = new Model.VolumeFieldGeometry(shape,radius,height,facets,steps,noiseScale,absorption,emission,hollow,
                            scattering,anisotropy,warp,curl,shellThickness,baseFalloff,topFalloff,envelopeWarp);
                }
                case "ELECTRIC_ARC_FIELD" -> {
                    exact(g, "geometries", "id", "kind", "distribution", "arc_count", "segments", "min_radius", "max_radius",
                            "width", "glow_width", "core_ratio", "jitter", "fork_chance", "pulse_frequency", "seed",
                            "surface_follow", "surface_span");
                    var distribution = g.has("distribution") ? Model.ElectricArcDistribution.valueOf(token(g,"distribution","SPHERE","CYLINDER","CONE")) : Model.ElectricArcDistribution.SPHERE;
                    int arcCount = g.has("arc_count") ? (int)integer(g,"arc_count",1,256) : 16;
                    int segments = g.has("segments") ? (int)integer(g,"segments",1,64) : 8;
                    double minRadius = g.has("min_radius") ? nonnegative(g,"min_radius") : 0.15;
                    double maxRadius = g.has("max_radius") ? number(g,"max_radius",Math.nextUp(minRadius),100.0) : 0.9;
                    double width = g.has("width") ? number(g,"width",0.000001,1.0) : 0.006;
                    double glowWidth = g.has("glow_width") ? number(g,"glow_width",1.0,16.0) : 3.0;
                    double coreRatio = g.has("core_ratio") ? number(g,"core_ratio",0.000001,1.0) : 0.4;
                    double jitter = g.has("jitter") ? number(g,"jitter",0.0,4.0) : 0.18;
                    double forkChance = g.has("fork_chance") ? number(g,"fork_chance",0.0,1.0) : 0.35;
                    double pulseFrequency = g.has("pulse_frequency") ? number(g,"pulse_frequency",0.0,120.0) : 16.0;
                    long seed = g.has("seed") ? integer(g,"seed",0L,0xFFFFFFFFL) : 0L;
                    boolean surfaceFollow = g.has("surface_follow") && bool(g,"surface_follow");
                    double surfaceSpan = g.has("surface_span") ? number(g,"surface_span",0.000001,2.0*Math.PI) : 1.35;
                    spec = new Model.ElectricArcFieldGeometry(distribution,arcCount,segments,minRadius,maxRadius,width,glowWidth,
                            coreRatio,jitter,forkChance,pulseFrequency,seed,surfaceFollow,surfaceSpan);
                }
                case "GPU_PARTICLE" -> spec = ParticleGeometryParser.gpu(g);
                case "RIBBON" -> spec = ParticleGeometryParser.ribbon(g);
                case "CLOTH" -> spec = ParticleGeometryParser.cloth(g);
                case "ROD" -> spec = ParticleGeometryParser.rod(g);
            }
            require(spec!=null,"CORE_TOKEN","geometry.kind","Unsupported geometry kind");
            String id=text(g,"id"); put(geometries,id,new Geometry(id,kind,g.toString(),spec));
        }
        for(var geometry:geometries.values())if(geometry.spec() instanceof GpuParticleGeometry particles&&particles.flowField()!=null)
            BranchingSplineField.validate(particles.flowField(),paths);
        for(var geometry:geometries.values())if(geometry.spec() instanceof DistortionWaveGeometry wave
                &&wave.solver() instanceof DistortionSolverSpec.Rift r) {
            require(paths.containsKey(r.path()),"CORE_REF","geometry.solver.path","Rift path reference missing");
            require(paths.get(r.path()).space()==Space.LOCAL,"CORE_SPACE","geometry.solver.path","Rift centerline path must be LOCAL");
        }
        for(var geometry:geometries.values())if(geometry.spec() instanceof GpuParticleGeometry p&&p.surfaceFlow()!=null) {
            var surface=geometries.get(p.surfaceFlow().geometry());
            require(surface!=null&&surface.spec() instanceof SdfMeshGeometry,"CORE_SURFACE_FLOW","surface_flow.geometry","Expected an SDF_MESH geometry reference");
            require(p.fluid()==null,"CORE_SURFACE_FLOW","surface_flow","Surface projection and fluid density constraints cannot be combined");
            require((long)p.capacity()*(p.surfaceFlow().iterations()*14L+6)*CoreCompiler.sdfEvaluationWeight(((SdfMeshGeometry)surface.spec()).expressionTree())<=1_000_000,"CORE_SURFACE_FLOW_BUDGET","surface_flow","Surface projection exceeds one million weighted field evaluations per substep");
        }
        return geometries;
    }
}
