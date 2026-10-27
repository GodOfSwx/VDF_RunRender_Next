package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.v2.V2ClothInstance;
import dev.archetype.vfx.core.v2.V2RodInstance;

import com.google.gson.*;
import com.google.gson.stream.*;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

/** PlaybackCheckpoint JSON encoding and schema primitives. Restoring validated state remains an instance operation. */
final class CoreCheckpointCodec {
    private CoreCheckpointCodec() {}

    /**
     * Revision of the execution law (tear conversion at adapters, nodal rod
     * mass, shear topology classification, mesh step budgets, force-field
     * decode policies, mesh phase-visit re-entry). A checkpoint may only
     * continue under the revision that produced it; schema 9 checkpoints
     * predate this identity and are rejected with CORE_CHECKPOINT_REVISION.
     */
    static final int EXECUTION_REVISION = 1;

    static String encode(PlaybackCheckpoint checkpoint) {
        require(checkpoint.surfaceProviders.isEmpty(),"CORE_CHECKPOINT_RESOURCE","checkpoint",
                "Mesh surface snapshots use object checkpoints; portable JSON cannot omit their geometry");
        var root=new JsonObject();
        root.addProperty("format","archetype-vfx-core-checkpoint"); root.addProperty("schemaVersion",10);
        // Identity of the EXECUTION LAW this checkpoint may continue under (Fix-2):
        // tear conversion, mass weighting, shear classification, budgets, decode
        // policies. Bump on every behavior change; schema 9 checkpoints (no
        // revision) belong to the pre-repair law and are rejected, never continued.
        root.addProperty("executionRevision",EXECUTION_REVISION);
        root.addProperty("definitionId",checkpoint.definition.id());
        root.addProperty("definitionFingerprint",definitionFingerprint(checkpoint.sourceJson));
        var state=new JsonObject();
        state.addProperty("phaseId",checkpoint.phaseId); state.addProperty("status",checkpoint.status.name());
        state.addProperty("effectTime",checkpoint.effectTime); state.addProperty("phaseTime",checkpoint.phaseTime);
        state.addProperty("phaseVisit",checkpoint.phaseVisit); state.addProperty("transitionCount",checkpoint.transitionCount);
        state.addProperty("parameterVersion",checkpoint.parameterVersion); state.addProperty("particleDroppedCount",checkpoint.particleDroppedCount);
        state.addProperty("particleRandomSeed",checkpoint.particleRandomSeed);
        state.add("anchor",jsonVec(checkpoint.anchor)); state.add("anchorNormal",jsonVec(checkpoint.anchorNormal));
        state.add("anchorDirection",jsonVec(checkpoint.anchorDirection)); state.add("lastSignal",jsonPayload(checkpoint.lastSignal));
        state.add("activeParameters",jsonDoubleMap(checkpoint.activeParameters));
        state.add("transitionsTaken",jsonStrings(checkpoint.transitionsTaken));
        var queuedSignals=new JsonArray();
        for(var signal:checkpoint.queuedSignals) {
            var queued=new JsonObject(); queued.addProperty("name",signal.name()); queued.add("payload",jsonPayload(signal.payload())); queuedSignals.add(queued);
        }
        state.add("queuedSignals",queuedSignals);
        state.add("parameterValues",jsonNumbers(checkpoint.parameterValues));
        state.add("emissionOffsets",jsonNumbers(checkpoint.emissionOffsets));
        state.add("particleProcessedTotals",jsonNumbers(checkpoint.particleProcessedTotals));
        state.add("particlePoolCursors",jsonInts(checkpoint.particlePoolCursors));
        state.add("particleFlipbookOffsets",jsonInts(checkpoint.particleFlipbookOffsets));
        state.add("particleTrailHeads",jsonInts(checkpoint.particleTrailHeads));
        state.add("particleTrailCounts",jsonInts(checkpoint.particleTrailCounts));
        state.add("particleTrailNextSampleIndices",jsonLongs(checkpoint.particleTrailNextSampleIndices));
        state.add("particleTrailTimes",jsonNumbers(checkpoint.particleTrailTimes));
        state.add("particleTrailX",jsonNumbers(checkpoint.particleTrailX));
        state.add("particleTrailY",jsonNumbers(checkpoint.particleTrailY));
        state.add("particleTrailZ",jsonNumbers(checkpoint.particleTrailZ));
        state.add("particleSpawnIndices",jsonLongs(checkpoint.particleSpawnIndices));
        state.add("particlePhaseVisits",jsonLongs(checkpoint.particlePhaseVisits));
        state.add("particleDeathReported",jsonBooleans(checkpoint.particleDeathReported));
        state.add("particleSpeedBelowReported",jsonBooleans(checkpoint.particleSpeedBelowReported));
        state.add("particleDistanceTravelled",jsonNumbers(checkpoint.particleDistanceTravelled));
        state.add("particleBirthTimes",jsonNumbers(checkpoint.particleBirthTimes));
        state.add("particleLifetimes",jsonNumbers(checkpoint.particleLifetimes));
        state.add("particleSegmentStartTimes",jsonNumbers(checkpoint.particleSegmentStartTimes));
        state.add("particleIntegratedTimes",jsonNumbers(checkpoint.particleIntegratedTimes));
        state.add("particleInitialRotations",jsonNumbers(checkpoint.particleInitialRotations));
        state.add("particleAngularVelocities",jsonNumbers(checkpoint.particleAngularVelocities));
        state.add("particleX0",jsonNumbers(checkpoint.particleX0)); state.add("particleY0",jsonNumbers(checkpoint.particleY0));
        state.add("particleZ0",jsonNumbers(checkpoint.particleZ0)); state.add("particleVx0",jsonNumbers(checkpoint.particleVx0));
        state.add("particleVy0",jsonNumbers(checkpoint.particleVy0)); state.add("particleVz0",jsonNumbers(checkpoint.particleVz0));
        state.add("particleAx",jsonNumbers(checkpoint.particleAx)); state.add("particleAy",jsonNumbers(checkpoint.particleAy));
        state.add("particleAz",jsonNumbers(checkpoint.particleAz)); state.add("particleDrags",jsonNumbers(checkpoint.particleDrags));
        state.add("particleForceX",jsonNumbers(checkpoint.particleForceX));
        state.add("particleForceY",jsonNumbers(checkpoint.particleForceY));
        state.add("particleForceZ",jsonNumbers(checkpoint.particleForceZ));
        state.add("particleForceVx",jsonNumbers(checkpoint.particleForceVx));
        state.add("particleForceVy",jsonNumbers(checkpoint.particleForceVy));
        state.add("particleForceVz",jsonNumbers(checkpoint.particleForceVz));
        if(checkpoint.particleSplineFractions.length>0) {
            state.add("particleSplineFractions",jsonNumbers(checkpoint.particleSplineFractions));
            state.add("particleSplineAngles",jsonNumbers(checkpoint.particleSplineAngles));
            state.add("particleSplineRadii",jsonNumbers(checkpoint.particleSplineRadii));
        }
        state.add("componentTargetPaths",jsonRetargetPaths(checkpoint.componentTargetPaths));
        state.add("particleEventQueue",jsonEventQueue(checkpoint.particleEventQueue));
        if(checkpoint.meshState!=null) {
            state.add("meshState",jsonMeshState(checkpoint.meshState));
        }
        if(checkpoint.gpuParticleState!=null) {
            state.add("gpuParticleState",jsonGpuParticleState(checkpoint.gpuParticleState));
        }
        root.add("state",state);
        return new GsonBuilder().disableHtmlEscaping().serializeNulls().create().toJson(root);
    }

