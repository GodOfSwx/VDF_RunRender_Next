package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

/** Bounded trail histories, sampling, collision truncation and caller-owned trail output. */
final class CoreParticleTrails {
    private final CorePlaybackContext context;
    private final CoreParticleStore store;
    private final CoreParticleMotion motion;
    private final int[] visibleCountOffsets;
    private final int[] visibleCounts;
    private final double[] appearanceProgress;
    private final float[] appearanceWidth;
    private final float[] appearanceColor;

    CoreParticleTrails(CorePlaybackContext context, CoreParticleStore store, CoreParticleMotion motion) {
        this.context=context; this.store=store; this.motion=motion;
        this.visibleCountOffsets=new int[store.particlePoolCapacities.length];
        int trailSlots=0,maxPoints=0;
        for(int component=0;component<store.particlePoolCapacities.length;component++) {
            this.visibleCountOffsets[component]=trailSlots;
            if(store.particleTrailMaxPoints[component]>0)trailSlots+=store.particlePoolCapacities[component];
            maxPoints=Math.max(maxPoints,store.particleTrailMaxPoints[component]);
        }
        this.visibleCounts=new int[trailSlots];
        this.appearanceProgress=new double[maxPoints];
        this.appearanceWidth=new float[maxPoints];
        this.appearanceColor=new float[maxPoints*4];
    }

    ParticleTrailBuffer newParticleTrailBuffer() {
        int particleCapacity=0;
        for(int componentIndex=0;componentIndex<this.store.particlePoolCapacities.length;componentIndex++)
            if(this.store.particleTrailMaxPoints[componentIndex]>0)particleCapacity+=this.store.particlePoolCapacities[componentIndex];
        return new ParticleTrailBuffer(Math.max(1,particleCapacity),Math.max(1,this.store.particleTrailTimes.length));
    }

