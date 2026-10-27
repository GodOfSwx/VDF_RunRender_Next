package dev.archetype.vfx.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static dev.archetype.vfx.core.CoreEffectInstance.ParameterUpdatePolicy;
import static dev.archetype.vfx.core.CoreEffectInstance.PathTargetPolicy;
import static dev.archetype.vfx.core.Model.Vec3;

/** Input journal and memory-budgeted checkpoints for deterministic effect seeking. */
public final class CorePlaybackTimeline {
    /** DELTA trades checkpoint/seek CPU for smaller journal payloads; FULL remains the default. */
    public enum StorageMode { FULL, DELTA }
    private static final int DEFAULT_CHECKPOINT_INTERVAL=32;
    private static final int MAX_INPUTS=100_000;
    private static final int MAX_CHECKPOINTS=64;
    private static final long MAX_CHECKPOINT_BYTES=64L*1024*1024;
    private static final double EPSILON=1e-10;

    public record InputEvent(double startSeconds,double endSeconds,String type,String subject,
                             Map<String,Double> parameters,ParameterUpdatePolicy parameterPolicy,
                             CoreEffectInstance.SignalPayload payload,Vec3 position,Vec3 vector,
                             long spawnIndex,long phaseVisit,double collisionTimeSeconds,long randomSeed) {
        public InputEvent { parameters=parameters==null?Map.of():Map.copyOf(parameters); }
    }
    private enum Kind { ADVANCE, SIGNAL, PARAMETERS, PATH_TARGET, MOVING_TARGET, COLLISION, RANDOM_SEED, START, PAUSE, RESUME, STOP, CANCEL }
    private record Entry(double start,double end,Kind kind,String text,Map<String,Double> parameters,
                         ParameterUpdatePolicy parameterPolicy,Object first,Object second,
                         long spawnIndex,long phaseVisit,double collisionTime,long seed) {}
    private record SavedCheckpoint(double timelineSeconds,int nextEntry,CoreEffectInstance.Checkpoint state,
                                   CheckpointArchive.Packet packed) {}

    private final CoreEffectInstance instance;
    private final int checkpointInterval;
    private final StorageMode storageMode;
    private final int maxCheckpoints;
    private final long checkpointByteBudget;
    private final int requiredFrameCapacity;
    private final ArrayList<Entry> entries=new ArrayList<>();
    private final ArrayList<SavedCheckpoint> checkpoints=new ArrayList<>();
    private double cursorSeconds,durationSeconds;

    public CorePlaybackTimeline(CoreEffectInstance instance) {
        this(instance,DEFAULT_CHECKPOINT_INTERVAL);
    }
    public CorePlaybackTimeline(CoreEffectInstance instance,int checkpointInterval) {
        this(instance,checkpointInterval,StorageMode.FULL);
    }
    public CorePlaybackTimeline(CoreEffectInstance instance,int checkpointInterval,StorageMode storageMode) {
        this(instance,checkpointInterval,storageMode,MAX_CHECKPOINTS,MAX_CHECKPOINT_BYTES);
    }
    // Small budgets exercise the same eviction path without allocating large regression fixtures.
    public CorePlaybackTimeline(CoreEffectInstance instance,int checkpointInterval,StorageMode storageMode,int checkpointLimit,long byteBudget) {
        if(checkpointLimit<1||checkpointLimit>MAX_CHECKPOINTS||byteBudget<1)
            throw new IllegalArgumentException("Positive bounded checkpoint limits required");
        this.checkpointByteBudget=byteBudget;
        this.instance=Objects.requireNonNull(instance,"instance");
        this.storageMode=Objects.requireNonNull(storageMode,"storageMode");
        if(checkpointInterval<1||checkpointInterval>4096)throw new IllegalArgumentException("checkpointInterval must be within [1, 4096]");
        this.checkpointInterval=checkpointInterval;
        this.maxCheckpoints=storageMode==StorageMode.DELTA?checkpointLimit:(int)Math.max(1,Math.min(checkpointLimit,
                byteBudget/estimatedCheckpointBytes(instance.definition())));
        this.requiredFrameCapacity=instance.definition().phases().values().stream()
                .mapToInt(phase->phase.components().size()).max().orElse(0);
        saveCheckpoint(0.0,0);
    }

