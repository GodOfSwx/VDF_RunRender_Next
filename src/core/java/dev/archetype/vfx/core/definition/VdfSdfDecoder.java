package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;
import static dev.archetype.vfx.core.definition.VdfCurveDecoder.*;

/** Decodes SDF primitives, operators and animated expression trees. */
final class VdfSdfDecoder {
    private VdfSdfDecoder() {}

    static SdfNode parseSdfExpression(JsonElement element, int depth, int[] primitiveCount) {
        require(depth <= 15, "CORE_SDF_MESH", "expression", "SDF expression depth cannot exceed 16 nodes");
        JsonObject node = obj(element);
        if (node.has("shape")) {
            primitiveCount[0]++;
            require(primitiveCount[0] <= 16, "CORE_SDF_MESH", "expression", "SDF expression supports at most 16 primitive leaves");
            JsonObject primitiveObject = node.deepCopy();
            JsonElement animation = primitiveObject.remove("animation");
            SdfPrimitive primitive = parseSdfPrimitive(primitiveObject);
            return animation == null ? primitive : parseSdfPrimitiveAnimation(animation, primitive);
        }
        String operationKind = token(node, "op", "UNION", "SMOOTH_UNION", "SUBTRACT", "SMOOTH_SUBTRACT",
                "INTERSECT", "SMOOTH_INTERSECT", "SHELL", "RADIAL_REPEAT_Y", "RADIAL_REPEAT", "MIRROR", "PLANE_MIRROR", "PLANE_CUT", "TRANSLATE", "ROTATE", "SHEAR", "SCALE", "TWIST", "TWIST_Y", "TAPER_Y", "BEND_Y", "BEND", "SPLINE_BEND",
                "SPLINE_REPEAT", "NOISE_DISPLACE", "GYROID_CUT", "VORONOI_CUT", "OFFSET", "FIELD_MORPH");
        if (operationKind.equals("FIELD_MORPH")) {
            exact(node, "geometries.expression", "op", "amount", "from", "to");
            require(node.has("amount") && node.has("from") && node.has("to"), "CORE_SDF_MESH", "expression",
                    "FIELD_MORPH requires an amount and from/to expressions");
            SdfNode from = parseSdfExpression(node.get("from"), depth + 1, primitiveCount);
            SdfNode to = parseSdfExpression(node.get("to"), depth + 1, primitiveCount);
            JsonElement amount = node.get("amount");
            if (amount.isJsonObject()) {
                ParsedSdfScalarCurve parsed = parseSdfScalarCurve(amount.getAsJsonObject(),
                        "expression.amount", 0.0, 1.0);
                return new SdfFieldMorphNode(parsed.keys(), parsed.interpolation(), from, to);
            }
            return new SdfFieldMorphNode(numeric(amount, "expression.amount", 0.0, 1.0), from, to);
        }
        if (operationKind.equals("SHELL")) {
            exact(node, "geometries.expression", "op", "thickness", "child");
            require(node.has("thickness") && node.has("child"), "CORE_SDF_MESH", "expression",
                    "SHELL requires thickness and a child expression");
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            JsonElement thickness = node.get("thickness");
            if (thickness.isJsonObject()) {
                ParsedSdfScalarCurve parsed = parseSdfScalarCurve(thickness.getAsJsonObject(),
                        "expression.thickness", 0.01, 4.0);
                return new SdfShellNode(parsed.keys(), parsed.interpolation(), child);
            }
            return new SdfShellNode(number(node, "thickness", 0.01, 4), child);
        }
        if (operationKind.equals("OFFSET")) {
            exact(node, "geometries.expression", "op", "offset", "child");
            require(node.has("offset") && node.has("child"), "CORE_SDF_MESH", "expression",
                    "OFFSET requires an offset and a child expression");
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            JsonElement offset = node.get("offset");
            if (offset.isJsonObject()) {
                ParsedSdfScalarCurve parsed = parseSdfScalarCurve(offset.getAsJsonObject(),
                        "expression.offset", -4.0, 4.0);
                return new SdfOffsetNode(parsed.keys(), parsed.interpolation(), child);
            }
            return new SdfOffsetNode(numeric(offset, "expression.offset", -4.0, 4.0), child);
        }
        if (operationKind.equals("GYROID_CUT")) {
            exact(node, "geometries.expression", "op", "frequency", "thickness", "child");
            require(node.has("frequency") && node.has("thickness") && node.has("child"),
                    "CORE_SDF_MESH", "expression", "GYROID_CUT requires frequency, thickness and a child expression");
            double frequency = numeric(node.get("frequency"), "expression.frequency", 0.25, 8.0);
            double thickness = numeric(node.get("thickness"), "expression.thickness", 0.01, 0.5);
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            return new SdfGyroidCutNode(frequency, thickness, child);
        }
        if (operationKind.equals("VORONOI_CUT")) {
            exact(node, "geometries.expression", "op", "frequency", "thickness", "jitter", "seed", "child");
            require(node.has("frequency") && node.has("thickness") && node.has("child"),
                    "CORE_SDF_MESH", "expression", "VORONOI_CUT requires frequency, thickness and a child expression");
            double frequency = numeric(node.get("frequency"), "expression.frequency", 0.25, 8.0);
            double thickness = numeric(node.get("thickness"), "expression.thickness", 0.005, 0.5);
            double jitter = node.has("jitter") ? numeric(node.get("jitter"), "expression.jitter", 0.0, 1.0) : 0.75;
            long seed = node.has("seed") ? integer(node, "seed", 0, 65_535) : 0;
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            return new SdfVoronoiCutNode(frequency, thickness, jitter, seed, child);
        }
        if (operationKind.equals("RADIAL_REPEAT_Y")) {
            exact(node, "geometries.expression", "op", "count", "child");
            require(node.has("count") && node.has("child"), "CORE_SDF_MESH", "expression",
                    "RADIAL_REPEAT_Y requires count and a child expression");
            long count = integer(node, "count", 3, 32);
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            return new SdfRadialRepeatYNode((int) count, child);
        }
        if (operationKind.equals("RADIAL_REPEAT")) {
            if (node.has("pivot")) exact(node, "geometries.expression", "op", "count", "axis", "pivot", "child");
            else exact(node, "geometries.expression", "op", "count", "axis", "child");
            require(node.has("count") && node.has("axis") && node.has("child"), "CORE_SDF_MESH", "expression",
                    "RADIAL_REPEAT requires count, axis and a child expression");
            long count = integer(node, "count", 3, 32);
            Vec3 axis = vec(node.get("axis"));
            Vec3 pivot = node.has("pivot") ? vec(node.get("pivot")) : Vec3.ZERO;
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            return new SdfRadialRepeatNode((int) count, axis, pivot, child);
        }
        if (operationKind.equals("MIRROR")) {
            exact(node, "geometries.expression", "op", "axes", "child");
            require(node.has("axes") && node.has("child"), "CORE_SDF_MESH", "expression",
                    "MIRROR requires axes and a child expression");
            List<String> axes = strings(array(node, "axes"), "expression.axes");
            require(!axes.isEmpty() && axes.size() <= 3, "CORE_SDF_MESH", "expression.axes",
                    "MIRROR requires one to three unique axes");
            for (String axis : axes)
                require(Set.of("X", "Y", "Z").contains(axis), "CORE_SDF_MESH", "expression.axes",
                        "Mirror axes must be X, Y or Z");
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            return new SdfMirrorNode(axes.contains("X"), axes.contains("Y"), axes.contains("Z"), child);
        }
        if (operationKind.equals("PLANE_MIRROR")) {
            if (node.has("offset")) exact(node, "geometries.expression", "op", "normal", "offset", "child");
            else exact(node, "geometries.expression", "op", "normal", "child");
            require(node.has("normal") && node.has("child"), "CORE_SDF_MESH", "expression",
                    "PLANE_MIRROR requires a normal and a child expression");
            Vec3 normal = vec(node.get("normal"));
            double offset = node.has("offset") ? number(node, "offset", -64, 64) : 0.0;
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            return new SdfPlaneMirrorNode(normal, offset, child);
        }
        if (operationKind.equals("PLANE_CUT")) {
            exact(node, "geometries.expression", "op", "normal", "offset", "child");
            require(node.has("normal") && node.has("offset") && node.has("child"), "CORE_SDF_MESH", "expression",
                    "PLANE_CUT requires normal, offset and a child expression");
            Vec3 normal = vec(node.get("normal"));
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            JsonElement offset = node.get("offset");
            if (offset.isJsonObject()) {
                ParsedSdfScalarCurve parsed = parseSdfScalarCurve(offset.getAsJsonObject(),
                        "expression.offset", -64.0, 64.0);
                return new SdfPlaneCutNode(normal, parsed.keys(), parsed.interpolation(), child);
            }
            return new SdfPlaneCutNode(normal, number(node, "offset", -64, 64), child);
        }
        if (operationKind.equals("TRANSLATE")) {
            exact(node, "geometries.expression", "op", "translation", "child");
            require(node.has("translation") && node.has("child"), "CORE_SDF_MESH", "expression",
                    "TRANSLATE requires translation and a child expression");
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            JsonElement translation = node.get("translation");
            if (translation.isJsonArray()) return new SdfTranslateNode(vec(translation), child);
            ParsedSdfVectorCurve curve = parseSdfVectorCurve(obj(translation), "translation");
            return new SdfTranslateNode(curve.keys(), curve.interpolation(), child);
        }
        if (operationKind.equals("ROTATE")) {
            exact(node, "geometries.expression", "op", "rotation_degrees", "pivot", "child");
            require(node.has("rotation_degrees") && node.has("child"), "CORE_SDF_MESH", "expression",
                    "ROTATE requires rotation_degrees and a child expression");
            Vec3 pivot = node.has("pivot") ? vec(node.get("pivot")) : Vec3.ZERO;
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            JsonElement rotation = node.get("rotation_degrees");
            if (rotation.isJsonArray()) return new SdfRotateNode(vec(rotation), pivot, child);
            ParsedSdfVectorCurve curve = parseSdfVectorCurve(obj(rotation), "rotation_degrees");
            return new SdfRotateNode(curve.keys(), curve.interpolation(), pivot, child);
        }
        if (operationKind.equals("SHEAR")) {
            exact(node, "geometries.expression", "op", "shear", "pivot", "child");
            require(node.has("shear") && node.has("child"), "CORE_SDF_MESH", "expression",
                    "SHEAR requires six coefficients and a child expression");
            Vec3 pivot = node.has("pivot") ? vec(node.get("pivot")) : Vec3.ZERO;
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            JsonElement shear = node.get("shear");
            if (shear.isJsonArray()) {
                SdfShearCoefficients coefficients = parseSdfShearCoefficients(shear);
                return new SdfShearNode(coefficients.xFromY(), coefficients.xFromZ(),
                        coefficients.yFromX(), coefficients.yFromZ(), coefficients.zFromX(),
                        coefficients.zFromY(), pivot, child);
            }
            ParsedSdfShearCurve curve = parseSdfShearCurve(obj(shear));
            SdfShearCoefficients first = curve.keys().getFirst().value();
            return new SdfShearNode(first.xFromY(), first.xFromZ(), first.yFromX(), first.yFromZ(),
                    first.zFromX(), first.zFromY(), pivot, curve.keys(), curve.interpolation(), child);
        }
        if (operationKind.equals("SCALE")) {
            exact(node, "geometries.expression", "op", "scale", "pivot", "child");
            require(node.has("scale") && node.has("child"), "CORE_SDF_MESH", "expression",
                    "SCALE requires scale and a child expression");
            Vec3 pivot = node.has("pivot") ? vec(node.get("pivot")) : Vec3.ZERO;
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            JsonElement scale = node.get("scale");
            if (scale.isJsonArray()) return new SdfScaleNode(vec(scale), pivot, child);
            ParsedSdfVectorCurve curve = parseSdfVectorCurve(obj(scale), "scale");
            return new SdfScaleNode(curve.keys(), curve.interpolation(), pivot, child);
        }
        if (operationKind.equals("NOISE_DISPLACE")) {
            exact(node, "geometries.expression", node.has("seed")
                    ? new String[]{"op", "amplitude", "frequency", "seed", "child"}
                    : new String[]{"op", "amplitude", "frequency", "child"});
            require(node.has("child"), "CORE_SDF_MESH", "expression.child", "NOISE_DISPLACE requires a child expression");
            double frequency = number(node, "frequency", 0.05, 8);
            long seed = node.has("seed") ? integer(node, "seed", 0, 65_535) : 0;
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            JsonElement amplitude = node.get("amplitude");
            if (amplitude != null && amplitude.isJsonObject()) {
                ParsedSdfScalarCurve parsed = parseSdfScalarCurve(amplitude.getAsJsonObject(),
                        "expression.amplitude", 0.0, 0.5);
                return new SdfNoiseDisplaceNode(parsed.keys(), parsed.interpolation(), frequency, seed, child);
            }
            return new SdfNoiseDisplaceNode(number(node, "amplitude", 0, 0.5), frequency, seed, child);
        }
        if (operationKind.equals("TWIST")) {
            exact(node, "geometries.expression", "op", "axis", "pivot", "strength", "child");
            require(node.has("axis") && node.has("strength") && node.has("child"), "CORE_SDF_MESH", "expression",
                    "TWIST requires axis, strength and child; pivot is optional");
            JsonElement axisElement = node.get("axis");
            Vec3 pivot = node.has("pivot") ? vec(node.get("pivot")) : Vec3.ZERO;
            ParsedSdfVectorCurve axisCurve = axisElement.isJsonArray()
                    ? null : parseSdfVectorCurve(obj(axisElement), "axis");
            Vec3 axis = axisCurve == null ? vec(axisElement) : axisCurve.keys().getFirst().value();
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            JsonElement strength = node.get("strength");
            if (strength.isJsonObject()) {
                ParsedSdfScalarCurve parsed = parseSdfScalarCurve(strength.getAsJsonObject(),
                        "expression.strength", -24.0, 24.0);
                return axisCurve == null
                        ? new SdfTwistNode(axis, pivot, parsed.keys(), parsed.interpolation(), child)
                        : new SdfTwistNode(axisCurve.keys(), axisCurve.interpolation(), pivot,
                                parsed.keys(), parsed.interpolation(), child);
            }
            double staticStrength = numeric(strength, "expression.strength", -24, 24);
            return axisCurve == null
                    ? new SdfTwistNode(axis, pivot, staticStrength, child)
                    : new SdfTwistNode(axisCurve.keys(), axisCurve.interpolation(), pivot, staticStrength, child);
        }
        if (operationKind.equals("TWIST_Y") || operationKind.equals("TAPER_Y") || operationKind.equals("BEND_Y")) {
            exact(node, "geometries.expression", "op", "strength", "child");
            require(node.has("child"), "CORE_SDF_MESH", "expression.child", operationKind + " requires a child expression");
            JsonElement strength = node.get("strength");
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            if (strength != null && strength.isJsonObject()) {
                double minimum = switch (operationKind) {
                    case "TWIST_Y" -> -24.0;
                    case "TAPER_Y" -> -2.0;
                    default -> -1.0;
                };
                double maximum = switch (operationKind) {
                    case "TWIST_Y" -> 24.0;
                    case "TAPER_Y" -> 2.0;
                    default -> 1.0;
                };
                ParsedSdfScalarCurve parsed = parseSdfScalarCurve(strength.getAsJsonObject(),
                        "expression.strength", minimum, maximum);
                return switch (operationKind) {
                    case "TWIST_Y" -> new SdfTwistYNode(parsed.keys(), parsed.interpolation(), child);
                    case "TAPER_Y" -> new SdfTaperYNode(parsed.keys(), parsed.interpolation(), child);
                    default -> new SdfBendYNode(parsed.keys(), parsed.interpolation(), child);
                };
            }
            return switch (operationKind) {
                case "TWIST_Y" -> new SdfTwistYNode(number(node, "strength", -24, 24), child);
                case "TAPER_Y" -> new SdfTaperYNode(number(node, "strength", -2, 2), child);
                default -> new SdfBendYNode(number(node, "strength", -1, 1), child);
            };
        }
        if (operationKind.equals("BEND")) {
            if (node.has("pivot")) exact(node, "geometries.expression", "op", "axis", "direction", "pivot", "strength", "child");
            else exact(node, "geometries.expression", "op", "axis", "direction", "strength", "child");
            require(node.has("axis") && node.has("direction") && node.has("strength") && node.has("child"),
                    "CORE_SDF_MESH", "expression", "BEND requires axis, direction, strength and child");
            Vec3 axis = vec(node.get("axis")), direction = vec(node.get("direction"));
            Vec3 pivot = node.has("pivot") ? vec(node.get("pivot")) : Vec3.ZERO;
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            JsonElement strength = node.get("strength");
            if (strength.isJsonObject()) {
                ParsedSdfScalarCurve parsed = parseSdfScalarCurve(strength.getAsJsonObject(),
                        "expression.strength", -1.0, 1.0);
                return new SdfBendNode(axis, direction, pivot, parsed.keys().getFirst().value(),
                        parsed.keys(), parsed.interpolation(), child);
            }
            return new SdfBendNode(axis, direction, pivot,
                    numeric(strength, "expression.strength", -1.0, 1.0), List.of(), Interpolation.SMOOTH_STEP, child);
        }
        if (operationKind.equals("SPLINE_BEND")) {
            if (node.has("pivot")) exact(node, "geometries.expression", "op", "axis", "pivot", "control_points", "segments", "child");
            else exact(node, "geometries.expression", "op", "axis", "control_points", "segments", "child");
            require(node.has("axis") && node.has("control_points") && node.has("segments") && node.has("child"),
                    "CORE_SDF_MESH", "expression", "SPLINE_BEND requires axis, control_points, segments and child");
            Vec3 axis = vec(node.get("axis"));
            Vec3 pivot = node.has("pivot") ? vec(node.get("pivot")) : Vec3.ZERO;
            JsonArray pointArray = array(node, "control_points");
            var controlPoints = new ArrayList<Vec3>(pointArray.size());
            for (JsonElement point : pointArray) controlPoints.add(vec(point));
            int segments = (int) integer(node, "segments", 4, 16);
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            return new SdfSplineBendNode(axis, pivot, controlPoints, segments, child);
        }
        if (operationKind.equals("SPLINE_REPEAT")) {
            if (node.has("pivot")) exact(node, "geometries.expression", "op", "axis", "pivot", "control_points", "count", "segments", "child");
            else exact(node, "geometries.expression", "op", "axis", "control_points", "count", "segments", "child");
            require(node.has("axis") && node.has("control_points") && node.has("count")
                            && node.has("segments") && node.has("child"),
                    "CORE_SDF_MESH", "expression", "SPLINE_REPEAT requires axis, control_points, count, segments and child");
            Vec3 axis = vec(node.get("axis"));
            Vec3 pivot = node.has("pivot") ? vec(node.get("pivot")) : Vec3.ZERO;
            JsonArray pointArray = array(node, "control_points");
            var controlPoints = new ArrayList<Vec3>(pointArray.size());
            for (JsonElement point : pointArray) controlPoints.add(vec(point));
            double countValue = numeric(node.get("count"), "expression.count", 2, 32);
            require(countValue == Math.rint(countValue), "CORE_INTEGER", "expression.count", "Integer required");
            double segmentsValue = numeric(node.get("segments"), "expression.segments", 4, 64);
            require(segmentsValue == Math.rint(segmentsValue), "CORE_INTEGER", "expression.segments", "Integer required");
            int count = (int) countValue;
            int segments = (int) segmentsValue;
            SdfNode child = parseSdfExpression(node.get("child"), depth + 1, primitiveCount);
            return new SdfSplineRepeatNode(axis, pivot, controlPoints, count, segments, child);
        }
        SdfOperation operation = parseSdfOperation(element, true);
        SdfNode left = parseSdfExpression(node.get("left"), depth + 1, primitiveCount);
        SdfNode right = parseSdfExpression(node.get("right"), depth + 1, primitiveCount);
        return new SdfCsgNode(operation, left, right);
    }

