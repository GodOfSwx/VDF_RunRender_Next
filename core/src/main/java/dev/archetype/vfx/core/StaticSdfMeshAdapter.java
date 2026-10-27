package dev.archetype.vfx.core;

import java.util.Objects;

/**
 * Platform-independent adapter for compiling, validating, bounds-calculating,
 * and preparing static signed-distance-field (SDF) geometries for background meshing.
 */
public final class StaticSdfMeshAdapter {

    private StaticSdfMeshAdapter() {}

    /**
     * Immutable prepared build descriptor passed to background workers.
     * Contains validated static expression, conservative local bounds, resolution,
     * normal mode, tree weight, and estimated work units.
     *
     * Creates an independent {@link SdfSampler} per build invocation so that
     * mutable sampler state is never shared between worker threads.
     * Bounds are defensively copied on construct and on access to guarantee immutability.
     */
    public record PreparedBuild(
            Model.SdfNode expressionTree,
            Bounds3 bounds,
            int resolution,
            Model.SdfNormalMode normalMode,
            int treeWeight,
            long estimatedWorkUnits
    ) {
        public PreparedBuild {
            Objects.requireNonNull(expressionTree, "expressionTree");
            Objects.requireNonNull(bounds, "bounds");
            Bounds3 copy = new Bounds3();
            copy.set(bounds);
            bounds = copy;
        }

        @Override
        public Bounds3 bounds() {
            Bounds3 copy = new Bounds3();
            copy.set(bounds);
            return copy;
        }

        /**
         * Builds the mesh using the supplied mesher with default work budget and retries.
         */
        public ConformingTetrahedronMesher.MeshResult buildMesh(ConformingTetrahedronMesher mesher) {
            return buildMesh(mesher, ConformingTetrahedronMesher.DEFAULT_MAX_WORK_BUDGET, 2);
        }

        /**
         * Builds the mesh using the supplied mesher with custom work budget and retries.
         * Creates an isolated {@link SdfSampler} and isolated bounds copy for this build.
         */
        public ConformingTetrahedronMesher.MeshResult buildMesh(ConformingTetrahedronMesher mesher, long budgetLimit, int maxRetries) {
            Objects.requireNonNull(mesher, "mesher");
            var sampler = new SdfSampler(expressionTree);
            sampler.setProgress(0.0);
            Bounds3 workerBounds = new Bounds3();
            workerBounds.set(bounds);
            return mesher.mesh(sampler::distance, workerBounds, resolution, normalMode, treeWeight, budgetLimit, maxRetries);
        }

        /**
         * Creates a fresh distance sampler for this prepared build.
         * Independent instances ensure thread safety without synchronization overhead.
         */
        public ConformingTetrahedronMesher.DistanceSampler createSampler() {
            var sampler = new SdfSampler(expressionTree);
            sampler.setProgress(0.0);
            return sampler::distance;
        }
    }

    /**
     * Prepares a static SDF mesh geometry from an {@link Model.SdfMeshGeometry} specification.
     */
    public static PreparedBuild prepare(Model.SdfMeshGeometry geometry) {
        Objects.requireNonNull(geometry, "geometry");
        return prepare(geometry.expressionTree(), geometry.resolution(), geometry.normalMode());
    }

    /**
     * Validates, computes bounds and tree weight, and prepares an immutable build descriptor.
     */
    public static PreparedBuild prepare(Model.SdfNode rootNode, int resolution, Model.SdfNormalMode normalMode) {
        Objects.requireNonNull(rootNode, "rootNode");
        if (normalMode == null) normalMode = Model.SdfNormalMode.SMOOTH;
        if (resolution < ConformingTetrahedronMesher.MIN_RESOLUTION || resolution > ConformingTetrahedronMesher.MAX_RESOLUTION) {
            throw new CoreException("CORE_UNSUPPORTED_RESOLUTION", "resolution",
                    "Resolution must be within [" + ConformingTetrahedronMesher.MIN_RESOLUTION + ", "
                            + ConformingTetrahedronMesher.MAX_RESOLUTION + "], got " + resolution);
        }
        validateStaticSubset(rootNode);
        Bounds3 bounds = computeBounds(rootNode);
        int treeWeight = computeTreeWeight(rootNode);
        long estimatedWork = (long) resolution * resolution * resolution * treeWeight;
        return new PreparedBuild(rootNode, bounds, resolution, normalMode, treeWeight, estimatedWork);
    }