    static JsonArray jsonNumbers(double[] values) {
        var result=new JsonArray();
        for(double value:values) {
            require(Double.isFinite(value),"CORE_CHECKPOINT_STATE","checkpoint","Cannot persist a non-finite number");
            result.add(value == 0.0 ? 0.0 : value);
        }
        return result;
    }

    static JsonArray jsonLongs(long[] values) {
        var result=new JsonArray(); for(long value:values)result.add(value); return result;
    }

    static JsonArray jsonInts(int[] values) {
        var result=new JsonArray(); for(int value:values)result.add(value); return result;
    }

    static JsonArray jsonFloats(float[] values) {
        var result=new JsonArray();
        for(float value:values) {
            require(Float.isFinite(value),"CORE_CHECKPOINT_STATE","checkpoint","Cannot persist a non-finite number");
            result.add(value == 0.0 ? 0.0 : value);
        }
        return result;
    }

    static float[] checkpointFloats(JsonElement element,String path,int expected) {
        JsonArray array=checkpointArray(element,path);
        require(array.size()==expected,"CORE_CHECKPOINT_LAYOUT",path,"Array length does not match this definition");
        float[] values=new float[expected];
        for(int i=0;i<expected;i++)values[i]=(float)checkpointNumber(array.get(i),path+"["+i+"]");
        return values;
    }

