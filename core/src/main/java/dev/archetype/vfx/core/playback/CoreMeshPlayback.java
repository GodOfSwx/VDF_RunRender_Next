package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.AnalyticalCollider;
import dev.archetype.vfx.core.ClothSpec;
import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.RodSpec;
import dev.archetype.vfx.core.v2.V2ClothInstance;
import dev.archetype.vfx.core.v2.V2RodInstance;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static dev.archetype.vfx.core.validation.JsonValidation.require;

/**
 * Pure Core simulation owner for dynamic V2 meshes (cloth and tubular rods).
 * Manages physical stepping locked to an authored discrete grid (h = 1/60s),
 * component activation and phase visits, and publishes snapshots into MeshFrameBuffer.
 */
public final class CoreMeshPlayback {
    public static final double TIMESTEP = 1.0 / 60.0;
    public static final double EPSILON = 1e-9;

    private final CorePlaybackContext context;
    private final CoreComponentTiming timing;

    final String[] meshComponentIds;
    final V2ClothInstance[] clothInstances;
    final V2RodInstance[] rodInstances;
    final ClothSpec[] clothSpecs;
    final RodSpec[] rodSpecs;
    final double[] simTimes;
    final long[] phaseVisits;
    final boolean[] active;
    final double[] componentLifetimes;
    final double[] componentActivations;
    final int count;

    public CoreMeshPlayback(CorePlaybackContext context, CoreComponentTiming timing) {
        this.context = Objects.requireNonNull(context, "context");
        this.timing = Objects.requireNonNull(timing, "timing");

        var compMap = context.definition.components();
        List<String> ids = new ArrayList<>();
        for (var c : compMap.values()) {
            var geom = context.definition.geometries().get(c.geometry());
            if (geom != null && (geom.spec() instanceof Model.ClothGeometry || geom.spec() instanceof Model.RodGeometry)) {
                // Reject unsupported configurations
                if (c.emission() != null && c.emission().particleSimulation() != null) {
                    throw new CoreException("CORE_MESH_EMISSION", c.id(),
                            "Dynamic mesh components do not support particle simulations; each component owns a single mesh body");
                }
                var mat = context.definition.materials().get(c.material());
                if (mat != null && mat.spec().blend() == Model.Blend.ALPHA) {
                    throw new CoreException("CORE_VALIDATION", c.id(),
                            "Dynamic mesh components do not support ALPHA blending; use OPAQUE or ADDITIVE");
                }
                ids.add(c.id());
            }
        }

        require(ids.size() <= MeshFrameBuffer.MAX_MESH_COMPONENTS, "CORE_MESH_CAPACITY", "components",
                "Effect exceeds the maximum number of mesh components (32)");

        this.count = ids.size();
        this.meshComponentIds = ids.toArray(new String[0]);
        this.clothInstances = new V2ClothInstance[count];
        this.rodInstances = new V2RodInstance[count];
        this.clothSpecs = new ClothSpec[count];
        this.rodSpecs = new RodSpec[count];
        this.simTimes = new double[count];
        this.phaseVisits = new long[count];
        this.active = new boolean[count];
        this.componentLifetimes = new double[count];
        this.componentActivations = new double[count];

        for (int i = 0; i < count; i++) {
            String cid = meshComponentIds[i];
            var c = compMap.get(cid);
            this.componentLifetimes[i] = timing.componentLifetime(c);
            this.componentActivations[i] = c.activationSeconds();
            initializeComponent(i);
        }
    }

