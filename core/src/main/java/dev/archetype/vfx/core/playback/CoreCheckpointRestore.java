package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.v2.V2ClothInstance;
import dev.archetype.vfx.core.v2.V2RodInstance;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

import static dev.archetype.vfx.core.playback.CoreCheckpointCodec.*;

/** Validates staged checkpoint data before committing it to the live playback modules. */
final class CoreCheckpointRestore {
    private final CorePlaybackContext state;
    private final CoreEmissionPlayback emission;
    private final CoreParticlePlayback particles;
    private final CoreParameterUpdates parameterUpdates;
    private final CoreMeshPlayback meshes;
    private final CoreGpuParticlePlayback gpuParticles;
    private Definition checkpointSourceDefinition;
    private String checkpointDefinitionFingerprint;

    CoreCheckpointRestore(CorePlaybackContext state, CoreEmissionPlayback emission, CoreParticlePlayback particles,
                          CoreParameterUpdates parameterUpdates, CoreMeshPlayback meshes, CoreGpuParticlePlayback gpuParticles) {
        this.state=state; this.emission=emission; this.particles=particles; this.parameterUpdates=parameterUpdates; this.meshes=meshes;
        this.gpuParticles=gpuParticles;
    }

    void restore(PlaybackCheckpoint checkpoint) {
        Objects.requireNonNull(checkpoint,"checkpoint");
        require(this.state.definition.id().equals(checkpoint.definition.id())
                        && this.state.definition.toVdfJson().equals(checkpoint.sourceJson),
                "CORE_CHECKPOINT_DEFINITION","checkpoint","Checkpoint belongs to a different VDF definition");
        require(this.state.parameters.parameterValues.length==checkpoint.parameterValues.length
                        && this.emission.emissionOffsets.length==checkpoint.emissionOffsets.length
                        && this.particles.store.particleSpawnIndices.length==checkpoint.particleSpawnIndices.length
                        && this.particles.store.particleSplineFractions.length==checkpoint.particleSplineFractions.length
                        && this.particles.store.particleSplineAngles.length==checkpoint.particleSplineAngles.length
                        && this.particles.store.particleSplineRadii.length==checkpoint.particleSplineRadii.length
                        && Arrays.equals(this.particles.store.particleComponentIds,checkpoint.definition.components().keySet().toArray(String[]::new))
                        && Arrays.equals(this.particles.store.particlePoolCapacities,checkpoint.definition.components().values().stream()
                                .mapToInt(c->c.emission().particleSimulation()==null?0:c.emission().particleSimulation().capacity()).toArray()),
                "CORE_CHECKPOINT_LAYOUT","checkpoint","Checkpoint layout does not match this instance");
        require(checkpoint.definition.phases().containsKey(checkpoint.phaseId)
                        && Double.isFinite(checkpoint.effectTime) && checkpoint.effectTime>=0
                        && Double.isFinite(checkpoint.phaseTime) && checkpoint.phaseTime>=0
                        && checkpoint.queuedSignals.size()<=this.state.phaseState.pendingSignals.length,
                "CORE_CHECKPOINT_STATE","checkpoint","Checkpoint state is invalid");

        this.state.definition=checkpoint.definition; this.state.rebuildOutgoing();
        this.state.phaseState.status=checkpoint.status; this.state.phaseState.phaseId=checkpoint.phaseId; this.state.phaseState.effectTime=checkpoint.effectTime; this.state.phaseState.phaseTime=checkpoint.phaseTime;
        this.state.phaseState.phaseVisit=checkpoint.phaseVisit; this.state.phaseState.transitionCount=checkpoint.transitionCount; this.state.parameters.parameterVersion=checkpoint.parameterVersion;
        this.particles.store.particleDroppedCount=checkpoint.particleDroppedCount; this.particles.store.particleRandomSeed=checkpoint.particleRandomSeed;
        if (this.gpuParticles != null) {
            this.gpuParticles.setParticleRandomSeed(checkpoint.particleRandomSeed);
        }
        this.state.phaseState.anchor=checkpoint.anchor; this.state.phaseState.anchorNormal=checkpoint.anchorNormal; this.state.phaseState.anchorDirection=checkpoint.anchorDirection;
        this.state.phaseState.lastSignal=checkpoint.lastSignal;
        this.state.parameters.activeParameters.clear(); this.state.parameters.activeParameters.putAll(checkpoint.activeParameters);
        this.state.instancePaths.clear(); this.state.instancePaths.putAll(checkpoint.instancePaths);
        this.state.componentTargetPaths.clear(); this.state.componentTargetPaths.putAll(checkpoint.componentTargetPaths);
        this.state.phaseState.transitionsTaken.clear(); this.state.phaseState.transitionsTaken.addAll(checkpoint.transitionsTaken);
        System.arraycopy(checkpoint.parameterValues,0,this.state.parameters.parameterValues,0,this.state.parameters.parameterValues.length);
        System.arraycopy(checkpoint.emissionOffsets,0,this.emission.emissionOffsets,0,this.emission.emissionOffsets.length);
        System.arraycopy(checkpoint.particleProcessedTotals,0,this.emission.particleProcessedTotals,0,this.emission.particleProcessedTotals.length);
        this.state.surfaceProviders.clear();this.state.surfaceProviders.putAll(checkpoint.surfaceProviders);
        System.arraycopy(checkpoint.particlePoolCursors,0,this.particles.store.particlePoolCursors,0,this.particles.store.particlePoolCursors.length);
        System.arraycopy(checkpoint.particleFlipbookOffsets,0,this.particles.store.particleFlipbookOffsets,0,this.particles.store.particleFlipbookOffsets.length);
        System.arraycopy(checkpoint.particleTrailHeads,0,this.particles.store.particleTrailHeads,0,this.particles.store.particleTrailHeads.length);
        System.arraycopy(checkpoint.particleTrailCounts,0,this.particles.store.particleTrailCounts,0,this.particles.store.particleTrailCounts.length);
        System.arraycopy(checkpoint.particleTrailNextSampleIndices,0,this.particles.store.particleTrailNextSampleIndices,0,this.particles.store.particleTrailNextSampleIndices.length);
        System.arraycopy(checkpoint.particleTrailTimes,0,this.particles.store.particleTrailTimes,0,this.particles.store.particleTrailTimes.length);
        System.arraycopy(checkpoint.particleTrailX,0,this.particles.store.particleTrailX,0,this.particles.store.particleTrailX.length);
        System.arraycopy(checkpoint.particleTrailY,0,this.particles.store.particleTrailY,0,this.particles.store.particleTrailY.length);
        System.arraycopy(checkpoint.particleTrailZ,0,this.particles.store.particleTrailZ,0,this.particles.store.particleTrailZ.length);
        System.arraycopy(checkpoint.particleDeathReported,0,this.particles.store.particleDeathReported,0,this.particles.store.particleDeathReported.length);
        System.arraycopy(checkpoint.particleSpeedBelowReported,0,this.particles.store.particleSpeedBelowReported,0,this.particles.store.particleSpeedBelowReported.length);
        System.arraycopy(checkpoint.particleDistanceTravelled,0,this.particles.store.particleDistanceTravelled,0,this.particles.store.particleDistanceTravelled.length);
        System.arraycopy(checkpoint.particleSpawnIndices,0,this.particles.store.particleSpawnIndices,0,this.particles.store.particleSpawnIndices.length);
        System.arraycopy(checkpoint.particlePhaseVisits,0,this.particles.store.particlePhaseVisits,0,this.particles.store.particlePhaseVisits.length);
        System.arraycopy(checkpoint.particleBirthTimes,0,this.particles.store.particleBirthTimes,0,this.particles.store.particleBirthTimes.length);
        System.arraycopy(checkpoint.particleLifetimes,0,this.particles.store.particleLifetimes,0,this.particles.store.particleLifetimes.length);
        System.arraycopy(checkpoint.particleSegmentStartTimes,0,this.particles.store.particleSegmentStartTimes,0,this.particles.store.particleSegmentStartTimes.length);
        System.arraycopy(checkpoint.particleIntegratedTimes,0,this.particles.store.particleIntegratedTimes,0,this.particles.store.particleIntegratedTimes.length);
        System.arraycopy(checkpoint.particleInitialRotations,0,this.particles.store.particleInitialRotations,0,this.particles.store.particleInitialRotations.length);
        System.arraycopy(checkpoint.particleAngularVelocities,0,this.particles.store.particleAngularVelocities,0,this.particles.store.particleAngularVelocities.length);
        System.arraycopy(checkpoint.particleX0,0,this.particles.store.particleX0,0,this.particles.store.particleX0.length);
        System.arraycopy(checkpoint.particleY0,0,this.particles.store.particleY0,0,this.particles.store.particleY0.length);
        System.arraycopy(checkpoint.particleZ0,0,this.particles.store.particleZ0,0,this.particles.store.particleZ0.length);
        System.arraycopy(checkpoint.particleVx0,0,this.particles.store.particleVx0,0,this.particles.store.particleVx0.length);
        System.arraycopy(checkpoint.particleVy0,0,this.particles.store.particleVy0,0,this.particles.store.particleVy0.length);
        System.arraycopy(checkpoint.particleVz0,0,this.particles.store.particleVz0,0,this.particles.store.particleVz0.length);
        System.arraycopy(checkpoint.particleForceX,0,this.particles.store.particleForceX,0,this.particles.store.particleForceX.length);
        System.arraycopy(checkpoint.particleForceY,0,this.particles.store.particleForceY,0,this.particles.store.particleForceY.length);
        System.arraycopy(checkpoint.particleForceZ,0,this.particles.store.particleForceZ,0,this.particles.store.particleForceZ.length);
        System.arraycopy(checkpoint.particleForceVx,0,this.particles.store.particleForceVx,0,this.particles.store.particleForceVx.length);
        System.arraycopy(checkpoint.particleForceVy,0,this.particles.store.particleForceVy,0,this.particles.store.particleForceVy.length);
        System.arraycopy(checkpoint.particleForceVz,0,this.particles.store.particleForceVz,0,this.particles.store.particleForceVz.length);
        System.arraycopy(checkpoint.particleSplineFractions,0,this.particles.store.particleSplineFractions,0,this.particles.store.particleSplineFractions.length);
        System.arraycopy(checkpoint.particleSplineAngles,0,this.particles.store.particleSplineAngles,0,this.particles.store.particleSplineAngles.length);
        System.arraycopy(checkpoint.particleSplineRadii,0,this.particles.store.particleSplineRadii,0,this.particles.store.particleSplineRadii.length);
        System.arraycopy(checkpoint.particleAx,0,this.particles.store.particleAx,0,this.particles.store.particleAx.length);
        System.arraycopy(checkpoint.particleAy,0,this.particles.store.particleAy,0,this.particles.store.particleAy.length);
        System.arraycopy(checkpoint.particleAz,0,this.particles.store.particleAz,0,this.particles.store.particleAz.length);
        System.arraycopy(checkpoint.particleDrags,0,this.particles.store.particleDrags,0,this.particles.store.particleDrags.length);
        this.particles.store.particleEventQueue=checkpoint.particleEventQueue==null?null:new ParticleEventQueue(checkpoint.particleEventQueue);
        this.particles.rebuildParticlePoolAllocationState();
        this.state.phaseState.clearPendingSignals();
        for(var queued:checkpoint.queuedSignals) {
            this.state.phaseState.pendingSignals[this.state.phaseState.pendingSignalTail]=queued.name(); this.state.phaseState.pendingPayloads[this.state.phaseState.pendingSignalTail]=queued.payload();
            this.state.phaseState.pendingSignalTail=(this.state.phaseState.pendingSignalTail+1)%this.state.phaseState.pendingSignals.length; this.state.phaseState.pendingSignalCount++;
        }
        if (this.meshes != null && checkpoint.meshState != null) {
            this.meshes.restoreState(checkpoint.meshState);
        }
        if (this.gpuParticles != null && checkpoint.gpuParticleState != null) {
            this.gpuParticles.restoreState(checkpoint.gpuParticleState);
        }
    }

