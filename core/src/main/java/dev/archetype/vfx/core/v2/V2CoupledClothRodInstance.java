package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.AerodynamicShockwaveSolver;
import dev.archetype.vfx.core.SpatialRiftSolver;
import dev.archetype.vfx.core.v2.collision.BallisticPunctureCutter;
import dev.archetype.vfx.core.v2.collision.SweptBladeCutter;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import dev.archetype.vfx.core.v2.physics.V2SoftBodyCoupler;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Unified High-Level Runtime Lifecycle Coordinator for Coupled Cloth and Rod Systems.
 * Encapsulates dynamic cloth (HalfEdgeMesh + DynamicXpbdCloth), branching Cosserat rod
 * (BranchingCosseratRod), bilateral XPBD coupling, unified substep scheduling,
 * real-time blade/puncture cutting, and GPU render buffers.
 *
 * <p>Ensures consistent single-pass topological updates, collision resolution,
 * and zero heap allocations during steady-state simulation ticks.</p>
 */
public final class V2CoupledClothRodInstance {
    public final V2ClothInstance cloth;
    public final V2RodInstance rod;
    public final V2SoftBodyCoupler coupler;

    public V2CoupledClothRodInstance(V2ClothInstance cloth, V2RodInstance rod) {
        this.cloth = cloth;
        this.rod = rod;
        this.coupler = new V2SoftBodyCoupler(cloth.solver, rod.rod);
    }

    /**
     * Attaches a cloth vertex to a rod node with a target rest distance and compliance.
     */
    public int attach(int vCloth, int nRod, double restDist, double comp) {
        return coupler.attach(vCloth, nRod, restDist, comp);
    }

    /**
     * Automatically welds a cloth vertex to a rod node at its current distance.
     */
    public int weld(int vCloth, int nRod) {
        return coupler.weld(vCloth, nRod);
    }

    /**
     * Adds a continuous collider affecting both cloth and rod geometry.
     */
    public void addCollider(V2ContinuousCollider collider) {
        cloth.addCollider(collider);
        rod.addCollider(collider);
    }

    /**
     * Adds a continuous collider affecting only cloth geometry.
     */
    public void addClothCollider(V2ContinuousCollider collider) {
        cloth.addCollider(collider);
    }

    /**
     * Adds a continuous collider affecting only rod geometry.
     */
    public void addRodCollider(V2ContinuousCollider collider) {
        rod.addCollider(collider);
    }

    /**
     * Slices the cloth mesh with a swept blade in real-time.
     */
    public int sliceCloth(SweptBladeCutter blade) {
        return cloth.slice(blade);
    }

    /**
     * Slices the rod structure with a swept blade in real-time.
     */
    public int sliceRod(SweptBladeCutter blade) {
        return rod.slice(blade);
    }

    /**
     * Slices both cloth and rod with a swept blade in a single pass.
     */
    public int slice(SweptBladeCutter blade) {
        int cCuts = cloth.slice(blade);
        int rCuts = rod.slice(blade);
        return cCuts + rCuts;
    }

    /**
     * Slices both cloth mesh and rod segments along the opening aperture of a spatial rift.
     * Sweeps blade quads between adjacent sample points on the rift ribbon mesh.
     * Zero steady-state heap allocations.
     *
     * @param rift Active spatial rift solver
     * @return Total number of cuts produced across cloth and rod
     */
    public int sliceWithRift(SpatialRiftSolver rift) {
        int cCuts = cloth.sliceWithRift(rift);
        int rCuts = rod.sliceWithRift(rift);
        return cCuts + rCuts;
    }

    /**
     * Applies spatial rift suction, swirl vorticity, and collapse blast forces to both cloth and rod.
     *
     * @param rift Active spatial rift solver
     * @param dt   Simulation substep or frame duration in seconds
     */
    public void applyRiftForces(SpatialRiftSolver rift, double dt) {
        coupler.applyRiftForces(rift, dt);
    }

