package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import java.util.Arrays;
import dev.archetype.vfx.core.Model.Definition;

/** Owns the derived particle identity index used by collision reports; references authoritative particle arrays without copying them. */
final class CoreParticleSlotIndex {
    private final int[] particleLookupTableOffsets,particleLookupTableCapacities,particleSlotLookupTable;
    private final long[] particleSpawnIndices,particlePhaseVisits;
    private final double[] particleBirthTimes,particleLifetimes;

    CoreParticleSlotIndex(Definition definition,long[] spawnIndices,long[] visits,double[] birthTimes,double[] lifetimes) {
        this.particleSpawnIndices=spawnIndices;
        this.particlePhaseVisits=visits;
        this.particleBirthTimes=birthTimes;
        this.particleLifetimes=lifetimes;
        int components=definition.components().size(),offset=0,index=0;
        particleLookupTableOffsets=new int[components];
        particleLookupTableCapacities=new int[components];
        for(var component:definition.components().values()) {
            var simulation=component.emission().particleSimulation();
            int capacity=simulation==null?0:simulation.capacity();
            particleLookupTableOffsets[index]=offset;
            particleLookupTableCapacities[index]=particleLookupTableCapacity(capacity);
            offset+=particleLookupTableCapacities[index++];
        }
        particleSlotLookupTable=new int[offset];
    }

    void clear() { Arrays.fill(particleSlotLookupTable,0); }

    private static int particleLookupTableCapacity(int poolCapacity) {
        return poolCapacity==0?0:Integer.highestOneBit(poolCapacity*2-1)<<1;
    }

    private int particleLookupHash(int componentIndex,long spawnIndex,long particlePhaseVisit) {
        long hash=spawnIndex+0x9E3779B97F4A7C15L*(componentIndex+1L);
        hash^=Long.rotateLeft(particlePhaseVisit,27);
        hash^=hash>>>30;hash*=0xBF58476D1CE4E5B9L;
        hash^=hash>>>27;hash*=0x94D049BB133111EBL;
        hash^=hash>>>31;
        return (int)hash&(particleLookupTableCapacities[componentIndex]-1);
    }

    void insertParticleSlotLookup(int componentIndex,int slot) {
        int capacity=particleLookupTableCapacities[componentIndex];
        if(capacity==0)return;
        int base=particleLookupTableOffsets[componentIndex],mask=capacity-1;
        int index=particleLookupHash(componentIndex,particleSpawnIndices[slot],particlePhaseVisits[slot]);
        while(particleSlotLookupTable[base+index]!=0) {
            if(particleSlotLookupTable[base+index]==slot+1)return;
            index=(index+1)&mask;
        }
        particleSlotLookupTable[base+index]=slot+1;
    }

    void removeParticleSlotLookup(int componentIndex,int slot) {
        if(particleSpawnIndices[slot]<0)return;
        int capacity=particleLookupTableCapacities[componentIndex];
        if(capacity==0)return;
        int base=particleLookupTableOffsets[componentIndex],mask=capacity-1;
        int index=particleLookupHash(componentIndex,particleSpawnIndices[slot],particlePhaseVisits[slot]);
        while(true) {
            int entry=particleSlotLookupTable[base+index];
            if(entry==0)return;
            if(entry==slot+1)break;
            index=(index+1)&mask;
        }
        int hole=index,scan=(hole+1)&mask;
        while(true) {
            int entry=particleSlotLookupTable[base+scan];
            if(entry==0)break;
            int candidateSlot=entry-1;
            int home=particleLookupHash(componentIndex,particleSpawnIndices[candidateSlot],particlePhaseVisits[candidateSlot]);
            if(((scan-home)&mask)>((hole-home)&mask)) {
                particleSlotLookupTable[base+hole]=entry;
                hole=scan;
            }
            scan=(scan+1)&mask;
        }
        particleSlotLookupTable[base+hole]=0;
    }

    int findParticleSlotForCollision(int componentIndex,long spawnIndex,long particlePhaseVisit,double collisionEffectTime,double effectTime) {
        int capacity=particleLookupTableCapacities[componentIndex];
        if(capacity==0)return -1;
        int base=particleLookupTableOffsets[componentIndex],mask=capacity-1;
        int index=particleLookupHash(componentIndex,spawnIndex,particlePhaseVisit),found=-1;
        while(true) {
            int entry=particleSlotLookupTable[base+index];
            if(entry==0)return found;
            int slot=entry-1;
            double birthTime=particleBirthTimes[slot];
            if(particleSpawnIndices[slot]==spawnIndex&&particlePhaseVisits[slot]==particlePhaseVisit
                    &&collisionEffectTime>=birthTime&&collisionEffectTime-birthTime<particleLifetimes[slot]
                    &&effectTime-birthTime<particleLifetimes[slot]&&(found<0||slot<found))found=slot;
            index=(index+1)&mask;
        }
    }
}