    private String checkpointDefinitionFingerprint() {
        if(checkpointDefinitionFingerprint==null)checkpointDefinitionFingerprint=definitionFingerprint(this.state.definition.toVdfJson());
        return checkpointDefinitionFingerprint;
    }

    PlaybackCheckpoint decodeCheckpoint(String json) {
        require(json!=null&&json.length()<=64*1024*1024,"CORE_CHECKPOINT_SIZE","checkpoint","Checkpoint JSON exceeds the 64-million-character limit");
        JsonElement parsed=parseCheckpointJson(json);
        // Allow-list includes executionRevision for schema-10 checkpoints, but
        // a MISSING revision must surface as CORE_CHECKPOINT_REVISION (execution
        // law), not a generic missing-field schema error — the require below the
        // schema gate owns that diagnostic.
        var root=checkpointObject(parsed,"checkpoint",true,"format","schemaVersion","executionRevision","definitionId","definitionFingerprint","state");
        require(checkpointString(root,"format").equals("archetype-vfx-core-checkpoint"),
                "CORE_CHECKPOINT_FORMAT","checkpoint.format","Unknown checkpoint format");
        long schemaVersion=checkpointLong(root.get("schemaVersion"),"checkpoint.schemaVersion",Long.MIN_VALUE,Long.MAX_VALUE);
        if(schemaVersion<10)
            throw new CoreException("CORE_CHECKPOINT_REVISION","checkpoint.schemaVersion",
                    "Checkpoint was written by an older execution law (schema "+schemaVersion
                            +", no executionRevision) and cannot continue under the current law; restart from the authored asset");
        require(schemaVersion==10,
                "CORE_CHECKPOINT_VERSION","checkpoint.schemaVersion","Unsupported checkpoint schema version");
        require(root.has("executionRevision"),
                "CORE_CHECKPOINT_REVISION","checkpoint.executionRevision",
                "Checkpoint predates the execution-law revision identity and cannot continue; restart from the authored asset");
        require(checkpointLong(root.get("executionRevision"),"checkpoint.executionRevision",Long.MIN_VALUE,Long.MAX_VALUE)==CoreCheckpointCodec.EXECUTION_REVISION,
                "CORE_CHECKPOINT_REVISION","checkpoint.executionRevision",
                "Checkpoint execution revision does not match this build's physics law; restart from the authored asset");
        require(checkpointString(root,"definitionId").equals(this.state.definition.id()),
                "CORE_CHECKPOINT_DEFINITION","checkpoint.definitionId","Checkpoint belongs to a different definition");
        require(checkpointString(root,"definitionFingerprint").equals(checkpointDefinitionFingerprint()),
                "CORE_CHECKPOINT_DEFINITION","checkpoint.definitionFingerprint","Checkpoint definition fingerprint does not match");
        String[] baseStateFields={"phaseId","status","effectTime","phaseTime","phaseVisit","transitionCount","parameterVersion","particleDroppedCount",
                "anchor","anchorNormal","anchorDirection","lastSignal","activeParameters","transitionsTaken","queuedSignals","parameterValues",
                "emissionOffsets","particleProcessedTotals","particlePoolCursors","particleSpawnIndices","particlePhaseVisits","particleDeathReported",
                "particleBirthTimes","particleLifetimes","particleSegmentStartTimes","particleX0","particleY0","particleZ0","particleVx0","particleVy0",
                "particleVz0","particleAx","particleAy","particleAz","particleDrags","componentTargetPaths","particleEventQueue"};
        String[] stateFields;
        // Schema is pinned to 10 by the revision gate above; older layouts are
        // unreachable. The full field list is the schema-10 layout.
        {
            stateFields=Arrays.copyOf(baseStateFields,baseStateFields.length+4);
            stateFields[baseStateFields.length]="particleRandomSeed";
            stateFields[baseStateFields.length+1]="particleInitialRotations";
            stateFields[baseStateFields.length+2]="particleAngularVelocities";
            stateFields[baseStateFields.length+3]="particleFlipbookOffsets";
            {
                stateFields=Arrays.copyOf(stateFields,stateFields.length+7);
                stateFields[stateFields.length-7]="particleTrailHeads";
                stateFields[stateFields.length-6]="particleTrailCounts";
                stateFields[stateFields.length-5]="particleTrailNextSampleIndices";
                stateFields[stateFields.length-4]="particleTrailTimes";
                stateFields[stateFields.length-3]="particleTrailX";
                stateFields[stateFields.length-2]="particleTrailY";
                stateFields[stateFields.length-1]="particleTrailZ";
            }
            {
                stateFields=Arrays.copyOf(stateFields,stateFields.length+1);
                stateFields[stateFields.length-1]="particleIntegratedTimes";
            }
            {
                int base=stateFields.length;
                stateFields=Arrays.copyOf(stateFields,base+6);
                stateFields[base]="particleForceX";stateFields[base+1]="particleForceY";stateFields[base+2]="particleForceZ";
                stateFields[base+3]="particleForceVx";stateFields[base+4]="particleForceVy";stateFields[base+5]="particleForceVz";
            }
            if(this.particles.store.particleSplineFractions.length>0) {
                int base=stateFields.length;stateFields=Arrays.copyOf(stateFields,base+3);
                stateFields[base]="particleSplineFractions";stateFields[base+1]="particleSplineAngles";stateFields[base+2]="particleSplineRadii";
            }
            {
                int base=stateFields.length;stateFields=Arrays.copyOf(stateFields,base+2);
                stateFields[base]="particleSpeedBelowReported";stateFields[base+1]="particleDistanceTravelled";
            }
        }
        if(this.meshes!=null&&this.meshes.hasMeshes()&&root.get("state").isJsonObject()&&root.get("state").getAsJsonObject().has("meshState")) {
            int base=stateFields.length;stateFields=Arrays.copyOf(stateFields,base+1);
            stateFields[base]="meshState";
        }
        if (this.gpuParticles != null && this.gpuParticles.hasParticles()) {
            require(root.get("state").isJsonObject() && root.get("state").getAsJsonObject().has("gpuParticleState"),
                    "CORE_CHECKPOINT_STATE", "checkpoint.state.gpuParticleState",
                    "Missing GPU_PARTICLE state for definition containing GPU_PARTICLE components: " + this.state.definition.id());
            int base = stateFields.length;
            stateFields = Arrays.copyOf(stateFields, base + 1);
            stateFields[base] = "gpuParticleState";
        }
        var state=checkpointObject(root.get("state"),"checkpoint.state",stateFields);
        String restoredPhase=checkpointString(state,"phaseId");
        require(this.state.definition.phases().containsKey(restoredPhase),"CORE_CHECKPOINT_STATE","checkpoint.state.phaseId","Unknown phase");
        EffectStatus restoredStatus=checkpointEnum(EffectStatus.class,state.get("status"),"checkpoint.state.status");
        double restoredEffectTime=checkpointNumber(state,"effectTime"),restoredPhaseTime=checkpointNumber(state,"phaseTime");
        require(restoredEffectTime>=0&&restoredPhaseTime>=0,"CORE_CHECKPOINT_STATE","checkpoint.state","Clock values cannot be negative");
        long restoredPhaseVisit=checkpointLong(state.get("phaseVisit"),"checkpoint.state.phaseVisit",0,Long.MAX_VALUE);
        long restoredTransitions=checkpointLong(state.get("transitionCount"),"checkpoint.state.transitionCount",0,Long.MAX_VALUE);
        long restoredParameterVersion=checkpointLong(state.get("parameterVersion"),"checkpoint.state.parameterVersion",0,Long.MAX_VALUE);
        long restoredParticleDrops=checkpointLong(state.get("particleDroppedCount"),"checkpoint.state.particleDroppedCount",0,Long.MAX_VALUE);
        long restoredParticleRandomSeed=schemaVersion==1?0L:checkpointLong(state.get("particleRandomSeed"),"checkpoint.state.particleRandomSeed",Long.MIN_VALUE,Long.MAX_VALUE);
        Vec3 restoredAnchor=checkpointVec(state.get("anchor"),"checkpoint.state.anchor",false);
        Vec3 restoredAnchorNormal=checkpointVec(state.get("anchorNormal"),"checkpoint.state.anchorNormal",false);
        Vec3 restoredAnchorDirection=checkpointVec(state.get("anchorDirection"),"checkpoint.state.anchorDirection",false);
        SignalPayload restoredLastSignal=checkpointPayload(state.get("lastSignal"),"checkpoint.state.lastSignal");

        var staged=PlaybackEngine.start(this.state.definition,restoredAnchor,this.state.resolver);
        var stagedRuntime=staged.checkpoints;
        stagedRuntime.state.phaseState.phaseId=restoredPhase; stagedRuntime.state.phaseState.status=restoredStatus; stagedRuntime.state.phaseState.effectTime=restoredEffectTime; stagedRuntime.state.phaseState.phaseTime=restoredPhaseTime;
        stagedRuntime.state.phaseState.phaseVisit=restoredPhaseVisit; stagedRuntime.state.phaseState.transitionCount=restoredTransitions; stagedRuntime.state.parameters.parameterVersion=restoredParameterVersion;
        stagedRuntime.particles.store.particleDroppedCount=restoredParticleDrops; stagedRuntime.particles.store.particleRandomSeed=restoredParticleRandomSeed;
        if (stagedRuntime.gpuParticles != null) {
            stagedRuntime.gpuParticles.setParticleRandomSeed(restoredParticleRandomSeed);
        }
        stagedRuntime.state.phaseState.anchorNormal=restoredAnchorNormal; stagedRuntime.state.phaseState.anchorDirection=restoredAnchorDirection;
        stagedRuntime.state.phaseState.lastSignal=restoredLastSignal;
        stagedRuntime.state.parameters.activeParameters.clear();
        var active=checkpointObject(state.get("activeParameters"),"checkpoint.state.activeParameters");
        for(var entry:active.entrySet()) {
            require(this.state.definition.parameterSpecs().containsKey(entry.getKey()),"CORE_CHECKPOINT_STATE","checkpoint.state.activeParameters."+entry.getKey(),"Unknown parameter");
            stagedRuntime.state.parameters.activeParameters.put(entry.getKey(),checkpointNumber(entry.getValue(),"checkpoint.state.activeParameters."+entry.getKey()));
        }
        if(checkpointSourceDefinition==null)checkpointSourceDefinition=VdfLoader.load(this.state.definition.toVdfJson());
        Definition sourceDefinition=checkpointSourceDefinition;
        Definition restoredDefinition=VdfLoader.bind(sourceDefinition,stagedRuntime.state.parameters.activeParameters);
        stagedRuntime.state.definition=restoredDefinition; stagedRuntime.state.rebuildOutgoing();
        var transitionList=checkpointStringList(state.get("transitionsTaken"),"checkpoint.state.transitionsTaken");
        require(transitionList.size()<=CorePhaseMachine.TRANSITION_HISTORY_LIMIT,"CORE_CHECKPOINT_STATE","checkpoint.state.transitionsTaken","Transition history exceeds its limit");
        stagedRuntime.state.phaseState.transitionsTaken.clear(); stagedRuntime.state.phaseState.transitionsTaken.addAll(transitionList);
        var queuedSignals=checkpointArray(state.get("queuedSignals"),"checkpoint.state.queuedSignals");
        require(queuedSignals.size()<=stagedRuntime.state.phaseState.pendingSignals.length,"CORE_CHECKPOINT_STATE","checkpoint.state.queuedSignals","Pending signal queue exceeds its limit");
        for(JsonElement queuedElement:queuedSignals) {
            var queued=checkpointObject(queuedElement,"checkpoint.state.queuedSignals[]","name","payload");
            stagedRuntime.state.phaseState.pendingSignals[stagedRuntime.state.phaseState.pendingSignalTail]=checkpointString(queued,"name");
            stagedRuntime.state.phaseState.pendingPayloads[stagedRuntime.state.phaseState.pendingSignalTail]=checkpointPayload(queued.get("payload"),"checkpoint.state.queuedSignals[].payload");
            stagedRuntime.state.phaseState.pendingSignalTail=(stagedRuntime.state.phaseState.pendingSignalTail+1)%stagedRuntime.state.phaseState.pendingSignals.length; stagedRuntime.state.phaseState.pendingSignalCount++;
        }
        checkpointCopy(checkpointNumbers(state.get("parameterValues"),"checkpoint.state.parameterValues",stagedRuntime.state.parameters.parameterValues.length),stagedRuntime.state.parameters.parameterValues);
        for(int i=0;i<stagedRuntime.state.parameters.parameterValues.length;i++) {
            double value=stagedRuntime.state.parameters.parameterValues[i],clamped=this.state.definition.parameterLayout().slot(i).clamp(value);
            require(Double.compare(value,clamped)==0,"CORE_CHECKPOINT_STATE","checkpoint.state.parameterValues["+i+"]","Parameter value is outside its declared range");
        }
        for(var entry:stagedRuntime.state.parameters.activeParameters.entrySet()) {
            int slot=this.state.definition.parameterLayout().indexOf(entry.getKey());
            require(slot>=0&&Double.compare(entry.getValue(),stagedRuntime.state.parameters.parameterValues[slot])==0,
                    "CORE_CHECKPOINT_STATE","checkpoint.state.activeParameters."+entry.getKey(),"Active parameter disagrees with its stored slot value");
        }
        checkpointCopy(checkpointNumbers(state.get("emissionOffsets"),"checkpoint.state.emissionOffsets",stagedRuntime.emission.emissionOffsets.length),stagedRuntime.emission.emissionOffsets);
        double[] processed=checkpointNumbers(state.get("particleProcessedTotals"),"checkpoint.state.particleProcessedTotals",stagedRuntime.emission.particleProcessedTotals.length);
        for(int i=0;i<processed.length;i++)require(processed[i]>=0,"CORE_CHECKPOINT_STATE","checkpoint.state.particleProcessedTotals["+i+"]","Emission total cannot be negative");
        checkpointCopy(processed,stagedRuntime.emission.particleProcessedTotals);
        int[] cursors=checkpointInts(state.get("particlePoolCursors"),"checkpoint.state.particlePoolCursors",stagedRuntime.particles.store.particlePoolCursors.length);
        for(int i=0;i<cursors.length;i++)require(cursors[i]>=0&&(stagedRuntime.particles.store.particlePoolCapacities[i]==0?cursors[i]==0:cursors[i]<stagedRuntime.particles.store.particlePoolCapacities[i]),
                "CORE_CHECKPOINT_STATE","checkpoint.state.particlePoolCursors["+i+"]","Particle pool cursor is outside its configured capacity");
        System.arraycopy(cursors,0,stagedRuntime.particles.store.particlePoolCursors,0,cursors.length);
        long[] spawnIndices=checkpointLongs(state.get("particleSpawnIndices"),"checkpoint.state.particleSpawnIndices",stagedRuntime.particles.store.particleSpawnIndices.length,-1,Long.MAX_VALUE);
        long[] visits=checkpointLongs(state.get("particlePhaseVisits"),"checkpoint.state.particlePhaseVisits",stagedRuntime.particles.store.particlePhaseVisits.length,0,Long.MAX_VALUE);
        boolean[] deathReported=checkpointBooleans(state.get("particleDeathReported"),"checkpoint.state.particleDeathReported",stagedRuntime.particles.store.particleDeathReported.length);
        boolean[] speedBelowReported=schemaVersion>=9
                ?checkpointBooleans(state.get("particleSpeedBelowReported"),"checkpoint.state.particleSpeedBelowReported",stagedRuntime.particles.store.particleSpeedBelowReported.length)
                :new boolean[stagedRuntime.particles.store.particleSpeedBelowReported.length];
        double[] distanceTravelled=schemaVersion>=9
                ?checkpointNumbers(state.get("particleDistanceTravelled"),"checkpoint.state.particleDistanceTravelled",stagedRuntime.particles.store.particleDistanceTravelled.length)
                :new double[stagedRuntime.particles.store.particleDistanceTravelled.length];
        for(int i=0;i<distanceTravelled.length;i++)require(distanceTravelled[i]>=0,
                "CORE_CHECKPOINT_STATE","checkpoint.state.particleDistanceTravelled["+i+"]","Accumulated particle distance cannot be negative");
        double[] births=checkpointNumbers(state.get("particleBirthTimes"),"checkpoint.state.particleBirthTimes",stagedRuntime.particles.store.particleBirthTimes.length);
        double[] lifetimes=checkpointNumbers(state.get("particleLifetimes"),"checkpoint.state.particleLifetimes",stagedRuntime.particles.store.particleLifetimes.length);
        double[] segments=checkpointNumbers(state.get("particleSegmentStartTimes"),"checkpoint.state.particleSegmentStartTimes",stagedRuntime.particles.store.particleSegmentStartTimes.length);
        double[] integratedTimes=schemaVersion>=6
                ?checkpointNumbers(state.get("particleIntegratedTimes"),"checkpoint.state.particleIntegratedTimes",stagedRuntime.particles.store.particleIntegratedTimes.length)
                :segments.clone();
        for(int i=0;i<spawnIndices.length;i++) if(spawnIndices[i]>=0) {
            require(births[i]>=0&&births[i]<=restoredEffectTime+CorePhaseMachine.EPSILON&&lifetimes[i]>=0
                            &&segments[i]>=births[i]-CorePhaseMachine.EPSILON&&segments[i]<=restoredEffectTime+CorePhaseMachine.EPSILON
                            &&integratedTimes[i]>=segments[i]-CorePhaseMachine.EPSILON&&integratedTimes[i]<=restoredEffectTime+CorePhaseMachine.EPSILON,
                    "CORE_CHECKPOINT_STATE","checkpoint.state.particleSpawnIndices["+i+"]","Invalid live particle clock state");
        }
        System.arraycopy(spawnIndices,0,stagedRuntime.particles.store.particleSpawnIndices,0,spawnIndices.length);
        System.arraycopy(visits,0,stagedRuntime.particles.store.particlePhaseVisits,0,visits.length);
        System.arraycopy(deathReported,0,stagedRuntime.particles.store.particleDeathReported,0,deathReported.length);
        System.arraycopy(speedBelowReported,0,stagedRuntime.particles.store.particleSpeedBelowReported,0,speedBelowReported.length);
        checkpointCopy(distanceTravelled,stagedRuntime.particles.store.particleDistanceTravelled);
        checkpointCopy(births,stagedRuntime.particles.store.particleBirthTimes); checkpointCopy(lifetimes,stagedRuntime.particles.store.particleLifetimes);
        checkpointCopy(segments,stagedRuntime.particles.store.particleSegmentStartTimes);
        checkpointCopy(integratedTimes,stagedRuntime.particles.store.particleIntegratedTimes);
        if(schemaVersion>=3) {
            double[] rotations=checkpointNumbers(state.get("particleInitialRotations"),"checkpoint.state.particleInitialRotations",stagedRuntime.particles.store.particleInitialRotations.length);
            double[] angularVelocities=checkpointNumbers(state.get("particleAngularVelocities"),"checkpoint.state.particleAngularVelocities",stagedRuntime.particles.store.particleAngularVelocities.length);
            for(int i=0;i<rotations.length;i++) {
                require(Math.abs(rotations[i])<=1_000_000.0+Math.PI*2.0,"CORE_CHECKPOINT_STATE","checkpoint.state.particleInitialRotations["+i+"]","Particle rotation is outside the supported range");
                require(Math.abs(angularVelocities[i])<=2_000.0,"CORE_CHECKPOINT_STATE","checkpoint.state.particleAngularVelocities["+i+"]","Particle angular velocity is outside the supported range");
            }
            checkpointCopy(rotations,stagedRuntime.particles.store.particleInitialRotations); checkpointCopy(angularVelocities,stagedRuntime.particles.store.particleAngularVelocities);
        }
        if(schemaVersion>=4) {
            long[] offsets=checkpointLongs(state.get("particleFlipbookOffsets"),"checkpoint.state.particleFlipbookOffsets",
                    stagedRuntime.particles.store.particleFlipbookOffsets.length,0,255);
            for(int componentIndex=0;componentIndex<stagedRuntime.particles.store.particlePoolCapacities.length;componentIndex++) {
                var component=stagedRuntime.state.definition.components().get(stagedRuntime.particles.store.particleComponentIds[componentIndex]);
                var simulation=component.emission().particleSimulation();
                int frameCount=simulation==null||simulation.flipbook()==null?1:
                        stagedRuntime.state.definition.materials().get(component.material()).spec().surface().flipbook().frameCount();
                int start=stagedRuntime.particles.store.particlePoolOffsets[componentIndex];
                int end=start+stagedRuntime.particles.store.particlePoolCapacities[componentIndex];
                for(int slot=start;slot<end;slot++) {
                    require(offsets[slot]<frameCount,"CORE_CHECKPOINT_STATE","checkpoint.state.particleFlipbookOffsets["+slot+"]",
                            "Flipbook offset exceeds the component atlas frame count");
                    stagedRuntime.particles.store.particleFlipbookOffsets[slot]=(int)offsets[slot];
                }
            }
        }
        if(schemaVersion>=5) {
            int[] heads=checkpointInts(state.get("particleTrailHeads"),"checkpoint.state.particleTrailHeads",stagedRuntime.particles.store.particleTrailHeads.length);
            int[] counts=checkpointInts(state.get("particleTrailCounts"),"checkpoint.state.particleTrailCounts",stagedRuntime.particles.store.particleTrailCounts.length);
            long[] nextSamples=checkpointLongs(state.get("particleTrailNextSampleIndices"),"checkpoint.state.particleTrailNextSampleIndices",
                    stagedRuntime.particles.store.particleTrailNextSampleIndices.length,0,Long.MAX_VALUE);
            double[] times=checkpointNumbers(state.get("particleTrailTimes"),"checkpoint.state.particleTrailTimes",stagedRuntime.particles.store.particleTrailTimes.length);
            double[] trailX=checkpointNumbers(state.get("particleTrailX"),"checkpoint.state.particleTrailX",stagedRuntime.particles.store.particleTrailX.length);
            double[] trailY=checkpointNumbers(state.get("particleTrailY"),"checkpoint.state.particleTrailY",stagedRuntime.particles.store.particleTrailY.length);
            double[] trailZ=checkpointNumbers(state.get("particleTrailZ"),"checkpoint.state.particleTrailZ",stagedRuntime.particles.store.particleTrailZ.length);
            for(int componentIndex=0;componentIndex<stagedRuntime.particles.store.particlePoolCapacities.length;componentIndex++) {
                int maxPoints=stagedRuntime.particles.store.particleTrailMaxPoints[componentIndex];
                int start=stagedRuntime.particles.store.particlePoolOffsets[componentIndex],end=start+stagedRuntime.particles.store.particlePoolCapacities[componentIndex];
                for(int slot=start;slot<end;slot++) {
                    require(counts[slot]>=0&&counts[slot]<=maxPoints&&heads[slot]>=0
                                    &&(maxPoints==0?heads[slot]==0:heads[slot]<maxPoints)
                                    &&(maxPoints>0||nextSamples[slot]==0),
                            "CORE_CHECKPOINT_STATE","checkpoint.state.particleTrailCounts["+slot+"]","Trail ring state is outside its configured capacity");
                    int oldest=counts[slot]==maxPoints&&maxPoints>0?heads[slot]:0;
                    int base=stagedRuntime.particles.trails.trailParticleBase(componentIndex,slot);
                    double previous=Double.NEGATIVE_INFINITY;
                    for(int n=0;n<counts[slot];n++) {
                        int index=base+(oldest+n)%maxPoints;
                        require(times[index]>=births[slot]-CorePhaseMachine.EPSILON&&times[index]<=restoredEffectTime+CorePhaseMachine.EPSILON
                                        &&times[index]+CorePhaseMachine.EPSILON>=previous,
                                "CORE_CHECKPOINT_STATE","checkpoint.state.particleTrailTimes["+index+"]","Trail timestamps must be ordered within the checkpoint time range");
                        previous=times[index];
                    }
                }
            }
            System.arraycopy(heads,0,stagedRuntime.particles.store.particleTrailHeads,0,heads.length);
            System.arraycopy(counts,0,stagedRuntime.particles.store.particleTrailCounts,0,counts.length);
            System.arraycopy(nextSamples,0,stagedRuntime.particles.store.particleTrailNextSampleIndices,0,nextSamples.length);
            checkpointCopy(times,stagedRuntime.particles.store.particleTrailTimes);checkpointCopy(trailX,stagedRuntime.particles.store.particleTrailX);
            checkpointCopy(trailY,stagedRuntime.particles.store.particleTrailY);checkpointCopy(trailZ,stagedRuntime.particles.store.particleTrailZ);
        }
        checkpointCopy(checkpointNumbers(state.get("particleX0"),"checkpoint.state.particleX0",stagedRuntime.particles.store.particleX0.length),stagedRuntime.particles.store.particleX0);
        checkpointCopy(checkpointNumbers(state.get("particleY0"),"checkpoint.state.particleY0",stagedRuntime.particles.store.particleY0.length),stagedRuntime.particles.store.particleY0);
        checkpointCopy(checkpointNumbers(state.get("particleZ0"),"checkpoint.state.particleZ0",stagedRuntime.particles.store.particleZ0.length),stagedRuntime.particles.store.particleZ0);
        checkpointCopy(checkpointNumbers(state.get("particleVx0"),"checkpoint.state.particleVx0",stagedRuntime.particles.store.particleVx0.length),stagedRuntime.particles.store.particleVx0);
        checkpointCopy(checkpointNumbers(state.get("particleVy0"),"checkpoint.state.particleVy0",stagedRuntime.particles.store.particleVy0.length),stagedRuntime.particles.store.particleVy0);
        checkpointCopy(checkpointNumbers(state.get("particleVz0"),"checkpoint.state.particleVz0",stagedRuntime.particles.store.particleVz0.length),stagedRuntime.particles.store.particleVz0);
        if(schemaVersion>=7) {
            checkpointCopy(checkpointNumbers(state.get("particleForceX"),"checkpoint.state.particleForceX",stagedRuntime.particles.store.particleForceX.length),stagedRuntime.particles.store.particleForceX);
            checkpointCopy(checkpointNumbers(state.get("particleForceY"),"checkpoint.state.particleForceY",stagedRuntime.particles.store.particleForceY.length),stagedRuntime.particles.store.particleForceY);
            checkpointCopy(checkpointNumbers(state.get("particleForceZ"),"checkpoint.state.particleForceZ",stagedRuntime.particles.store.particleForceZ.length),stagedRuntime.particles.store.particleForceZ);
            checkpointCopy(checkpointNumbers(state.get("particleForceVx"),"checkpoint.state.particleForceVx",stagedRuntime.particles.store.particleForceVx.length),stagedRuntime.particles.store.particleForceVx);
            checkpointCopy(checkpointNumbers(state.get("particleForceVy"),"checkpoint.state.particleForceVy",stagedRuntime.particles.store.particleForceVy.length),stagedRuntime.particles.store.particleForceVy);
            checkpointCopy(checkpointNumbers(state.get("particleForceVz"),"checkpoint.state.particleForceVz",stagedRuntime.particles.store.particleForceVz.length),stagedRuntime.particles.store.particleForceVz);
        } else {
            System.arraycopy(stagedRuntime.particles.store.particleX0,0,stagedRuntime.particles.store.particleForceX,0,stagedRuntime.particles.store.particleForceX.length);
            System.arraycopy(stagedRuntime.particles.store.particleY0,0,stagedRuntime.particles.store.particleForceY,0,stagedRuntime.particles.store.particleForceY.length);
            System.arraycopy(stagedRuntime.particles.store.particleZ0,0,stagedRuntime.particles.store.particleForceZ,0,stagedRuntime.particles.store.particleForceZ.length);
            System.arraycopy(stagedRuntime.particles.store.particleVx0,0,stagedRuntime.particles.store.particleForceVx,0,stagedRuntime.particles.store.particleForceVx.length);
            System.arraycopy(stagedRuntime.particles.store.particleVy0,0,stagedRuntime.particles.store.particleForceVy,0,stagedRuntime.particles.store.particleForceVy.length);
            System.arraycopy(stagedRuntime.particles.store.particleVz0,0,stagedRuntime.particles.store.particleForceVz,0,stagedRuntime.particles.store.particleForceVz.length);
            if(schemaVersion<7) {
                for(int componentIndex=0;componentIndex<stagedRuntime.particles.store.particlePoolCapacities.length;componentIndex++) {
                    int start=stagedRuntime.particles.store.particlePoolOffsets[componentIndex],end=start+stagedRuntime.particles.store.particlePoolCapacities[componentIndex];
                    var simulation=this.state.definition.components().get(stagedRuntime.particles.store.particleComponentIds[componentIndex]).emission().particleSimulation();
                    if(simulation==null||simulation.forceFields().isEmpty())continue;
                    for(int slot=start;slot<end;slot++)
                        if(stagedRuntime.particles.store.particleIntegratedTimes[slot]>stagedRuntime.particles.store.particleSegmentStartTimes[slot])
                            stagedRuntime.particles.store.particleSegmentStartTimes[slot]=stagedRuntime.particles.store.particleIntegratedTimes[slot];
                }
            }
        }
        if(schemaVersion>=8&&stagedRuntime.particles.store.particleSplineFractions.length>0) {
            for(String name:new String[]{"particleSplineFractions","particleSplineAngles","particleSplineRadii"}) {
                double[] values=checkpointNumbers(state.get(name),"checkpoint.state."+name,stagedRuntime.particles.store.particleSplineFractions.length);
                for(double value:values)require(value>=0&&value<=1,"CORE_CHECKPOINT_STATE",name,"Spline material coordinates must be within [0,1]");
                checkpointCopy(values,name.equals("particleSplineFractions")?stagedRuntime.particles.store.particleSplineFractions:name.equals("particleSplineAngles")?stagedRuntime.particles.store.particleSplineAngles:stagedRuntime.particles.store.particleSplineRadii);
            }
        }
        checkpointCopy(checkpointNumbers(state.get("particleAx"),"checkpoint.state.particleAx",stagedRuntime.particles.store.particleAx.length),stagedRuntime.particles.store.particleAx);
        checkpointCopy(checkpointNumbers(state.get("particleAy"),"checkpoint.state.particleAy",stagedRuntime.particles.store.particleAy.length),stagedRuntime.particles.store.particleAy);
        checkpointCopy(checkpointNumbers(state.get("particleAz"),"checkpoint.state.particleAz",stagedRuntime.particles.store.particleAz.length),stagedRuntime.particles.store.particleAz);
        checkpointCopy(checkpointNumbers(state.get("particleDrags"),"checkpoint.state.particleDrags",stagedRuntime.particles.store.particleDrags.length),stagedRuntime.particles.store.particleDrags);
        stagedRuntime.rebuildParameterizedPaths();
        var targets=checkpointObject(state.get("componentTargetPaths"),"checkpoint.state.componentTargetPaths");
        for(var entry:targets.entrySet()) {
            require(stagedRuntime.state.componentIndices.containsKey(entry.getKey()),"CORE_CHECKPOINT_PATH","checkpoint.state.componentTargetPaths."+entry.getKey(),"Unknown component");
            var component=restoredDefinition.components().get(entry.getKey());
            require(component.path()!=null,"CORE_CHECKPOINT_PATH","checkpoint.state.componentTargetPaths."+entry.getKey(),"Component has no authored path");
            Path path=checkpointRetargetPath(entry.getValue(),"checkpoint.state.componentTargetPaths."+entry.getKey());
            require(path.id().equals(component.path())&&path.space()==restoredDefinition.paths().get(component.path()).space(),
                    "CORE_CHECKPOINT_PATH","checkpoint.state.componentTargetPaths."+entry.getKey(),"Retargeted path does not match the component's authored path");
            stagedRuntime.state.componentTargetPaths.put(entry.getKey(),path);
        }
        stagedRuntime.particles.store.particleEventQueue=checkpointEventQueue(state.get("particleEventQueue"),stagedRuntime);
        if(this.meshes!=null&&state.has("meshState")) {
            var decodedMeshState=decodeMeshState(state.get("meshState"),stagedRuntime);
            staged.meshes.restoreState(decodedMeshState);
        }
        if (this.gpuParticles != null && state.has("gpuParticleState")) {
            var decodedGpuState = decodeGpuParticleState(state.get("gpuParticleState"), stagedRuntime);
            staged.gpuParticles.restoreState(decodedGpuState);
        }
        return new PlaybackCheckpoint(staged,false);
    }

