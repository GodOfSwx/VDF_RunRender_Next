package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import java.util.Objects;
import static dev.archetype.vfx.core.CoreEffectInstance.*;

/** Deterministic, allocation-free ordering of captured particle events. */
final class CoreParticleEvents {
    private CoreParticleEvents() {}

    private static int compareParticleEvents(ParticleEventBuffer events,int a,int b) {
        int order=Double.compare(events.effectTimes[a],events.effectTimes[b]);
        if(order!=0)return order;
        order=Integer.compare(events.types[a].ordinal(),events.types[b].ordinal());
        if(order!=0)return order;
        order=events.componentIds[a].compareTo(events.componentIds[b]);
        if(order!=0)return order;
        String subA=events.subEmitterIds[a],subB=events.subEmitterIds[b];
        if(!Objects.equals(subA,subB)) {
            if(subA==null)return -1;
            if(subB==null)return 1;
            order=subA.compareTo(subB);
            if(order!=0)return order;
        }
        order=Long.compare(events.phaseVisits[a],events.phaseVisits[b]);
        if(order!=0)return order;
        order=Long.compare(events.spawnIndices[a],events.spawnIndices[b]);
        if(order!=0)return order;
        order=Double.compare(events.x[a],events.x[b]); if(order!=0)return order;
        order=Double.compare(events.y[a],events.y[b]); if(order!=0)return order;
        order=Double.compare(events.z[a],events.z[b]); if(order!=0)return order;
        order=Double.compare(events.normalX[a],events.normalX[b]); if(order!=0)return order;
        order=Double.compare(events.normalY[a],events.normalY[b]);
        return order!=0?order:Double.compare(events.normalZ[a],events.normalZ[b]);
    }

    private static void swapParticleEvents(ParticleEventBuffer e,int a,int b) {
        ParticleEventType type=e.types[a]; e.types[a]=e.types[b]; e.types[b]=type;
        String text=e.componentIds[a]; e.componentIds[a]=e.componentIds[b]; e.componentIds[b]=text;
        text=e.particleTypes[a]; e.particleTypes[a]=e.particleTypes[b]; e.particleTypes[b]=text;
        text=e.subEmitterIds[a]; e.subEmitterIds[a]=e.subEmitterIds[b]; e.subEmitterIds[b]=text;
        long number=e.spawnIndices[a]; e.spawnIndices[a]=e.spawnIndices[b]; e.spawnIndices[b]=number;
        number=e.phaseVisits[a]; e.phaseVisits[a]=e.phaseVisits[b]; e.phaseVisits[b]=number;
        int integer=e.generations[a]; e.generations[a]=e.generations[b]; e.generations[b]=integer;
        double value=e.effectTimes[a]; e.effectTimes[a]=e.effectTimes[b]; e.effectTimes[b]=value;
        value=e.ages[a]; e.ages[a]=e.ages[b]; e.ages[b]=value;
        value=e.lifetimes[a]; e.lifetimes[a]=e.lifetimes[b]; e.lifetimes[b]=value;
        value=e.x[a]; e.x[a]=e.x[b]; e.x[b]=value; value=e.y[a]; e.y[a]=e.y[b]; e.y[b]=value; value=e.z[a]; e.z[a]=e.z[b]; e.z[b]=value;
        value=e.velocityX[a]; e.velocityX[a]=e.velocityX[b]; e.velocityX[b]=value;
        value=e.velocityY[a]; e.velocityY[a]=e.velocityY[b]; e.velocityY[b]=value;
        value=e.velocityZ[a]; e.velocityZ[a]=e.velocityZ[b]; e.velocityZ[b]=value;
        value=e.normalX[a]; e.normalX[a]=e.normalX[b]; e.normalX[b]=value;
        value=e.normalY[a]; e.normalY[a]=e.normalY[b]; e.normalY[b]=value;
        value=e.normalZ[a]; e.normalZ[a]=e.normalZ[b]; e.normalZ[b]=value;
    }

    private static void siftParticleEvents(ParticleEventBuffer e,int root,int end) {
        while(root*2+1<end) {
            int child=root*2+1;
            if(child+1<end&&compareParticleEvents(e,child,child+1)<0)child++;
            if(compareParticleEvents(e,root,child)>=0)return;
            swapParticleEvents(e,root,child); root=child;
        }
    }

    static void sortParticleEvents(ParticleEventBuffer events) {
        for(int root=events.count/2-1;root>=0;root--)siftParticleEvents(events,root,events.count);
        for(int end=events.count-1;end>0;end--) { swapParticleEvents(events,0,end); siftParticleEvents(events,0,end); }
    }
}