    public CoreEffectInstance instance() { return instance; }
    public double cursorSeconds() { return cursorSeconds; }
    public double durationSeconds() { return durationSeconds; }
    public int recordedInputCount() { return entries.size(); }
    public int checkpointCount() { return checkpoints.size(); }
    public StorageMode storageMode() { return storageMode; }
    /** Compressed payload bytes, including bases retained by deltas. FULL returns its RAM estimate. */
    public long storedCheckpointBytes() {
        if(storageMode==StorageMode.FULL)return checkpoints.size()*estimatedCheckpointBytes(instance.definition());
        var seen=new java.util.IdentityHashMap<CheckpointArchive.Packet,Boolean>();long bytes=0;
        for(var saved:checkpoints)for(var packet=saved.packed();packet!=null;packet=packet.base)
            if(seen.put(packet,Boolean.TRUE)==null)bytes+=packet.payload.length+128L;
        return bytes;
    }
    /** Logical uncompressed JSON payload size for retained DELTA checkpoints, not a heap measurement. */
    public long uncompressedCheckpointBytes() {
        if(storageMode==StorageMode.FULL)return storedCheckpointBytes();
        long bytes=0;for(var saved:checkpoints)bytes+=saved.packed().length;return bytes;
    }
    public List<InputEvent> inputJournal() {
        var result=new ArrayList<InputEvent>(entries.size());
        for(Entry entry:entries) {
            CoreEffectInstance.SignalPayload payload=entry.kind()==Kind.SIGNAL?(CoreEffectInstance.SignalPayload)entry.first():null;
            Vec3 position=entry.kind()==Kind.PATH_TARGET||entry.kind()==Kind.MOVING_TARGET||entry.kind()==Kind.COLLISION?(Vec3)entry.first():null;
            Vec3 vector=entry.kind()==Kind.COLLISION||entry.kind()==Kind.MOVING_TARGET?(Vec3)entry.second():null;
            result.add(new InputEvent(entry.start(),entry.end(),entry.kind().name(),entry.text(),entry.parameters(),
                    entry.parameterPolicy(),payload,position,vector,entry.spawnIndex(),entry.phaseVisit(),entry.collisionTime(),entry.seed()));
        }
        return List.copyOf(result);
    }

