package dev.archetype.vfx.core.compute;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Standard GPU Shader Storage Buffer Object (SSBO) layout for XPBD cloth simulation.
 * <p>
 * Layout is 100% compatible with GLSL {@code std430}:
 * <ul>
 *   <li><b>Binding 0 (Positions):</b> {@code vec4 pos[N]} (x, y, z, padding) -> 16 bytes/vertex.</li>
 *   <li><b>Binding 1 (Previous Positions):</b> {@code vec4 prevPos[N]} (x, y, z, padding) -> 16 bytes/vertex.</li>
 *   <li><b>Binding 2 (Kinematics & InvMass):</b> {@code vec4 kinematics[N]} (invMass, velX, velY, velZ) -> 16 bytes/vertex.</li>
 *   <li><b>Binding 3 (Distance Constraints):</b> {@code struct DistanceConstraint { ivec4 indices; vec4 params; }} -> 32 bytes/constraint.</li>
 *   <li><b>Binding 4 (Bending Constraints):</b> {@code struct BendingConstraint { ivec4 indices; vec4 params; }} -> 32 bytes/constraint.</li>
 * </ul>
 * Reusable direct native buffers provide zero-heap steady-state simulation transfers.
 */
public final class ClothComputeLayout {

    public static final int BYTES_PER_VERTEX_POS = 16;
    public static final int BYTES_PER_VERTEX_KINEMATICS = 16;
    public static final int BYTES_PER_DISTANCE_CONSTRAINT = 32;
    public static final int BYTES_PER_BENDING_CONSTRAINT = 32;

    public int vertexCount;
    public int distanceConstraintCount;
    public int bendingConstraintCount;
    /** XPBD projection iterations per substep. */
    public int solverIterations = 8;
    private ClothComputeLayout dispatchLayout;

    public ByteBuffer positionBuffer;
    public ByteBuffer prevPositionBuffer;
    public ByteBuffer kinematicsBuffer;
    public ByteBuffer distanceConstraintsBuffer;
    public ByteBuffer bendingConstraintsBuffer;

    public FloatBuffer positionFloatView;
    public FloatBuffer prevPositionFloatView;
    public FloatBuffer kinematicsFloatView;
    public IntBuffer distanceConstraintsIntView;
    public FloatBuffer distanceConstraintsFloatView;
    public IntBuffer bendingConstraintsIntView;
    public FloatBuffer bendingConstraintsFloatView;

    private int vertexCapacity = 0;
    private int distanceConstraintCapacity = 0;
    private int bendingConstraintCapacity = 0;

    public ClothComputeLayout() {
        this(256, 512, 512);
    }

    public ClothComputeLayout(int initialVertices, int initialDistConstraints, int initialBendConstraints) {
        ensureCapacity(initialVertices, initialDistConstraints, initialBendConstraints);
    }

    public void ensureCapacity(int reqVertices, int reqDistConstraints, int reqBendConstraints) {
        if (vertexCapacity < reqVertices || positionBuffer == null) {
            vertexCapacity = Math.max(vertexCapacity * 2, reqVertices + 64);
            int posBytes = vertexCapacity * BYTES_PER_VERTEX_POS;
            int kinBytes = vertexCapacity * BYTES_PER_VERTEX_KINEMATICS;

            positionBuffer = ComputeBufferLayout.allocateDirectBuffer(posBytes);
            positionFloatView = positionBuffer.asFloatBuffer();

            prevPositionBuffer = ComputeBufferLayout.allocateDirectBuffer(posBytes);
            prevPositionFloatView = prevPositionBuffer.asFloatBuffer();

            kinematicsBuffer = ComputeBufferLayout.allocateDirectBuffer(kinBytes);
            kinematicsFloatView = kinematicsBuffer.asFloatBuffer();
        }

        if (distanceConstraintCapacity < reqDistConstraints || distanceConstraintsBuffer == null) {
            distanceConstraintCapacity = Math.max(distanceConstraintCapacity * 2, reqDistConstraints + 64);
            int distBytes = distanceConstraintCapacity * BYTES_PER_DISTANCE_CONSTRAINT;
            distanceConstraintsBuffer = ComputeBufferLayout.allocateDirectBuffer(distBytes);
            distanceConstraintsIntView = distanceConstraintsBuffer.asIntBuffer();
            distanceConstraintsFloatView = distanceConstraintsBuffer.asFloatBuffer();
        }

        if (bendingConstraintCapacity < reqBendConstraints || bendingConstraintsBuffer == null) {
            bendingConstraintCapacity = Math.max(bendingConstraintCapacity * 2, reqBendConstraints + 64);
            int bendBytes = bendingConstraintCapacity * BYTES_PER_BENDING_CONSTRAINT;
            bendingConstraintsBuffer = ComputeBufferLayout.allocateDirectBuffer(bendBytes);
            bendingConstraintsIntView = bendingConstraintsBuffer.asIntBuffer();
            bendingConstraintsFloatView = bendingConstraintsBuffer.asFloatBuffer();
        }
    }