    /**
     * Computes the tree evaluation weight by reusing {@link CoreCompiler#sdfEvaluationWeight(Model.SdfNode)}.
     */
    public static int computeTreeWeight(Model.SdfNode node) {
        Objects.requireNonNull(node, "node");
        long weight = CoreCompiler.sdfEvaluationWeight(node);
        if (weight > Integer.MAX_VALUE) return Integer.MAX_VALUE;
        if (weight < 1) return 1;
        return (int) weight;
    }

    /**
     * Validates that the SDF node tree conforms strictly to the static subset:
     * - Primitives: SdfSphere, SdfRoundedBox, SdfCapsule, SdfCylinder, SdfTorus.
     * - CSG: UNION, SMOOTH_UNION, SUBTRACT, INTERSECT.
     * - Transforms: TRANSLATE, ROTATE, SCALE (strictly positive uniform scale: Sx == Sy == Sz > 0).
     * - Rejects all other nodes and any animated nodes / keyframe lists.
     */
    public static void validateStaticSubset(Model.SdfNode node) {
        validateNode(node, "expression");
    }

    private static void validateNode(Model.SdfNode node, String path) {
        Objects.requireNonNull(node, "node at " + path);
        if (node instanceof Model.SdfPrimitive primitive) {
            if (primitive instanceof Model.SdfSphere
                    || primitive instanceof Model.SdfRoundedBox
                    || primitive instanceof Model.SdfCapsule
                    || primitive instanceof Model.SdfCylinder
                    || primitive instanceof Model.SdfTorus) {
                return;
            }
            throw new CoreException("CORE_UNSUPPORTED_SDF_NODE", path,
                    "Primitive " + primitive.getClass().getSimpleName() + " is outside the static SDF subset");
        }
        if (node instanceof Model.SdfPrimitiveAnimationNode) {
            throw new CoreException("CORE_SDF_ANIMATION_REJECTED", path,
                    "Animated primitives are not supported in static SDF adapter");
        }
        if (node instanceof Model.SdfCsgNode csg) {
            Model.SdfOperation op = csg.operation();
            if (op.animated() || !op.smoothnessKeys().isEmpty()) {
                throw new CoreException("CORE_SDF_ANIMATION_REJECTED", path + ".operation",
                        "Animated CSG operation smoothness is not supported in static SDF adapter");
            }
            Model.SdfOperationKind kind = op.kind();
            if (kind != Model.SdfOperationKind.UNION
                    && kind != Model.SdfOperationKind.SMOOTH_UNION
                    && kind != Model.SdfOperationKind.SUBTRACT
                    && kind != Model.SdfOperationKind.INTERSECT) {
                throw new CoreException("CORE_UNSUPPORTED_CSG_OPERATION", path + ".operation",
                        "CSG operation " + kind + " is outside the static SDF subset");
            }
            validateNode(csg.left(), path + ".left");
            validateNode(csg.right(), path + ".right");
            return;
        }
        if (node instanceof Model.SdfTranslateNode translate) {
            if (translate.animated() || !translate.translationKeys().isEmpty()) {
                throw new CoreException("CORE_SDF_ANIMATION_REJECTED", path + ".translation",
                        "Animated translation is not supported in static SDF adapter");
            }
            validateNode(translate.child(), path + ".child");
            return;
        }
        if (node instanceof Model.SdfRotateNode rotate) {
            if (rotate.animated() || !rotate.rotationKeys().isEmpty()) {
                throw new CoreException("CORE_SDF_ANIMATION_REJECTED", path + ".rotation_degrees",
                        "Animated rotation is not supported in static SDF adapter");
            }
            validateNode(rotate.child(), path + ".child");
            return;
        }
        if (node instanceof Model.SdfScaleNode scale) {
            if (scale.animated() || !scale.scaleKeys().isEmpty()) {
                throw new CoreException("CORE_SDF_ANIMATION_REJECTED", path + ".scale",
                        "Animated scale is not supported in static SDF adapter");
            }
            Model.Vec3 s = scale.scale();
            if (s.x() <= 0.0 || s.y() <= 0.0 || s.z() <= 0.0 || s.x() != s.y() || s.y() != s.z()) {
                throw new CoreException("CORE_SDF_NON_UNIFORM_SCALE", path + ".scale",
                        "Only positive uniform scale (Sx = Sy = Sz > 0) is supported in static SDF adapter, got ["
                                + s.x() + ", " + s.y() + ", " + s.z() + "]");
            }
            validateNode(scale.child(), path + ".child");
            return;
        }
        throw new CoreException("CORE_UNSUPPORTED_SDF_NODE", path,
                "SDF node " + node.getClass().getSimpleName() + " is outside the static SDF subset");
    }