    static JsonObject jsonGpuParticleState(CoreGpuParticlePlayback.State gpuState) {
        var obj = new JsonObject();
        obj.addProperty("componentCount", gpuState.componentCount);
        obj.add("componentIds", jsonStrings(Arrays.asList(gpuState.componentIds)));
        var comps = new JsonArray();
        for (int i = 0; i < gpuState.componentCount; i++) {
            var cs = gpuState.components[i];
            var cObj = new JsonObject();
            cObj.addProperty("componentId", cs.componentId);
            cObj.addProperty("aliveCount", cs.aliveCount);
            cObj.addProperty("spawnSequence", cs.spawnSequence);
            cObj.addProperty("originX", cs.originX);
            cObj.addProperty("originY", cs.originY);
            cObj.addProperty("originZ", cs.originZ);
            cObj.addProperty("simTime", cs.simTime);
            cObj.addProperty("phaseVisit", cs.phaseVisit);
            cObj.addProperty("active", cs.active);
            cObj.addProperty("burstEmitted", cs.burstEmitted);
            cObj.addProperty("unprocessedEmission", cs.unprocessedEmission);
            cObj.add("posX", jsonFloats(cs.posX));
            cObj.add("posY", jsonFloats(cs.posY));
            cObj.add("posZ", jsonFloats(cs.posZ));
            cObj.add("previousPosX", jsonFloats(cs.previousPosX));
            cObj.add("previousPosY", jsonFloats(cs.previousPosY));
            cObj.add("previousPosZ", jsonFloats(cs.previousPosZ));
            cObj.add("velX", jsonFloats(cs.velX));
            cObj.add("velY", jsonFloats(cs.velY));
            cObj.add("velZ", jsonFloats(cs.velZ));
            cObj.add("age", jsonFloats(cs.age));
            cObj.add("previousAge", jsonFloats(cs.previousAge));
            cObj.add("lifetime", jsonFloats(cs.lifetime));
            cObj.add("size", jsonFloats(cs.size));
            cObj.add("baseSize", jsonFloats(cs.baseSize));
            cObj.add("colorR", jsonFloats(cs.colorR));
            cObj.add("colorG", jsonFloats(cs.colorG));
            cObj.add("colorB", jsonFloats(cs.colorB));
            cObj.add("colorA", jsonFloats(cs.colorA));
            cObj.add("baseAlpha", jsonFloats(cs.baseAlpha));
            cObj.add("flipbookPosition", jsonFloats(cs.flipbookPosition));
            cObj.add("seed", jsonLongs(cs.seed));
            cObj.add("spawnIndices", jsonLongs(cs.spawnIndices));
            cObj.add("phaseVisits", jsonLongs(cs.phaseVisits));
            cObj.add("rotation", jsonFloats(cs.rotation));
            comps.add(cObj);
        }
        obj.add("components", comps);
        return obj;
    }

