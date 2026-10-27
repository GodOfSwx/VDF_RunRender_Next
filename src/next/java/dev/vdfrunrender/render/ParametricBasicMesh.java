package dev.vdfrunrender.render;

import dev.archetype.vfx.core.GeometrySurfaceSpawnSampler;
import dev.archetype.vfx.core.Model.AnnulusGeometry;
import dev.archetype.vfx.core.Model.ArcBladeGeometry;
import dev.archetype.vfx.core.Model.GeometryPlane;
import dev.archetype.vfx.core.Model.GeometrySpec;
import dev.archetype.vfx.core.Model.RingShellGeometry;
import dev.archetype.vfx.core.Model.RingShellTopology;

/**
 * Immutable local-space topology whose vertices are linear in the two sampled
 * geometry parameters. Each vertex stores three XYZ coefficients for
 * {@code first * A + second * B + C}.
 */
public final class ParametricBasicMesh {
    private static final int COEFFICIENTS_PER_VERTEX = 9;

    private final int vertexCount;
    private final float[] coefficients;

    ParametricBasicMesh(GeometrySpec shape, int detail) {
        this(shape, detail, vertexCount(shape, detail));
    }

    private ParametricBasicMesh(GeometrySpec shape, int detail, int vertexCount) {
        this.vertexCount = vertexCount;
        long coefficientCount = (long) vertexCount * COEFFICIENTS_PER_VERTEX;
        if (coefficientCount > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Parametric mesh exceeds Java array capacity");
        }
        coefficients = new float[(int) coefficientCount];
        for (int vertex = 0; vertex < vertexCount; vertex++) {
            int offset = vertex * COEFFICIENTS_PER_VERTEX;
            for (int axis = 0; axis < 3; axis++) {
                int coordinateOffset = offset + axis * 3;
                coefficients[coordinateOffset] = coefficient(shape, detail, vertex, axis, 0);
                coefficients[coordinateOffset + 1] = coefficient(shape, detail, vertex, axis, 1);
                coefficients[coordinateOffset + 2] = coefficient(shape, detail, vertex, axis, 2);
            }
        }
    }

    public int vertexCount() {
        return vertexCount;
    }

    /** Writes one sampled XYZ point into caller-owned storage without allocation. */
    public void positionInto(int vertex, double first, double second, double[] out) {
        requireOutput(out);
        if (vertex < 0 || vertex >= vertexCount) throw new IndexOutOfBoundsException("vertex " + vertex);
        int offset = vertex * COEFFICIENTS_PER_VERTEX;
        out[0] = evaluate(first, second, coefficients[offset], coefficients[offset + 1], coefficients[offset + 2]);
        out[1] = evaluate(first, second, coefficients[offset + 3], coefficients[offset + 4], coefficients[offset + 5]);
        out[2] = evaluate(first, second, coefficients[offset + 6], coefficients[offset + 7], coefficients[offset + 8]);
    }

    /**
     * Allocation-free analytic fallback for a cache miss caused by the per-backend
     * budget. It derives the same float coefficients and uses the same ordered
     * multiply/add/cast as a cached mesh.
     */
    public static void positionInto(GeometrySpec shape, int detail, int vertex,
                                    double first, double second, double[] out) {
        requireOutput(out);
        int count = vertexCount(shape, detail);
        if (vertex < 0 || vertex >= count) throw new IndexOutOfBoundsException("vertex " + vertex);
        for (int axis = 0; axis < 3; axis++) {
            float a = coefficient(shape, detail, vertex, axis, 0);
            float b = coefficient(shape, detail, vertex, axis, 1);
            float c = coefficient(shape, detail, vertex, axis, 2);
            out[axis] = evaluate(first, second, a, b, c);
        }
    }

    /** Colored vertex count; topology and admission use the same source of truth. */
    public static int vertexCount(GeometrySpec shape, int detail) {
        int normalizedDetail = normalizedDetail(shape, detail);
        long count = BasicGeometryTopology.vertexCount(shape, normalizedDetail, false);
        if (count < 0 || count > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Unsupported parametric mesh size: " + count);
        }
        return (int) count;
    }

    static int normalizedDetail(GeometrySpec shape, int detail) {
        if (shape instanceof AnnulusGeometry) {
            int segments = detail == 0 ? 32 : detail;
            if (segments < 3 || segments > 256) {
                throw new IllegalArgumentException("Annulus segments must be in [3, 256]");
            }
            return segments;
        }
        if (shape instanceof ArcBladeGeometry || shape instanceof RingShellGeometry) return 0;
        throw new IllegalArgumentException("Unsupported parametric basic geometry: " + shape);
    }