    /** (Re)creates the mesh body for component i from its authored spec. Used at
     *  construction and when a new phase visit re-enters a continuously active
     *  component (self-looping phases) so the body matches the fresh visit state. */
    private void initializeComponent(int i) {
        var compMap = context.definition.components();
        String cid = meshComponentIds[i];
        var c = compMap.get(cid);
        var geom = context.definition.geometries().get(c.geometry());
        if (geom.spec() instanceof Model.ClothGeometry clothGeom) {
                ClothSpec spec = clothGeom.cloth();
                int maxVerts = spec.gridWidth() * spec.gridHeight();
                int maxFaces = (spec.gridWidth() - 1) * (spec.gridHeight() - 1) * 2;
                require(maxVerts <= MeshFrameBuffer.MAX_VERTICES_PER_COMPONENT, "CORE_MESH_CAPACITY", "grid",
                        "Cloth grid vertex count exceeds admission limit (4096)");
                require(maxFaces <= MeshFrameBuffer.MAX_TRIANGLES_PER_COMPONENT, "CORE_MESH_CAPACITY", "grid",
                        "Cloth grid triangle count exceeds admission limit (8192)");

                clothSpecs[i] = spec;
                V2ClothInstance inst = new V2ClothInstance(maxVerts, maxFaces);
                inst.initGrid(spec.gridWidth(), spec.gridHeight(), spec.width(), spec.height(), spec.mass(), spec.pin());
                inst.solver.stretchCompliance = spec.stretchCompliance();
                inst.solver.shearCompliance = spec.shearCompliance();
                inst.solver.bendCompliance = spec.bendCompliance();
                inst.solver.damping = spec.damping();
                inst.solver.drag = spec.drag();
                inst.solver.lift = spec.lift();
                inst.solver.gravX = spec.acceleration().x();
                inst.solver.gravY = spec.acceleration().y();
                inst.solver.gravZ = spec.acceleration().z();
                inst.solver.iterations = spec.iterations();
                inst.solver.collisionEventBudget = spec.collisionEventBudget();

                // Apply basis transform if direction is authored
                Model.Vec3 dir = spec.direction();
                if (dir != null) {
                    double fx = dir.x(), fy = dir.y(), fz = dir.z();
                    double fLen = Math.hypot(Math.hypot(fx, fy), fz);
                    if (fLen < 1e-12) { fx = 0; fy = 0; fz = 1; } else { fx /= fLen; fy /= fLen; fz /= fLen; }
                    double ux = 0, uy = 1, uz = 0;
                    double rx = uy * fz - uz * fy;
                    double ry = uz * fx - ux * fz;
                    double rz = ux * fy - uy * fx;
                    double rLen = Math.hypot(Math.hypot(rx, ry), rz);
                    if (rLen < 1e-12) {
                        ux = Math.abs(fy) < 0.9 ? 0 : 1; uy = Math.abs(fy) < 0.9 ? 1 : 0; uz = 0;
                        rx = uy * fz; ry = -ux * fz; rz = ux * fy - uy * fx;
                        rLen = Math.hypot(Math.hypot(rx, ry), rz);
                    }
                    rx /= rLen; ry /= rLen; rz /= rLen;
                    ux = fy * rz - fz * ry;
                    uy = fz * rx - fx * rz;
                    uz = fx * ry - fy * rx;

                    for (int v = 0; v < inst.mesh.vertexCount; v++) {
                        double vx = inst.mesh.posX[v], vy = inst.mesh.posY[v], vz = inst.mesh.posZ[v];
                        double tx = vx * rx + vy * ux + vz * fx;
                        double ty = vx * ry + vy * uy + vz * fy;
                        double tz = vx * rz + vy * uz + vz * fz;
                        inst.mesh.posX[v] = inst.mesh.localX[v] = inst.mesh.prevX[v] = tx;
                        inst.mesh.posY[v] = inst.mesh.localY[v] = inst.mesh.prevY[v] = ty;
                        inst.mesh.posZ[v] = inst.mesh.localZ[v] = inst.mesh.prevZ[v] = tz;
                    }
                    inst.renderBuffer.update(inst.mesh);
                }

                // Force fields
                if (spec.forceFields() != null) {
                    inst.solver.setForceFields(spec.forceFields());
                }

                // Colliders
                if (spec.colliders() != null) {
                    for (var collider : spec.colliders()) {
                        if (collider.type() == AnalyticalCollider.Type.PLANE) {
                            inst.addCollider(dev.archetype.vfx.core.v2.collision.V2ContinuousCollider.plane(
                                    collider.point().x(), collider.point().y(), collider.point().z(),
                                    collider.normalOrEnd().x(), collider.normalOrEnd().y(), collider.normalOrEnd().z(),
                                    collider.friction(), collider.restitution()));
                        } else if (collider.type() == AnalyticalCollider.Type.SPHERE) {
                            inst.addCollider(dev.archetype.vfx.core.v2.collision.V2ContinuousCollider.sphere(
                                    collider.point().x(), collider.point().y(), collider.point().z(),
                                    collider.radius(), collider.friction(), collider.restitution()));
                        } else if (collider.type() == AnalyticalCollider.Type.CAPSULE) {
                            inst.addCollider(dev.archetype.vfx.core.v2.collision.V2ContinuousCollider.capsule(
                                    collider.point().x(), collider.point().y(), collider.point().z(),
                                    collider.normalOrEnd().x(), collider.normalOrEnd().y(), collider.normalOrEnd().z(),
                                    collider.radius(), collider.friction(), collider.restitution()));
                        }
                    }
                }

                // Soft body
                if (spec.softBody() != null) {
                    if (spec.softBody().selfCollision()) {
                        inst.solver.selfCollisionThickness = spec.softBody().thickness();
                        inst.solver.selfCollisionFriction = spec.softBody().friction();
                    }
                    // Authored tear_strain is a stretch ratio (length/rest, 0 disables);
                    // the V2 solver consumes relative strain ((dist-rest)/rest).
                    // Convert exactly once at this boundary — G1-CONTRACT §1.
                    inst.solver.tearStrain = toRelativeTearStrain(spec.softBody());
                } else {
                    inst.solver.tearStrain = 0.0;
                }

                clothInstances[i] = inst;
            } else if (geom.spec() instanceof Model.RodGeometry rodGeom) {
                RodSpec spec = rodGeom.rod();
                int nodes = spec.branchDepth() > 1 ? RodSpec.treeNodeCount(spec.branchDepth(), spec.branchFactor()) : spec.nodes();
                int maxSegs = nodes - 1;
                require(nodes * (spec.radialSegments() + 1) * 2 <= MeshFrameBuffer.MAX_VERTICES_PER_COMPONENT,
                        "CORE_MESH_CAPACITY", "nodes", "Rod vertex count exceeds admission limit (4096)");
                require(maxSegs * spec.radialSegments() * 2 <= MeshFrameBuffer.MAX_TRIANGLES_PER_COMPONENT,
                        "CORE_MESH_CAPACITY", "segments", "Rod triangle count exceeds admission limit (8192)");

                rodSpecs[i] = spec;
                V2RodInstance inst = new V2RodInstance(nodes, Math.max(1, maxSegs), spec.radialSegments());
                inst.initFromSpec(spec);
                rodInstances[i] = inst;
            }
    }