    /** Advances the effect or, after graph completion, its remaining particle simulation. */
    public void advance(double deltaSeconds) {
        validateDelta(deltaSeconds);
        double end=cursorSeconds+deltaSeconds;
        if(!Double.isFinite(end))throw new IllegalArgumentException("Timeline clock overflow");
        ensureAppendCapacityAfterBranch();
        advanceInstance(deltaSeconds);
        branchAtCursor();
        append(new Entry(cursorSeconds,end,Kind.ADVANCE,null,Map.of(),null,null,null,0,0,0,0));
        cursorSeconds=end;durationSeconds=end;
        savePeriodicCheckpoint();
    }
    public Model.Snapshot signal(String name) { return signal(name,null); }
    public Model.Snapshot signal(String name,CoreEffectInstance.SignalPayload payload) {
        Objects.requireNonNull(name,"name");ensureAppendCapacityAfterBranch();
        var result=instance.signal(name,payload);
        branchAtCursor();
        append(new Entry(cursorSeconds,cursorSeconds,Kind.SIGNAL,name,Map.of(),null,payload,null,0,0,0,0));
        savePeriodicCheckpoint();return result;
    }
    public void updateParameters(Map<String,Double> parameters) {
        updateParameters(parameters,ParameterUpdatePolicy.PRESERVE_TIME);
    }
    public void updateParameters(Map<String,Double> parameters,ParameterUpdatePolicy policy) {
        Objects.requireNonNull(parameters,"parameters");Objects.requireNonNull(policy,"policy");
        var values=Map.copyOf(parameters);ensureAppendCapacityAfterBranch();instance.updateParameters(values,policy);branchAtCursor();
        append(new Entry(cursorSeconds,cursorSeconds,Kind.PARAMETERS,null,values,policy,null,null,0,0,0,0));
        savePeriodicCheckpoint();
    }
    public void updatePathTarget(String componentId,Vec3 destination) {
        Objects.requireNonNull(componentId,"componentId");Objects.requireNonNull(destination,"destination");ensureAppendCapacityAfterBranch();
        instance.updatePathTarget(componentId,destination,PathTargetPolicy.PRESERVE_CURRENT_POSITION_AND_REMAINING_TIME);
        branchAtCursor();
        append(new Entry(cursorSeconds,cursorSeconds,Kind.PATH_TARGET,componentId,Map.of(),null,destination,null,0,0,0,0));
        savePeriodicCheckpoint();
    }
    /** Coordinates/velocity use the authored path space; samples belong to the current effect clock. */
    public boolean updateMovingTarget(String componentId,Vec3 destination,Vec3 velocity,double predictionSeconds){
        return updateMovingTarget(componentId,destination,velocity,predictionSeconds,Double.POSITIVE_INFINITY);
    }
    /** Journals the lead-distance cap alongside position, velocity and prediction time. */
    public boolean updateMovingTarget(String componentId,Vec3 destination,Vec3 velocity,double predictionSeconds,double maxPredictionDistance){
        Objects.requireNonNull(componentId,"componentId");Objects.requireNonNull(destination,"destination");Objects.requireNonNull(velocity,"velocity");ensureAppendCapacityAfterBranch();
        if(!instance.updateMovingTarget(componentId,destination,velocity,instance.effectTimeSeconds(),predictionSeconds,maxPredictionDistance))return false;
        var options=Double.isInfinite(maxPredictionDistance)?Map.of("prediction_seconds",predictionSeconds)
                :Map.of("prediction_seconds",predictionSeconds,"max_prediction_distance",maxPredictionDistance);
        branchAtCursor();append(new Entry(cursorSeconds,cursorSeconds,Kind.MOVING_TARGET,componentId,options,null,destination,velocity,0,0,0,0));savePeriodicCheckpoint();return true;
    }
    public void reportParticleCollisionAt(String componentId,long spawnIndex,long phaseVisit,double effectTime,Vec3 hitPosition,Vec3 normal) {
        Objects.requireNonNull(componentId,"componentId");Objects.requireNonNull(hitPosition,"hitPosition");ensureAppendCapacityAfterBranch();
        instance.reportParticleCollisionAt(componentId,spawnIndex,phaseVisit,effectTime,hitPosition,normal);
        branchAtCursor();
        append(new Entry(cursorSeconds,cursorSeconds,Kind.COLLISION,componentId,Map.of(),null,hitPosition,normal,spawnIndex,phaseVisit,effectTime,0));
        savePeriodicCheckpoint();
    }
    public void setParticleRandomSeed(long seed) {
        ensureAppendCapacityAfterBranch();instance.setParticleRandomSeed(seed);branchAtCursor();
        append(new Entry(cursorSeconds,cursorSeconds,Kind.RANDOM_SEED,null,Map.of(),null,null,null,0,0,0,seed));
        savePeriodicCheckpoint();
    }
    /** Starts an instance created in the CREATED state and journals the lifecycle change. */
    public Model.Snapshot start() {
        ensureAppendCapacityAfterBranch();var result=instance.start();branchAtCursor();
        append(new Entry(cursorSeconds,cursorSeconds,Kind.START,null,Map.of(),null,null,null,0,0,0,0));
        savePeriodicCheckpoint();return result;
    }
    public Model.Snapshot pause() {
        ensureAppendCapacityAfterBranch();var result=instance.pause();branchAtCursor();
        append(new Entry(cursorSeconds,cursorSeconds,Kind.PAUSE,null,Map.of(),null,null,null,0,0,0,0));
        savePeriodicCheckpoint();return result;
    }
    public Model.Snapshot resume() {
        ensureAppendCapacityAfterBranch();var result=instance.resume();branchAtCursor();
        append(new Entry(cursorSeconds,cursorSeconds,Kind.RESUME,null,Map.of(),null,null,null,0,0,0,0));
        savePeriodicCheckpoint();return result;
    }
    public Model.Snapshot stop() {
        ensureAppendCapacityAfterBranch();var result=instance.stop();branchAtCursor();
        append(new Entry(cursorSeconds,cursorSeconds,Kind.STOP,null,Map.of(),null,null,null,0,0,0,0));
        savePeriodicCheckpoint();return result;
    }
    public Model.Snapshot cancel() {
        ensureAppendCapacityAfterBranch();var result=instance.cancel();branchAtCursor();
        append(new Entry(cursorSeconds,cursorSeconds,Kind.CANCEL,null,Map.of(),null,null,null,0,0,0,0));
        savePeriodicCheckpoint();return result;
    }