    /**
     * Recursively computes conservative local AABB bounds for a validated static SDF expression tree.
     */
    public static Bounds3 computeBounds(Model.SdfNode node) {
        return computeBounds(node, 0.0);
    }

    /**
     * Recursively computes conservative local AABB bounds for a validated static SDF expression tree,
     * accounting for any distance margin threshold (e.g. smooth CSG union blending).
     */
    public static Bounds3 computeBounds(Model.SdfNode node, double margin) {
        Objects.requireNonNull(node, "node");
        if (margin < 0.0) margin = 0.0;
        if (node instanceof Model.SdfPrimitive primitive) {
            return computePrimitiveBounds(primitive, margin);
        }
        if (node instanceof Model.SdfCsgNode csg) {
            Model.SdfOperationKind kind = csg.operation().kind();
            double childMargin = margin;
            if (kind == Model.SdfOperationKind.SMOOTH_UNION) {
                childMargin += csg.operation().smoothness();
            }
            Bounds3 left = computeBounds(csg.left(), childMargin);
            Bounds3 right = computeBounds(csg.right(), childMargin);
            return switch (kind) {
                case UNION, SMOOTH_UNION -> unionBounds(left, right);
                case SUBTRACT -> {
                    Bounds3 b = new Bounds3();
                    b.set(left);
                    yield b;
                }
                case INTERSECT -> intersectBounds(left, right);
                default -> throw new CoreException("CORE_UNSUPPORTED_CSG_OPERATION", "operation",
                        "CSG operation " + kind + " is outside the static SDF subset");
            };
        }
        if (node instanceof Model.SdfTranslateNode translate) {
            Bounds3 child = computeBounds(translate.child(), margin);
            if (child.isEmpty()) return child;
            Model.Vec3 t = translate.translation();
            Bounds3 b = new Bounds3();
            b.minX = child.minX + t.x(); b.maxX = child.maxX + t.x();
            b.minY = child.minY + t.y(); b.maxY = child.maxY + t.y();
            b.minZ = child.minZ + t.z(); b.maxZ = child.maxZ + t.z();
            return b;
        }
        if (node instanceof Model.SdfRotateNode rotate) {
            Bounds3 child = computeBounds(rotate.child(), margin);
            if (child.isEmpty()) return child;
            Model.Vec3 pivot = rotate.pivot();
            double[] r = rotationMatrix(rotate.rotationDegrees());
            Bounds3 b = new Bounds3();
            double[] xs = {child.minX, child.maxX};
            double[] ys = {child.minY, child.maxY};
            double[] zs = {child.minZ, child.maxZ};
            for (double x : xs) {
                for (double y : ys) {
                    for (double z : zs) {
                        double dx = x - pivot.x();
                        double dy = y - pivot.y();
                        double dz = z - pivot.z();
                        double rx = pivot.x() + r[0] * dx + r[1] * dy + r[2] * dz;
                        double ry = pivot.y() + r[3] * dx + r[4] * dy + r[5] * dz;
                        double rz = pivot.z() + r[6] * dx + r[7] * dy + r[8] * dz;
                        b.include(rx, ry, rz);
                    }
                }
            }
            return b;
        }
        if (node instanceof Model.SdfScaleNode scale) {
            Model.Vec3 s = scale.scale();
            if (s.x() <= 0.0 || s.y() <= 0.0 || s.z() <= 0.0 || s.x() != s.y() || s.y() != s.z()) {
                throw new CoreException("CORE_SDF_NON_UNIFORM_SCALE", "scale",
                        "Only positive uniform scale is supported in static SDF adapter, got ["
                                + s.x() + ", " + s.y() + ", " + s.z() + "]");
            }
            double factor = s.x();
            Bounds3 child = computeBounds(scale.child(), margin / factor);
            if (child.isEmpty()) return child;
            Model.Vec3 pivot = scale.pivot();
            Bounds3 b = new Bounds3();
            b.minX = pivot.x() + factor * (child.minX - pivot.x());
            b.maxX = pivot.x() + factor * (child.maxX - pivot.x());
            b.minY = pivot.y() + factor * (child.minY - pivot.y());
            b.maxY = pivot.y() + factor * (child.maxY - pivot.y());
            b.minZ = pivot.z() + factor * (child.minZ - pivot.z());
            b.maxZ = pivot.z() + factor * (child.maxZ - pivot.z());
            return b;
        }
        throw new CoreException("CORE_UNSUPPORTED_SDF_NODE", "expression",
                "SDF node " + node.getClass().getSimpleName() + " is outside the static SDF subset");
    }

