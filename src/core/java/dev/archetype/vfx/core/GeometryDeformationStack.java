package dev.archetype.vfx.core;

import java.util.List;
import java.util.Objects;

import static dev.archetype.vfx.core.Model.Vec3;

/**
 * Ordered, renderer-independent deformation for triangle-mesh vertex data.
 * Operations are applied in list order. Normals are transformed by each operation's
 * inverse-transpose Jacobian, rather than by reusing its position transform.
 *
 * <p>Use {@link #deformMeshInto} with a reusable {@link Workspace} for packed xyz mesh
 * data. That path allocates no memory while deforming. The caller owns all buffers and
 * must not share a workspace between concurrent calls.</p>
 */
public final class GeometryDeformationStack {
    public static final int MAX_OPERATIONS = 16;
    private static final double TAU = Math.PI * 2.0;
    private static final double NORMAL_EPSILON = 1.0e-20;
    private static final double FOLDOVER_EPSILON = 1.0e-8;

    public sealed interface Operation permits Scale, Twist, Bend, Ripple, Pulse {}

    /** Positive, axis-aligned scale about a local pivot. */
    public record Scale(Vec3 pivot, Vec3 factors) implements Operation {
        public Scale {
            Objects.requireNonNull(pivot, "pivot");
            Objects.requireNonNull(factors, "factors");
            if (!positiveScale(factors.x()) || !positiveScale(factors.y()) || !positiveScale(factors.z()))
                throw new IllegalArgumentException("Scale factors must be finite and within (1e-6, 1e6]");
        }
        private static boolean positiveScale(double value) {
            return Double.isFinite(value) && value > 1.0e-6 && value <= 1.0e6;
        }
    }

    /**
     * Twists the cross section around an arbitrary axis. Spatial rate is radians per
     * local unit; phase rate is radians per second. Twist preserves cross-section area.
     */
    public record Twist(Vec3 axis, Vec3 pivot, double radiansPerUnit,
                        double phaseRadians, double phaseRadiansPerSecond) implements Operation {
        public Twist {
            axis = unit(axis, "twist axis");
            Objects.requireNonNull(pivot, "pivot");
            finiteBounded(radiansPerUnit, 1.0e4, "twist radiansPerUnit");
            finiteBounded(phaseRadians, 1.0e12, "twist phaseRadians");
            finiteBounded(phaseRadiansPerSecond, 1.0e6, "twist phaseRadiansPerSecond");
        }
        public Twist(Vec3 axis, Vec3 pivot, double radiansPerUnit) {
            this(axis, pivot, radiansPerUnit, 0.0, 0.0);
        }
    }

    /**
     * Bends an axis into a circular arc. The bend direction is projected perpendicular
     * to the axis at construction. Points for which 1 - curvature * side <= 0 are
     * rejected: that region has folded over and has no valid surface normal.
     */
    public record Bend(Vec3 axis, Vec3 direction, Vec3 pivot, double curvature) implements Operation {
        public Bend {
            axis = unit(axis, "bend axis");
            Objects.requireNonNull(direction, "bend direction");
            Objects.requireNonNull(pivot, "pivot");
            direction = perpendicularUnit(axis, direction);
            finiteBounded(curvature, 1.0e3, "bend curvature");
        }
    }

    /**
     * A sinusoidal displacement along an arbitrary direction. Frequency is radians per
     * local unit. The slope limit guarantees an orientation-preserving, nonsingular map.
     */
    public record Ripple(Vec3 axis, Vec3 direction, Vec3 pivot, double amplitude,
                         double frequency, double phaseRadians,
                         double phaseRadiansPerSecond) implements Operation {
        public Ripple {
            axis = unit(axis, "wave axis");
            direction = unit(direction, "wave direction");
            Objects.requireNonNull(pivot, "pivot");
            finiteBounded(amplitude, 1.0e6, "wave amplitude");
            finiteBounded(frequency, 1.0e6, "wave frequency");
            finiteBounded(phaseRadians, 1.0e12, "wave phaseRadians");
            finiteBounded(phaseRadiansPerSecond, 1.0e6, "wave phaseRadiansPerSecond");
            if (Math.abs(amplitude * frequency) > 0.95)
                throw new IllegalArgumentException("abs(amplitude * frequency) must be <= 0.95 to prevent wave foldover");
        }
        public Ripple(Vec3 axis, Vec3 direction, Vec3 pivot, double amplitude, double frequency) {
            this(axis, direction, pivot, amplitude, frequency, 0.0, 0.0);
        }
    }