    /** Restores the nearest earlier checkpoint and replays journaled inputs to target time. */
    public Model.Snapshot seekTo(double targetSeconds) {
        seek(targetSeconds);
        return instance.snapshot();
    }

    /**
     * Seeks and writes to caller-owned storage without constructing an immutable snapshot.
     * Restore and input replay may still allocate. The buffer must fit every authored phase.
     */
    public void seekToInto(double targetSeconds,CoreEffectInstance.FrameBuffer out) {
        Objects.requireNonNull(out,"out");
        VdfLoader.require(out.ids.length>=requiredFrameCapacity,"CORE_BUFFER_SIZE","timeline.buffer",
                "Buffer must fit every phase in the timeline");
        seek(targetSeconds);
        instance.snapshotInto(out);
    }

    private void seek(double targetSeconds) {
        if(!Double.isFinite(targetSeconds)||targetSeconds<0.0||targetSeconds>durationSeconds+EPSILON)
            throw new IllegalArgumentException("Seek target must be within the recorded timeline");
        targetSeconds=Math.min(targetSeconds,durationSeconds);
        // Checkpoints are ordered by time, then journal position. At a boundary use the
        // latest checkpoint at that exact time, never a state from just after the target.
        int low=0,high=checkpoints.size();
        while(low<high) {
            int middle=(low+high)>>>1;
            if(checkpoints.get(middle).timelineSeconds()<=targetSeconds)low=middle+1;
            else high=middle;
        }
        SavedCheckpoint selected=checkpoints.get(low-1);
        if(selected.packed()==null)instance.restore(selected.state());
        else instance.restoreCheckpointJson(CheckpointArchive.unpack(selected.packed()));
        cursorSeconds=selected.timelineSeconds();
        int index=selected.nextEntry();
        while(index<entries.size()) {
            Entry entry=entries.get(index);
            if(entry.kind()==Kind.ADVANCE) {
                if(entry.start()>targetSeconds)break;
                double through=Math.min(targetSeconds,entry.end());
                double from=Math.max(cursorSeconds,entry.start());
                if(through>from||entry.start()==entry.end())advanceInstance(through-from);
                cursorSeconds=through;
                if(entry.end()>targetSeconds)break;
            } else {
                if(entry.start()>targetSeconds)break;
                apply(entry);
                cursorSeconds=entry.start();
            }
            index++;
        }
        if(cursorSeconds<targetSeconds) {
            advanceInstance(targetSeconds-cursorSeconds);
            cursorSeconds=targetSeconds;
        }
    }