    private static float coefficient(GeometrySpec shape, int detail, int vertex, int axis, int term) {
        double constant = coordinate(shape, detail, vertex, axis, 0.0, 0.0);
        return switch (term) {
            case 0 -> (float) (coordinate(shape, detail, vertex, axis, 1.0, 0.0) - constant);
            case 1 -> (float) (coordinate(shape, detail, vertex, axis, 0.0, 1.0) - constant);
            case 2 -> (float) constant;
            default -> throw new IllegalArgumentException("Unknown coefficient term " + term);
        };
    }

    private static double coordinate(GeometrySpec shape, int detail, int vertex, int axis,
                                     double first, double second) {
        if (shape instanceof AnnulusGeometry annulus) {
            return annulusCoordinate(annulus, normalizedDetail(annulus, detail), vertex,
                    axis, first, second);
        }
        if (shape instanceof ArcBladeGeometry arc) {
            return arcCoordinate(arc, vertex, axis, first, second);
        }
        if (shape instanceof RingShellGeometry shell) {
            return shellCoordinate(shell, vertex, axis, first, second);
        }
        throw new IllegalArgumentException("Unsupported parametric basic geometry: " + shape);
    }

    private static double annulusCoordinate(AnnulusGeometry geometry, int segments, int vertex,
                                            int axis, double inner, double outer) {
        int corner = vertex & 3;
        int segment = vertex >>> 2;
        if (segment >= segments) throw new IndexOutOfBoundsException("vertex " + vertex);
        boolean outerRing = corner < 2;
        int angleIndex = (segment + ((corner == 1 || corner == 2) ? 1 : 0)) % segments;
        double angle = Math.PI * 2.0 * angleIndex / segments;
        double radius = outerRing ? outer : inner;
        double x = radius * Math.cos(angle);
        double y = radius * Math.sin(angle);
        return annulusPlaneCoordinate(geometry.plane(), axis, x, y);
    }

    private static double arcCoordinate(ArcBladeGeometry geometry, int vertex, int axis,
                                        double radius, double width) {
        int segments = geometry.arcSegments();
        int bands = geometry.widthSegments();
        int corner = vertex & 3;
        int quad = vertex >>> 2;
        boolean solid = geometry.thickness() > 0.0;
        int segmentStride = solid ? 2 * bands + 2 : bands;
        int bodyQuads = segments * segmentStride;
        double t;
        double offset;
        double axialSign;

        if (quad < bodyQuads) {
            int segment = quad / segmentStride;
            int local = quad - segment * segmentStride;
            double t0 = (double) segment / segments;
            double t1 = (double) (segment + 1) / segments;
            if (!solid || local < 2 * bands) {
                int band;
                boolean back = false;
                if (solid) {
                    int bodyFace = local / 2;
                    band = bodyFace;
                    back = (local & 1) != 0;
                } else {
                    band = local;
                }
                int edge;
                if (!back) {
                    edge = switch (corner) {
                        case 0, 1 -> 0;
                        default -> 1;
                    };
                } else {
                    edge = switch (corner) {
                        case 0, 1 -> 1;
                        default -> 0;
                    };
                }
                boolean next = corner == 1 || corner == 2;
                t = next ? t1 : t0;
                offset = 0.5 - (band + edge) / (double) bands;
                axialSign = back ? -1.0 : 1.0;
            } else {
                int wall = local - 2 * bands;
                boolean outerWall = wall == 0;
                offset = outerWall ? 0.5 : -0.5;
                if (outerWall) {
                    t = corner < 2 ? t0 : t1;
                    axialSign = (corner == 0 || corner == 3) ? 1.0 : -1.0;
                } else {
                    t = (corner == 0 || corner == 3) ? t0 : t1;
                    axialSign = (corner == 0 || corner == 1) ? 1.0 : -1.0;
                }
            }
        } else {
            int startCaps = geometry.taperStart() == 0.0 ? 1 : 0;
            int endCaps = geometry.taperEnd() == 0.0 ? 1 : 0;
            if (geometry.arcAngleDegrees() >= 360.0 && startCaps + endCaps == 2) {
                startCaps = 0;
                endCaps = 0;
            }
            int capEnds = startCaps + endCaps;
            if (!solid || capEnds == 0) throw new IndexOutOfBoundsException("vertex " + vertex);
            int cap = quad - bodyQuads;
            int band = cap / capEnds;
            if (band >= bands) throw new IndexOutOfBoundsException("vertex " + vertex);
            int endOrdinal = cap % capEnds;
            boolean startCap = startCaps == 1 && endOrdinal == 0;
            t = startCap ? 0.0 : 1.0;
            boolean outerEdge = startCap ? (corner == 0 || corner == 3) : (corner == 0 || corner == 1);
            offset = 0.5 - (band + (outerEdge ? 0 : 1)) / (double) bands;
            axialSign = startCap
                    ? (corner == 0 || corner == 1 ? 1.0 : -1.0)
                    : (corner == 0 || corner == 3 ? 1.0 : -1.0);
        }

        double taper = GeometrySurfaceSpawnSampler.taper(geometry.taperStart(), geometry.taperEnd(), t);
        double angleDegrees = geometry.startAngleDegrees() + geometry.arcAngleDegrees() * t;
        if (t == 1.0 && geometry.arcAngleDegrees() >= 360.0) angleDegrees = geometry.startAngleDegrees();
        double angle = Math.toRadians(angleDegrees);
        double radial = radius + width * offset * taper;
        double x = radial * Math.cos(angle);
        double y = radial * Math.sin(angle);
        double z = geometry.thickness() * 0.5 * taper * axialSign;
        return arcPlaneCoordinate(geometry.plane(), axis, x, y, z);
    }