    void rebuildParameterizedPaths() {
        this.state.instancePaths.clear(); this.state.instancePaths.putAll(this.state.definition.paths());
        for(var entry:new ArrayList<>(this.state.instancePaths.entrySet()))
            if(entry.getValue().hasDynamicControlPoints())
                this.state.instancePaths.put(entry.getKey(),entry.getValue().withParameters(this.state.parameters.parameterValues,this.state.parameters.exprStack));
    }

    static ParticleEventQueue checkpointEventQueue(JsonElement element,CoreCheckpointRestore stagedRuntime) {
        if(element==null||element.isJsonNull())return null;
        var encoded=checkpointObject(element,"checkpoint.state.particleEventQueue","droppedCount","events");
        var events=checkpointArray(encoded.get("events"),"checkpoint.state.particleEventQueue.events");
        require(events.size()<=CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY,"CORE_CHECKPOINT_STATE","checkpoint.state.particleEventQueue.events","Particle event queue exceeds its limit");
        var queue=new ParticleEventQueue(); queue.droppedCount=checkpointLong(encoded.get("droppedCount"),"checkpoint.state.particleEventQueue.droppedCount",0,Long.MAX_VALUE);
        for(int i=0;i<events.size();i++) {
            String path="checkpoint.state.particleEventQueue.events["+i+"]";
            var event=checkpointObject(events.get(i),path,"type","componentId","particleType","subEmitterId","spawnIndex","phaseVisit","generation","effectTime","age","lifetime","position","velocity","normal");
            ParticleEventType type=checkpointEnum(ParticleEventType.class,event.get("type"),path+".type");
            String componentId=checkpointString(event,"componentId"),particleType=checkpointString(event,"particleType");
            Integer componentIndex=stagedRuntime.state.componentIndices.get(componentId);
            require(componentIndex!=null&&stagedRuntime.state.definition.components().get(componentId).emission().particleSimulation()!=null,
                    "CORE_CHECKPOINT_STATE",path+".componentId","Event references a component without particle simulation");
            var component=stagedRuntime.state.definition.components().get(componentId);
            String expectedParticleType=component.emission().motion().particleType();
            if(Model.DEFAULT_PARTICLE_TYPE_ID.equals(expectedParticleType)) {
                // A checkpoint can outlive the adapter that resolved the neutral default.
                particleType=expectedParticleType;
            } else {
                require(expectedParticleType.equals(particleType),"CORE_CHECKPOINT_STATE",path+".particleType","Event particle type does not match its component");
            }
            JsonElement encodedSubEmitter=event.get("subEmitterId"); String subEmitterId=null;
            if(!encodedSubEmitter.isJsonNull()) {
                require(encodedSubEmitter.isJsonPrimitive()&&encodedSubEmitter.getAsJsonPrimitive().isString()&&!encodedSubEmitter.getAsString().isEmpty(),
                        "CORE_CHECKPOINT_SCHEMA",path+".subEmitterId","Nonempty string or null required");
                subEmitterId=encodedSubEmitter.getAsString();
            }
            var routes=component.emission().particleSimulation().subEmitters();
            String expectedRoute=switch(type) {
                case BIRTH -> routes.onBirth(); case COLLISION -> routes.onCollision(); case DEATH -> routes.onDeath();
                case SPEED_BELOW -> routes.onSpeedBelow(); case DISTANCE_STEP -> routes.onDistanceStep();
            };
            require(Objects.equals(expectedRoute,subEmitterId),"CORE_CHECKPOINT_STATE",path+".subEmitterId","Event route does not match the definition");
            long spawnIndex=checkpointLong(event.get("spawnIndex"),path+".spawnIndex",0,Long.MAX_VALUE);
            long phaseVisit=checkpointLong(event.get("phaseVisit"),path+".phaseVisit",0,Long.MAX_VALUE);
            int generation=(int)checkpointLong(event.get("generation"),path+".generation",0,Integer.MAX_VALUE);
            double eventTime=checkpointNumber(event,"effectTime"),age=checkpointNumber(event,"age"),lifetime=checkpointNumber(event,"lifetime");
            require(eventTime>=0&&eventTime<=stagedRuntime.state.phaseState.effectTime+CorePhaseMachine.EPSILON&&age>=0&&lifetime>=0&&age<=lifetime+CorePhaseMachine.EPSILON,
                    "CORE_CHECKPOINT_STATE",path,"Invalid particle event clock values");
            Vec3 position=checkpointVec(event.get("position"),path+".position",false);
            Vec3 velocity=checkpointVec(event.get("velocity"),path+".velocity",false);
            Vec3 normal=checkpointVec(event.get("normal"),path+".normal",false);
            int slot=i;
            queue.types[slot]=type; queue.componentIds[slot]=componentId; queue.particleTypes[slot]=particleType; queue.subEmitterIds[slot]=subEmitterId;
            queue.spawnIndices[slot]=spawnIndex; queue.phaseVisits[slot]=phaseVisit; queue.generations[slot]=generation;
            queue.effectTimes[slot]=eventTime; queue.ages[slot]=age; queue.lifetimes[slot]=lifetime;
            queue.x[slot]=position.x(); queue.y[slot]=position.y(); queue.z[slot]=position.z();
            queue.velocityX[slot]=velocity.x(); queue.velocityY[slot]=velocity.y(); queue.velocityZ[slot]=velocity.z();
            queue.normalX[slot]=normal.x(); queue.normalY[slot]=normal.y(); queue.normalZ[slot]=normal.z();
        }
        queue.count=events.size();
        return queue;
    }