    static JsonObject jsonMeshState(CoreMeshPlayback.State meshState) {
        var obj = new JsonObject();
        obj.addProperty("count", meshState.count);
        obj.add("meshComponentIds", jsonStrings(Arrays.asList(meshState.meshComponentIds)));
        obj.add("simTimes", jsonNumbers(meshState.simTimes));
        obj.add("phaseVisits", jsonLongs(meshState.phaseVisits));
        obj.add("active", jsonBooleans(meshState.active));

        var clothArray = new JsonArray();
        for (int i = 0; i < meshState.count; i++) {
            var cs = meshState.clothSnapshots[i];
            if (cs == null) {
                clothArray.add(JsonNull.INSTANCE);
            } else {
                var cObj = new JsonObject();
                cObj.addProperty("simulationTime", cs.simulationTime);
                cObj.addProperty("fieldOriginX", cs.fieldOriginX);
                cObj.addProperty("fieldOriginY", cs.fieldOriginY);
                cObj.addProperty("fieldOriginZ", cs.fieldOriginZ);
                cObj.addProperty("vertexCount", cs.vertexCount);
                cObj.addProperty("halfEdgeCount", cs.halfEdgeCount);
                cObj.addProperty("faceCount", cs.faceCount);

                cObj.add("posX", jsonNumbers(cs.posX));
                cObj.add("posY", jsonNumbers(cs.posY));
                cObj.add("posZ", jsonNumbers(cs.posZ));
                cObj.add("localX", jsonNumbers(cs.localX));
                cObj.add("localY", jsonNumbers(cs.localY));
                cObj.add("localZ", jsonNumbers(cs.localZ));
                cObj.add("prevX", jsonNumbers(cs.prevX));
                cObj.add("prevY", jsonNumbers(cs.prevY));
                cObj.add("prevZ", jsonNumbers(cs.prevZ));
                cObj.add("velX", jsonNumbers(cs.velX));
                cObj.add("velY", jsonNumbers(cs.velY));
                cObj.add("velZ", jsonNumbers(cs.velZ));
                cObj.add("invMass", jsonNumbers(cs.invMass));
                cObj.add("u", jsonFloats(cs.u));
                cObj.add("v", jsonFloats(cs.v));
                cObj.add("vertexHalfEdge", jsonInts(cs.vertexHalfEdge));
                cObj.add("isPinned", jsonBooleans(cs.isPinned));
                cObj.add("vertexActive", jsonBooleans(cs.vertexActive));

                cObj.add("edgeOrigin", jsonInts(cs.edgeOrigin));
                cObj.add("edgeTwin", jsonInts(cs.edgeTwin));
                cObj.add("edgeNext", jsonInts(cs.edgeNext));
                cObj.add("edgePrev", jsonInts(cs.edgePrev));
                cObj.add("edgeFace", jsonInts(cs.edgeFace));
                cObj.add("edgeRestLength", jsonNumbers(cs.edgeRestLength));
                cObj.add("edgeActive", jsonBooleans(cs.edgeActive));
                if (cs.edgeCutBoundary != null) {
                    cObj.add("edgeCutBoundary", jsonBooleans(cs.edgeCutBoundary));
                }
                if (cs.edgeIsShear != null) {
                    cObj.add("edgeIsShear", jsonBooleans(cs.edgeIsShear));
                }

                cObj.add("faceHalfEdge", jsonInts(cs.faceHalfEdge));
                cObj.add("faceActive", jsonBooleans(cs.faceActive));
                if (cs.faceRestArea != null) {
                    cObj.add("faceRestArea", jsonNumbers(cs.faceRestArea));
                }
                clothArray.add(cObj);
            }
        }
        obj.add("clothSnapshots", clothArray);

        var rodArray = new JsonArray();
        for (int i = 0; i < meshState.count; i++) {
            var rs = meshState.rodSnapshots[i];
            if (rs == null) {
                rodArray.add(JsonNull.INSTANCE);
            } else {
                var rObj = new JsonObject();
                rObj.addProperty("nodeCount", rs.nodeCount);
                rObj.addProperty("segmentCount", rs.segmentCount);
                rObj.addProperty("junctionCount", rs.junctionCount);
                rObj.addProperty("simulationTime", rs.simulationTime);
                rObj.addProperty("fieldOriginX", rs.fieldOriginX);
                rObj.addProperty("fieldOriginY", rs.fieldOriginY);
                rObj.addProperty("fieldOriginZ", rs.fieldOriginZ);
                rObj.addProperty("hasSeed", rs.hasSeed);
                rObj.addProperty("seedRightX", rs.seedRightX == 0.0 ? 0.0 : rs.seedRightX);
                rObj.addProperty("seedRightY", rs.seedRightY == 0.0 ? 0.0 : rs.seedRightY);
                rObj.addProperty("seedRightZ", rs.seedRightZ == 0.0 ? 0.0 : rs.seedRightZ);

                rObj.add("posX", jsonNumbers(rs.posX));
                rObj.add("posY", jsonNumbers(rs.posY));
                rObj.add("posZ", jsonNumbers(rs.posZ));
                rObj.add("localX", jsonNumbers(rs.localX));
                rObj.add("localY", jsonNumbers(rs.localY));
                rObj.add("localZ", jsonNumbers(rs.localZ));
                rObj.add("prevX", jsonNumbers(rs.prevX));
                rObj.add("prevY", jsonNumbers(rs.prevY));
                rObj.add("prevZ", jsonNumbers(rs.prevZ));
                rObj.add("velX", jsonNumbers(rs.velX));
                rObj.add("velY", jsonNumbers(rs.velY));
                rObj.add("velZ", jsonNumbers(rs.velZ));
                rObj.add("invMass", jsonNumbers(rs.invMass));
                rObj.add("isPinned", jsonBooleans(rs.isPinned));
                rObj.add("nodeActive", jsonBooleans(rs.nodeActive));

                rObj.add("segNodeA", jsonInts(rs.segNodeA));
                rObj.add("segNodeB", jsonInts(rs.segNodeB));
                rObj.add("segRestLength", jsonNumbers(rs.segRestLength));
                rObj.add("segActive", jsonBooleans(rs.segActive));
                rObj.add("segRadius", jsonNumbers(rs.segRadius));
                rObj.add("segLambda", jsonNumbers(rs.segLambda));

                rObj.add("junctionNode1", jsonInts(rs.junctionNode1));
                rObj.add("junctionNode2", jsonInts(rs.junctionNode2));
                rObj.add("junctionNode3", jsonInts(rs.junctionNode3));
                rObj.add("junctionSegA", jsonInts(rs.junctionSegA));
                rObj.add("junctionSegB", jsonInts(rs.junctionSegB));
                rObj.add("junctionRestAngle", jsonNumbers(rs.junctionRestAngle));
                rObj.add("junctionLambda", jsonNumbers(rs.junctionLambda));
                rObj.add("junctionActive", jsonBooleans(rs.junctionActive));

                rodArray.add(rObj);
            }
        }
        obj.add("rodSnapshots", rodArray);

        return obj;
    }