    ClothComputeLayout stageDispatch() {
        if (dispatchLayout == null) dispatchLayout = new ClothComputeLayout(vertexCount, distanceConstraintCount, bendingConstraintCount);
        dispatchLayout.ensureCapacity(vertexCount, distanceConstraintCount, bendingConstraintCount);
        dispatchLayout.vertexCount = vertexCount;
        dispatchLayout.distanceConstraintCount = distanceConstraintCount;
        dispatchLayout.bendingConstraintCount = bendingConstraintCount;
        dispatchLayout.solverIterations = solverIterations;
        dispatchLayout.copyStateFrom(this);
        return dispatchLayout;
    }

    void commitDispatch(ClothComputeLayout result) {
        if (result.vertexCount != vertexCount || result.distanceConstraintCount != distanceConstraintCount
                || result.bendingConstraintCount != bendingConstraintCount || result.solverIterations != solverIterations) {
            throw new IllegalArgumentException("Compute backend changed cloth topology/configuration");
        }
        copyStateFrom(result);
    }

    private void copyStateFrom(ClothComputeLayout source) {
        int vertices = Math.multiplyExact(vertexCount, BYTES_PER_VERTEX_POS);
        int distances = Math.multiplyExact(distanceConstraintCount, BYTES_PER_DISTANCE_CONSTRAINT);
        int bends = Math.multiplyExact(bendingConstraintCount, BYTES_PER_BENDING_CONSTRAINT);
        // Validate every range before committing any part of the state.
        ComputeBufferLayout.checkCopy(source.positionBuffer, positionBuffer, vertices);
        ComputeBufferLayout.checkCopy(source.prevPositionBuffer, prevPositionBuffer, vertices);
        ComputeBufferLayout.checkCopy(source.kinematicsBuffer, kinematicsBuffer, vertices);
        ComputeBufferLayout.checkCopy(source.distanceConstraintsBuffer, distanceConstraintsBuffer, distances);
        ComputeBufferLayout.checkCopy(source.bendingConstraintsBuffer, bendingConstraintsBuffer, bends);
        ComputeBufferLayout.copy(source.positionBuffer, positionBuffer, vertices);
        ComputeBufferLayout.copy(source.prevPositionBuffer, prevPositionBuffer, vertices);
        ComputeBufferLayout.copy(source.kinematicsBuffer, kinematicsBuffer, vertices);
        ComputeBufferLayout.copy(source.distanceConstraintsBuffer, distanceConstraintsBuffer, distances);
        ComputeBufferLayout.copy(source.bendingConstraintsBuffer, bendingConstraintsBuffer, bends);
        positionFloatView.clear(); prevPositionFloatView.clear(); kinematicsFloatView.clear();
        distanceConstraintsIntView.clear(); distanceConstraintsFloatView.clear();
        bendingConstraintsIntView.clear(); bendingConstraintsFloatView.clear();
    }