    void snapshotParticleTrailsInto(ParticleTrailBuffer out) {
        Objects.requireNonNull(out,"out");
        int trails=0,points=0;
        for(int componentIndex=0;componentIndex<this.store.particlePoolCapacities.length;componentIndex++) {
            int maxPoints=this.store.particleTrailMaxPoints[componentIndex];
            if(maxPoints==0)continue;
            int start=this.store.particlePoolOffsets[componentIndex],end=start+this.store.particlePoolCapacities[componentIndex];
            if(start==end)continue;
            var spec=this.context.definition.components().get(this.store.particleComponentIds[componentIndex]).emission().particleSimulation().trail();
            double oldestAllowed=this.context.phaseState.effectTime-spec.lifetimeSeconds();
            int firstWord=start>>>6,lastWord=(end-1)>>>6;
            for(int word=firstWord;word<=lastWord;word++) {
                long candidates=this.store.particleTrailSnapshotSlotWords[word];
                if(word==firstWord)candidates&=(-1L<<(start&63));
                if(word==lastWord&&(end&63)!=0)candidates&=(1L<<(end&63))-1L;
                while(candidates!=0) {
                    int slot=(word<<6)+Long.numberOfTrailingZeros(candidates);
                    long bit=1L<<(slot&63);
                    candidates&=candidates-1;
                    int visible=this.store.particleSpawnIndices[slot]<0?0:visibleTrailPointCount(slot,componentIndex,oldestAllowed);
                    this.visibleCounts[this.visibleCountOffsets[componentIndex]+slot-start]=visible;
                    if(visible==0)this.store.particleTrailSnapshotSlotWords[word]&=~bit;
                    else {trails++;points+=visible;}
                }
            }
        }
        require(out.componentIds.length>=trails&&out.x.length>=points,"CORE_BUFFER_SIZE","particleTrails","Insufficient particle trail buffer capacity");
        out.count=0;out.pointCount=0;out.effectTime=this.context.phaseState.effectTime;
        for(int componentIndex=0;componentIndex<this.store.particlePoolCapacities.length;componentIndex++) {
            int maxPoints=this.store.particleTrailMaxPoints[componentIndex];
            if(maxPoints==0)continue;
            String componentId=this.store.particleComponentIds[componentIndex];
            var spec=this.context.definition.components().get(componentId).emission().particleSimulation().trail();
            int start=this.store.particlePoolOffsets[componentIndex],end=start+this.store.particlePoolCapacities[componentIndex];
            double oldestAllowed=this.context.phaseState.effectTime-spec.lifetimeSeconds();
            if(start==end)continue;
            // Cache only within this component and this snapshot; a rebind may replace its curves.
            int cachedAppearanceCount=0;
            int firstWord=start>>>6,lastWord=(end-1)>>>6;
            for(int word=firstWord;word<=lastWord;word++) {
                long candidates=this.store.particleTrailSnapshotSlotWords[word];
                if(word==firstWord)candidates&=(-1L<<(start&63));
                if(word==lastWord&&(end&63)!=0)candidates&=(1L<<(end&63))-1L;
                while(candidates!=0) {
                    int slot=(word<<6)+Long.numberOfTrailingZeros(candidates);
                    candidates&=candidates-1;
                    if(this.store.particleSpawnIndices[slot]<0)continue;
                    int visible=this.visibleCounts[this.visibleCountOffsets[componentIndex]+slot-start];
                    if(visible==0)continue;
                    if(visible!=cachedAppearanceCount) {
                        for(int point=0;point<visible;point++) {
                            double progress=visible<=1?1.0:(double)point/(visible-1);
                            this.appearanceProgress[point]=progress;
                            this.appearanceWidth[point]=spec.widthOverLife().sample((float)progress);
                            spec.colorOverLife().sample((float)progress,this.appearanceColor,point*4);
                        }
                        cachedAppearanceCount=visible;
                    }
                    int row=out.count++, first=out.pointCount;
                    out.componentIds[row]=componentId;out.spawnIndices[row]=this.store.particleSpawnIndices[slot];out.phaseVisits[row]=this.store.particlePhaseVisits[slot];
                    out.firstPoint[row]=first;out.trailPointCounts[row]=visible;
                    int base=trailParticleBase(componentIndex,slot),head=this.store.particleTrailHeads[slot];
                    int oldest=this.store.particleTrailCounts[slot]==maxPoints?head:0;
                    int written=0;
                    for(int n=0;n<this.store.particleTrailCounts[slot];n++) {
                        int ringIndex=(oldest+n)%maxPoints,index=base+ringIndex;
                        double sampleTime=this.store.particleTrailTimes[index];
                        if(sampleTime<=oldestAllowed+CorePhaseMachine.EPSILON)continue;
                        int pointIndex=out.pointCount++;
                        double progress=this.appearanceProgress[written];
                        out.pointTimes[pointIndex]=sampleTime;out.pointAges[pointIndex]=Math.max(0.0,this.context.phaseState.effectTime-sampleTime);
                        out.normalizedAges[pointIndex]=progress;
                        out.x[pointIndex]=this.store.particleTrailX[index];out.y[pointIndex]=this.store.particleTrailY[index];out.z[pointIndex]=this.store.particleTrailZ[index];
                        out.width[pointIndex]=this.appearanceWidth[written];
                        int color=written*4;
                        out.colorR[pointIndex]=this.appearanceColor[color];out.colorG[pointIndex]=this.appearanceColor[color+1];
                        out.colorB[pointIndex]=this.appearanceColor[color+2];out.colorA[pointIndex]=this.appearanceColor[color+3];
                        written++;
                    }
                }
            }
        }
    }

    int visibleTrailPointCount(int slot,int componentIndex,double oldestAllowed) {
        int maxPoints=this.store.particleTrailMaxPoints[componentIndex];
        if(maxPoints==0)return 0;
        int count=this.store.particleTrailCounts[slot],oldest=count==maxPoints?this.store.particleTrailHeads[slot]:0;
        int base=trailParticleBase(componentIndex,slot),visible=0;
        for(int n=0;n<count;n++)if(this.store.particleTrailTimes[base+(oldest+n)%maxPoints]>oldestAllowed+CorePhaseMachine.EPSILON)visible++;
        return visible;
    }

    int trailParticleBase(int componentIndex,int slot) {
        return this.store.particleTrailPoolOffsets[componentIndex]+(slot-this.store.particlePoolOffsets[componentIndex])*this.store.particleTrailMaxPoints[componentIndex];
    }

