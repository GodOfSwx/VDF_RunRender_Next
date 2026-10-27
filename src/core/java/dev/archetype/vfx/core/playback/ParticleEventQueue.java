package dev.archetype.vfx.core.playback;

import static dev.archetype.vfx.core.CoreEffectInstance.*;

/** Playback-owned bounded event ring; copied with immutable checkpoints. */
final class ParticleEventQueue {
    final ParticleEventType[] types=new ParticleEventType[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY];
    final String[] componentIds=new String[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY], particleTypes=new String[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY], subEmitterIds=new String[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY];
    final long[] spawnIndices=new long[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY], phaseVisits=new long[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY];
    final int[] generations=new int[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY];
    final double[] effectTimes=new double[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY], ages=new double[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY], lifetimes=new double[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY];
    final double[] x=new double[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY], y=new double[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY], z=new double[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY];
    final double[] velocityX=new double[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY], velocityY=new double[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY], velocityZ=new double[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY];
    final double[] normalX=new double[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY], normalY=new double[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY], normalZ=new double[CoreParticlePlayback.PARTICLE_EVENT_QUEUE_CAPACITY];
    int head, count;
    long droppedCount;
    ParticleEventQueue() {}
    ParticleEventQueue(ParticleEventQueue other) {
        System.arraycopy(other.types,0,types,0,types.length);
        System.arraycopy(other.componentIds,0,componentIds,0,componentIds.length);
        System.arraycopy(other.particleTypes,0,particleTypes,0,particleTypes.length);
        System.arraycopy(other.subEmitterIds,0,subEmitterIds,0,subEmitterIds.length);
        System.arraycopy(other.spawnIndices,0,spawnIndices,0,spawnIndices.length);
        System.arraycopy(other.phaseVisits,0,phaseVisits,0,phaseVisits.length);
        System.arraycopy(other.generations,0,generations,0,generations.length);
        System.arraycopy(other.effectTimes,0,effectTimes,0,effectTimes.length);
        System.arraycopy(other.ages,0,ages,0,ages.length); System.arraycopy(other.lifetimes,0,lifetimes,0,lifetimes.length);
        System.arraycopy(other.x,0,x,0,x.length); System.arraycopy(other.y,0,y,0,y.length); System.arraycopy(other.z,0,z,0,z.length);
        System.arraycopy(other.velocityX,0,velocityX,0,velocityX.length); System.arraycopy(other.velocityY,0,velocityY,0,velocityY.length); System.arraycopy(other.velocityZ,0,velocityZ,0,velocityZ.length);
        System.arraycopy(other.normalX,0,normalX,0,normalX.length); System.arraycopy(other.normalY,0,normalY,0,normalY.length); System.arraycopy(other.normalZ,0,normalZ,0,normalZ.length);
        head=other.head; count=other.count; droppedCount=other.droppedCount;
    }
}