    static JsonArray jsonBooleans(boolean[] values) {
        var result=new JsonArray(); for(boolean value:values)result.add(value); return result;
    }

    static JsonArray jsonStrings(Collection<String> values) {
        var result=new JsonArray(); for(String value:values)result.add(value); return result;
    }

    static JsonArray jsonVec(Vec3 vector) {
        if(vector==null)return null;
        var result=new JsonArray(); result.add(vector.x()); result.add(vector.y()); result.add(vector.z()); return result;
    }

    static JsonObject jsonDoubleMap(Map<String,Double> values) {
        var result=new JsonObject();
        values.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry-> {
            require(entry.getKey()!=null&&!entry.getKey().isEmpty()&&entry.getValue()!=null&&Double.isFinite(entry.getValue()),
                    "CORE_CHECKPOINT_STATE","checkpoint.parameters","Parameter names and values must be valid");
            result.addProperty(entry.getKey(),entry.getValue());
        });
        return result;
    }

    static JsonElement jsonPayload(SignalPayload payload) {
        if(payload==null)return com.google.gson.JsonNull.INSTANCE;
        var result=new JsonObject(); result.add("position",jsonVec(payload.position())); result.add("normal",jsonVec(payload.normal()));
        result.add("direction",jsonVec(payload.direction())); result.add("parameters",jsonDoubleMap(payload.parameters())); return result;
    }

    static JsonObject jsonRetargetPaths(Map<String,Path> paths) {
        var result=new JsonObject();
        paths.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry-> {
            Path path=entry.getValue();
            require(path.kind().equals("CUBIC_BEZIER")&&path.segments().size()==1,
                    "CORE_CHECKPOINT_PATH",entry.getKey(),"Only retargeted cubic paths can be checkpointed here");
            var encoded=new JsonObject(); encoded.addProperty("id",path.id()); encoded.addProperty("space",path.space().name());
            encoded.addProperty("arcLength",path.arcLength()); encoded.addProperty("resumeProgress",path.resumeProgressForCheckpoint());
            encoded.add("heldPosition",jsonVec(path.heldPositionForCheckpoint())); encoded.add("seedRight",jsonVec(path.seedRightForCheckpoint()));
            encoded.add("seedUp",jsonVec(path.seedUpForCheckpoint())); encoded.add("seedForward",jsonVec(path.seedForwardForCheckpoint()));
            encoded.addProperty("fixedRetargetFrame",path.fixedRetargetFrameForCheckpoint());
            var segments=new JsonArray();
            for(var segment:path.segments()) {
                var points=new JsonObject(); points.add("p0",jsonVec(segment.p0())); points.add("p1",jsonVec(segment.p1()));
                points.add("p2",jsonVec(segment.p2())); points.add("p3",jsonVec(segment.p3())); segments.add(points);
            }
            encoded.add("segments",segments); result.add(entry.getKey(),encoded);
        });
        return result;
    }

    static JsonElement jsonEventQueue(ParticleEventQueue queue) {
        if(queue==null)return com.google.gson.JsonNull.INSTANCE;
        var result=new JsonObject(); result.addProperty("droppedCount",queue.droppedCount);
        var events=new JsonArray();
        for(int i=0;i<queue.count;i++) {
            int slot=(queue.head+i)%queue.types.length; var event=new JsonObject();
            event.addProperty("type",queue.types[slot].name()); event.addProperty("componentId",queue.componentIds[slot]);
            event.addProperty("particleType",queue.particleTypes[slot]);
            if(queue.subEmitterIds[slot]==null)event.add("subEmitterId",com.google.gson.JsonNull.INSTANCE);
            else event.addProperty("subEmitterId",queue.subEmitterIds[slot]);
            event.addProperty("spawnIndex",queue.spawnIndices[slot]); event.addProperty("phaseVisit",queue.phaseVisits[slot]);
            event.addProperty("generation",queue.generations[slot]); event.addProperty("effectTime",queue.effectTimes[slot]);
            event.addProperty("age",queue.ages[slot]); event.addProperty("lifetime",queue.lifetimes[slot]);
            event.add("position",jsonVec(new Vec3(queue.x[slot],queue.y[slot],queue.z[slot])));
            event.add("velocity",jsonVec(new Vec3(queue.velocityX[slot],queue.velocityY[slot],queue.velocityZ[slot])));
            event.add("normal",jsonVec(new Vec3(queue.normalX[slot],queue.normalY[slot],queue.normalZ[slot])));
            events.add(event);
        }
        result.add("events",events); return result;
    }

    static JsonElement parseCheckpointJson(String source) {
        try(JsonReader reader=new JsonReader(new StringReader(source))) {
            reader.setLenient(false);
            JsonElement value=readCheckpointValue(reader,0);
            require(reader.peek()==JsonToken.END_DOCUMENT,"CORE_CHECKPOINT_JSON","checkpoint","Trailing content after checkpoint JSON");
            return value;
        } catch(IOException|NumberFormatException error) {
            throw new CoreException("CORE_CHECKPOINT_JSON","checkpoint","Malformed checkpoint JSON: "+error.getMessage());
        }
    }

    static JsonElement readCheckpointValue(JsonReader reader,int depth) throws IOException {
        require(depth<=64,"CORE_CHECKPOINT_JSON","checkpoint","JSON nesting limit exceeded");
        return switch(reader.peek()) {
            case BEGIN_OBJECT -> {
                var object=new JsonObject(); reader.beginObject();
                while(reader.hasNext()) {
                    String name=reader.nextName();
                    require(!object.has(name),"CORE_CHECKPOINT_JSON","checkpoint","Duplicate JSON key: "+name);
                    object.add(name,readCheckpointValue(reader,depth+1));
                }
                reader.endObject(); yield object;
            }
            case BEGIN_ARRAY -> {
                var array=new JsonArray(); reader.beginArray();
                while(reader.hasNext())array.add(readCheckpointValue(reader,depth+1));
                reader.endArray(); yield array;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> {
                var number=new BigDecimal(reader.nextString());
                require(Double.isFinite(number.doubleValue()),"CORE_CHECKPOINT_SCHEMA","checkpoint","Finite numbers required");
                yield new JsonPrimitive(number);
            }
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NULL -> { reader.nextNull(); yield com.google.gson.JsonNull.INSTANCE; }
            default -> throw new CoreException("CORE_CHECKPOINT_JSON","checkpoint","Expected JSON value");
        };
    }

    static String definitionFingerprint(String sourceJson) {
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(sourceJson.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch(NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 is unavailable",impossible); }
    }

    static JsonObject checkpointObject(JsonElement element,String path,String... fields) {
        return checkpointObject(element, path, false, fields);
    }

    /** Missing-required-field errors can be suppressed for staged/gated fields
     *  (e.g. executionRevision is absent on pre-revision checkpoints and is
     *  reported by the dedicated revision gate instead). */
    static JsonObject checkpointObject(JsonElement element,String path,boolean allowMissingRequired,String... fields) {
        require(element!=null&&element.isJsonObject(),"CORE_CHECKPOINT_SCHEMA",path,"Object required");
        JsonObject object=element.getAsJsonObject();
        if(fields.length>0) {
            var allowed=Set.of(fields);
            for(String key:object.keySet())require(allowed.contains(key),"CORE_CHECKPOINT_SCHEMA",path+"."+key,"Unknown checkpoint field");
            if(!allowMissingRequired)
                for(String key:fields)require(object.has(key),"CORE_CHECKPOINT_SCHEMA",path+"."+key,"Required checkpoint field is missing");
        }
        return object;
    }

    static String checkpointString(JsonObject object,String key) {
        JsonElement element=object.get(key);
        require(element!=null&&element.isJsonPrimitive()&&element.getAsJsonPrimitive().isString()&&!element.getAsString().isEmpty(),
                "CORE_CHECKPOINT_SCHEMA",key,"Nonempty string required");
        return element.getAsString();
    }

    static double checkpointNumber(JsonObject object,String key) { return checkpointNumber(object.get(key),key); }

    static double checkpointNumber(JsonElement element,String path) {
        require(element!=null&&element.isJsonPrimitive()&&element.getAsJsonPrimitive().isNumber(),"CORE_CHECKPOINT_SCHEMA",path,"Number required");
        double number=element.getAsDouble();
        require(Double.isFinite(number),"CORE_CHECKPOINT_SCHEMA",path,"Finite number required");
        return number;
    }

    static long checkpointLong(JsonElement element,String path,long min,long max) {
        require(element!=null&&element.isJsonPrimitive()&&element.getAsJsonPrimitive().isNumber(),"CORE_CHECKPOINT_SCHEMA",path,"Integer required");
        long value;
        try { value=element.getAsBigDecimal().longValueExact(); }
        catch(ArithmeticException|NumberFormatException error) { throw new CoreException("CORE_CHECKPOINT_SCHEMA",path,"Integer is outside the supported range"); }
        require(value>=min&&value<=max,"CORE_CHECKPOINT_SCHEMA",path,"Integer is outside the supported range");
        return value;
    }

    static boolean checkpointBoolean(JsonElement element,String path) {
        require(element!=null&&element.isJsonPrimitive()&&element.getAsJsonPrimitive().isBoolean(),"CORE_CHECKPOINT_SCHEMA",path,"Boolean required");
        return element.getAsBoolean();
    }

    static JsonArray checkpointArray(JsonElement element,String path) {
        require(element!=null&&element.isJsonArray(),"CORE_CHECKPOINT_SCHEMA",path,"Array required"); return element.getAsJsonArray();
    }

    static double[] checkpointNumbers(JsonElement element,String path,int expected) {
        JsonArray array=checkpointArray(element,path);
        require(array.size()==expected,"CORE_CHECKPOINT_LAYOUT",path,"Array length does not match this definition");
        double[] values=new double[expected];
        for(int i=0;i<expected;i++)values[i]=checkpointNumber(array.get(i),path+"["+i+"]");
        return values;
    }

    static long[] checkpointLongs(JsonElement element,String path,int expected,long min,long max) {
        JsonArray array=checkpointArray(element,path);
        require(array.size()==expected,"CORE_CHECKPOINT_LAYOUT",path,"Array length does not match this definition");
        long[] values=new long[expected];
        for(int i=0;i<expected;i++)values[i]=checkpointLong(array.get(i),path+"["+i+"]",min,max);
        return values;
    }

    static int[] checkpointInts(JsonElement element,String path,int expected) {
        long[] longs=checkpointLongs(element,path,expected,Integer.MIN_VALUE,Integer.MAX_VALUE);
        int[] values=new int[expected]; for(int i=0;i<expected;i++)values[i]=(int)longs[i]; return values;
    }

    static boolean[] checkpointBooleans(JsonElement element,String path,int expected) {
        JsonArray array=checkpointArray(element,path);
        require(array.size()==expected,"CORE_CHECKPOINT_LAYOUT",path,"Array length does not match this definition");
        boolean[] values=new boolean[expected];
        for(int i=0;i<expected;i++)values[i]=checkpointBoolean(array.get(i),path+"["+i+"]");
        return values;
    }

    static List<String> checkpointStringList(JsonElement element,String path) {
        JsonArray array=checkpointArray(element,path); var result=new ArrayList<String>(array.size());
        for(int i=0;i<array.size();i++) {
            JsonElement value=array.get(i);
            require(value.isJsonPrimitive()&&value.getAsJsonPrimitive().isString(),"CORE_CHECKPOINT_SCHEMA",path+"["+i+"]","String required");
            result.add(value.getAsString());
        }
        return result;
    }

    static <T extends Enum<T>> T checkpointEnum(Class<T> type,JsonElement element,String path) {
        require(element!=null&&element.isJsonPrimitive()&&element.getAsJsonPrimitive().isString(),"CORE_CHECKPOINT_SCHEMA",path,"Enum token required");
        try { return Enum.valueOf(type,element.getAsString()); }
        catch(IllegalArgumentException error) { throw new CoreException("CORE_CHECKPOINT_SCHEMA",path,"Unknown enum token"); }
    }

    static Vec3 checkpointVec(JsonElement element,String path,boolean nullable) {
        if(element==null||element.isJsonNull()) {
            require(nullable,"CORE_CHECKPOINT_SCHEMA",path,"Vector is required"); return null;
        }
        JsonArray array=checkpointArray(element,path);
        require(array.size()==3,"CORE_CHECKPOINT_SCHEMA",path,"Vector requires three numbers");
        return new Vec3(checkpointNumber(array.get(0),path+"[0]"),checkpointNumber(array.get(1),path+"[1]"),checkpointNumber(array.get(2),path+"[2]"));
    }

    static SignalPayload checkpointPayload(JsonElement element,String path) {
        if(element==null||element.isJsonNull())return null;
        var payload=checkpointObject(element,path,"position","normal","direction","parameters");
        Vec3 position=checkpointVec(payload.get("position"),path+".position",true);
        Vec3 normal=checkpointVec(payload.get("normal"),path+".normal",true);
        Vec3 direction=checkpointVec(payload.get("direction"),path+".direction",true);
        JsonObject parameters=checkpointObject(payload.get("parameters"),path+".parameters");
        var values=new LinkedHashMap<String,Double>();
        for(var entry:parameters.entrySet())values.put(entry.getKey(),checkpointNumber(entry.getValue(),path+".parameters."+entry.getKey()));
        return new SignalPayload(position,normal,direction,values);
    }

    static void checkpointCopy(double[] source,double[] destination) { System.arraycopy(source,0,destination,0,destination.length); }

    static Path checkpointRetargetPath(JsonElement element,String path) {
        var object=checkpointObject(element,path,"id","space","arcLength","resumeProgress","heldPosition","seedRight","seedUp","seedForward","fixedRetargetFrame","segments");
        String id=checkpointString(object,"id"); Space space=checkpointEnum(Space.class,object.get("space"),path+".space");
        boolean arcLength=checkpointBoolean(object.get("arcLength"),path+".arcLength");
        double progress=checkpointNumber(object,"resumeProgress");
        Vec3 held=checkpointVec(object.get("heldPosition"),path+".heldPosition",false);
        Vec3 right=checkpointVec(object.get("seedRight"),path+".seedRight",false);
        Vec3 up=checkpointVec(object.get("seedUp"),path+".seedUp",false);
        Vec3 forward=checkpointVec(object.get("seedForward"),path+".seedForward",false);
        boolean fixed=checkpointBoolean(object.get("fixedRetargetFrame"),path+".fixedRetargetFrame");
        JsonArray encodedSegments=checkpointArray(object.get("segments"),path+".segments");
        var segments=new ArrayList<Segment>(encodedSegments.size());
        for(int i=0;i<encodedSegments.size();i++) {
            var segment=checkpointObject(encodedSegments.get(i),path+".segments["+i+"]","p0","p1","p2","p3");
            segments.add(new Segment(checkpointVec(segment.get("p0"),path+".segments["+i+"].p0",false),
                    checkpointVec(segment.get("p1"),path+".segments["+i+"].p1",false),
                    checkpointVec(segment.get("p2"),path+".segments["+i+"].p2",false),
                    checkpointVec(segment.get("p3"),path+".segments["+i+"].p3",false)));
        }
        return Path.restoreRetargeted(id,space,segments,arcLength,progress,held,right,up,forward,fixed);
    }
}