    private static double shellCoordinate(RingShellGeometry geometry, int vertex, int axis,
                                          double radius, double width) {
        int rings = geometry.ringSegments();
        int profiles = geometry.profileSegments();
        int corner = vertex & 3;
        int quad = vertex >>> 2;
        int bodyQuads = rings * profiles;
        boolean torus = geometry.topology() == RingShellTopology.TORUS;
        double theta;
        double phi;
        double widthCoefficient;
        double axial;

        if (quad < bodyQuads) {
            int ring = quad / profiles;
            int profile = quad - ring * profiles;
            int ringIndex = ring + ((torus ? corner == 1 || corner == 2 : corner == 2 || corner == 3) ? 1 : 0);
            int profileIndex = profile + ((torus ? corner == 2 || corner == 3 : corner == 1 || corner == 2) ? 1 : 0);
            theta = Math.PI * 2.0 * (ringIndex % rings) / rings;
            if (torus) {
                phi = Math.PI * 2.0 * (profileIndex % profiles) / profiles;
                widthCoefficient = 0.5 * Math.cos(phi);
                axial = geometry.height() * 0.5 * Math.sin(phi);
            } else {
                phi = Math.PI * profileIndex / profiles;
                widthCoefficient = -0.5 * Math.cos(phi);
                axial = (profileIndex == 0 || profileIndex == profiles)
                        ? 0.0 : geometry.height() * Math.sin(phi);
            }
        } else {
            int capQuads = torus || !geometry.closedBottom() ? 0 : rings;
            int capRing = quad - bodyQuads;
            if (capRing < 0 || capRing >= capQuads) throw new IndexOutOfBoundsException("vertex " + vertex);
            int ringIndex = capRing + ((corner == 2 || corner == 3) ? 1 : 0);
            theta = Math.PI * 2.0 * (ringIndex % rings) / rings;
            widthCoefficient = (corner == 0 || corner == 3) ? 0.5 : -0.5;
            axial = 0.0;
            phi = 0.0;
        }

        double radial = radius + width * widthCoefficient;
        double x = radial * Math.cos(theta);
        double y = radial * Math.sin(theta);
        return arcPlaneCoordinate(geometry.plane(), axis, x, y, axial);
    }

    private static double annulusPlaneCoordinate(GeometryPlane plane, int axis, double x, double y) {
        return switch (plane) {
            case XY -> axis == 0 ? x : axis == 1 ? y : 0.0;
            case XZ -> axis == 0 ? x : axis == 1 ? 0.0 : y;
            case YZ -> axis == 0 ? 0.0 : axis == 1 ? x : y;
        };
    }

    /** Arc and shell plane mapping, matching Core's in-plane and axial axes. */
    private static double arcPlaneCoordinate(GeometryPlane plane, int axis,
                                             double x, double y, double axial) {
        return switch (plane) {
            case XY -> axis == 0 ? x : axis == 1 ? y : axial;
            case XZ -> axis == 0 ? x : axis == 1 ? axial : -y;
            case YZ -> axis == 0 ? axial : axis == 1 ? x : y;
        };
    }

    private static double evaluate(double first, double second, float a, float b, float c) {
        return (float) (first * a + second * b + c);
    }

    private static void requireOutput(double[] out) {
        if (out == null || out.length < 3) throw new IllegalArgumentException("Three output values are required");
    }
}