    void sampleParticleTrails(double throughEffectTime) {
        for(int componentIndex=0;componentIndex<this.store.particlePoolCapacities.length;componentIndex++) {
            if(this.store.particleTrailMaxPoints[componentIndex]==0)continue;
            int start=this.store.particlePoolOffsets[componentIndex],end=start+this.store.particlePoolCapacities[componentIndex];
            if(start==end)continue;
            int firstWord=start>>>6,lastWord=(end-1)>>>6;
            for(int word=firstWord;word<=lastWord;word++) {
                long candidates=this.store.particleTrailSamplingSlotWords[word];
                if(word==firstWord)candidates&=(-1L<<(start&63));
                if(word==lastWord&&(end&63)!=0)candidates&=(1L<<(end&63))-1L;
                while(candidates!=0) {
                    int slot=(word<<6)+Long.numberOfTrailingZeros(candidates);
                    long bit=1L<<(slot&63);
                    candidates&=candidates-1;
                    sampleParticleTrailThrough(slot,componentIndex,throughEffectTime);
                    if(!particleTrailHasFutureSamples(slot,componentIndex))
                        this.store.particleTrailSamplingSlotWords[word]&=~bit;
                }
            }
        }
    }

    boolean particleTrailHasFutureSamples(int slot,int componentIndex) {
        if(this.store.particleTrailMaxPoints[componentIndex]==0||this.store.particleSpawnIndices[slot]<0)return false;
        long nextSample=this.store.particleTrailNextSampleIndices[slot];
        if(nextSample==Long.MAX_VALUE)return false;
        var trail=this.context.definition.components().get(this.store.particleComponentIds[componentIndex]).emission().particleSimulation().trail();
        double nextSampleTime=this.store.particleBirthTimes[slot]+nextSample*trail.sampleSpacingSeconds();
        double finalSampleTime=this.store.particleBirthTimes[slot]+this.store.particleLifetimes[slot];
        return nextSampleTime<=finalSampleTime+CorePhaseMachine.EPSILON;
    }

    void sampleParticleTrailThrough(int slot,int componentIndex,double throughEffectTime) {
        int maxPoints=this.store.particleTrailMaxPoints[componentIndex];
        if(maxPoints==0||this.store.particleSpawnIndices[slot]<0)return;
        var component=this.context.definition.components().get(this.store.particleComponentIds[componentIndex]);
        var simulation=component.emission().particleSimulation();
        var trail=simulation.trail();
        boolean followsSpline=CoreParticleMotion.followsSpline(component);
        double birth=this.store.particleBirthTimes[slot],through=Math.min(throughEffectTime,birth+this.store.particleLifetimes[slot]);
        long sampleIndex=this.store.particleTrailNextSampleIndices[slot];
        double spacing=trail.sampleSpacingSeconds();
        double lastIndexValue=Math.floor((through-birth+CorePhaseMachine.EPSILON)/spacing);
        if(lastIndexValue<sampleIndex) {
            if(sampleIndex==Long.MAX_VALUE||birth+sampleIndex*spacing>through+CorePhaseMachine.EPSILON)return;
        }
        long lastIndex=lastIndexValue>=(double)Long.MAX_VALUE?Long.MAX_VALUE-1:(long)lastIndexValue;
        if(lastIndex<sampleIndex)lastIndex=sampleIndex;
        while(lastIndex>=sampleIndex&&birth+lastIndex*spacing>through+CorePhaseMachine.EPSILON)lastIndex--;
        while(lastIndex<Long.MAX_VALUE-1&&birth+(lastIndex+1)*spacing<=through+CorePhaseMachine.EPSILON)lastIndex++;
        if(lastIndex<sampleIndex)return;

        double firstIndexValue=Math.ceil((this.store.particleSegmentStartTimes[slot]-CorePhaseMachine.EPSILON-birth)/spacing);
        long firstSegmentIndex=firstIndexValue<=0.0?0L:firstIndexValue>=(double)Long.MAX_VALUE
                ?Long.MAX_VALUE:(long)firstIndexValue;
        while(firstSegmentIndex<Long.MAX_VALUE
                &&birth+firstSegmentIndex*spacing+CorePhaseMachine.EPSILON<this.store.particleSegmentStartTimes[slot])firstSegmentIndex++;
        while(firstSegmentIndex>0
                &&birth+(firstSegmentIndex-1)*spacing+CorePhaseMachine.EPSILON>=this.store.particleSegmentStartTimes[slot])firstSegmentIndex--;
        long firstIndex=Math.max(sampleIndex,firstSegmentIndex);
        if(firstIndex>lastIndex) {
            this.store.particleTrailNextSampleIndices[slot]=lastIndex+1;
            return;
        }

        long dueCount=lastIndex-firstIndex+1;
        if(dueCount>=maxPoints) {
            // The ring would discard every old point and all but the final capacity samples.
            // Jump over those expired samples instead of iterating an arbitrarily large time gap.
            firstIndex=lastIndex-maxPoints+1L;
            this.store.particleTrailCounts[slot]=0;
            this.store.particleTrailHeads[slot]=0;
        }
        for(long index=firstIndex;index<=lastIndex;index++) {
            double sampleTime=birth+index*spacing;
            this.motion.evaluateParticleStateAt(slot,sampleTime,simulation,followsSpline,this.store.particleEventPositionScratch,this.store.particleEventVelocityScratch);
            appendParticleTrailPoint(slot,componentIndex,sampleTime,this.store.particleEventPositionScratch[0],this.store.particleEventPositionScratch[1],this.store.particleEventPositionScratch[2]);
            if(index==Long.MAX_VALUE-1)break;
        }
        this.store.particleTrailNextSampleIndices[slot]=lastIndex==Long.MAX_VALUE-1?Long.MAX_VALUE:lastIndex+1;
    }