    private void apply(Entry entry) {
        switch(entry.kind()) {
            case ADVANCE -> throw new IllegalStateException("Advance entries are replayed with time slicing");
            case SIGNAL -> instance.signal(entry.text(),(CoreEffectInstance.SignalPayload)entry.first());
            case PARAMETERS -> instance.updateParameters(entry.parameters(),entry.parameterPolicy());
            case PATH_TARGET -> instance.updatePathTarget(entry.text(),(Vec3)entry.first(),PathTargetPolicy.PRESERVE_CURRENT_POSITION_AND_REMAINING_TIME);
            case MOVING_TARGET -> instance.updateMovingTarget(entry.text(),(Vec3)entry.first(),(Vec3)entry.second(),instance.effectTimeSeconds(),entry.parameters().get("prediction_seconds"),entry.parameters().getOrDefault("max_prediction_distance",Double.POSITIVE_INFINITY));
            case COLLISION -> instance.reportParticleCollisionAt(entry.text(),entry.spawnIndex(),entry.phaseVisit(),entry.collisionTime(),(Vec3)entry.first(),(Vec3)entry.second());
            case RANDOM_SEED -> instance.setParticleRandomSeed(entry.seed());
            case START -> instance.start();
            case PAUSE -> instance.pause();
            case RESUME -> instance.resume();
            case STOP -> instance.stop();
            case CANCEL -> instance.cancel();
        }
    }
    private void advanceInstance(double deltaSeconds) {
        if(instance.status()==Model.EffectStatus.COMPLETED) {
            instance.advanceParticleSimulation(deltaSeconds);
            return;
        }
        double startEffectTime=instance.effectTimeSeconds();
        boolean wasRunning=instance.status()==Model.EffectStatus.RUNNING;
        instance.advance(deltaSeconds);
        if(wasRunning&&instance.status()==Model.EffectStatus.COMPLETED) {
            double graphTime=Math.max(0.0,instance.effectTimeSeconds()-startEffectTime);
            double remaining=Math.max(0.0,deltaSeconds-graphTime);
            if(remaining>0.0)instance.advanceParticleSimulation(remaining);
        }
    }
    private void append(Entry entry) {
        if(entries.size()>=MAX_INPUTS)throw new IllegalStateException("Timeline input journal limit exceeded");
        entries.add(entry);
    }
    private void savePeriodicCheckpoint() {
        if(entries.size()%checkpointInterval==0) {
            saveCheckpoint(cursorSeconds,entries.size());
            while(checkpoints.size()>maxCheckpoints)removeCheckpoint(evictionIndex());
            // The origin is the minimum replay state. If even origin+latest cannot fit, retain origin alone.
            while(checkpoints.size()>1&&storageMode==StorageMode.DELTA&&storedCheckpointBytes()>checkpointByteBudget)
                removeCheckpoint(evictionIndex());
        }
    }
    private int evictionIndex() {
        if(checkpoints.size()<=2)return 1;
        int selected=1;
        double smallestGap=Double.POSITIVE_INFINITY;
        int smallestEntries=Integer.MAX_VALUE;
        // Remove the least useful interior point. Endpoints remain while the budget can hold both.
        for(int i=1;i<checkpoints.size()-1;i++) {
            var before=checkpoints.get(i-1);var after=checkpoints.get(i+1);
            double gap=after.timelineSeconds()-before.timelineSeconds();
            int entryGap=after.nextEntry()-before.nextEntry();
            if(gap<smallestGap||gap==smallestGap&&entryGap<smallestEntries) {
                selected=i;smallestGap=gap;smallestEntries=entryGap;
            }
        }
        return selected;
    }
    private void removeCheckpoint(int index) {
        var removed=checkpoints.remove(index);
        if(storageMode!=StorageMode.DELTA)return;
        var replacements=new java.util.IdentityHashMap<CheckpointArchive.Packet,CheckpointArchive.Packet>();
        for(int i=0;i<checkpoints.size();i++) {
            var saved=checkpoints.get(i);
            var packet=CheckpointArchive.detach(saved.packed(),removed.packed(),replacements);
            if(packet!=saved.packed())checkpoints.set(i,new SavedCheckpoint(saved.timelineSeconds(),saved.nextEntry(),null,packet));
        }
    }

