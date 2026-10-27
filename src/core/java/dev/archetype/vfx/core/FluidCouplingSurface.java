package dev.archetype.vfx.core;

/** Live surface view for fluid contacts; no particular solver or topology is required. */
public interface FluidCouplingSurface {
    String couplingGroup();
    double couplingThickness();
    /** Refresh caller-owned packed contact buffers from the authoritative surface. */
    void prepareCoupling();
    double[] couplingPositions();
    double[] couplingVelocities();
    int[] couplingTriangles();
    int couplingTriangleCount();
    double couplingInverseMass(int vertex);
    /** Commit contacts and refresh derived surface data. Never advance a second solver. */
    void commitCoupling();
}