    /** Uniform scale pulse about a local pivot. Absolute amplitude must be below one. */
    public record Pulse(Vec3 pivot, double amplitude, double angularFrequency,
                        double phaseRadians) implements Operation {
        public Pulse {
            Objects.requireNonNull(pivot, "pivot");
            finiteBounded(amplitude, 0.95, "pulse amplitude");
            if (!Double.isFinite(angularFrequency) || angularFrequency < 0 || angularFrequency > 1.0e6)
                throw new IllegalArgumentException("pulse angularFrequency must be within [0, 1e6]");
            finiteBounded(phaseRadians, 1.0e12, "pulse phaseRadians");
        }
        public Pulse(Vec3 pivot, double amplitude, double angularFrequency) {
            this(pivot, amplitude, angularFrequency, 0.0);
        }
    }

    private final List<Operation> operations;

    /** Mutable per-caller scratch. Allocate once and reuse; one workspace is not thread-safe. */
    public static final class Workspace {
        private final Vertex vertex = new Vertex();
        private final double[] intervals = new double[8];
    }

    public GeometryDeformationStack(List<? extends Operation> operations) {
        Objects.requireNonNull(operations, "operations");
        if (operations.size() > MAX_OPERATIONS)
            throw new IllegalArgumentException("A deformation stack may contain at most " + MAX_OPERATIONS + " operations");
        this.operations = List.copyOf(operations);
    }

    public static GeometryDeformationStack identity() {
        return new GeometryDeformationStack(List.of());
    }

    public List<Operation> operations() { return operations; }
    public boolean isIdentity() { return operations.isEmpty(); }
    public Workspace newWorkspace() { return new Workspace(); }

    /**
     * Transforms packed xyz positions and normals. Exact in-place use is supported
     * (same position arrays and same normal arrays); cross-aliasing is rejected.
     */
    public void deformMeshInto(double[] positions, double[] normals, int vertexCount, double timeSeconds,
                               double[] outPositions, double[] outNormals, Workspace workspace) {
        Objects.requireNonNull(positions, "positions");
        Objects.requireNonNull(normals, "normals");
        Objects.requireNonNull(outPositions, "outPositions");
        Objects.requireNonNull(outNormals, "outNormals");
        Objects.requireNonNull(workspace, "workspace");
        requireTime(timeSeconds);
        if (vertexCount < 0 || vertexCount > Integer.MAX_VALUE / 3)
            throw new IllegalArgumentException("Invalid vertexCount");
        int required = vertexCount * 3;
        if (positions.length < required || normals.length < required
                || outPositions.length < required || outNormals.length < required)
            throw new IllegalArgumentException("Packed position and normal buffers are shorter than vertexCount * 3");
        if (positions == normals || outPositions == outNormals
                || outPositions == normals || outNormals == positions)
            throw new IllegalArgumentException("Position and normal buffers cannot cross-alias");

        Vertex vertex = workspace.vertex;
        for (int i = 0, offset = 0; i < vertexCount; i++, offset += 3) {
            vertex.set(positions[offset], positions[offset + 1], positions[offset + 2],
                    normals[offset], normals[offset + 1], normals[offset + 2]);
            applyOperations(vertex, timeSeconds);
            outPositions[offset] = vertex.x;
            outPositions[offset + 1] = vertex.y;
            outPositions[offset + 2] = vertex.z;
            outNormals[offset] = vertex.nx;
            outNormals[offset + 1] = vertex.ny;
            outNormals[offset + 2] = vertex.nz;
        }
    }

    /** Single-vertex convenience method. The six output values are xyz position then xyz normal. */
    public void deformVertexInto(double x, double y, double z, double nx, double ny, double nz,
                                 double timeSeconds, double[] output, int offset) {
        Objects.requireNonNull(output, "output");
        if (offset < 0 || offset > output.length - 6) throw new IllegalArgumentException("Output requires six values at offset");
        requireTime(timeSeconds);
        Vertex vertex = new Vertex();
        vertex.set(x, y, z, nx, ny, nz);
        applyOperations(vertex, timeSeconds);
        output[offset] = vertex.x;
        output[offset + 1] = vertex.y;
        output[offset + 2] = vertex.z;
        output[offset + 3] = vertex.nx;
        output[offset + 4] = vertex.ny;
        output[offset + 5] = vertex.nz;
    }

