package dev.archetype.vfx.core.geometry;

import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.Model.*;

import java.util.List;
import java.util.Objects;

/** SDF definition validation and expression traversal shared by the immutable Model facade. */
public final class SdfModelSupport {
    private SdfModelSupport() {}

    public static void validateSdfPrimitiveCurve(List<? extends Object> rawKeys) {
        if (rawKeys.size() < 2 || rawKeys.size() > 8)
            throw new CoreException("CORE_SDF_MESH", "primitives.animation", "Primitive animation requires 2 to 8 keys");
        double previous = -1.0;
        for (Object raw : rawKeys) {
            double time = raw instanceof ScalarKey scalar ? scalar.time() : ((VectorKey) raw).time();
            if (!Double.isFinite(time) || time < 0.0 || time > 1.0 || time <= previous)
                throw new CoreException("CORE_SDF_MESH", "primitives.animation", "Primitive animation key times must increase within [0, 1]");
            previous = time;
        }
        double first = rawKeys.getFirst() instanceof ScalarKey scalar ? scalar.time() : ((VectorKey) rawKeys.getFirst()).time();
        double last = rawKeys.getLast() instanceof ScalarKey scalar ? scalar.time() : ((VectorKey) rawKeys.getLast()).time();
        if (first != 0.0 || last != 1.0)
            throw new CoreException("CORE_SDF_MESH", "primitives.animation", "Primitive animation keys must begin at 0 and end at 1");
    }

    public static void validateSdfTransformRotation(Vec3 rotationDegrees) {
        if (rotationDegrees == null || !Double.isFinite(rotationDegrees.x()) || !Double.isFinite(rotationDegrees.y())
                || !Double.isFinite(rotationDegrees.z()) || Math.abs(rotationDegrees.x()) > 360
                || Math.abs(rotationDegrees.y()) > 360 || Math.abs(rotationDegrees.z()) > 360)
            throw new CoreException("CORE_SDF_MESH", "expression.rotation_degrees",
                    "SDF rotation angles must be finite and within [-360, 360]");
    }

    public static void validateSdfShear(double xFromY, double xFromZ, double yFromX, double yFromZ,
                                         double zFromX, double zFromY) {
        double[] values = {xFromY, xFromZ, yFromX, yFromZ, zFromX, zFromY};
        for (double value : values) {
            if (!Double.isFinite(value) || Math.abs(value) > 0.9)
                throw new CoreException("CORE_SDF_MESH", "expression.shear",
                        "SHEAR coefficients must be finite and within [-0.9, 0.9]");
        }
        if (Math.abs(xFromY) + Math.abs(xFromZ) > 0.9
                || Math.abs(yFromX) + Math.abs(yFromZ) > 0.9
                || Math.abs(zFromX) + Math.abs(zFromY) > 0.9)
            throw new CoreException("CORE_SDF_MESH", "expression.shear",
                    "Each pair of SHEAR coefficients must have a combined absolute value no greater than 0.9");
    }

    public static boolean containsAnimatedTwist(SdfNode node) {
        if (node instanceof SdfPrimitiveAnimationNode animation)
            return containsAnimatedTwist(animation.primitive());
        if (node instanceof SdfShellNode shell) return containsAnimatedTwist(shell.child());
        if (node instanceof SdfRadialRepeatYNode repeat) return containsAnimatedTwist(repeat.child());
        if (node instanceof SdfRadialRepeatNode repeat) return containsAnimatedTwist(repeat.child());
        if (node instanceof SdfMirrorNode mirror) return containsAnimatedTwist(mirror.child());
        if (node instanceof SdfPlaneCutNode cut) return containsAnimatedTwist(cut.child());
        if (node instanceof SdfPlaneMirrorNode mirror) return containsAnimatedTwist(mirror.child());
        if (node instanceof SdfTranslateNode translate) return containsAnimatedTwist(translate.child());
        if (node instanceof SdfRotateNode rotate) return containsAnimatedTwist(rotate.child());
        if (node instanceof SdfShearNode shear) return containsAnimatedTwist(shear.child());
        if (node instanceof SdfScaleNode scale) return containsAnimatedTwist(scale.child());
        if (node instanceof SdfTwistNode twist) return twist.animated() || containsAnimatedTwist(twist.child());
        if (node instanceof SdfTwistYNode twist) return twist.animated() || containsAnimatedTwist(twist.child());
        if (node instanceof SdfTaperYNode taper) return containsAnimatedTwist(taper.child());
        if (node instanceof SdfBendYNode bend) return containsAnimatedTwist(bend.child());
        if (node instanceof SdfBendNode bend) return containsAnimatedTwist(bend.child());
        if (node instanceof SdfSplineBendNode bend) return containsAnimatedTwist(bend.child());
        if (node instanceof SdfSplineRepeatNode repeat) return containsAnimatedTwist(repeat.child());
        if (node instanceof SdfNoiseDisplaceNode noise) return containsAnimatedTwist(noise.child());
        if (node instanceof SdfOffsetNode offset) return containsAnimatedTwist(offset.child());
        if (node instanceof SdfGyroidCutNode gyroid) return containsAnimatedTwist(gyroid.child());
        if (node instanceof SdfVoronoiCutNode voronoi) return containsAnimatedTwist(voronoi.child());
        if (node instanceof SdfCsgNode operation)
            return containsAnimatedTwist(operation.left()) || containsAnimatedTwist(operation.right());
        if (node instanceof SdfFieldMorphNode morph)
            return containsAnimatedTwist(morph.from()) || containsAnimatedTwist(morph.to());
        return false;
    }