    public boolean hasMeshes() {
        return count > 0;
    }
    /**
     * Converts an authored stretch-ratio tear threshold (SoftBodySpec contract:
     * length/rest, 0 disables) into the relative strain threshold consumed by
     * V2 solvers ((dist-rest)/rest). Applied once at this boundary so low-level
     * solver APIs keep their relative-strain semantics. See G1-CONTRACT §1.
     */
    static double toRelativeTearStrain(dev.archetype.vfx.core.SoftBodySpec softBody) {
        if (softBody == null || !softBody.tearing() || softBody.tearStrain() <= 0) return 0.0;
        return softBody.tearStrain() - 1.0;
    }

    public double nextBoundary() {
        if (count == 0) return Double.POSITIVE_INFINITY;
        updateActiveStates(context.phaseState.effectTime, context.phaseState.phaseTime);
        double minNext = Double.POSITIVE_INFINITY;
        double current = context.phaseState.effectTime;
        for (int i = 0; i < count; i++) {
            if (!active[i]) continue;
            double index = Math.floor(simTimes[i] / TIMESTEP) + 1.0;
            double next = index * TIMESTEP;
            if (next <= current + CorePhaseMachine.EPSILON) next = (index + 1.0) * TIMESTEP;
            if (next < minNext) minNext = next;
        }
        return minNext;
    }

    public void updateActiveStates(double effectTime, double phaseTime) {
        long currentPhaseVisit = context.phaseState.phaseVisit;
        // A mesh component only runs while its phase actually contains it:
        // composition phases own membership; activation/lifetime then gate it
        // inside that phase (G2 lifecycle bridge contract).
        java.util.List<String> phaseComponents = context.phaseState.phase().components();
        for (int i = 0; i < count; i++) {
            boolean inPhase = phaseComponents.contains(meshComponentIds[i]);
            double lifetime = componentLifetimes[i];
            double activation = componentActivations[i];
            boolean currentlyActive = inPhase
                    && (phaseTime + CorePhaseMachine.EPSILON >= activation)
                    && (phaseTime - activation < lifetime - CorePhaseMachine.EPSILON);

            if (currentlyActive && !active[i]) {
                // Newly activated (or re-entering after an inactive gap): a new
                // phase visit must also see a fresh body — the old instance state
                // belongs to the previous visit (probe-confirmed 0.363-unit drift
                // when the gap branch only aligned the visit/simTime).
                initializeComponent(i);
                simTimes[i] = Math.floor((effectTime + CorePhaseMachine.EPSILON) / TIMESTEP) * TIMESTEP;
                phaseVisits[i] = currentPhaseVisit;
                active[i] = true;
            } else if (currentlyActive && active[i] && phaseVisits[i] != currentPhaseVisit) {
                // Self-looping phases re-enter the component without an inactive gap:
                // the effect entered a NEW visit, so the mesh must follow it —
                // fresh body state, visit bookkeeping and grid-aligned sim clock
                // (probe-confirmed bug: mesh kept the stale pre-transition visit).
                initializeComponent(i);
                simTimes[i] = Math.floor((effectTime + CorePhaseMachine.EPSILON) / TIMESTEP) * TIMESTEP;
                phaseVisits[i] = currentPhaseVisit;
            } else if (!currentlyActive && active[i]) {
                active[i] = false;
            }
        }
    }

