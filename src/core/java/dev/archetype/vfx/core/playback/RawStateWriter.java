package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.CoreEffectInstance.SignalPayload;
import dev.archetype.vfx.core.v2.V2ClothInstance;
import dev.archetype.vfx.core.v2.V2RodInstance;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Typed, on-demand diagnostic capture of the state a run continues from.
 *
 * <p>This is not the durable checkpoint. Values are written in their original types: floats and
 * doubles as raw bit patterns, so signed zero and one-ulp differences survive, and integrals never
 * pass through {@code double}. Nothing is normalized, rounded, or sampled.
 *
 * <p>Only called from a diagnostic runner, never from a tick or render path; the writer is free to
 * allocate. It only reads the immutable checkpoint it is given, so capturing cannot change a run.
 */
final class RawStateWriter {

    static final String HEADER =
            "determinism-stream schema=3 capture=raw-typed\n";

    private final Appendable out;

    private RawStateWriter(Appendable out) {
        this.out = out;
    }

    static void write(PlaybackCheckpoint checkpoint, Appendable out) {
        try {
            new RawStateWriter(out).run(checkpoint);
        } catch (IOException failure) {
            throw new UncheckedIOException("Failed to write raw state stream", failure);
        }
    }

    // ===== Encoders: the only place raw bits are produced =====

    static String floatHex(float value) {
        return pad(Integer.toHexString(Float.floatToRawIntBits(value)), 8);
    }

    static String doubleHex(double value) {
        return pad(Long.toHexString(Double.doubleToRawLongBits(value)), 16);
    }

    static String longHex(long value) {
        return pad(Long.toHexString(value), 16);
    }