    public static boolean containsAnimatedDeformation(SdfNode node) {
        if (node instanceof SdfPrimitiveAnimationNode animation)
            return animation.animated() || containsAnimatedDeformation(animation.primitive());
        if (node instanceof SdfBezierTube tube) return tube.animatedCrossSectionRatio();
        if (node instanceof SdfShellNode shell) return shell.animated() || containsAnimatedDeformation(shell.child());
        if (node instanceof SdfRadialRepeatYNode repeat) return containsAnimatedDeformation(repeat.child());
        if (node instanceof SdfRadialRepeatNode repeat) return containsAnimatedDeformation(repeat.child());
        if (node instanceof SdfMirrorNode mirror) return containsAnimatedDeformation(mirror.child());
        if (node instanceof SdfPlaneCutNode cut) return cut.animated() || containsAnimatedDeformation(cut.child());
        if (node instanceof SdfPlaneMirrorNode mirror) return containsAnimatedDeformation(mirror.child());
        if (node instanceof SdfTranslateNode translate) return translate.animated() || containsAnimatedDeformation(translate.child());
        if (node instanceof SdfRotateNode rotate) return rotate.animated() || containsAnimatedDeformation(rotate.child());
        if (node instanceof SdfShearNode shear) return shear.animated() || containsAnimatedDeformation(shear.child());
        if (node instanceof SdfScaleNode scale) return scale.animated() || containsAnimatedDeformation(scale.child());
        if (node instanceof SdfTwistNode twist) return twist.animated() || containsAnimatedDeformation(twist.child());
        if (node instanceof SdfTwistYNode twist) return twist.animated() || containsAnimatedDeformation(twist.child());
        if (node instanceof SdfTaperYNode taper) return taper.animated() || containsAnimatedDeformation(taper.child());
        if (node instanceof SdfBendYNode bend) return bend.animated() || containsAnimatedDeformation(bend.child());
        if (node instanceof SdfBendNode bend) return bend.animated() || containsAnimatedDeformation(bend.child());
        if (node instanceof SdfSplineBendNode bend) return containsAnimatedDeformation(bend.child());
        if (node instanceof SdfSplineRepeatNode repeat) return containsAnimatedDeformation(repeat.child());
        if (node instanceof SdfNoiseDisplaceNode noise) return noise.animated() || containsAnimatedDeformation(noise.child());
        if (node instanceof SdfOffsetNode offset) return offset.animated() || containsAnimatedDeformation(offset.child());
        if (node instanceof SdfGyroidCutNode gyroid) return containsAnimatedDeformation(gyroid.child());
        if (node instanceof SdfVoronoiCutNode voronoi) return containsAnimatedDeformation(voronoi.child());
        if (node instanceof SdfCsgNode operation)
            return operation.operation().animated() || containsAnimatedDeformation(operation.left())
                    || containsAnimatedDeformation(operation.right());
        if (node instanceof SdfFieldMorphNode morph)
            return morph.animated() || containsAnimatedDeformation(morph.from()) || containsAnimatedDeformation(morph.to());
        return false;
    }