    public void stepTo(double targetEffectTime) {
        if (count == 0) return;
        updateActiveStates(context.phaseState.effectTime, context.phaseState.phaseTime);

        for (int i = 0; i < count; i++) {
            if (!active[i]) continue;
            while (simTimes[i] + TIMESTEP <= targetEffectTime + EPSILON) {
                if (clothInstances[i] != null) {
                    clothInstances[i].solve(TIMESTEP);
                } else if (rodInstances[i] != null) {
                    rodInstances[i].solve(TIMESTEP);
                }
                simTimes[i] += TIMESTEP;
            }
        }
    }

    public void snapshotMeshInto(MeshFrameBuffer out) {
        if (out == null) return;
        out.clear();
        out.effectTime = context.phaseState.effectTime;
        if (count == 0) return;

        updateActiveStates(context.phaseState.effectTime, context.phaseState.phaseTime);

        for (int i = 0; i < count; i++) {
            if (!active[i]) continue;
            String cid = meshComponentIds[i];
            if (clothInstances[i] != null) {
                var cloth = clothInstances[i];
                cloth.publish();
                var entry = out.getOrCreate(cid);
                entry.setMetadata(cid, phaseVisits[i], simTimes[i],
                        cloth.poseRevision(), cloth.topologyRevision(),
                        cloth.getActiveVertexCount(), cloth.getActiveTriangleCount(),
                        cloth.minX(), cloth.minY(), cloth.minZ(),
                        cloth.maxX(), cloth.maxY(), cloth.maxZ(),
                        true, false);
                entry.writeVertices(cloth.getVertexBuffer(), cloth.getActiveVertexCount() * MeshFrameBuffer.FLOATS_PER_VERTEX);
                entry.writeIndices(cloth.getIndexBuffer(), cloth.getActiveTriangleCount() * 3);
            } else if (rodInstances[i] != null) {
                var rod = rodInstances[i];
                rod.publish();
                var entry = out.getOrCreate(cid);
                entry.setMetadata(cid, phaseVisits[i], simTimes[i],
                        rod.poseRevision(), rod.topologyRevision(),
                        rod.getActiveVertexCount(), rod.getActiveTriangleCount(),
                        rod.minX(), rod.minY(), rod.minZ(),
                        rod.maxX(), rod.maxY(), rod.maxZ(),
                        false, true);
                entry.writeVertices(rod.getVertexBuffer(), rod.getActiveVertexCount() * MeshFrameBuffer.FLOATS_PER_VERTEX);
                entry.writeIndices(rod.getIndexBuffer(), rod.getActiveTriangleCount() * 3);
            }
        }
    }

    public static final class State {
        public final int count;
        public final String[] meshComponentIds;
        public final double[] simTimes;
        public final long[] phaseVisits;
        public final boolean[] active;
        public final V2ClothInstance.Snapshot[] clothSnapshots;
        public final V2RodInstance.Snapshot[] rodSnapshots;

        State(int count, String[] meshComponentIds, double[] simTimes, long[] phaseVisits, boolean[] active,
              V2ClothInstance.Snapshot[] clothSnapshots, V2RodInstance.Snapshot[] rodSnapshots) {
            this.count = count;
            this.meshComponentIds = Arrays.copyOf(meshComponentIds, count);
            this.simTimes = Arrays.copyOf(simTimes, count);
            this.phaseVisits = Arrays.copyOf(phaseVisits, count);
            this.active = Arrays.copyOf(active, count);
            this.clothSnapshots = Arrays.copyOf(clothSnapshots, count);
            this.rodSnapshots = Arrays.copyOf(rodSnapshots, count);
        }
    }

    public State saveState() {
        if (count == 0) return null;
        var cSnaps = new V2ClothInstance.Snapshot[count];
        var rSnaps = new V2RodInstance.Snapshot[count];
        for (int i = 0; i < count; i++) {
            if (clothInstances[i] != null) cSnaps[i] = clothInstances[i].saveSnapshot();
            if (rodInstances[i] != null) rSnaps[i] = rodInstances[i].saveSnapshot();
        }
        return new State(count, meshComponentIds, simTimes, phaseVisits, active, cSnaps, rSnaps);
    }

    public void restoreState(State state) {
        if (state == null || state.count != count) return;
        System.arraycopy(state.simTimes, 0, this.simTimes, 0, count);
        System.arraycopy(state.phaseVisits, 0, this.phaseVisits, 0, count);
        System.arraycopy(state.active, 0, this.active, 0, count);

        for (int i = 0; i < count; i++) {
            if (clothInstances[i] != null && state.clothSnapshots[i] != null) {
                clothInstances[i].restoreSnapshot(state.clothSnapshots[i]);
            }
            if (rodInstances[i] != null && state.rodSnapshots[i] != null) {
                rodInstances[i].restoreSnapshot(state.rodSnapshots[i]);
            }
        }
    }
}
