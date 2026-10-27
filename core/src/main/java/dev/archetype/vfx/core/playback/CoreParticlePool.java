package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.CoreEffectInstance.*;
import static dev.archetype.vfx.core.validation.JsonValidation.require;

/** Slot allocation, visibility, identity lookup and expiry/death deadline indexes. */
final class CoreParticlePool {
    private final CorePlaybackContext context;
    private final CoreParticleStore store;

    CoreParticlePool(CorePlaybackContext context, CoreParticleStore store) {
        this.context=context; this.store=store;
    }

    void insertParticleSlotLookup(int componentIndex,int slot) { this.store.particleSlots.insertParticleSlotLookup(componentIndex,slot); }

    void removeParticleSlotLookup(int componentIndex,int slot) { this.store.particleSlots.removeParticleSlotLookup(componentIndex,slot); }

    int findParticleSlotForCollision(int componentIndex,long spawnIndex,long visit,double collisionEffectTime) { return this.store.particleSlots.findParticleSlotForCollision(componentIndex,spawnIndex,visit,collisionEffectTime,this.context.phaseState.effectTime); }

    int compactExpiredParticleSnapshotSlots() {
        int live=0;
        for(int componentIndex=0;componentIndex<this.store.particlePoolCapacities.length;componentIndex++) {
            int start=this.store.particlePoolOffsets[componentIndex],end=start+this.store.particlePoolCapacities[componentIndex];
            if(start==end)continue;
            int firstWord=start>>>6,lastWord=(end-1)>>>6;
            for(int word=firstWord;word<=lastWord;word++) {
                long candidates=this.store.particleSnapshotSlotWords[word];
                if(word==firstWord)candidates&=(-1L<<(start&63));
                if(word==lastWord&&(end&63)!=0)candidates&=(1L<<(end&63))-1L;
                while(candidates!=0) {
                    int slot=(word<<6)+Long.numberOfTrailingZeros(candidates);
                    long bit=1L<<(slot&63);
                    candidates&=candidates-1;
                    if(!particleVisibleAt(slot,this.context.phaseState.effectTime))
                        this.store.particleSnapshotSlotWords[word]&=~bit;
                    else live++;
                }
            }
        }
        return live;
    }

    boolean particleDeathPrecedes(int firstSlot,int secondSlot) {
        double firstTime=this.store.particleBirthTimes[firstSlot]+this.store.particleLifetimes[firstSlot];
        double secondTime=this.store.particleBirthTimes[secondSlot]+this.store.particleLifetimes[secondSlot];
        int timeOrder=Double.compare(firstTime,secondTime);
        return timeOrder<0||(timeOrder==0&&firstSlot<secondSlot);
    }

    void addParticleDeathDeadline(int componentIndex,int slot) {
        if(this.store.particleDeathHeapPositions[slot]>=0)return;
        int base=this.store.particlePoolOffsets[componentIndex],size=this.store.particleDeathHeapSizes[componentIndex];
        int position=base+size;
        while(position>base) {
            int parent=base+((position-base-1)>>>1),parentSlot=this.store.particleDeathHeapSlots[parent];
            if(!particleDeathPrecedes(slot,parentSlot))break;
            this.store.particleDeathHeapSlots[position]=parentSlot;
            this.store.particleDeathHeapPositions[parentSlot]=position;
            position=parent;
        }
        this.store.particleDeathHeapSlots[position]=slot;
        this.store.particleDeathHeapPositions[slot]=position;
        this.store.particleDeathHeapSizes[componentIndex]=size+1;
    }

    int removeParticleDeathDeadlineAt(int componentIndex,int heapIndex) {
        int base=this.store.particlePoolOffsets[componentIndex],size=this.store.particleDeathHeapSizes[componentIndex];
        int lastIndex=base+size-1,removedSlot=this.store.particleDeathHeapSlots[heapIndex];
        int lastSlot=this.store.particleDeathHeapSlots[lastIndex];
        this.store.particleDeathHeapPositions[removedSlot]=-1;
        this.store.particleDeathHeapSizes[componentIndex]=size-1;
        if(heapIndex==lastIndex)return removedSlot;
        int position=heapIndex;
        if(position>base&&particleDeathPrecedes(lastSlot,this.store.particleDeathHeapSlots[base+((position-base-1)>>>1)])) {
            while(position>base) {
                int parent=base+((position-base-1)>>>1),parentSlot=this.store.particleDeathHeapSlots[parent];
                if(!particleDeathPrecedes(lastSlot,parentSlot))break;
                this.store.particleDeathHeapSlots[position]=parentSlot;
                this.store.particleDeathHeapPositions[parentSlot]=position;
                position=parent;
            }
        } else {
            int newSize=size-1;
            while(true) {
                int relative=position-base,left=(relative<<1)+1;
                if(left>=newSize)break;
                int right=left+1,child=right<newSize
                        &&particleDeathPrecedes(this.store.particleDeathHeapSlots[base+right],this.store.particleDeathHeapSlots[base+left])?right:left;
                int childSlot=this.store.particleDeathHeapSlots[base+child];
                if(!particleDeathPrecedes(childSlot,lastSlot))break;
                this.store.particleDeathHeapSlots[position]=childSlot;
                this.store.particleDeathHeapPositions[childSlot]=position;
                position=base+child;
            }
        }
        this.store.particleDeathHeapSlots[position]=lastSlot;
        this.store.particleDeathHeapPositions[lastSlot]=position;
        return removedSlot;
    }