    public static void validateSdfNode(SdfNode node, int depth, int[] primitiveCount) {
        if (depth > 15)
            throw new CoreException("CORE_SDF_MESH", "expression", "SDF expression depth cannot exceed 16 nodes");
        if (node instanceof SdfPrimitive || node instanceof SdfPrimitiveAnimationNode) {
            primitiveCount[0]++;
            if (primitiveCount[0] > 16)
                throw new CoreException("CORE_SDF_MESH", "expression", "SDF expression supports at most 16 primitive leaves");
        } else if (node instanceof SdfCsgNode operation) {
            validateSdfNode(operation.left(), depth + 1, primitiveCount);
            validateSdfNode(operation.right(), depth + 1, primitiveCount);
        } else if (node instanceof SdfFieldMorphNode morph) {
            validateSdfNode(morph.from(), depth + 1, primitiveCount);
            validateSdfNode(morph.to(), depth + 1, primitiveCount);
        } else if (node instanceof SdfShellNode shell) {
            validateSdfNode(shell.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfRadialRepeatYNode repeat) {
            validateSdfNode(repeat.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfRadialRepeatNode repeat) {
            validateSdfNode(repeat.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfMirrorNode mirror) {
            validateSdfNode(mirror.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfPlaneCutNode cut) {
            validateSdfNode(cut.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfPlaneMirrorNode mirror) {
            validateSdfNode(mirror.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfTranslateNode translate) {
            validateSdfNode(translate.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfRotateNode rotate) {
            validateSdfNode(rotate.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfShearNode shear) {
            validateSdfNode(shear.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfScaleNode scale) {
            validateSdfNode(scale.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfTwistNode twist) {
            validateSdfNode(twist.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfTwistYNode twist) {
            validateSdfNode(twist.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfTaperYNode taper) {
            validateSdfNode(taper.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfBendYNode bend) {
            validateSdfNode(bend.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfBendNode bend) {
            validateSdfNode(bend.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfSplineBendNode bend) {
            validateSdfNode(bend.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfSplineRepeatNode repeat) {
            validateSdfNode(repeat.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfNoiseDisplaceNode noise) {
            validateSdfNode(noise.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfGyroidCutNode gyroid) {
            validateSdfNode(gyroid.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfVoronoiCutNode voronoi) {
            validateSdfNode(voronoi.child(), depth + 1, primitiveCount);
        } else if (node instanceof SdfOffsetNode offset) {
            validateSdfNode(offset.child(), depth + 1, primitiveCount);
        } else {
            throw new CoreException("CORE_SDF_MESH", "expression", "Unsupported SDF expression node");
        }
    }

    public static void validateSdfCenter(Vec3 center) {
        Objects.requireNonNull(center, "center");
        if (Math.abs(center.x()) > 100 || Math.abs(center.y()) > 100 || Math.abs(center.z()) > 100)
            throw new CoreException("CORE_SDF_MESH", "primitives.center", "Primitive centers must be within [-100, 100]");
    }

    public static void validateSdfTranslation(Vec3 translation) {
        Objects.requireNonNull(translation, "translation");
        if (Math.abs(translation.x()) > 64 || Math.abs(translation.y()) > 64 || Math.abs(translation.z()) > 64)
            throw new CoreException("CORE_SDF_MESH", "expression.translation", "SDF translation components must be within [-64, 64] blocks");
    }

    public static void validateSdfScale(Vec3 scale) {
        Objects.requireNonNull(scale, "scale");
        if (!Double.isFinite(scale.x()) || !Double.isFinite(scale.y()) || !Double.isFinite(scale.z())
                || scale.x() < 0.05 || scale.x() > 8.0
                || scale.y() < 0.05 || scale.y() > 8.0
                || scale.z() < 0.05 || scale.z() > 8.0)
            throw new CoreException("CORE_SDF_MESH", "expression.scale",
                    "SDF scale components must be finite and within [0.05, 8]");
    }

    public static void validateSdfRotation(Vec3 rotationDegrees) {
        Objects.requireNonNull(rotationDegrees, "rotationDegrees");
        if (Math.abs(rotationDegrees.x()) > 360 || Math.abs(rotationDegrees.y()) > 360 || Math.abs(rotationDegrees.z()) > 360)
            throw new CoreException("CORE_SDF_MESH", "primitives.rotation_degrees", "Primitive rotations must be within [-360, 360]");
    }

    public static SdfNode expressionTree(List<SdfPrimitive> primitives, List<SdfOperation> operations,
                                         SdfNode expression) {
        if (expression != null) return expression;
        SdfNode root = primitives.getFirst();
        for (int i = 0; i < operations.size(); i++)
            root = new SdfCsgNode(operations.get(i), root, primitives.get(i + 1));
        return root;
    }
}