    /**
     * Packs cloth vertex SoA arrays into std430 SSBO buffers.
     */
    public void packVertices(double[] posX, double[] posY, double[] posZ,
                             double[] prevX, double[] prevY, double[] prevZ,
                             double[] velX, double[] velY, double[] velZ,
                             double[] invMass, int count) {
        ensureCapacity(count, distanceConstraintCount, bendingConstraintCount);
        this.vertexCount = count;

        positionFloatView.clear();
        prevPositionFloatView.clear();
        kinematicsFloatView.clear();

        for (int i = 0; i < count; i++) {
            positionFloatView.put((float) posX[i]).put((float) posY[i]).put((float) posZ[i]).put(0.0f);
            prevPositionFloatView.put((float) prevX[i]).put((float) prevY[i]).put((float) prevZ[i]).put(0.0f);
            kinematicsFloatView.put((float) invMass[i]).put((float) velX[i]).put((float) velY[i]).put((float) velZ[i]);
        }

        positionBuffer.position(0).limit(count * BYTES_PER_VERTEX_POS);
        prevPositionBuffer.position(0).limit(count * BYTES_PER_VERTEX_POS);
        kinematicsBuffer.position(0).limit(count * BYTES_PER_VERTEX_KINEMATICS);
    }

    /**
     * Packs distance constraints into std430 SSBO layout.
     */
    public void packDistanceConstraints(int[] v1, int[] v2, double[] restLengths, double compliance, int count) {
        ensureCapacity(vertexCount, count, bendingConstraintCount);
        this.distanceConstraintCount = count;

        distanceConstraintsBuffer.clear();
        for (int i = 0; i < count; i++) {
            // ivec4 indices (v1, v2, 0, 0) -> 16 bytes
            distanceConstraintsBuffer.putInt(v1[i]);
            distanceConstraintsBuffer.putInt(v2[i]);
            distanceConstraintsBuffer.putInt(0);
            distanceConstraintsBuffer.putInt(0);
            // vec4 params (restLength, compliance, lambda=0, pad) -> 16 bytes
            distanceConstraintsBuffer.putFloat((float) restLengths[i]);
            distanceConstraintsBuffer.putFloat((float) compliance);
            distanceConstraintsBuffer.putFloat(0.0f);
            distanceConstraintsBuffer.putFloat(0.0f);
        }
        distanceConstraintsBuffer.position(0).limit(count * BYTES_PER_DISTANCE_CONSTRAINT);
    }

    /**
     * Packs bending constraints into std430 SSBO layout.
     * v1/v2 are the shared edge; v3/v4 are opposite vertices. Rest angles use
     * the signed angle convention of DihedralConstraint(oppositeA, oppositeB, edgeA, edgeB).
     */
    public void packBendingConstraints(int[] v1, int[] v2, int[] v3, int[] v4,
                                       double[] restAngles, double compliance, int count) {
        ensureCapacity(vertexCount, distanceConstraintCount, count);
        this.bendingConstraintCount = count;

        bendingConstraintsBuffer.clear();
        for (int i = 0; i < count; i++) {
            // ivec4 indices (v1, v2, v3, v4) -> 16 bytes
            bendingConstraintsBuffer.putInt(v1[i]);
            bendingConstraintsBuffer.putInt(v2[i]);
            bendingConstraintsBuffer.putInt(v3[i]);
            bendingConstraintsBuffer.putInt(v4[i]);
            // vec4 params (restAngle, compliance, lambda=0, pad) -> 16 bytes
            bendingConstraintsBuffer.putFloat((float) restAngles[i]);
            bendingConstraintsBuffer.putFloat((float) compliance);
            bendingConstraintsBuffer.putFloat(0.0f);
            bendingConstraintsBuffer.putFloat(0.0f);
        }
        bendingConstraintsBuffer.position(0).limit(count * BYTES_PER_BENDING_CONSTRAINT);
    }

    /**
     * Unpacks simulated positions and velocities from SSBO buffers back into double[] arrays.
     */
    public void unpackVertices(double[] posX, double[] posY, double[] posZ,
                               double[] velX, double[] velY, double[] velZ, int count) {
        positionFloatView.position(0);
        kinematicsFloatView.position(0);

        for (int i = 0; i < count; i++) {
            posX[i] = positionFloatView.get();
            posY[i] = positionFloatView.get();
            posZ[i] = positionFloatView.get();
            positionFloatView.get(); // skip pad

            kinematicsFloatView.get(); // skip invMass
            velX[i] = kinematicsFloatView.get();
            velY[i] = kinematicsFloatView.get();
            velZ[i] = kinematicsFloatView.get();
        }
    }
}