    private static Bounds3 computePrimitiveBounds(Model.SdfPrimitive primitive, double margin) {
        if (primitive instanceof Model.SdfSphere sphere) {
            Model.Vec3 c = sphere.center();
            double r = sphere.radius() + margin;
            Bounds3 b = new Bounds3();
            b.minX = c.x() - r; b.maxX = c.x() + r;
            b.minY = c.y() - r; b.maxY = c.y() + r;
            b.minZ = c.z() - r; b.maxZ = c.z() + r;
            return b;
        }
        if (primitive instanceof Model.SdfRoundedBox box) {
            Model.Vec3 c = box.center();
            Model.Vec3 ext = box.halfExtents();
            double[] r = rotationMatrix(box.rotationDegrees());
            double hx = Math.abs(r[0]) * ext.x() + Math.abs(r[1]) * ext.y() + Math.abs(r[2]) * ext.z() + margin;
            double hy = Math.abs(r[3]) * ext.x() + Math.abs(r[4]) * ext.y() + Math.abs(r[5]) * ext.z() + margin;
            double hz = Math.abs(r[6]) * ext.x() + Math.abs(r[7]) * ext.y() + Math.abs(r[8]) * ext.z() + margin;
            Bounds3 b = new Bounds3();
            b.minX = c.x() - hx; b.maxX = c.x() + hx;
            b.minY = c.y() - hy; b.maxY = c.y() + hy;
            b.minZ = c.z() - hz; b.maxZ = c.z() + hz;
            return b;
        }
        if (primitive instanceof Model.SdfCapsule capsule) {
            Model.Vec3 c = capsule.center();
            double radius = capsule.radius() + margin;
            double hh = capsule.halfHeight();
            double[] r = rotationMatrix(capsule.rotationDegrees());
            double ux = r[1] * hh;
            double uy = r[4] * hh;
            double uz = r[7] * hh;
            double hx = Math.abs(ux) + radius;
            double hy = Math.abs(uy) + radius;
            double hz = Math.abs(uz) + radius;
            Bounds3 b = new Bounds3();
            b.minX = c.x() - hx; b.maxX = c.x() + hx;
            b.minY = c.y() - hy; b.maxY = c.y() + hy;
            b.minZ = c.z() - hz; b.maxZ = c.z() + hz;
            return b;
        }
        if (primitive instanceof Model.SdfCylinder cylinder) {
            Model.Vec3 c = cylinder.center();
            double radius = cylinder.radius();
            double hh = cylinder.halfHeight();
            double[] r = rotationMatrix(cylinder.rotationDegrees());
            double ax = r[1], ay = r[4], az = r[7];
            double hx = Math.abs(ax * hh) + radius * Math.sqrt(Math.max(0.0, 1.0 - ax * ax)) + margin;
            double hy = Math.abs(ay * hh) + radius * Math.sqrt(Math.max(0.0, 1.0 - ay * ay)) + margin;
            double hz = Math.abs(az * hh) + radius * Math.sqrt(Math.max(0.0, 1.0 - az * az)) + margin;
            Bounds3 b = new Bounds3();
            b.minX = c.x() - hx; b.maxX = c.x() + hx;
            b.minY = c.y() - hy; b.maxY = c.y() + hy;
            b.minZ = c.z() - hz; b.maxZ = c.z() + hz;
            return b;
        }
        if (primitive instanceof Model.SdfTorus torus) {
            Model.Vec3 c = torus.center();
            double rMaj = torus.majorRadius();
            double rMin = torus.minorRadius() + margin;
            double[] r = rotationMatrix(torus.rotationDegrees());
            double nx = r[1], ny = r[4], nz = r[7];
            double hx = rMaj * Math.sqrt(Math.max(0.0, 1.0 - nx * nx)) + rMin;
            double hy = rMaj * Math.sqrt(Math.max(0.0, 1.0 - ny * ny)) + rMin;
            double hz = rMaj * Math.sqrt(Math.max(0.0, 1.0 - nz * nz)) + rMin;
            Bounds3 b = new Bounds3();
            b.minX = c.x() - hx; b.maxX = c.x() + hx;
            b.minY = c.y() - hy; b.maxY = c.y() + hy;
            b.minZ = c.z() - hz; b.maxZ = c.z() + hz;
            return b;
        }
        throw new CoreException("CORE_UNSUPPORTED_SDF_NODE", "primitive",
                "Primitive " + primitive.getClass().getSimpleName() + " is outside the static SDF subset");
    }