    static SdfPrimitiveAnimationNode parseSdfPrimitiveAnimation(JsonElement element, SdfPrimitive primitive) {
        JsonObject animation = obj(element);
        var scalarProperties = new LinkedHashSet<String>();
        var vectorProperties = new LinkedHashSet<>(List.of("center", "rotation_degrees"));
        if (primitive instanceof SdfSphere || primitive instanceof SdfOctahedron) scalarProperties.add("radius");
        else if (primitive instanceof SdfRoundedBox) {
            scalarProperties.add("corner_radius");
            vectorProperties.add("half_extents");
        } else if (primitive instanceof SdfCapsule) {
            scalarProperties.addAll(List.of("radius", "half_height"));
        } else if (primitive instanceof SdfTorus) {
            scalarProperties.addAll(List.of("major_radius", "minor_radius"));
        } else if (primitive instanceof SdfCylinder || primitive instanceof SdfCone || primitive instanceof SdfHexPrism) {
            scalarProperties.addAll(List.of("radius", "half_height"));
        } else if (primitive instanceof SdfStarPrism) {
            scalarProperties.addAll(List.of("outer_radius", "inner_radius", "half_height"));
        }
        var allowed = new LinkedHashSet<String>(vectorProperties);
        allowed.addAll(scalarProperties);
        exact(animation, "geometries.primitives.animation", allowed.toArray(String[]::new));
        require(!animation.entrySet().isEmpty(), "CORE_SDF_MESH", "primitives.animation",
                "Primitive animation must contain at least one property curve");
        var scalars = new TreeMap<String, SdfPrimitiveScalarCurve>();
        var vectors = new TreeMap<String, SdfPrimitiveVectorCurve>();
        for (var entry : animation.entrySet()) {
            String property = entry.getKey();
            JsonObject curve = obj(entry.getValue());
            if (vectorProperties.contains(property)) {
                ParsedSdfVectorCurve parsed = parseSdfVectorCurve(curve, "primitive." + property);
                vectors.put(property, new SdfPrimitiveVectorCurve(parsed.keys(), parsed.interpolation()));
            } else {
                double minimum = property.equals("corner_radius") ? 0.0
                        : primitive instanceof SdfCapsule && property.equals("half_height") ? 0.0 : 0.01;
                ParsedSdfScalarCurve parsed = parseSdfScalarCurve(curve,
                        "geometries.primitives.animation." + property, minimum, 32.0);
                scalars.put(property, new SdfPrimitiveScalarCurve(parsed.keys(), parsed.interpolation()));
            }
        }
        return new SdfPrimitiveAnimationNode(primitive, scalars, vectors);
    }