    /**
     * Computes a conservative AABB through the stack. Caller supplies two distinct
     * scratch/output bounds to avoid per-frame allocation. Bounds remain incomplete
     * whenever the source bounds are incomplete.
     */
    public void deformBoundsInto(Bounds3 source, double timeSeconds, Bounds3 output, Bounds3 scratch,
                                 Workspace workspace) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(scratch, "scratch");
        Objects.requireNonNull(workspace, "workspace");
        requireTime(timeSeconds);
        if (source == output || source == scratch || output == scratch)
            throw new IllegalArgumentException("Source, output, and scratch bounds must be distinct");
        if (operations.isEmpty()) {
            output.set(source);
            return;
        }
        Bounds3 current = source;
        Bounds3 target = output;
        for (int i = 0; i < operations.size(); i++) {
            Operation operation = operations.get(i);
            includeOperationBounds(operation, current, timeSeconds, target, workspace);
            current = target;
            target = target == output ? scratch : output;
        }
        if (current != output) output.set(current);
    }

    private void applyOperations(Vertex vertex, double timeSeconds) {
        requireFiniteVertex(vertex);
        for (int i = 0; i < operations.size(); i++) {
            Operation operation = operations.get(i);
            if (operation instanceof Scale scale) applyScale(scale, vertex);
            else if (operation instanceof Twist twist) applyTwist(twist, vertex, timeSeconds);
            else if (operation instanceof Bend bend) applyBend(bend, vertex);
            else if (operation instanceof Ripple ripple) applyRipple(ripple, vertex, timeSeconds);
            else if (operation instanceof Pulse pulse) applyPulse(pulse, vertex, timeSeconds);
            requireFiniteVertex(vertex);
            normalizeNormal(vertex);
        }
        normalizeNormal(vertex);
    }

    private static void applyScale(Scale op, Vertex v) {
        Vec3 p = op.pivot(), s = op.factors();
        v.x = p.x() + s.x() * (v.x - p.x());
        v.y = p.y() + s.y() * (v.y - p.y());
        v.z = p.z() + s.z() * (v.z - p.z());
        v.nx /= s.x();
        v.ny /= s.y();
        v.nz /= s.z();
    }

    private static void applyTwist(Twist op, Vertex v, double time) {
        Vec3 a = op.axis(), p = op.pivot();
        double qx = v.x - p.x(), qy = v.y - p.y(), qz = v.z - p.z();
        double axial = qx * a.x() + qy * a.y() + qz * a.z();
        double rx = qx - axial * a.x(), ry = qy - axial * a.y(), rz = qz - axial * a.z();
        double angle = op.radiansPerUnit() * axial + op.phaseRadians()
                + op.phaseRadiansPerSecond() * time;
        finiteAngle(angle);
        angle = Math.IEEEremainder(angle, TAU);
        double c = Math.cos(angle), s = Math.sin(angle);
        double ax = Math.abs(a.x()), ay = Math.abs(a.y()), az = Math.abs(a.z());
        double refX, refY, refZ;
        if (ax <= ay && ax <= az) { refX = 1; refY = 0; refZ = 0; }
        else if (ay <= az) { refX = 0; refY = 1; refZ = 0; }
        else { refX = 0; refY = 0; refZ = 1; }
        double projection = refX * a.x() + refY * a.y() + refZ * a.z();
        double bx = refX - projection * a.x(), by = refY - projection * a.y(), bz = refZ - projection * a.z();
        double basisLength = Math.hypot(Math.hypot(bx, by), bz);
        bx /= basisLength; by /= basisLength; bz /= basisLength;
        double cx = a.y() * bz - a.z() * by;
        double cy = a.z() * bx - a.x() * bz;
        double cz = a.x() * by - a.y() * bx;
        double b = rx * bx + ry * by + rz * bz;
        double side = rx * cx + ry * cy + rz * cz;
        double bPrimeX = c * bx + s * cx, bPrimeY = c * by + s * cy, bPrimeZ = c * bz + s * cz;
        double cPrimeX = -s * bx + c * cx, cPrimeY = -s * by + c * cy, cPrimeZ = -s * bz + c * cz;
        double normalAxial = v.nx * a.x() + v.ny * a.y() + v.nz * a.z();
        double normalB = v.nx * bx + v.ny * by + v.nz * bz;
        double normalC = v.nx * cx + v.ny * cy + v.nz * cz;
        double normalAxialOut = normalAxial + op.radiansPerUnit() * (side * normalB - b * normalC);
        v.x = p.x() + axial * a.x() + b * bPrimeX + side * cPrimeX;
        v.y = p.y() + axial * a.y() + b * bPrimeY + side * cPrimeY;
        v.z = p.z() + axial * a.z() + b * bPrimeZ + side * cPrimeZ;
        v.nx = normalAxialOut * a.x() + normalB * bPrimeX + normalC * cPrimeX;
        v.ny = normalAxialOut * a.y() + normalB * bPrimeY + normalC * cPrimeY;
        v.nz = normalAxialOut * a.z() + normalB * bPrimeZ + normalC * cPrimeZ;
    }

    private static void applyBend(Bend op, Vertex v) {
        Vec3 a = op.axis(), bAxis = op.direction(), p = op.pivot();
        double cx = a.y() * bAxis.z() - a.z() * bAxis.y();
        double cy = a.z() * bAxis.x() - a.x() * bAxis.z();
        double cz = a.x() * bAxis.y() - a.y() * bAxis.x();
        double qx = v.x - p.x(), qy = v.y - p.y(), qz = v.z - p.z();
        double axial = qx * a.x() + qy * a.y() + qz * a.z();
        double side = qx * bAxis.x() + qy * bAxis.y() + qz * bAxis.z();
        double depth = qx * cx + qy * cy + qz * cz;
        double curvature = op.curvature();
        double theta = curvature * axial;
        finiteAngle(theta);
        double sin = Math.sin(theta), cos = Math.cos(theta);
        double jacobianAxial = 1.0 - curvature * side;
        if (!(jacobianAxial > FOLDOVER_EPSILON))
            throw new IllegalArgumentException("Bend folds over at this vertex; require 1 - curvature * side > 1e-8");
        double along = curvature == 0.0 ? axial : axial * sinc(theta) - side * sin;
        double bentSide = curvature == 0.0 ? side : oneMinusCosOverCurvature(theta, axial, curvature) + side * cos;
        double tangentX = cos * a.x() + sin * bAxis.x();
        double tangentY = cos * a.y() + sin * bAxis.y();
        double tangentZ = cos * a.z() + sin * bAxis.z();
        double normalX = -sin * a.x() + cos * bAxis.x();
        double normalY = -sin * a.y() + cos * bAxis.y();
        double normalZ = -sin * a.z() + cos * bAxis.z();
        double normalAxial = (v.nx * a.x() + v.ny * a.y() + v.nz * a.z()) / jacobianAxial;
        double normalSide = v.nx * bAxis.x() + v.ny * bAxis.y() + v.nz * bAxis.z();
        double normalDepth = v.nx * cx + v.ny * cy + v.nz * cz;
        v.x = p.x() + along * a.x() + bentSide * bAxis.x() + depth * cx;
        v.y = p.y() + along * a.y() + bentSide * bAxis.y() + depth * cy;
        v.z = p.z() + along * a.z() + bentSide * bAxis.z() + depth * cz;
        v.nx = normalAxial * tangentX + normalSide * normalX + normalDepth * cx;
        v.ny = normalAxial * tangentY + normalSide * normalY + normalDepth * cy;
        v.nz = normalAxial * tangentZ + normalSide * normalZ + normalDepth * cz;
    }

    private static void applyRipple(Ripple op, Vertex v, double time) {
        Vec3 axis = op.axis(), direction = op.direction(), pivot = op.pivot();
        double coordinate = (v.x - pivot.x()) * axis.x() + (v.y - pivot.y()) * axis.y()
                + (v.z - pivot.z()) * axis.z();
        double phase = op.frequency() * coordinate + op.phaseRadians()
                + op.phaseRadiansPerSecond() * time;
        finiteAngle(phase);
        phase = Math.IEEEremainder(phase, TAU);
        double sine = Math.sin(phase), slope = op.amplitude() * op.frequency() * Math.cos(phase);
        double displacement = op.amplitude() * sine;
        v.x += displacement * direction.x();
        v.y += displacement * direction.y();
        v.z += displacement * direction.z();
        double denominator = 1.0 + slope * axis.dot(direction);
        double normalScale = slope / denominator;
        double normalProjection = direction.x() * v.nx + direction.y() * v.ny + direction.z() * v.nz;
        v.nx -= normalScale * normalProjection * axis.x();
        v.ny -= normalScale * normalProjection * axis.y();
        v.nz -= normalScale * normalProjection * axis.z();
    }

    private static void applyPulse(Pulse op, Vertex v, double time) {
        double phase = op.angularFrequency() * time + op.phaseRadians();
        finiteAngle(phase);
        double scale = 1.0 + op.amplitude() * Math.sin(Math.IEEEremainder(phase, TAU));
        Vec3 pivot = op.pivot();
        v.x = pivot.x() + scale * (v.x - pivot.x());
        v.y = pivot.y() + scale * (v.y - pivot.y());
        v.z = pivot.z() + scale * (v.z - pivot.z());
    }

    private static void includeOperationBounds(Operation operation, Bounds3 source, double time,
                                               Bounds3 out, Workspace workspace) {
        if (operation instanceof Scale scale) includeScaleBounds(scale, source, out);
        else if (operation instanceof Twist twist) includeTwistBounds(twist, source, out);
        else if (operation instanceof Bend bend) includeBendBounds(bend, source, out, workspace);
        else if (operation instanceof Ripple ripple) includeRippleBounds(ripple, source, out);
        else if (operation instanceof Pulse pulse) includePulseBounds(pulse, source, time, out);
        if (!source.isComplete()) out.markIncomplete();
        expandBoundsOutward(out);
    }

    private static void includeScaleBounds(Scale op, Bounds3 source, Bounds3 out) {
        out.clear();
        if (source.isEmpty()) return;
        Vec3 p = op.pivot(), s = op.factors();
        for (int mask = 0; mask < 8; mask++) {
            double x = (mask & 1) == 0 ? source.minX : source.maxX;
            double y = (mask & 2) == 0 ? source.minY : source.maxY;
            double z = (mask & 4) == 0 ? source.minZ : source.maxZ;
            out.include(p.x() + s.x() * (x - p.x()), p.y() + s.y() * (y - p.y()), p.z() + s.z() * (z - p.z()));
        }
    }

    private static void includeTwistBounds(Twist op, Bounds3 source, Bounds3 out) {
        out.clear();
        if (source.isEmpty()) return;
        Vec3 a = op.axis(), p = op.pivot();
        double minAxial = Double.POSITIVE_INFINITY, maxAxial = Double.NEGATIVE_INFINITY, maxRadialSquared = 0;
        for (int mask = 0; mask < 8; mask++) {
            double qx = ((mask & 1) == 0 ? source.minX : source.maxX) - p.x();
            double qy = ((mask & 2) == 0 ? source.minY : source.maxY) - p.y();
            double qz = ((mask & 4) == 0 ? source.minZ : source.maxZ) - p.z();
            double axial = qx * a.x() + qy * a.y() + qz * a.z();
            minAxial = Math.min(minAxial, axial);
            maxAxial = Math.max(maxAxial, axial);
            double rx = qx - axial * a.x(), ry = qy - axial * a.y(), rz = qz - axial * a.z();
            maxRadialSquared = Math.max(maxRadialSquared, rx * rx + ry * ry + rz * rz);
        }
        double radius = Math.sqrt(maxRadialSquared);
        for (int i = 0; i < 3; i++) {
            double axis = coordinate(a, i), pivot = coordinate(p, i);
            double lo = pivot + Math.min(minAxial * axis, maxAxial * axis);
            double hi = pivot + Math.max(minAxial * axis, maxAxial * axis);
            double radialExtent = radius * Math.sqrt(Math.max(0.0, 1.0 - axis * axis));
            setAxisBounds(out, i, lo - radialExtent, hi + radialExtent);
        }
    }

    private static void includeRippleBounds(Ripple op, Bounds3 source, Bounds3 out) {
        out.clear();
        if (source.isEmpty()) return;
        Vec3 d = op.direction();
        out.include(source.minX - Math.abs(op.amplitude() * d.x()),
                source.minY - Math.abs(op.amplitude() * d.y()), source.minZ - Math.abs(op.amplitude() * d.z()));
        out.include(source.maxX + Math.abs(op.amplitude() * d.x()),
                source.maxY + Math.abs(op.amplitude() * d.y()), source.maxZ + Math.abs(op.amplitude() * d.z()));
    }

    private static void includePulseBounds(Pulse op, Bounds3 source, double time, Bounds3 out) {
        double phase = op.angularFrequency() * time + op.phaseRadians();
        finiteAngle(phase);
        double scale = 1.0 + op.amplitude() * Math.sin(Math.IEEEremainder(phase, TAU));
        includeUniformScaleBounds(op.pivot(), scale, source, out);
    }

    private static void includeUniformScaleBounds(Vec3 pivot, double scale, Bounds3 source, Bounds3 out) {
        out.clear();
        if (source.isEmpty()) return;
        for (int mask = 0; mask < 8; mask++) {
            double x = (mask & 1) == 0 ? source.minX : source.maxX;
            double y = (mask & 2) == 0 ? source.minY : source.maxY;
            double z = (mask & 4) == 0 ? source.minZ : source.maxZ;
            out.include(pivot.x() + scale * (x - pivot.x()), pivot.y() + scale * (y - pivot.y()),
                    pivot.z() + scale * (z - pivot.z()));
        }
    }

    private static void includeBendBounds(Bend op, Bounds3 source, Bounds3 out, Workspace workspace) {
        out.clear();
        if (source.isEmpty()) return;
        double curvature = op.curvature();
        if (curvature == 0.0) {
            out.set(source);
            return;
        }
        Vec3 a = op.axis(), b = op.direction(), p = op.pivot();
        double cx = a.y() * b.z() - a.z() * b.y();
        double cy = a.z() * b.x() - a.x() * b.z();
        double cz = a.x() * b.y() - a.y() * b.x();
        double minA = Double.POSITIVE_INFINITY, maxA = Double.NEGATIVE_INFINITY;
        double minB = Double.POSITIVE_INFINITY, maxB = Double.NEGATIVE_INFINITY;
        double minC = Double.POSITIVE_INFINITY, maxC = Double.NEGATIVE_INFINITY;
        for (int mask = 0; mask < 8; mask++) {
            double qx = ((mask & 1) == 0 ? source.minX : source.maxX) - p.x();
            double qy = ((mask & 2) == 0 ? source.minY : source.maxY) - p.y();
            double qz = ((mask & 4) == 0 ? source.minZ : source.maxZ) - p.z();
            double va = qx * a.x() + qy * a.y() + qz * a.z();
            double vb = qx * b.x() + qy * b.y() + qz * b.z();
            double vc = qx * cx + qy * cy + qz * cz;
            minA = Math.min(minA, va); maxA = Math.max(maxA, va);
            minB = Math.min(minB, vb); maxB = Math.max(maxB, vb);
            minC = Math.min(minC, vc); maxC = Math.max(maxC, vc);
        }
        double maxAbsA = Math.max(Math.abs(minA), Math.abs(maxA));
        double maxAbsB = Math.max(Math.abs(minB), Math.abs(maxB));
        double maxTheta = Math.abs(curvature) * maxAbsA;
        if (Double.isFinite(maxTheta) && maxTheta < 1.0e-3) {
            double absCurvature = Math.abs(curvature);
            double deltaA = absCurvature * absCurvature * maxAbsA * maxAbsA * maxAbsA / 6.0
                    + maxAbsB * Math.abs(curvature) * maxAbsA;
            double deltaB = absCurvature * maxAbsA * maxAbsA / 2.0
                    + maxAbsB * maxTheta * maxTheta / 2.0;
            double padding = deltaA + deltaB + 1.0e-12;
            out.include(source.minX - padding, source.minY - padding, source.minZ - padding);
            out.include(source.maxX + padding, source.maxY + padding, source.maxZ + padding);
            return;
        }

        double theta0 = curvature * minA, theta1 = curvature * maxA;
        double thetaMin = Math.min(theta0, theta1), thetaMax = Math.max(theta0, theta1);
        double[] intervals = workspace.intervals;
        trigRange(thetaMin, thetaMax, false, intervals, 0);
        trigRange(thetaMin, thetaMax, true, intervals, 2);
        double invCurvature = 1.0 / curvature;
        intervalProduct(intervals[0], intervals[1], invCurvature - maxB, invCurvature - minB, intervals, 4);
        intervalProduct(intervals[2], intervals[3], minB - invCurvature, maxB - invCurvature, intervals, 6);
        double sideMin = invCurvature + intervals[6], sideMax = invCurvature + intervals[7];
        includeOrientedIntervals(p, a, b, cx, cy, cz, intervals[4], intervals[5],
                sideMin, sideMax, minC, maxC, out);
    }

    private static void includeOrientedIntervals(Vec3 pivot, Vec3 a, Vec3 b, double cx, double cy, double cz,
                                                 double minA, double maxA, double minB, double maxB,
                                                 double minC, double maxC, Bounds3 out) {
        for (int axis = 0; axis < 3; axis++) {
            double av = coordinate(a, axis), bv = coordinate(b, axis);
            double cv = axis == 0 ? cx : axis == 1 ? cy : cz;
            double lo = coordinate(pivot, axis) + intervalMinProduct(av, minA, maxA)
                    + intervalMinProduct(bv, minB, maxB) + intervalMinProduct(cv, minC, maxC);
            double hi = coordinate(pivot, axis) + intervalMaxProduct(av, minA, maxA)
                    + intervalMaxProduct(bv, minB, maxB) + intervalMaxProduct(cv, minC, maxC);
            setAxisBounds(out, axis, lo, hi);
        }
    }

    private static void intervalProduct(double a0, double a1, double b0, double b1, double[] out, int offset) {
        double p0 = a0 * b0, p1 = a0 * b1, p2 = a1 * b0, p3 = a1 * b1;
        out[offset] = Math.min(Math.min(p0, p1), Math.min(p2, p3));
        out[offset + 1] = Math.max(Math.max(p0, p1), Math.max(p2, p3));
    }

    private static void trigRange(double lo, double hi, boolean cosine, double[] out, int destination) {
        if (!Double.isFinite(lo) || !Double.isFinite(hi) || hi - lo >= TAU
                || Math.max(Math.abs(lo), Math.abs(hi)) > 1.0e12) {
            out[destination] = -1.0;
            out[destination + 1] = 1.0;
            return;
        }
        double phaseOffset = cosine ? Math.PI / 2.0 : 0.0;
        double left = Math.sin(lo + phaseOffset), right = Math.sin(hi + phaseOffset);
        out[destination] = Math.min(left, right);
        out[destination + 1] = Math.max(left, right);
        if (containsCritical(lo, hi, Math.PI / 2.0 - phaseOffset)) out[destination + 1] = 1.0;
        if (containsCritical(lo, hi, -Math.PI / 2.0 - phaseOffset)) out[destination] = -1.0;
    }

    private static boolean containsCritical(double lo, double hi, double base) {
        double k = Math.ceil((lo - base) / TAU);
        double critical = base + k * TAU;
        return critical >= lo - 1.0e-12 && critical <= hi + 1.0e-12;
    }

    private static double intervalMinProduct(double factor, double lo, double hi) {
        return factor >= 0 ? factor * lo : factor * hi;
    }
    private static double intervalMaxProduct(double factor, double lo, double hi) {
        return factor >= 0 ? factor * hi : factor * lo;
    }

    private static void setAxisBounds(Bounds3 out, int axis, double lo, double hi) {
        if (axis == 0) { out.minX = lo; out.maxX = hi; }
        else if (axis == 1) { out.minY = lo; out.maxY = hi; }
        else { out.minZ = lo; out.maxZ = hi; }
        if (!Double.isFinite(lo) || !Double.isFinite(hi)) out.markIncomplete();
    }

    private static void expandBoundsOutward(Bounds3 bounds) {
        if (bounds.isEmpty()) return;
        double magnitude = Math.max(Math.max(Math.abs(bounds.minX), Math.abs(bounds.maxX)),
                Math.max(Math.max(Math.abs(bounds.minY), Math.abs(bounds.maxY)),
                        Math.max(Math.abs(bounds.minZ), Math.abs(bounds.maxZ))));
        double padding = Math.max(1.0e-12, Math.ulp(magnitude) * 32.0);
        bounds.minX = Math.nextDown(bounds.minX - padding);
        bounds.minY = Math.nextDown(bounds.minY - padding);
        bounds.minZ = Math.nextDown(bounds.minZ - padding);
        bounds.maxX = Math.nextUp(bounds.maxX + padding);
        bounds.maxY = Math.nextUp(bounds.maxY + padding);
        bounds.maxZ = Math.nextUp(bounds.maxZ + padding);
        if (!Double.isFinite(bounds.minX) || !Double.isFinite(bounds.minY) || !Double.isFinite(bounds.minZ)
                || !Double.isFinite(bounds.maxX) || !Double.isFinite(bounds.maxY) || !Double.isFinite(bounds.maxZ))
            bounds.markIncomplete();
    }

    private static double coordinate(Vec3 vector, int axis) {
        return axis == 0 ? vector.x() : axis == 1 ? vector.y() : vector.z();
    }

    private static double sinc(double value) {
        double absolute = Math.abs(value);
        if (absolute < 1.0e-4) {
            double square = value * value;
            return 1.0 - square / 6.0 + square * square / 120.0;
        }
        return Math.sin(value) / value;
    }

    private static double oneMinusCosOverCurvature(double theta, double axial, double curvature) {
        if (Math.abs(theta) < 1.0e-4) {
            double square = theta * theta;
            return curvature * axial * axial * (0.5 - square / 24.0 + square * square / 720.0);
        }
        double halfSine = Math.sin(theta * 0.5);
        return 2.0 * halfSine * halfSine / curvature;
    }

    private static Vec3 unit(Vec3 value, String name) {
        Objects.requireNonNull(value, name);
        double length = Math.hypot(Math.hypot(value.x(), value.y()), value.z());
        if (!(length > 1.0e-12) || !Double.isFinite(length))
            throw new IllegalArgumentException(name + " must be a finite nonzero vector");
        return new Vec3(value.x() / length, value.y() / length, value.z() / length);
    }

    private static Vec3 perpendicularUnit(Vec3 axis, Vec3 direction) {
        double projection = axis.dot(direction);
        Vec3 perpendicular = new Vec3(direction.x() - projection * axis.x(),
                direction.y() - projection * axis.y(), direction.z() - projection * axis.z());
        return unit(perpendicular, "bend direction perpendicular to axis");
    }

    private static void normalizeNormal(Vertex v) {
        double length = Math.hypot(Math.hypot(v.nx, v.ny), v.nz);
        if (!Double.isFinite(length)) throw new IllegalArgumentException("Deformation produced a non-finite normal");
        if (length <= NORMAL_EPSILON) {
            v.nx = v.ny = v.nz = 0.0;
        } else {
            v.nx /= length;
            v.ny /= length;
            v.nz /= length;
        }
    }

    private static void requireFiniteVertex(Vertex v) {
        if (!Double.isFinite(v.x) || !Double.isFinite(v.y) || !Double.isFinite(v.z)
                || !Double.isFinite(v.nx) || !Double.isFinite(v.ny) || !Double.isFinite(v.nz))
            throw new IllegalArgumentException("Vertex position and normal values must be finite");
    }

    private static void finiteBounded(double value, double maxAbs, String name) {
        if (!Double.isFinite(value) || Math.abs(value) > maxAbs)
            throw new IllegalArgumentException(name + " must be finite and within [-" + maxAbs + ", " + maxAbs + "]");
    }

    private static void finiteAngle(double angle) {
        if (!Double.isFinite(angle)) throw new IllegalArgumentException("Deformation phase overflowed");
    }

    private static void requireTime(double time) {
        if (!Double.isFinite(time)) throw new IllegalArgumentException("timeSeconds must be finite");
    }

    private static final class Vertex {
        double x, y, z, nx, ny, nz;
        void set(double x, double y, double z, double nx, double ny, double nz) {
            this.x = x; this.y = y; this.z = z; this.nx = nx; this.ny = ny; this.nz = nz;
        }
    }
}