    private static Bounds3 unionBounds(Bounds3 left, Bounds3 right) {
        if (left.isEmpty() && right.isEmpty()) return new Bounds3();
        if (left.isEmpty()) {
            Bounds3 b = new Bounds3();
            b.set(right);
            return b;
        }
        if (right.isEmpty()) {
            Bounds3 b = new Bounds3();
            b.set(left);
            return b;
        }
        Bounds3 b = new Bounds3();
        b.minX = Math.min(left.minX, right.minX);
        b.minY = Math.min(left.minY, right.minY);
        b.minZ = Math.min(left.minZ, right.minZ);
        b.maxX = Math.max(left.maxX, right.maxX);
        b.maxY = Math.max(left.maxY, right.maxY);
        b.maxZ = Math.max(left.maxZ, right.maxZ);
        return b;
    }

    private static Bounds3 intersectBounds(Bounds3 left, Bounds3 right) {
        if (left.isEmpty() || right.isEmpty()) return new Bounds3();
        double minX = Math.max(left.minX, right.minX);
        double maxX = Math.min(left.maxX, right.maxX);
        double minY = Math.max(left.minY, right.minY);
        double maxY = Math.min(left.maxY, right.maxY);
        double minZ = Math.max(left.minZ, right.minZ);
        double maxZ = Math.min(left.maxZ, right.maxZ);
        if (minX > maxX || minY > maxY || minZ > maxZ) {
            return new Bounds3(); // empty
        }
        Bounds3 b = new Bounds3();
        b.minX = minX; b.maxX = maxX;
        b.minY = minY; b.maxY = maxY;
        b.minZ = minZ; b.maxZ = maxZ;
        return b;
    }

    public static double[] rotationMatrix(Model.Vec3 degrees) {
        if (degrees == null || (degrees.x() == 0.0 && degrees.y() == 0.0 && degrees.z() == 0.0)) {
            return new double[]{
                    1.0, 0.0, 0.0,
                    0.0, 1.0, 0.0,
                    0.0, 0.0, 1.0
            };
        }
        double rx = Math.toRadians(degrees.x()), ry = Math.toRadians(degrees.y()), rz = Math.toRadians(degrees.z());
        double cx = Math.cos(rx), sx = Math.sin(rx), cy = Math.cos(ry), sy = Math.sin(ry), cz = Math.cos(rz), sz = Math.sin(rz);
        return new double[]{
                cz * cy, cz * sy * sx - sz * cx, cz * sy * cx + sz * sx,
                sz * cy, sz * sy * sx + cz * cx, sz * sy * cx - cz * sx,
                -sy, cy * sx, cy * cx
        };
    }
}