    static SdfPrimitive parseSdfPrimitive(JsonElement element) {
        JsonObject primitive = obj(element);
        String shape = token(primitive, "shape", "SPHERE", "ROUNDED_BOX", "CAPSULE", "TORUS", "CYLINDER", "CONE", "HEX_PRISM", "OCTAHEDRON", "STAR_PRISM", "BEZIER_TUBE");
        Vec3 center = vec(primitive.get("center"));
        Vec3 rotation = primitive.has("rotation_degrees") ? vec(primitive.get("rotation_degrees")) : Vec3.ZERO;
        return switch (shape) {
            case "SPHERE" -> {
                exact(primitive, "geometries.primitives", primitive.has("rotation_degrees")
                        ? new String[]{"shape", "center", "radius", "rotation_degrees"}
                        : new String[]{"shape", "center", "radius"});
                yield new SdfSphere(center, number(primitive, "radius", 0.01, 32), rotation);
            }
            case "ROUNDED_BOX" -> {
                exact(primitive, "geometries.primitives", primitive.has("rotation_degrees")
                        ? new String[]{"shape", "center", "half_extents", "corner_radius", "rotation_degrees"}
                        : new String[]{"shape", "center", "half_extents", "corner_radius"});
                yield new SdfRoundedBox(center, vec(primitive.get("half_extents")),
                        number(primitive, "corner_radius", 0, 32), rotation);
            }
            case "CAPSULE" -> {
                exact(primitive, "geometries.primitives", primitive.has("rotation_degrees")
                        ? new String[]{"shape", "center", "radius", "half_height", "rotation_degrees"}
                        : new String[]{"shape", "center", "radius", "half_height"});
                yield new SdfCapsule(center, number(primitive, "radius", 0.01, 32),
                        number(primitive, "half_height", 0, 32), rotation);
            }
            case "TORUS" -> {
                exact(primitive, "geometries.primitives", primitive.has("rotation_degrees")
                        ? new String[]{"shape", "center", "major_radius", "minor_radius", "rotation_degrees"}
                        : new String[]{"shape", "center", "major_radius", "minor_radius"});
                yield new SdfTorus(center, number(primitive, "major_radius", 0.01, 32),
                        number(primitive, "minor_radius", 0.01, 32), rotation);
            }
            case "CYLINDER" -> {
                exact(primitive, "geometries.primitives", primitive.has("rotation_degrees")
                        ? new String[]{"shape", "center", "radius", "half_height", "rotation_degrees"}
                        : new String[]{"shape", "center", "radius", "half_height"});
                yield new SdfCylinder(center, number(primitive, "radius", 0.01, 32),
                        number(primitive, "half_height", 0.01, 32), rotation);
            }
            case "CONE" -> {
                exact(primitive, "geometries.primitives", primitive.has("rotation_degrees")
                        ? new String[]{"shape", "center", "radius", "half_height", "rotation_degrees"}
                        : new String[]{"shape", "center", "radius", "half_height"});
                yield new SdfCone(center, number(primitive, "radius", 0.01, 32),
                        number(primitive, "half_height", 0.01, 32), rotation);
            }
            case "HEX_PRISM" -> {
                exact(primitive, "geometries.primitives", primitive.has("rotation_degrees")
                        ? new String[]{"shape", "center", "radius", "half_height", "rotation_degrees"}
                        : new String[]{"shape", "center", "radius", "half_height"});
                yield new SdfHexPrism(center, number(primitive, "radius", 0.01, 32),
                        number(primitive, "half_height", 0.01, 32), rotation);
            }
            case "OCTAHEDRON" -> {
                exact(primitive, "geometries.primitives", primitive.has("rotation_degrees")
                        ? new String[]{"shape", "center", "radius", "rotation_degrees"}
                        : new String[]{"shape", "center", "radius"});
                yield new SdfOctahedron(center, number(primitive, "radius", 0.01, 32), rotation);
            }
            case "STAR_PRISM" -> {
                exact(primitive, "geometries.primitives", primitive.has("rotation_degrees")
                        ? new String[]{"shape", "center", "points", "outer_radius", "inner_radius", "half_height", "rotation_degrees"}
                        : new String[]{"shape", "center", "points", "outer_radius", "inner_radius", "half_height"});
                yield new SdfStarPrism(center, (int) integer(primitive, "points", 3, 16),
                        number(primitive, "outer_radius", 0.01, 32),
                        number(primitive, "inner_radius", 0.01, 32),
                        number(primitive, "half_height", 0.01, 32), rotation);
            }
            case "BEZIER_TUBE" -> {
                boolean hasRadius = primitive.has("radius"), hasRadiusProfile = primitive.has("radius_profile");
                require(hasRadius != hasRadiusProfile, "CORE_SDF_MESH", "primitives.radius_profile",
                        "Provide exactly one of radius or radius_profile");
                var fields = new ArrayList<>(List.of("shape", "center", "control_points",
                        hasRadius ? "radius" : "radius_profile", "segments"));
                if (primitive.has("cross_section_ratio")) fields.add("cross_section_ratio");
                if (primitive.has("cross_section_profile")) fields.add("cross_section_profile");
                if (primitive.has("cross_section_exponent_profile")) fields.add("cross_section_exponent_profile");
                if (primitive.has("cross_section_lobe_count")) fields.add("cross_section_lobe_count");
                if (primitive.has("cross_section_lobe_profile")) fields.add("cross_section_lobe_profile");
                if (primitive.has("twist_profile_degrees")) fields.add("twist_profile_degrees");
                if (primitive.has("rotation_degrees")) fields.add("rotation_degrees");
                exact(primitive, "geometries.primitives", fields.toArray(String[]::new));
                JsonArray controlValues = array(primitive, "control_points");
                require(controlValues.size() == 4, "CORE_SDF_MESH", "primitives.control_points",
                        "Bezier tube requires exactly four cubic control points");
                var controlPoints = new ArrayList<Vec3>(4);
                for (JsonElement point : controlValues) controlPoints.add(vec(point));
                var radiusControlPoints = new ArrayList<Double>(4);
                if (hasRadius) {
                    double radius = number(primitive, "radius", 0.01, 32);
                    radiusControlPoints.add(radius); radiusControlPoints.add(radius);
                    radiusControlPoints.add(radius); radiusControlPoints.add(radius);
                } else {
                    JsonArray radiusValues = array(primitive, "radius_profile");
                    require(radiusValues.size() == 4, "CORE_SDF_MESH", "primitives.radius_profile",
                            "Bezier tube radius profile requires exactly four cubic control values");
                    for (int index = 0; index < radiusValues.size(); index++)
                        radiusControlPoints.add(numeric(radiusValues.get(index),
                                "primitives.radius_profile[" + index + "]", 0.0, 32.0));
                }
                double crossSectionRatio = 1.0;
                List<ScalarKey> crossSectionRatioKeys = List.of();
                Interpolation crossSectionRatioInterpolation = Interpolation.SMOOTH_STEP;
                if (primitive.has("cross_section_ratio")) {
                    JsonElement ratio = primitive.get("cross_section_ratio");
                    if (ratio.isJsonPrimitive() && ratio.getAsJsonPrimitive().isNumber()) {
                        crossSectionRatio = numeric(ratio, "primitives.cross_section_ratio", 0.05, 1.0);
                    } else {
                        require(ratio.isJsonObject(), "CORE_SDF_MESH", "primitives.cross_section_ratio",
                                "Cross-section ratio must be a number or normalized key curve");
                        ParsedSdfScalarCurve curve = parseSdfScalarCurve(ratio.getAsJsonObject(),
                                "primitives.cross_section_ratio", 0.05, 1.0);
                        crossSectionRatio = curve.keys().getFirst().value();
                        crossSectionRatioKeys = curve.keys();
                        crossSectionRatioInterpolation = curve.interpolation();
                    }
                }
                List<Double> twistProfileDegrees = List.of();
                if (primitive.has("twist_profile_degrees")) {
                    JsonArray twistValues = array(primitive, "twist_profile_degrees");
                    require(twistValues.size() == 4, "CORE_SDF_MESH", "primitives.twist_profile_degrees",
                            "Bezier tube twist profile requires exactly four cubic control values");
                    var parsedTwist = new ArrayList<Double>(4);
                    for (int index = 0; index < twistValues.size(); index++)
                        parsedTwist.add(numeric(twistValues.get(index),
                                "primitives.twist_profile_degrees[" + index + "]", -720.0, 720.0));
                    twistProfileDegrees = List.copyOf(parsedTwist);
                }
                List<Double> crossSectionProfile = List.of();
                if (primitive.has("cross_section_profile")) {
                    JsonArray profileValues = array(primitive, "cross_section_profile");
                    require(profileValues.size() == 4, "CORE_SDF_MESH", "primitives.cross_section_profile",
                            "Bezier spatial cross-section profile requires exactly four cubic control values");
                    var parsedProfile = new ArrayList<Double>(4);
                    for (int index = 0; index < profileValues.size(); index++)
                        parsedProfile.add(numeric(profileValues.get(index),
                                "primitives.cross_section_profile[" + index + "]", 0.05, 1.0));
                    crossSectionProfile = List.copyOf(parsedProfile);
                }
                List<Double> crossSectionExponentProfile = List.of();
                if (primitive.has("cross_section_exponent_profile")) {
                    JsonArray exponentValues = array(primitive, "cross_section_exponent_profile");
                    require(exponentValues.size() == 4, "CORE_SDF_MESH",
                            "primitives.cross_section_exponent_profile",
                            "Bezier cross-section exponent profile requires exactly four cubic control values");
                    var parsedExponents = new ArrayList<Double>(4);
                    for (int index = 0; index < exponentValues.size(); index++)
                        parsedExponents.add(numeric(exponentValues.get(index),
                                "primitives.cross_section_exponent_profile[" + index + "]", 1.0, 8.0));
                    crossSectionExponentProfile = List.copyOf(parsedExponents);
                }
                int crossSectionLobeCount = primitive.has("cross_section_lobe_count")
                        ? (int) integer(primitive, "cross_section_lobe_count", 2, 16) : 0;
                List<Double> crossSectionLobeProfile = List.of();
                if (primitive.has("cross_section_lobe_profile")) {
                    JsonArray lobeValues = array(primitive, "cross_section_lobe_profile");
                    require(lobeValues.size() == 4, "CORE_SDF_MESH",
                            "primitives.cross_section_lobe_profile",
                            "Bezier cross-section lobe profile requires exactly four cubic control values");
                    var parsedLobes = new ArrayList<Double>(4);
                    for (int index = 0; index < lobeValues.size(); index++)
                        parsedLobes.add(numeric(lobeValues.get(index),
                                "primitives.cross_section_lobe_profile[" + index + "]", -0.45, 0.45));
                    crossSectionLobeProfile = List.copyOf(parsedLobes);
                }
                yield new SdfBezierTube(center, controlPoints, radiusControlPoints, crossSectionRatio,
                        (int) integer(primitive, "segments", 4, 64), rotation,
                        crossSectionRatioKeys, crossSectionRatioInterpolation,
                        primitive.has("cross_section_ratio"), twistProfileDegrees, crossSectionProfile,
                        crossSectionExponentProfile, crossSectionLobeCount, crossSectionLobeProfile);
            }
            default -> throw new CoreException("CORE_SDF_MESH", "expression.shape", "Unsupported SDF primitive");
        };
    }