    private void saveCheckpoint(double seconds,int nextEntry) {
        if(storageMode==StorageMode.FULL)
            checkpoints.add(new SavedCheckpoint(seconds,nextEntry,instance.checkpoint(),null));
        else {
            var previous=checkpoints.isEmpty()?null:checkpoints.getLast().packed();
            var packet=CheckpointArchive.pack(instance.exportCheckpointJson(),previous);
            checkpoints.add(new SavedCheckpoint(seconds,nextEntry,null,packet));
        }
    }
    private void ensureAppendCapacityAfterBranch() {
        if(retainedEntryCountAtCursor()>=MAX_INPUTS)
            throw new IllegalStateException("Timeline input journal limit exceeded");
    }
    private int retainedEntryCountAtCursor() {
        if(cursorSeconds>=durationSeconds)return entries.size();
        // End times are nondecreasing, including zero-duration inputs at one timestamp.
        int low=0,high=entries.size();
        while(low<high) {
            int middle=(low+high)>>>1;
            if(entries.get(middle).end()<=cursorSeconds)low=middle+1;
            else high=middle;
        }
        if(low<entries.size()) {
            Entry next=entries.get(low);
            if(next.kind()==Kind.ADVANCE&&next.start()<cursorSeconds)low++;
        }
        return low;
    }
    private static long estimatedCheckpointBytes(Model.Definition definition) {
        long particles=0,trailPoints=0;
        for(var component:definition.components().values()) {
            var simulation=component.emission().particleSimulation();
            if(simulation!=null) {
                particles+=simulation.capacity();
                if(simulation.trail()!=null)trailPoints+=(long)simulation.capacity()*simulation.trail().maxPoints();
            }
            var geomId=component.geometry();
            if(geomId!=null) {
                var geom=definition.geometries().get(geomId);
                if(geom!=null && geom.spec() instanceof Model.GpuParticleGeometry gpuGeom) {
                    particles+=gpuGeom.capacity();
                }
            }
        }
        // Reserve for an optionally captured lifecycle-event queue in every checkpoint.
        return Math.max(1024L,2L*1024*1024+particles*192L+trailPoints*32L
                +definition.components().size()*128L+definition.parameterLayout().size()*16L);
    }
    private void branchAtCursor() {
        if(cursorSeconds>=durationSeconds) {
            if(entries.size()>=MAX_INPUTS)throw new IllegalStateException("Timeline input journal limit exceeded");
            return;
        }
        int keep=retainedEntryCountAtCursor();
        if(keep>0) {
            Entry entry=entries.get(keep-1);
            if(entry.kind()==Kind.ADVANCE&&entry.end()>cursorSeconds) {
                entries.set(keep-1,new Entry(entry.start(),cursorSeconds,entry.kind(),entry.text(),entry.parameters(),entry.parameterPolicy(),
                        entry.first(),entry.second(),entry.spawnIndex(),entry.phaseVisit(),entry.collisionTime(),entry.seed()));
            }
        }
        entries.subList(keep,entries.size()).clear();
        int retainedEntries=keep;
        checkpoints.removeIf(checkpoint->checkpoint.nextEntry()>retainedEntries||checkpoint.timelineSeconds()>cursorSeconds);
        durationSeconds=cursorSeconds;
        if(entries.size()>=MAX_INPUTS)throw new IllegalStateException("Timeline input journal limit exceeded");
    }
    private static void validateDelta(double deltaSeconds) {
        if(!Double.isFinite(deltaSeconds)||deltaSeconds<0.0)throw new IllegalArgumentException("Finite nonnegative delta required");
    }
}