    void appendParticleTrailPoint(int slot,int componentIndex,double sampleTime,double x,double y,double z) {
        int maxPoints=this.store.particleTrailMaxPoints[componentIndex];
        if(maxPoints==0)return;
        this.store.particleTrailSnapshotSlotWords[slot>>>6]|=1L<<(slot&63);
        this.store.particleTrailSamplingSlotWords[slot>>>6]|=1L<<(slot&63);
        int count=this.store.particleTrailCounts[slot],head=this.store.particleTrailHeads[slot];
        int oldest=count==maxPoints?head:0;
        if(count>0) {
            int last=(oldest+count-1)%maxPoints,base=trailParticleBase(componentIndex,slot),lastIndex=base+last;
            if(Math.abs(this.store.particleTrailTimes[lastIndex]-sampleTime)<=CorePhaseMachine.EPSILON) {
                this.store.particleTrailX[lastIndex]=x;this.store.particleTrailY[lastIndex]=y;this.store.particleTrailZ[lastIndex]=z;return;
            }
        }
        int index=trailParticleBase(componentIndex,slot)+head;
        this.store.particleTrailTimes[index]=sampleTime;this.store.particleTrailX[index]=x;this.store.particleTrailY[index]=y;this.store.particleTrailZ[index]=z;
        this.store.particleTrailHeads[slot]=(head+1)%maxPoints;
        this.store.particleTrailCounts[slot]=Math.min(maxPoints,count+1);
    }

    void truncateParticleTrailAfter(int slot,int componentIndex,double effectTime) {
        int maxPoints=this.store.particleTrailMaxPoints[componentIndex],count=this.store.particleTrailCounts[slot];
        if(maxPoints==0||count==0)return;
        int oldest=count==maxPoints?this.store.particleTrailHeads[slot]:0,base=trailParticleBase(componentIndex,slot),keep=0;
        while(keep<count) {
            int index=base+(oldest+keep)%maxPoints;
            if(this.store.particleTrailTimes[index]>effectTime+CorePhaseMachine.EPSILON)break;
            keep++;
        }
        for(int n=0;n<keep;n++) {
            int source=base+(oldest+n)%maxPoints;
            this.store.particleTrailTimeScratch[n]=this.store.particleTrailTimes[source];this.store.particleTrailXScratch[n]=this.store.particleTrailX[source];
            this.store.particleTrailYScratch[n]=this.store.particleTrailY[source];this.store.particleTrailZScratch[n]=this.store.particleTrailZ[source];
        }
        for(int n=0;n<keep;n++) {
            int target=base+n;
            this.store.particleTrailTimes[target]=this.store.particleTrailTimeScratch[n];this.store.particleTrailX[target]=this.store.particleTrailXScratch[n];
            this.store.particleTrailY[target]=this.store.particleTrailYScratch[n];this.store.particleTrailZ[target]=this.store.particleTrailZScratch[n];
        }
        this.store.particleTrailCounts[slot]=keep;
        this.store.particleTrailHeads[slot]=keep%maxPoints;
    }

    long nextParticleTrailSampleAfter(int slot,int componentIndex,double effectTime) {
        double age=Math.max(0.0,effectTime-this.store.particleBirthTimes[slot]);
        double spacing=this.context.definition.components().get(this.store.particleComponentIds[componentIndex]).emission().particleSimulation().trail().sampleSpacingSeconds();
        long index=(long)Math.floor(age/spacing+CorePhaseMachine.EPSILON)+1;
        while(this.store.particleBirthTimes[slot]+index*spacing<=effectTime+CorePhaseMachine.EPSILON)index++;
        return index;
    }
}