    /** Escapes a string so one record always occupies exactly one line. */
    static String escape(String value) {
        if (value == null) return "null";
        StringBuilder builder = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> builder.append("\\\\");
                case '\n' -> builder.append("\\n");
                case '\r' -> builder.append("\\r");
                case '\t' -> builder.append("\\t");
                default -> builder.append(c);
            }
        }
        return builder.toString();
    }

    private static String pad(String hex, int width) {
        StringBuilder builder = new StringBuilder(width);
        for (int i = hex.length(); i < width; i++) builder.append('0');
        return builder.append(hex).toString();
    }

    // ===== Body =====

    private void run(PlaybackCheckpoint state) throws IOException {
        out.append(HEADER);

        section("lifecycle");
        field("effectTime", "double", doubleHex(state.effectTime));
        field("phaseTime", "double", doubleHex(state.phaseTime));
        field("phaseId", "string", escape(state.phaseId));
        field("status", "string", escape(state.status.name()));
        field("phaseVisit", "long", longHex(state.phaseVisit));
        field("transitionCount", "long", longHex(state.transitionCount));
        field("parameterVersion", "long", longHex(state.parameterVersion));
        field("anchors", "double", doubleHex(state.anchor.x()) + "," +
                doubleHex(state.anchor.y()) + "," + doubleHex(state.anchor.z()) + "," +
                doubleHex(state.anchorNormal.x()) + "," + doubleHex(state.anchorNormal.y()) + "," +
                doubleHex(state.anchorNormal.z()) + "," +
                doubleHex(state.anchorDirection.x()) + "," + doubleHex(state.anchorDirection.y()) + "," +
                doubleHex(state.anchorDirection.z()));
        field("lastSignal", "string", escape(describe(state.lastSignal)));
        stringMap("activeParameters", state.activeParameters, true);
        pathMap("instancePaths", state.instancePaths);
        pathMap("componentTargetPaths", state.componentTargetPaths);
        field("transitionsTaken", "list", escape(String.join(",", state.transitionsTaken)));
        surfaceProviders(state.surfaceProviders);
        field("queuedSignals", "list", String.valueOf(state.queuedSignals.size()));
        for (int i = 0; i < state.queuedSignals.size(); i++) {
            var signal = state.queuedSignals.get(i);
            field("queuedSignal[" + i + "]", "string", escape(signal.name() + ":" + describe(signal.payload())));
        }

        section("parameters");
        doubleArray("parameterValues", state.parameterValues);

        section("particles");
        field("particleRandomSeed", "long", longHex(state.particleRandomSeed));
        field("particleDroppedCount", "long", longHex(state.particleDroppedCount));
        field("capacity", "int", String.valueOf(state.particleSpawnIndices.length));
        intArray("particlePoolCursors", state.particlePoolCursors);
        intArray("particleFlipbookOffsets", state.particleFlipbookOffsets);
        intArray("particleTrailHeads", state.particleTrailHeads);
        intArray("particleTrailCounts", state.particleTrailCounts);
        longArray("particleTrailNextSampleIndices", state.particleTrailNextSampleIndices);
        longArray("particleSpawnIndices", state.particleSpawnIndices);
        longArray("particlePhaseVisits", state.particlePhaseVisits);
        boolArray("particleDeathReported", state.particleDeathReported);
        boolArray("particleSpeedBelowReported", state.particleSpeedBelowReported);
        doubleArray("emissionOffsets", state.emissionOffsets);
        doubleArray("particleProcessedTotals", state.particleProcessedTotals);
        doubleArray("particleDistanceTravelled", state.particleDistanceTravelled);
        doubleArray("particleTrailTimes", state.particleTrailTimes);
        doubleArray("particleTrailX", state.particleTrailX);
        doubleArray("particleTrailY", state.particleTrailY);
        doubleArray("particleTrailZ", state.particleTrailZ);
        doubleArray("particleBirthTimes", state.particleBirthTimes);
        doubleArray("particleLifetimes", state.particleLifetimes);
        doubleArray("particleSegmentStartTimes", state.particleSegmentStartTimes);
        doubleArray("particleIntegratedTimes", state.particleIntegratedTimes);
        doubleArray("particleInitialRotations", state.particleInitialRotations);
        doubleArray("particleAngularVelocities", state.particleAngularVelocities);
        doubleArray("particleX0", state.particleX0);
        doubleArray("particleY0", state.particleY0);
        doubleArray("particleZ0", state.particleZ0);
        doubleArray("particleVx0", state.particleVx0);
        doubleArray("particleVy0", state.particleVy0);
        doubleArray("particleVz0", state.particleVz0);
        doubleArray("particleAx", state.particleAx);
        doubleArray("particleAy", state.particleAy);
        doubleArray("particleAz", state.particleAz);
        doubleArray("particleDrags", state.particleDrags);
        doubleArray("particleForceX", state.particleForceX);
        doubleArray("particleForceY", state.particleForceY);
        doubleArray("particleForceZ", state.particleForceZ);
        doubleArray("particleForceVx", state.particleForceVx);
        doubleArray("particleForceVy", state.particleForceVy);
        doubleArray("particleForceVz", state.particleForceVz);
        doubleArray("particleSplineFractions", state.particleSplineFractions);
        doubleArray("particleSplineAngles", state.particleSplineAngles);
        doubleArray("particleSplineRadii", state.particleSplineRadii);
        particleEvents(state.particleEventQueue);

        section("meshes");
        meshState(state.meshState);

        section("gpuParticles");
        gpuState(state.gpuParticleState);
    }

    /**
     * The ring's entries are package-visible, so a packed queue can be captured exactly.
     *
     * <p>Two queues with equal counts but different pending events must not capture equal, and a
     * different {@code head} means the next event popped is different, so both are recorded. Only
     * the first {@code count} slots starting at {@code head} are reachable; the remaining ring
     * slots are dead storage and are marked as such instead of being dumped as if authoritative.
     */
    private void particleEvents(ParticleEventQueue queue) throws IOException {
        if (queue == null) {
            field("particleEventQueue", "absent", "0");
            return;
        }
        field("particleEventQueue.head", "int", String.valueOf(queue.head));
        field("particleEventQueue.count", "int", String.valueOf(queue.count));
        field("particleEventQueue.droppedCount", "long", longHex(queue.droppedCount));
        field("particleEventQueue.capacity", "int", String.valueOf(queue.types.length));
        int capacity = queue.types.length;
        for (int i = 0; i < queue.count; i++) {
            int slot = (queue.head + i) % capacity;
            String prefix = "particleEventQueue[" + i + "]";
            field(prefix + ".slot", "int", String.valueOf(slot));
            field(prefix + ".type", "string", String.valueOf(queue.types[slot]));
            field(prefix + ".componentId", "string", escape(queue.componentIds[slot]));
            field(prefix + ".particleType", "string", escape(queue.particleTypes[slot]));
            field(prefix + ".subEmitterId", "string", escape(queue.subEmitterIds[slot]));
            field(prefix + ".spawnIndex", "long", longHex(queue.spawnIndices[slot]));
            field(prefix + ".phaseVisit", "long", longHex(queue.phaseVisits[slot]));
            field(prefix + ".generation", "int", String.valueOf(queue.generations[slot]));
            field(prefix + ".effectTime", "double", doubleHex(queue.effectTimes[slot]));
            field(prefix + ".age", "double", doubleHex(queue.ages[slot]));
            field(prefix + ".lifetime", "double", doubleHex(queue.lifetimes[slot]));
            field(prefix + ".position", "double", doubleHex(queue.x[slot]) + "," +
                    doubleHex(queue.y[slot]) + "," + doubleHex(queue.z[slot]));
            field(prefix + ".velocity", "double", doubleHex(queue.velocityX[slot]) + "," +
                    doubleHex(queue.velocityY[slot]) + "," + doubleHex(queue.velocityZ[slot]));
            field(prefix + ".normal", "double", doubleHex(queue.normalX[slot]) + "," +
                    doubleHex(queue.normalY[slot]) + "," + doubleHex(queue.normalZ[slot]));
        }
        field("particleEventQueue.deadSlots", "int", String.valueOf(capacity - queue.count));
    }

    private void meshState(CoreMeshPlayback.State mesh) throws IOException {
        if (mesh == null) {
            field("meshState", "absent", "0");
            return;
        }
        field("meshState.count", "int", String.valueOf(mesh.count));
        for (int i = 0; i < mesh.count; i++) {
            String prefix = "mesh[" + i + "]";
            field(prefix + ".componentId", "string", escape(mesh.meshComponentIds[i]));
            field(prefix + ".simTime", "double", doubleHex(mesh.simTimes[i]));
            field(prefix + ".phaseVisit", "long", longHex(mesh.phaseVisits[i]));
            field(prefix + ".active", "bool", String.valueOf(mesh.active[i]));
            clothSnapshot(prefix, mesh.clothSnapshots == null ? null : mesh.clothSnapshots[i]);
            rodSnapshot(prefix, mesh.rodSnapshots == null ? null : mesh.rodSnapshots[i]);
        }
    }

    private void clothSnapshot(String prefix, V2ClothInstance.Snapshot snapshot) throws IOException {
        if (snapshot == null) return;
        field(prefix + ".cloth.vertexCount", "int", String.valueOf(snapshot.vertexCount));
        field(prefix + ".cloth.halfEdgeCount", "int", String.valueOf(snapshot.halfEdgeCount));
        field(prefix + ".cloth.faceCount", "int", String.valueOf(snapshot.faceCount));
        field(prefix + ".cloth.simulationTime", "double", doubleHex(snapshot.simulationTime));
        field(prefix + ".cloth.fieldOrigin", "double", doubleHex(snapshot.fieldOriginX) + "," +
                doubleHex(snapshot.fieldOriginY) + "," + doubleHex(snapshot.fieldOriginZ));
        doubleArray(prefix + ".cloth.posX", snapshot.posX);
        doubleArray(prefix + ".cloth.posY", snapshot.posY);
        doubleArray(prefix + ".cloth.posZ", snapshot.posZ);
        // localX/Y/Z and u/v are restored by mesh.restoreSnapshot(), so they are continuation
        // state even though they look like rendering data.
        doubleArray(prefix + ".cloth.localX", snapshot.localX);
        doubleArray(prefix + ".cloth.localY", snapshot.localY);
        doubleArray(prefix + ".cloth.localZ", snapshot.localZ);
        floatArray(prefix + ".cloth.u", snapshot.u);
        floatArray(prefix + ".cloth.v", snapshot.v);
        doubleArray(prefix + ".cloth.prevX", snapshot.prevX);
        doubleArray(prefix + ".cloth.prevY", snapshot.prevY);
        doubleArray(prefix + ".cloth.prevZ", snapshot.prevZ);
        doubleArray(prefix + ".cloth.velX", snapshot.velX);
        doubleArray(prefix + ".cloth.velY", snapshot.velY);
        doubleArray(prefix + ".cloth.velZ", snapshot.velZ);
        doubleArray(prefix + ".cloth.invMass", snapshot.invMass);
        doubleArray(prefix + ".cloth.edgeRestLength", snapshot.edgeRestLength);
        doubleArray(prefix + ".cloth.faceRestArea", snapshot.faceRestArea);
        intArray(prefix + ".cloth.edgeOrigin", snapshot.edgeOrigin);
        intArray(prefix + ".cloth.edgeTwin", snapshot.edgeTwin);
        intArray(prefix + ".cloth.edgeNext", snapshot.edgeNext);
        intArray(prefix + ".cloth.edgePrev", snapshot.edgePrev);
        intArray(prefix + ".cloth.edgeFace", snapshot.edgeFace);
        intArray(prefix + ".cloth.faceHalfEdge", snapshot.faceHalfEdge);
        intArray(prefix + ".cloth.vertexHalfEdge", snapshot.vertexHalfEdge);
        boolArray(prefix + ".cloth.isPinned", snapshot.isPinned);
        boolArray(prefix + ".cloth.vertexActive", snapshot.vertexActive);
        boolArray(prefix + ".cloth.edgeActive", snapshot.edgeActive);
        boolArray(prefix + ".cloth.edgeCutBoundary", snapshot.edgeCutBoundary);
        boolArray(prefix + ".cloth.edgeIsShear", snapshot.edgeIsShear);
        boolArray(prefix + ".cloth.faceActive", snapshot.faceActive);
    }

    private void rodSnapshot(String prefix, V2RodInstance.Snapshot snapshot) throws IOException {
        if (snapshot == null) return;
        field(prefix + ".rod.nodeCount", "int", String.valueOf(snapshot.nodeCount));
        field(prefix + ".rod.segmentCount", "int", String.valueOf(snapshot.segmentCount));
        field(prefix + ".rod.junctionCount", "int", String.valueOf(snapshot.junctionCount));
        field(prefix + ".rod.simulationTime", "double", doubleHex(snapshot.simulationTime));
        field(prefix + ".rod.fieldOrigin", "double", doubleHex(snapshot.fieldOriginX) + "," +
                doubleHex(snapshot.fieldOriginY) + "," + doubleHex(snapshot.fieldOriginZ));
        doubleArray(prefix + ".rod.posX", snapshot.posX);
        doubleArray(prefix + ".rod.posY", snapshot.posY);
        doubleArray(prefix + ".rod.posZ", snapshot.posZ);
        // localX/Y/Z feed rod.restoreState(); omitting them would leave a restored rod unable to
        // reproduce its own continuation.
        doubleArray(prefix + ".rod.localX", snapshot.localX);
        doubleArray(prefix + ".rod.localY", snapshot.localY);
        doubleArray(prefix + ".rod.localZ", snapshot.localZ);
        doubleArray(prefix + ".rod.prevX", snapshot.prevX);
        doubleArray(prefix + ".rod.prevY", snapshot.prevY);
        doubleArray(prefix + ".rod.prevZ", snapshot.prevZ);
        doubleArray(prefix + ".rod.velX", snapshot.velX);
        doubleArray(prefix + ".rod.velY", snapshot.velY);
        doubleArray(prefix + ".rod.velZ", snapshot.velZ);
        doubleArray(prefix + ".rod.invMass", snapshot.invMass);
        doubleArray(prefix + ".rod.segRestLength", snapshot.segRestLength);
        doubleArray(prefix + ".rod.segRadius", snapshot.segRadius);
        doubleArray(prefix + ".rod.segLambda", snapshot.segLambda);
        doubleArray(prefix + ".rod.junctionRestAngle", snapshot.junctionRestAngle);
        doubleArray(prefix + ".rod.junctionLambda", snapshot.junctionLambda);
        doubleArray(prefix + ".rod.junctionCompliance", snapshot.junctionCompliance);
        doubleArray(prefix + ".rod.junctionRestNormal", snapshot.junctionRestNormal);
        doubleArray(prefix + ".rod.junctionLambda3D", snapshot.junctionLambda3D);
        intArray(prefix + ".rod.segNodeA", snapshot.segNodeA);
        intArray(prefix + ".rod.segNodeB", snapshot.segNodeB);
        intArray(prefix + ".rod.junctionNode1", snapshot.junctionNode1);
        intArray(prefix + ".rod.junctionNode2", snapshot.junctionNode2);
        intArray(prefix + ".rod.junctionNode3", snapshot.junctionNode3);
        intArray(prefix + ".rod.junctionSegA", snapshot.junctionSegA);
        intArray(prefix + ".rod.junctionSegB", snapshot.junctionSegB);
        boolArray(prefix + ".rod.isPinned", snapshot.isPinned);
        boolArray(prefix + ".rod.nodeActive", snapshot.nodeActive);
        boolArray(prefix + ".rod.segActive", snapshot.segActive);
        boolArray(prefix + ".rod.junctionActive", snapshot.junctionActive);
        // junctionStiffness and materialState are read by restoreSnapshot() only when a material
        // state exists, but the values still decide the next step's behaviour.
        field(prefix + ".rod.junctionStiffness", "record", countToken(
                snapshot.junctionStiffness == null ? 0 : snapshot.junctionStiffness.length));
        if (snapshot.junctionStiffness != null) {
            for (int j = 0; j < snapshot.junctionStiffness.length; j++) {
                var tensor = snapshot.junctionStiffness[j];
                field(prefix + ".rod.junctionStiffness[" + j + "]", "record", tensor == null ? "null"
                        : doubleHex(tensor.xx()) + "," + doubleHex(tensor.xy()) + "," + doubleHex(tensor.xz())
                        + "," + doubleHex(tensor.yy()) + "," + doubleHex(tensor.yz()) + "," + doubleHex(tensor.zz()));
            }
        }
        field(prefix + ".rod.hasSeed", "bool", String.valueOf(snapshot.hasSeed));
        field(prefix + ".rod.seedRight", "double", doubleHex(snapshot.seedRightX) + "," +
                doubleHex(snapshot.seedRightY) + "," + doubleHex(snapshot.seedRightZ));
        materialFrames(prefix, snapshot.materialState);
    }

    /**
     * Material frames are restored by {@code V2RodInstance.restoreSnapshot}, so leaving them out
     * would let two rods with different bending state capture equal. The state exposes a
     * value-only sink; nothing mutable is retained.
     */
    private void materialFrames(String prefix, dev.archetype.vfx.core.v2.physics.BranchingRodMaterialFrames.State state)
            throws IOException {
        String base = prefix + ".rod.materialState";
        if (state == null) {
            field(base, "absent", "0");
            return;
        }
        field(base, "present", "1");
        state.writeDiagnostics(new dev.archetype.vfx.core.v2.physics.BranchingRodMaterialFrames.DiagnosticSink() {
            @Override public void startDoubles(String name, int count) {
                try {
                    field(base + "." + name, "double", "count=" + count);
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }
            @Override public void doubleValue(String name, int index, double value) {
                try {
                    field(base + "." + name + "[" + index + "]", "double", doubleHex(value));
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }
            @Override public void endDoubles(String name) { }
            @Override public void startBooleans(String name, int count) {
                try {
                    field(base + "." + name, "bool", "count=" + count);
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }
            @Override public void booleanValue(String name, int index, boolean value) {
                try {
                    field(base + "." + name + "[" + index + "]", "bool", String.valueOf(value));
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }
            @Override public void endBooleans(String name) { }
            @Override public void bool(String name, boolean value) {
                try {
                    field(base + "." + name, "bool", String.valueOf(value));
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }
        });
    }

    private void gpuState(CoreGpuParticlePlayback.State state) throws IOException {
        if (state == null) {
            field("gpuParticleState", "absent", "0");
            return;
        }
        field("gpuParticleState.componentCount", "int", String.valueOf(state.componentCount));
        for (int i = 0; i < state.componentCount; i++) {
            var component = state.components[i];
            String prefix = "gpu[" + i + "]";
            field(prefix + ".componentId", "string", escape(state.componentIds[i]));
            field(prefix + ".aliveCount", "int", String.valueOf(component.aliveCount));
            field(prefix + ".spawnSequence", "long", longHex(component.spawnSequence));
            field(prefix + ".origin", "double", doubleHex(component.originX) + "," +
                    doubleHex(component.originY) + "," + doubleHex(component.originZ));
            field(prefix + ".simTime", "double", doubleHex(component.simTime));
            field(prefix + ".phaseVisit", "long", longHex(component.phaseVisit));
            field(prefix + ".active", "bool", String.valueOf(component.active));
            field(prefix + ".burstEmitted", "bool", String.valueOf(component.burstEmitted));
            field(prefix + ".unprocessedEmission", "double", doubleHex(component.unprocessedEmission));
            floatArray(prefix + ".posX", component.posX);
            floatArray(prefix + ".posY", component.posY);
            floatArray(prefix + ".posZ", component.posZ);
            floatArray(prefix + ".previousPosX", component.previousPosX);
            floatArray(prefix + ".previousPosY", component.previousPosY);
            floatArray(prefix + ".previousPosZ", component.previousPosZ);
            floatArray(prefix + ".velX", component.velX);
            floatArray(prefix + ".velY", component.velY);
            floatArray(prefix + ".velZ", component.velZ);
            floatArray(prefix + ".age", component.age);
            floatArray(prefix + ".previousAge", component.previousAge);
            floatArray(prefix + ".lifetime", component.lifetime);
            floatArray(prefix + ".size", component.size);
            floatArray(prefix + ".baseSize", component.baseSize);
            floatArray(prefix + ".colorR", component.colorR);
            floatArray(prefix + ".colorG", component.colorG);
            floatArray(prefix + ".colorB", component.colorB);
            floatArray(prefix + ".colorA", component.colorA);
            floatArray(prefix + ".baseAlpha", component.baseAlpha);
            floatArray(prefix + ".flipbookPosition", component.flipbookPosition);
            longArray(prefix + ".seed", component.seed);
            // Identity and per-particle rotation are part of GPU playback continuation: they are
            // restored alongside the other arrays, so two snapshots agreeing on position but
            // differing in spawn identity must not capture equal.
            longArray(prefix + ".spawnIndices", component.spawnIndices);
            longArray(prefix + ".phaseVisits", component.phaseVisits);
            floatArray(prefix + ".rotation", component.rotation);
        }
    }

    // ===== Output helpers =====

    private void section(String name) throws IOException {
        out.append("section=").append(name).append('\n');
    }

    private void field(String path, String type, String value) throws IOException {
        out.append(path).append(" type=").append(type).append(" value=").append(value).append('\n');
    }

    private void doubleArray(String path, double[] values) throws IOException {
        if (values == null) return;
        field(path, "double", countToken(values.length));
        StringBuilder line = new StringBuilder(values.length * 17);
        for (double value : values) line.append(doubleHex(value)).append(',');
        if (line.length() > 0) line.setLength(line.length() - 1);
        out.append(path).append(".bits type=double value=").append(line).append('\n');
    }

    private void floatArray(String path, float[] values) throws IOException {
        if (values == null) return;
        field(path, "float", countToken(values.length));
        StringBuilder line = new StringBuilder(values.length * 9);
        for (float value : values) line.append(floatHex(value)).append(',');
        if (line.length() > 0) line.setLength(line.length() - 1);
        out.append(path).append(".bits type=float value=").append(line).append('\n');
    }

    private void intArray(String path, int[] values) throws IOException {
        if (values == null) return;
        field(path, "int", countToken(values.length));
        StringBuilder line = new StringBuilder(values.length * 11);
        for (int value : values) line.append(value).append(',');
        if (line.length() > 0) line.setLength(line.length() - 1);
        out.append(path).append(".values type=int value=").append(line).append('\n');
    }

    private void longArray(String path, long[] values) throws IOException {
        if (values == null) return;
        field(path, "long", countToken(values.length));
        StringBuilder line = new StringBuilder(values.length * 17);
        for (long value : values) line.append(longHex(value)).append(',');
        if (line.length() > 0) line.setLength(line.length() - 1);
        out.append(path).append(".bits type=long value=").append(line).append('\n');
    }

    private void boolArray(String path, boolean[] values) throws IOException {
        if (values == null) return;
        field(path, "bool", countToken(values.length));
        StringBuilder line = new StringBuilder(values.length);
        for (boolean value : values) line.append(value ? '1' : '0');
        out.append(path).append(".flags type=bool value=").append(line).append('\n');
    }

    /**
     * Records a rebound path's identity and its full shape.
     *
     * <p>{@code Path} is a plain class without {@code toString()}, so writing it directly would
     * emit the identity hash code and make the stream differ on every run. Names alone are not
     * enough either: two paths sharing id/kind/space can still bend differently, so the segment
     * control points and arc parameters are captured as raw bits.
     */
    private void pathMap(String path, Map<String, dev.archetype.vfx.core.Model.Path> values) throws IOException {
        if (values == null) return;
        field(path, "path", countToken(values.size()));
        TreeMap<String, dev.archetype.vfx.core.Model.Path> ordered = new TreeMap<>(values);
        for (var entry : ordered.entrySet()) {
            var value = entry.getValue();
            String key = path + '[' + escape(entry.getKey()) + ']';
            if (value == null) {
                field(key, "path", "null");
                continue;
            }
            field(key, "path", "id=" + escape(value.id()) + ",kind=" + escape(value.kind())
                    + ",space=" + escape(String.valueOf(value.space())));
            // Full shape: names alone cannot distinguish two helices, and translating a mesh or
            // re-parameterising a curve changes future spawns without changing any label.
            field(key + ".shape", "double",
                    "start=" + vecHex(value.start()) + " end=" + vecHex(value.end())
                            + " center=" + vecHex(value.centerForDiagnostics())
                            + " startRadius=" + doubleHex(value.startRadiusForDiagnostics())
                            + " endRadius=" + doubleHex(value.endRadiusForDiagnostics())
                            + " turns=" + doubleHex(value.turns())
                            + " height=" + doubleHex(value.heightForDiagnostics())
                            + " angle=" + doubleHex(value.angleForDiagnostics()));
            field(key + ".axis", "string", escape(value.axisForDiagnostics()));
            field(key + ".arcLength", "bool", String.valueOf(value.arcLength()));
            // Retarget state decides the next sample when a path is held mid-flight.
            field(key + ".retarget", "double",
                    "resumeProgress=" + doubleHex(value.resumeProgressForCheckpoint())
                            + " held=" + vecHex(value.heldPositionForCheckpoint())
                            + " seedRight=" + vecHex(value.seedRightForCheckpoint())
                            + " seedUp=" + vecHex(value.seedUpForCheckpoint())
                            + " seedForward=" + vecHex(value.seedForwardForCheckpoint()));
            field(key + ".fixedRetargetFrame", "bool",
                    String.valueOf(value.fixedRetargetFrameForCheckpoint()));
            // RMF and closed change how the same control points are evaluated; dynamic programs
            // move them per tick, so both must be visible to the comparator.
            field(key + ".rotationMinimizingFrames", "bool",
                    String.valueOf(value.rotationMinimizingFramesForDiagnostics()));
            field(key + ".closed", "bool", String.valueOf(value.closedForDiagnostics()));
            var programs = value.controlPointProgramsForDiagnostics();
            field(key + ".controlPointProgramCount", "int",
                    String.valueOf(programs == null ? 0 : programs.size()));
            if (programs != null) {
                for (int i = 0; i < programs.size(); i++) {
                    vectorProgram(key + ".controlPointProgram[" + i + "]", programs.get(i));
                }
            }
            var segments = value.segments();
            field(key + ".segmentCount", "int", String.valueOf(segments == null ? 0 : segments.size()));
            if (segments != null) {
                for (int i = 0; i < segments.size(); i++) {
                    var segment = segments.get(i);
                    field(key + ".segment[" + i + "]", "double",
                            vecHex(segment.p0()) + " " + vecHex(segment.p1()) + " "
                                    + vecHex(segment.p2()) + " " + vecHex(segment.p3()));
                }
            }
        }
    }

    private static String vecHex(dev.archetype.vfx.core.Model.Vec3 value) {
        return value == null ? "null"
                : doubleHex(value.x()) + "," + doubleHex(value.y()) + "," + doubleHex(value.z());
    }

    /**
     * Writes a control-point program as its compiled instruction stream.
     *
     * <p>The program decides where the control point sits at a given time, so two paths with the
     * same literal points but different expressions evaluate differently. Opcodes and operands are
     * integers; constants keep their raw bits.
     */
    private void vectorProgram(String key, dev.archetype.vfx.core.VectorProgram program) throws IOException {
        if (program == null) {
            field(key, "absent", "0");
            return;
        }
        field(key + ".normalize", "bool", String.valueOf(program.normalize()));
        scalarProgram(key + ".x", program.x());
        scalarProgram(key + ".y", program.y());
        scalarProgram(key + ".z", program.z());
    }

    private void scalarProgram(String key, dev.archetype.vfx.core.ScalarProgram program) throws IOException {
        if (program == null) {
            field(key, "absent", "0");
            return;
        }
        byte[] opcodes = program.opcodes();
        int[] operands = program.operands();
        double[] constants = program.constants();
        field(key + ".opcodeCount", "int", String.valueOf(opcodes == null ? 0 : opcodes.length));
        if (opcodes != null) {
            StringBuilder line = new StringBuilder(opcodes.length * 4);
            for (byte opcode : opcodes) line.append(opcode).append(',');
            if (line.length() > 0) line.setLength(line.length() - 1);
            field(key + ".opcodes", "byte", line.toString());
        }
        field(key + ".operandCount", "int", String.valueOf(operands == null ? 0 : operands.length));
        if (operands != null) {
            StringBuilder line = new StringBuilder(operands.length * 8);
            for (int operand : operands) line.append(operand).append(',');
            if (line.length() > 0) line.setLength(line.length() - 1);
            field(key + ".operands", "int", line.toString());
        }
        doubleArray(key + ".constants", constants);
    }

    private void stringMap(String path, Map<String, ?> values, boolean numeric) throws IOException {
        if (values == null) return;
        field(path, numeric ? "double" : "string", countToken(values.size()));
        TreeMap<String, Object> ordered = new TreeMap<>(values);
        for (var entry : ordered.entrySet()) {
            Object value = entry.getValue();
            String encoded = numeric && value instanceof Double d ? doubleHex(d) : escape(String.valueOf(value));
            out.append(path).append('[').append(escape(entry.getKey())).append("] type=")
                    .append(numeric ? "double" : "string").append(" value=").append(encoded).append('\n');
        }
    }

    /**
     * External surface providers are frozen inputs, not internal state: the holder is immutable
     * and the checkpoint never reconstructs it. The stream records a content fingerprint
     * (triangle count and weighted area) alongside the key, so replacing a provider with one of a
     * different mesh is visible even though the provider object itself cannot be serialized.
     */
    private void surfaceProviders(Map<String, dev.archetype.vfx.core.TriangleSurfaceSampler> providers)
            throws IOException {
        if (providers == null) return;
        field("surfaceProviders", "external", countToken(providers.size()));
        TreeMap<String, dev.archetype.vfx.core.TriangleSurfaceSampler> ordered = new TreeMap<>(providers);
        for (var entry : ordered.entrySet()) {
            var sampler = entry.getValue();
            String key = "surfaceProviders[" + escape(entry.getKey()) + "]";
            if (sampler == null) {
                field(key, "external", "null");
                continue;
            }
            field(key, "external", "frozen; not owned by the checkpoint");
            field(key + ".triangles", "int", String.valueOf(sampler.triangleCount()));
            field(key + ".weightedArea", "double", doubleHex(sampler.weightedArea()));
            // Count and area alone cannot identify a surface: a translated mesh keeps both equal
            // while every spawned position moves. The digest folds vertices, index order, density
            // and sampling scale, which is what the sampler actually reads.
            field(key + ".contentDigest", "string", sampler.contentDigest());
        }
    }

    private static String countToken(int count) {
        return "count=" + count;
    }

    private static List<String> sorted(Iterable<String> values) {
        var list = new ArrayList<String>();
        for (String value : values) list.add(value);
        list.sort(String::compareTo);
        return list;
    }

    private static String describe(SignalPayload payload) {
        return payload == null ? "null" : payload.toString();
    }
}