    /**
     * Applies aerodynamic shockwave solenoidal wake air velocity to both cloth and rod with momentum entrainment.
     *
     * @param shock Active aerodynamic shockwave solver
     * @param time  Current global simulation time in seconds
     * @param dt    Simulation substep or frame duration in seconds
     */
    public void applyAerodynamicWake(AerodynamicShockwaveSolver shock, double time, double dt) {
        coupler.applyAerodynamicWake(shock, time, dt);
    }


    /**
     * Punctures the cloth with a high-speed projectile, creating a physical hole and radial tears.
     */
    public int punctureCloth(BallisticPunctureCutter projectile) {
        return cloth.puncture(projectile);
    }

    /**
     * Manually tears a specific cloth half-edge.
     */
    public boolean tearCloth(int halfEdge) {
        return cloth.tear(halfEdge);
    }

    /**
     * Manually severs a rod segment.
     */
    public boolean severRod(int segmentIndex) {
        return rod.sever(segmentIndex);
    }

    /**
     * Returns the magnitude of the last substep's average reaction force for the given coupling pair.
     */
    public double getCouplingForce(int i) {
        return coupler.getCouplingForce(i);
    }

    /**
     * Returns the X-component of the last substep's average reaction force vector.
     */
    public double getCouplingForceX(int i) {
        return coupler.getCouplingForceX(i);
    }

    /**
     * Returns the Y-component of the last substep's average reaction force vector.
     */
    public double getCouplingForceY(int i) {
        return coupler.getCouplingForceY(i);
    }

    /**
     * Returns the Z-component of the last substep's average reaction force vector.
     */
    public double getCouplingForceZ(int i) {
        return coupler.getCouplingForceZ(i);
    }

    /**
     * Advances the coupled multi-body simulation by dt seconds with unified substep scheduling
     * and refreshes GPU render buffers for both cloth and rod geometry.
     */
    public void step(double dt) {
        if (dt <= 0.0 || !Double.isFinite(dt)) return;
        int steps = Math.max(1, (int) Math.ceil(dt * 60.0));
        step(dt, steps);
    }

    /**
     * Advances the coupled multi-body simulation by dt seconds with an explicit substep count
     * and refreshes GPU render buffers for both cloth and rod geometry.
     */
    public void step(double dt, int substeps) {
        if (dt <= 0.0 || !Double.isFinite(dt) || substeps <= 0) return;

        // 1. Prepare and rebuild cloth constraints if topology changed
        cloth.rebuildConstraintsIfNeeded();

        // 2. Advance coupled physics with unified substep scheduling
        coupler.step(dt, substeps);

        // 3. Synchronize GPU render buffers for both cloth and rod geometry
        cloth.updateRenderBuffer();
        rod.updateRenderBuffer();
    }

    public FloatBuffer getClothVertexBuffer() {
        return cloth.getVertexBuffer();
    }

    public IntBuffer getClothIndexBuffer() {
        return cloth.getIndexBuffer();
    }

    public int getClothIndexCount() {
        return cloth.getIndexCount();
    }

    public int getClothActiveVertexCount() {
        return cloth.getActiveVertexCount();
    }

    public int getClothActiveTriangleCount() {
        return cloth.getActiveTriangleCount();
    }

    public FloatBuffer getRodVertexBuffer() {
        return rod.getVertexBuffer();
    }

    public IntBuffer getRodIndexBuffer() {
        return rod.getIndexBuffer();
    }

    public int getRodIndexCount() {
        return rod.getIndexCount();
    }

    public int getRodActiveVertexCount() {
        return rod.getActiveVertexCount();
    }

    public int getRodActiveTriangleCount() {
        return rod.getActiveTriangleCount();
    }

    public int copyClothUnindexedVertices(float[] destination) {
        return cloth.copyUnindexedVertices(destination);
    }

    public int copyRodUnindexedVertices(float[] destination) {
        return rod.copyUnindexedVertices(destination);
    }
}