    void removeParticleDeathDeadline(int componentIndex,int slot) {
        if(this.store.particleDeathHeapPositions.length==0)return;
        int heapIndex=this.store.particleDeathHeapPositions[slot];
        if(heapIndex>=0)removeParticleDeathDeadlineAt(componentIndex,heapIndex);
    }

    int reserveParticleSlot(int componentIndex, double birthTime) {
        int start=this.store.particlePoolOffsets[componentIndex], capacity=this.store.particlePoolCapacities[componentIndex];
        if (capacity == 0) return -1;
        ParticleSimulationSpec spec=this.context.definition.components().get(this.store.particleComponentIds[componentIndex]).emission().particleSimulation();
        if (spec.overflowPolicy()==ParticleOverflowPolicy.DROP_NEWEST) {
            releaseExpiredParticleSlots(componentIndex,birthTime);
            int slot=firstFreeParticleSlot(start,capacity);
            if(slot<0)return -1;
            this.store.particleFreeSlotWords[slot>>>6]&=~(1L<<(slot&63));
            return slot;
        }
        int slot=start+this.store.particlePoolCursors[componentIndex];
        if (this.store.particleSpawnIndices[slot]>=0 && birthTime-this.store.particleBirthTimes[slot]<this.store.particleLifetimes[slot]) this.store.particleDroppedCount++;
        this.store.particlePoolCursors[componentIndex]=(this.store.particlePoolCursors[componentIndex]+1)%capacity;
        return slot;
    }

    int firstFreeParticleSlot(int start,int capacity) {
        int end=start+capacity,firstWord=start>>>6,lastWord=(end-1)>>>6;
        for(int word=firstWord;word<=lastWord;word++) {
            long available=this.store.particleFreeSlotWords[word];
            if(word==firstWord)available&=(-1L<<(start&63));
            if(word==lastWord&&(end&63)!=0)available&=(1L<<(end&63))-1L;
            if(available!=0)return (word<<6)+Long.numberOfTrailingZeros(available);
        }
        return -1;
    }

    boolean particleExpiredAt(int slot,double time) {
        return time-this.store.particleBirthTimes[slot]>=this.store.particleLifetimes[slot];
    }

    boolean particleVisibleAt(int slot,double time) {
        return this.store.particleSpawnIndices[slot]>=0
                &&Math.max(0.0,time-this.store.particleBirthTimes[slot])<this.store.particleLifetimes[slot];
    }

    double particleExpiryTime(int slot) {
        double birth=this.store.particleBirthTimes[slot],lifetime=this.store.particleLifetimes[slot],expiry=birth+lifetime;
        while(Double.isFinite(expiry)&&expiry-birth<lifetime)expiry=Math.nextUp(expiry);
        return expiry;
    }

    boolean particleExpiryPrecedes(int firstSlot,int secondSlot) {
        int timeOrder=Double.compare(particleExpiryTime(firstSlot),particleExpiryTime(secondSlot));
        return timeOrder<0||(timeOrder==0&&firstSlot<secondSlot);
    }

    void addParticleExpiry(int componentIndex,int slot) {
        this.store.ensureParticleExpirySchedule();
        int base=this.store.particlePoolOffsets[componentIndex],size=this.store.particleExpiryHeapSizes[componentIndex];
        int position=base+size;
        while(position>base) {
            int parent=base+((position-base-1)>>>1),parentSlot=this.store.particleExpiryHeapSlots[parent];
            if(!particleExpiryPrecedes(slot,parentSlot))break;
            this.store.particleExpiryHeapSlots[position]=parentSlot;
            position=parent;
        }
        this.store.particleExpiryHeapSlots[position]=slot;
        this.store.particleExpiryHeapSizes[componentIndex]=size+1;
    }

    int removeNextParticleExpiry(int componentIndex) {
        int base=this.store.particlePoolOffsets[componentIndex],size=this.store.particleExpiryHeapSizes[componentIndex];
        int root=this.store.particleExpiryHeapSlots[base],newSize=size-1;
        this.store.particleExpiryHeapSizes[componentIndex]=newSize;
        if(newSize==0)return root;
        int lastSlot=this.store.particleExpiryHeapSlots[base+newSize],position=0;
        while(true) {
            int left=(position<<1)+1;
            if(left>=newSize)break;
            int right=left+1,child=right<newSize
                    &&particleExpiryPrecedes(this.store.particleExpiryHeapSlots[base+right],this.store.particleExpiryHeapSlots[base+left])?right:left;
            int childSlot=this.store.particleExpiryHeapSlots[base+child];
            if(!particleExpiryPrecedes(childSlot,lastSlot))break;
            this.store.particleExpiryHeapSlots[base+position]=childSlot;
            position=child;
        }
        this.store.particleExpiryHeapSlots[base+position]=lastSlot;
        return root;
    }

    void releaseExpiredParticleSlots(int componentIndex,double time) {
        int base=this.store.particlePoolOffsets[componentIndex];
        while(this.store.particleExpiryHeapSizes[componentIndex]>0) {
            int slot=this.store.particleExpiryHeapSlots[base];
            if(!particleExpiredAt(slot,time))break;
            int expired=removeNextParticleExpiry(componentIndex);
            this.store.particleFreeSlotWords[expired>>>6]|=1L<<(expired&63);
        }
    }
}