    static SdfOperation parseSdfOperation(JsonElement element, boolean expressionNode) {
        JsonObject operation = obj(element);
        String field = expressionNode ? "op" : "kind";
        SdfOperationKind operationKind = SdfOperationKind.valueOf(token(operation, field,
                "UNION", "SMOOTH_UNION", "SUBTRACT", "SMOOTH_SUBTRACT", "INTERSECT", "SMOOTH_INTERSECT"));
        if (expressionNode) {
            exact(operation, "geometries.expression", operation.has("smoothness")
                    ? new String[]{"op", "left", "right", "smoothness"}
                    : new String[]{"op", "left", "right"});
        } else {
            exact(operation, "geometries.operations", operation.has("smoothness")
                    ? new String[]{"kind", "smoothness"}
                    : new String[]{"kind"});
        }
        JsonElement smoothnessValue = operation.get("smoothness");
        String smoothnessPath = expressionNode ? "expression.smoothness" : "operations.smoothness";
        if (smoothnessValue != null && smoothnessValue.isJsonObject()) {
            require(operationKind.name().startsWith("SMOOTH_"), "CORE_SDF_MESH", smoothnessPath,
                    "Animated smoothness requires a smooth CSG operation");
            ParsedSdfScalarCurve parsed = parseSdfScalarCurve(smoothnessValue.getAsJsonObject(),
                    smoothnessPath, 0.0, 4.0);
            return new SdfOperation(operationKind, parsed.keys(), parsed.interpolation());
        }
        double smoothness = smoothnessValue != null
                ? numeric(smoothnessValue, smoothnessPath, 0, 4)
                : operationKind.name().startsWith("SMOOTH_") ? 0.3 : 0;
        return new SdfOperation(operationKind, smoothness);
    }
}