    static CoreMeshPlayback.State decodeMeshState(JsonElement element, CoreCheckpointRestore stagedRuntime) {
        var obj = checkpointObject(element, "checkpoint.state.meshState", "count", "meshComponentIds", "simTimes", "phaseVisits", "active", "clothSnapshots", "rodSnapshots");
        int count = (int) checkpointLong(obj.get("count"), "checkpoint.state.meshState.count", 0, MeshFrameBuffer.MAX_MESH_COMPONENTS);
        require(stagedRuntime.meshes != null && count == stagedRuntime.meshes.count, "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.meshState.count", "Mesh component count mismatch");

        var compIdsList = checkpointStringList(obj.get("meshComponentIds"), "checkpoint.state.meshState.meshComponentIds");
        require(compIdsList.size() == count, "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.meshState.meshComponentIds", "Mesh component id count mismatch");
        String[] meshComponentIds = compIdsList.toArray(new String[0]);
        for (int i = 0; i < count; i++) {
            require(meshComponentIds[i].equals(stagedRuntime.meshes.meshComponentIds[i]), "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.meshState.meshComponentIds[" + i + "]", "Mesh component id mismatch");
        }

        double[] simTimes = checkpointNumbers(obj.get("simTimes"), "checkpoint.state.meshState.simTimes", count);
        long[] phaseVisits = checkpointLongs(obj.get("phaseVisits"), "checkpoint.state.meshState.phaseVisits", count, 0, Long.MAX_VALUE);
        boolean[] active = checkpointBooleans(obj.get("active"), "checkpoint.state.meshState.active", count);

        var clothArray = checkpointArray(obj.get("clothSnapshots"), "checkpoint.state.meshState.clothSnapshots");
        require(clothArray.size() == count, "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.meshState.clothSnapshots", "Cloth snapshot count mismatch");
        var clothSnapshots = new V2ClothInstance.Snapshot[count];
        for (int i = 0; i < count; i++) {
            JsonElement cElem = clothArray.get(i);
            if (cElem.isJsonNull()) {
                require(stagedRuntime.meshes.clothInstances[i] == null, "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.meshState.clothSnapshots[" + i + "]", "Expected cloth instance");
            } else {
                require(stagedRuntime.meshes.clothInstances[i] != null, "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.meshState.clothSnapshots[" + i + "]", "Unexpected cloth snapshot for rod");
                var cObj = checkpointObject(cElem, "checkpoint.state.meshState.clothSnapshots[" + i + "]");
                double simTime = checkpointNumber(cObj.get("simulationTime"), "simulationTime");
                double fOriginX = checkpointNumber(cObj.get("fieldOriginX"), "fieldOriginX");
                double fOriginY = checkpointNumber(cObj.get("fieldOriginY"), "fieldOriginY");
                double fOriginZ = checkpointNumber(cObj.get("fieldOriginZ"), "fieldOriginZ");
                int vCount = (int) checkpointLong(cObj.get("vertexCount"), "vertexCount", 1, MeshFrameBuffer.MAX_VERTICES_PER_COMPONENT);
                int heCount = (int) checkpointLong(cObj.get("halfEdgeCount"), "halfEdgeCount", 1, 65536);
                int fCount = (int) checkpointLong(cObj.get("faceCount"), "faceCount", 1, MeshFrameBuffer.MAX_TRIANGLES_PER_COMPONENT);

                double[] posX = checkpointNumbers(cObj.get("posX"), "posX", vCount);
                double[] posY = checkpointNumbers(cObj.get("posY"), "posY", vCount);
                double[] posZ = checkpointNumbers(cObj.get("posZ"), "posZ", vCount);
                double[] localX = checkpointNumbers(cObj.get("localX"), "localX", vCount);
                double[] localY = checkpointNumbers(cObj.get("localY"), "localY", vCount);
                double[] localZ = checkpointNumbers(cObj.get("localZ"), "localZ", vCount);
                double[] prevX = checkpointNumbers(cObj.get("prevX"), "prevX", vCount);
                double[] prevY = checkpointNumbers(cObj.get("prevY"), "prevY", vCount);
                double[] prevZ = checkpointNumbers(cObj.get("prevZ"), "prevZ", vCount);
                double[] velX = checkpointNumbers(cObj.get("velX"), "velX", vCount);
                double[] velY = checkpointNumbers(cObj.get("velY"), "velY", vCount);
                double[] velZ = checkpointNumbers(cObj.get("velZ"), "velZ", vCount);
                double[] invMass = checkpointNumbers(cObj.get("invMass"), "invMass", vCount);
                float[] u = checkpointFloats(cObj.get("u"), "u", vCount);
                float[] v = checkpointFloats(cObj.get("v"), "v", vCount);
                int[] vHalfEdge = checkpointInts(cObj.get("vertexHalfEdge"), "vertexHalfEdge", vCount);
                boolean[] isPinned = checkpointBooleans(cObj.get("isPinned"), "isPinned", vCount);
                boolean[] vActive = checkpointBooleans(cObj.get("vertexActive"), "vertexActive", vCount);

                int[] edgeOrigin = checkpointInts(cObj.get("edgeOrigin"), "edgeOrigin", heCount);
                int[] edgeTwin = checkpointInts(cObj.get("edgeTwin"), "edgeTwin", heCount);
                int[] edgeNext = checkpointInts(cObj.get("edgeNext"), "edgeNext", heCount);
                int[] edgePrev = checkpointInts(cObj.get("edgePrev"), "edgePrev", heCount);
                int[] edgeFace = checkpointInts(cObj.get("edgeFace"), "edgeFace", heCount);
                double[] edgeRestLength = checkpointNumbers(cObj.get("edgeRestLength"), "edgeRestLength", heCount);
                boolean[] edgeActive = checkpointBooleans(cObj.get("edgeActive"), "edgeActive", heCount);
                boolean[] edgeCutBoundary = cObj.has("edgeCutBoundary") ? checkpointBooleans(cObj.get("edgeCutBoundary"), "edgeCutBoundary", heCount) : null;
                boolean[] edgeIsShear = cObj.has("edgeIsShear") ? checkpointBooleans(cObj.get("edgeIsShear"), "edgeIsShear", heCount) : null;

                int[] faceHalfEdge = checkpointInts(cObj.get("faceHalfEdge"), "faceHalfEdge", fCount);
                boolean[] faceActive = checkpointBooleans(cObj.get("faceActive"), "faceActive", fCount);
                double[] faceRestArea = cObj.has("faceRestArea") ? checkpointNumbers(cObj.get("faceRestArea"), "faceRestArea", fCount) : null;

                clothSnapshots[i] = new V2ClothInstance.Snapshot(
                        simTime, fOriginX, fOriginY, fOriginZ,
                        vCount, heCount, fCount,
                        posX, posY, posZ, localX, localY, localZ, prevX, prevY, prevZ, velX, velY, velZ,
                        invMass, u, v, vHalfEdge, isPinned, vActive,
                        edgeOrigin, edgeTwin, edgeNext, edgePrev, edgeFace, edgeRestLength, edgeActive, edgeCutBoundary, edgeIsShear,
                        faceHalfEdge, faceActive, faceRestArea);
            }
        }

        var rodArray = checkpointArray(obj.get("rodSnapshots"), "checkpoint.state.meshState.rodSnapshots");
        require(rodArray.size() == count, "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.meshState.rodSnapshots", "Rod snapshot count mismatch");
        var rodSnapshots = new V2RodInstance.Snapshot[count];
        for (int i = 0; i < count; i++) {
            JsonElement rElem = rodArray.get(i);
            if (rElem.isJsonNull()) {
                require(stagedRuntime.meshes.rodInstances[i] == null, "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.meshState.rodSnapshots[" + i + "]", "Expected rod instance");
            } else {
                require(stagedRuntime.meshes.rodInstances[i] != null, "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.meshState.rodSnapshots[" + i + "]", "Unexpected rod snapshot for cloth");
                var rObj = checkpointObject(rElem, "checkpoint.state.meshState.rodSnapshots[" + i + "]");
                int nCount = (int) checkpointLong(rObj.get("nodeCount"), "nodeCount", 2, 256);
                int sCount = (int) checkpointLong(rObj.get("segmentCount"), "segmentCount", 1, 256);
                int jCount = (int) checkpointLong(rObj.get("junctionCount"), "junctionCount", 0, 256);
                double simTime = checkpointNumber(rObj.get("simulationTime"), "simulationTime");
                double fOriginX = checkpointNumber(rObj.get("fieldOriginX"), "fieldOriginX");
                double fOriginY = checkpointNumber(rObj.get("fieldOriginY"), "fieldOriginY");
                double fOriginZ = checkpointNumber(rObj.get("fieldOriginZ"), "fieldOriginZ");
                boolean hasSeed = checkpointBoolean(rObj.get("hasSeed"), "hasSeed");
                double seedRightX = checkpointNumber(rObj.get("seedRightX"), "seedRightX");
                double seedRightY = checkpointNumber(rObj.get("seedRightY"), "seedRightY");
                double seedRightZ = checkpointNumber(rObj.get("seedRightZ"), "seedRightZ");

                double[] posX = checkpointNumbers(rObj.get("posX"), "posX", nCount);
                double[] posY = checkpointNumbers(rObj.get("posY"), "posY", nCount);
                double[] posZ = checkpointNumbers(rObj.get("posZ"), "posZ", nCount);
                double[] localX = checkpointNumbers(rObj.get("localX"), "localX", nCount);
                double[] localY = checkpointNumbers(rObj.get("localY"), "localY", nCount);
                double[] localZ = checkpointNumbers(rObj.get("localZ"), "localZ", nCount);
                double[] prevX = checkpointNumbers(rObj.get("prevX"), "prevX", nCount);
                double[] prevY = checkpointNumbers(rObj.get("prevY"), "prevY", nCount);
                double[] prevZ = checkpointNumbers(rObj.get("prevZ"), "prevZ", nCount);
                double[] velX = checkpointNumbers(rObj.get("velX"), "velX", nCount);
                double[] velY = checkpointNumbers(rObj.get("velY"), "velY", nCount);
                double[] velZ = checkpointNumbers(rObj.get("velZ"), "velZ", nCount);
                double[] invMass = checkpointNumbers(rObj.get("invMass"), "invMass", nCount);
                boolean[] isPinned = checkpointBooleans(rObj.get("isPinned"), "isPinned", nCount);
                boolean[] nActive = checkpointBooleans(rObj.get("nodeActive"), "nodeActive", nCount);

                int[] segNodeA = checkpointInts(rObj.get("segNodeA"), "segNodeA", sCount);
                int[] segNodeB = checkpointInts(rObj.get("segNodeB"), "segNodeB", sCount);
                double[] segRestLength = checkpointNumbers(rObj.get("segRestLength"), "segRestLength", sCount);
                boolean[] segActive = checkpointBooleans(rObj.get("segActive"), "segActive", sCount);
                double[] segRadius = checkpointNumbers(rObj.get("segRadius"), "segRadius", sCount);
                double[] segLambda = checkpointNumbers(rObj.get("segLambda"), "segLambda", sCount);

                int[] jNode1 = checkpointInts(rObj.get("junctionNode1"), "junctionNode1", jCount);
                int[] jNode2 = checkpointInts(rObj.get("junctionNode2"), "junctionNode2", jCount);
                int[] jNode3 = checkpointInts(rObj.get("junctionNode3"), "junctionNode3", jCount);
                int[] jSegA = checkpointInts(rObj.get("junctionSegA"), "junctionSegA", jCount);
                int[] jSegB = checkpointInts(rObj.get("junctionSegB"), "junctionSegB", jCount);
                double[] jRestAngle = checkpointNumbers(rObj.get("junctionRestAngle"), "junctionRestAngle", jCount);
                double[] jLambda = checkpointNumbers(rObj.get("junctionLambda"), "junctionLambda", jCount);
                boolean[] jActive = checkpointBooleans(rObj.get("junctionActive"), "junctionActive", jCount);

                rodSnapshots[i] = new V2RodInstance.Snapshot(
                        nCount, sCount, jCount, simTime, fOriginX, fOriginY, fOriginZ,
                        hasSeed, seedRightX, seedRightY, seedRightZ,
                        posX, posY, posZ, localX, localY, localZ, prevX, prevY, prevZ, velX, velY, velZ,
                        invMass, isPinned, nActive,
                        segNodeA, segNodeB, segRestLength, segActive, segRadius, segLambda,
                        jNode1, jNode2, jNode3, jSegA, jSegB, jRestAngle, jLambda, jActive,
                        null, null, null, null, null);
            }
        }

        return new CoreMeshPlayback.State(count, meshComponentIds, simTimes, phaseVisits, active, clothSnapshots, rodSnapshots);
    }

    private static CoreGpuParticlePlayback.State decodeGpuParticleState(JsonElement element, CoreCheckpointRestore stagedRuntime) {
        var obj = checkpointObject(element, "checkpoint.state.gpuParticleState");
        int count = (int) checkpointLong(obj.get("componentCount"), "checkpoint.state.gpuParticleState.componentCount", 0, 1024);
        require(stagedRuntime.gpuParticles != null && count == stagedRuntime.gpuParticles.count,
                "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.gpuParticleState.componentCount", "Component count mismatch");
        var idsList = checkpointStringList(obj.get("componentIds"), "checkpoint.state.gpuParticleState.componentIds");
        require(idsList.size() == count, "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.gpuParticleState.componentIds", "Component IDs length mismatch");
        String[] componentIds = idsList.toArray(new String[0]);
        for (int i = 0; i < count; i++) {
            require(componentIds[i].equals(stagedRuntime.gpuParticles.componentIds[i]), "CORE_CHECKPOINT_LAYOUT",
                    "checkpoint.state.gpuParticleState.componentIds[" + i + "]",
                    "Component id mismatch: expected " + stagedRuntime.gpuParticles.componentIds[i] + ", got " + componentIds[i]);
        }
        var compsArray = checkpointArray(obj.get("components"), "checkpoint.state.gpuParticleState.components");
        require(compsArray.size() == count, "CORE_CHECKPOINT_LAYOUT", "checkpoint.state.gpuParticleState.components", "Components length mismatch");
        var snaps = new CoreGpuParticlePlayback.ComponentSnapshot[count];
        for (int i = 0; i < count; i++) {
            var cObj = checkpointObject(compsArray.get(i), "checkpoint.state.gpuParticleState.components[" + i + "]");
            String cid = checkpointString(cObj, "componentId");
            require(cid.equals(componentIds[i]), "CORE_CHECKPOINT_LAYOUT",
                    "checkpoint.state.gpuParticleState.components[" + i + "].componentId",
                    "Component id mismatch: expected " + componentIds[i] + ", got " + cid);
            int capacity = stagedRuntime.gpuParticles.specs[i].capacity();
            int aliveCount = (int) checkpointLong(cObj.get("aliveCount"), "aliveCount", 0, capacity);
            long spawnSequence = checkpointLong(cObj.get("spawnSequence"), "spawnSequence", 0, Long.MAX_VALUE);
            double originX = checkpointNumber(cObj.get("originX"), "originX");
            double originY = checkpointNumber(cObj.get("originY"), "originY");
            double originZ = checkpointNumber(cObj.get("originZ"), "originZ");
            double simTime = checkpointNumber(cObj.get("simTime"), "simTime");
            long phaseVisit = checkpointLong(cObj.get("phaseVisit"), "phaseVisit", 0, Long.MAX_VALUE);
            boolean active = checkpointBoolean(cObj.get("active"), "active");
            boolean burstEmitted = checkpointBoolean(cObj.get("burstEmitted"), "burstEmitted");
            double unprocessedEmission = checkpointNumber(cObj.get("unprocessedEmission"), "unprocessedEmission");

            float[] posX = checkpointFloats(cObj.get("posX"), "posX", aliveCount);
            float[] posY = checkpointFloats(cObj.get("posY"), "posY", aliveCount);
            float[] posZ = checkpointFloats(cObj.get("posZ"), "posZ", aliveCount);
            float[] previousPosX = checkpointFloats(cObj.get("previousPosX"), "previousPosX", aliveCount);
            float[] previousPosY = checkpointFloats(cObj.get("previousPosY"), "previousPosY", aliveCount);
            float[] previousPosZ = checkpointFloats(cObj.get("previousPosZ"), "previousPosZ", aliveCount);
            float[] velX = checkpointFloats(cObj.get("velX"), "velX", aliveCount);
            float[] velY = checkpointFloats(cObj.get("velY"), "velY", aliveCount);
            float[] velZ = checkpointFloats(cObj.get("velZ"), "velZ", aliveCount);
            float[] age = checkpointFloats(cObj.get("age"), "age", aliveCount);
            float[] previousAge = checkpointFloats(cObj.get("previousAge"), "previousAge", aliveCount);
            float[] lifetime = checkpointFloats(cObj.get("lifetime"), "lifetime", aliveCount);
            float[] size = checkpointFloats(cObj.get("size"), "size", aliveCount);
            float[] baseSize = checkpointFloats(cObj.get("baseSize"), "baseSize", aliveCount);
            float[] colorR = checkpointFloats(cObj.get("colorR"), "colorR", aliveCount);
            float[] colorG = checkpointFloats(cObj.get("colorG"), "colorG", aliveCount);
            float[] colorB = checkpointFloats(cObj.get("colorB"), "colorB", aliveCount);
            float[] colorA = checkpointFloats(cObj.get("colorA"), "colorA", aliveCount);
            float[] baseAlpha = checkpointFloats(cObj.get("baseAlpha"), "baseAlpha", aliveCount);
            float[] flipbookPosition = checkpointFloats(cObj.get("flipbookPosition"), "flipbookPosition", aliveCount);
            long[] seed = checkpointLongs(cObj.get("seed"), "seed", aliveCount, Long.MIN_VALUE, Long.MAX_VALUE);
            long[] spawnIndices = checkpointLongs(cObj.get("spawnIndices"), "spawnIndices", aliveCount, 0, Long.MAX_VALUE);
            long maxSpawnIndex = 0;
            for (int j = 0; j < aliveCount; j++) {
                long id = spawnIndices[j];
                require(id > 0, "CORE_CHECKPOINT_STATE",
                        "checkpoint.state.gpuParticleState.components[" + i + "].spawnIndices[" + j + "]",
                        "Particle spawnIndex must be positive: " + id);
                if (id > maxSpawnIndex) {
                    maxSpawnIndex = id;
                }
                for (int k = j + 1; k < aliveCount; k++) {
                    require(spawnIndices[k] != id, "CORE_CHECKPOINT_STATE",
                            "checkpoint.state.gpuParticleState.components[" + i + "].spawnIndices",
                            "Duplicate particle spawnIndex: " + id);
                }
            }
            require(spawnSequence >= maxSpawnIndex, "CORE_CHECKPOINT_STATE",
                    "checkpoint.state.gpuParticleState.components[" + i + "].spawnSequence",
                    "spawnSequence (" + spawnSequence + ") must be >= max(spawnIndices) (" + maxSpawnIndex + ")");
            long[] phaseVisits = checkpointLongs(cObj.get("phaseVisits"), "phaseVisits", aliveCount, 0, Long.MAX_VALUE);
            float[] rotation = checkpointFloats(cObj.get("rotation"), "rotation", aliveCount);

            snaps[i] = new CoreGpuParticlePlayback.ComponentSnapshot(
                    cid, aliveCount, spawnSequence, originX, originY, originZ,
                    simTime, phaseVisit, active, burstEmitted, unprocessedEmission,
                    posX, posY, posZ, previousPosX, previousPosY, previousPosZ,
                    velX, velY, velZ, age, previousAge, lifetime, size, baseSize,
                    colorR, colorG, colorB, colorA, baseAlpha, flipbookPosition,
                    seed, spawnIndices, phaseVisits, rotation
            );
        }
        return new CoreGpuParticlePlayback.State(count, componentIds, snaps);
    }
}
