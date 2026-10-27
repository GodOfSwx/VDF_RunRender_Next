package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.GpuParticleBuffer;
import dev.archetype.vfx.core.Model;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.List;

/**
 * Standard GPU Shader Storage Buffer Object (SSBO) layout for GPU particle simulation.
 * <p>
 * Layout is 100% compatible with GLSL {@code std430}:
 * <ul>
 *   <li><b>Binding 0 (Position & Age):</b> {@code vec4 posAge[N]} (x, y, z, age) -> 16 bytes/particle.</li>
 *   <li><b>Binding 1 (Velocity & Lifetime):</b> {@code vec4 velLife[N]} (vx, vy, vz, lifetime) -> 16 bytes/particle.</li>
 *   <li><b>Binding 2 (Force Fields):</b> Header (16 bytes) + {@code ForceField fields[32]} (48 bytes each) -> 1552 bytes.</li>
 * </ul>
 * Reusable direct native buffers provide zero-heap steady-state simulation transfers for 65,536+ particles.
 */
public final class ParticleComputeLayout {

    public static final int BYTES_PER_PARTICLE_POS = 16;
    public static final int BYTES_PER_PARTICLE_VEL = 16;
    public static final int MAX_FORCE_FIELDS = 32;
    public static final int BYTES_PER_FIELD_STRUCT = 48; // 3 x vec4
    public static final int HEADER_BYTES = 16; // 4 x float/int
    public static final int FORCE_FIELD_BUFFER_BYTES = HEADER_BYTES + MAX_FORCE_FIELDS * BYTES_PER_FIELD_STRUCT;

    // Force Field Type IDs matching GLSL kernel
    public static final int TYPE_ATTRACT = 1;
    public static final int TYPE_REPEL = 2;
    public static final int TYPE_VORTEX = 3;
    public static final int TYPE_WIND = 4;
    public static final int TYPE_TURBULENCE = 5;
    public static final int TYPE_RIFT_SUCTION = 6;
    public static final int TYPE_SUPERSONIC_WAKE = 7;

    public int particleCount;
    public int particleCapacity;
    public float accelerationX, accelerationY, accelerationZ;
    public boolean integrateAge = true;
    public boolean dampingIsStepFactor;

    public ByteBuffer positionBuffer;
    public ByteBuffer velocityBuffer;
    public ByteBuffer forceFieldBuffer;

    public FloatBuffer positionFloatView;
    public FloatBuffer velocityFloatView;
    public FloatBuffer forceFieldFloatView;
    public IntBuffer forceFieldIntView;

    private ParticleComputeLayout dispatchLayout;

    public static final String COMPUTE_SHADER_GLSL = """
            #version 430 core
            layout(local_size_x = 256) in;

            struct ForceField {
                vec4 param;    // x: type, y: radius, z: strength, w: frequency
                vec4 posSpeed; // xyz: position, w: temporalSpeed
                vec4 axisSeed; // xyz: axis, w: raw int seed bits
            };

            layout(std430, binding = 0) buffer PositionAgeBuffer { vec4 posAge[]; };
            layout(std430, binding = 1) buffer VelocityLifeBuffer { vec4 velLife[]; };
            layout(std430, binding = 2) buffer ForceFieldBuffer {
                uint fieldCount;
                float globalTime;
                float dt;
                float damping;
                ForceField fields[32];
            };

            uniform uint particleCount;
            uniform vec3 baseAcceleration;
            uniform bool integrateAge;
            uniform bool dampingIsStepFactor;
            // CPU-baked phases preserve Core's 64-bit seed hash on GLSL 4.30.
            uniform vec3 noisePhase[32];

            vec3 curlEnvelope(vec3 p,float freq,float tempSpeed,vec3 phase,float w,vec3 gradW) {
                const float tau = 6.283185307179586;
                float k = tau * freq;
                vec3 b = phase + vec3(tau * tempSpeed * globalTime);
                vec3 s = sin(k * p + b), c = cos(k * p + b);
                vec3 gaugeS = sin(b), gaugeC = cos(b);
                vec3 a = vec3(s.y*c.z-gaugeS.y*gaugeC.z,
                              s.z*c.x-gaugeS.z*gaugeC.x,
                              s.x*c.y-gaugeS.x*gaugeC.y) / k;
                vec3 curlA = vec3(-s.x*s.y-c.z*c.x, -s.y*s.z-c.x*c.y, -s.z*s.x-c.y*c.z);
                return w*curlA + cross(gradW,a);
            }
            vec3 turbulence(vec3 p, float radius, float freq, float tempSpeed, vec3 phase) {
                float u=1.0-dot(p,p)/(radius*radius);
                return curlEnvelope(p,freq,tempSpeed,phase,u*u,(-4.0*u/(radius*radius))*p);
            }
            vec3 compactWake(vec3 p,vec3 axis,float len,float strength,float freq,float tempSpeed,vec3 phase) {
                float q=-dot(p,axis);
                if(q<=0.0 || q>=len) return vec3(0);
                vec3 radial=p+q*axis;
                float rr=len*len/16.0, s=dot(radial,radial)/rr;
                if(s>=1.0) return vec3(0);
                float u=q/len,v=1.0-u,r=1.0-s,r2=r*r,r3=r2*r;
                float e=64.0*u*u*u*v*v*v, de=192.0*u*u*v*v*(1.0-2.0*u)/len;
                vec3 result=strength*(e*r2*(1.0-4.0*s)*axis+0.5*de*r3*radial);
                if(tempSpeed>0.0) result+=strength*0.3*curlEnvelope(p,freq,tempSpeed,phase,r3*e,
                        (-6.0*r2*e/rr)*radial-r3*de*axis);
                return result;
            }

            void main() {
                uint idx = gl_GlobalInvocationID.x;
                if (idx >= particleCount) return;

                vec3 pos = posAge[idx].xyz;
                float age = posAge[idx].w;
                vec3 vel = velLife[idx].xyz;
                float life = velLife[idx].w;

                if (age >= life && life > 0.0) return;

                vec3 acc = baseAcceleration;

                for (uint f = 0u; f < fieldCount; ++f) {
                    int fType = int(fields[f].param.x);
                    float radius = fields[f].param.y;
                    float strength = fields[f].param.z;
                    float freq = fields[f].param.w;

                    vec3 fPos = fields[f].posSpeed.xyz;
                    float tempSpeed = fields[f].posSpeed.w;
                    vec3 fAxis = fields[f].axisSeed.xyz;

                    vec3 d = fPos - pos;
                    float dist = length(d);
                    if (fType==7) {
                        acc+=compactWake(-d,fAxis,radius,strength,freq,tempSpeed,noisePhase[f]);
                        continue;
                    }
                    if (dist >= radius) continue;

                    float normDist = dist / radius;
                    float falloff = (1.0 - normDist) * (1.0 - normDist);

                    if (fType == 6) { // RIFT_SUCTION
                        float denom = dist * dist + 1e-4;
                        float s = strength * falloff / denom;
                        acc += d * s;
                        if (freq > 0.0) {
                            vec3 swirl = cross(d, fAxis);
                            float swirlMag = freq * falloff / denom;
                            acc += swirl * swirlMag;
                        }
                    } else if (fType == 5) { // TURBULENCE
                        acc += turbulence(-d,radius,freq,tempSpeed,noisePhase[f]) * strength;
                    } else if (fType == 1) { // ATTRACT
                        if (dist > 1e-12) acc += (d / dist) * (strength * (1.0 - normDist));
                    } else if (fType == 2) { // REPEL
                        if (dist > 1e-12) acc -= (d / dist) * (strength * (1.0 - normDist));
                    } else if (fType == 3) { // VORTEX
                        vec3 vTan = cross(d, fAxis);
                        float vLen = length(vTan);
                        if (vLen > 1e-12) acc += (vTan / vLen) * (strength * (1.0 - normDist));
                    } else if (fType == 4) { // WIND
                        acc += fAxis * (strength * (1.0 - normDist));
                    }
                }

                float dampFactor = dampingIsStepFactor ? damping : (damping > 0.0 ? pow(damping, dt) : 1.0);
                vel = (vel + acc * dt) * dampFactor;
                pos += vel * dt;
                if (integrateAge) age += dt;

                posAge[idx] = vec4(pos, age);
                velLife[idx] = vec4(vel, life);
            }
            """;

    public ParticleComputeLayout() {
        this(GpuParticleBuffer.DEFAULT_MAX_CAPACITY);
    }

    public ParticleComputeLayout(int initialCapacity) {
        ensureCapacity(initialCapacity);
        forceFieldBuffer = ComputeBufferLayout.allocateDirectBuffer(FORCE_FIELD_BUFFER_BYTES);
        forceFieldFloatView = forceFieldBuffer.asFloatBuffer();
        forceFieldIntView = forceFieldBuffer.asIntBuffer();
    }

    public void ensureCapacity(int reqCapacity) {
        if (particleCapacity < reqCapacity || positionBuffer == null) {
            particleCapacity = Math.max(particleCapacity * 2, reqCapacity + 256);

            int posBytes = particleCapacity * BYTES_PER_PARTICLE_POS;
            int velBytes = particleCapacity * BYTES_PER_PARTICLE_VEL;

            positionBuffer = ComputeBufferLayout.allocateDirectBuffer(posBytes);
            positionFloatView = positionBuffer.asFloatBuffer();

            velocityBuffer = ComputeBufferLayout.allocateDirectBuffer(velBytes);
            velocityFloatView = velocityBuffer.asFloatBuffer();
        }
    }

    public void uploadFrom(GpuParticleBuffer pool) {
        particleCount = pool.aliveCount;
        ensureCapacity(particleCount);

        positionFloatView.position(0);
        velocityFloatView.position(0);

        for (int i = 0; i < particleCount; i++) {
            positionFloatView.put(pool.posX[i]);
            positionFloatView.put(pool.posY[i]);
            positionFloatView.put(pool.posZ[i]);
            positionFloatView.put(pool.age[i]);

            velocityFloatView.put(pool.velX[i]);
            velocityFloatView.put(pool.velY[i]);
            velocityFloatView.put(pool.velZ[i]);
            velocityFloatView.put(pool.lifetime[i]);
        }
    }

    public void downloadTo(GpuParticleBuffer pool) {
        positionFloatView.position(0);
        velocityFloatView.position(0);

        for (int i = 0; i < particleCount; i++) {
            pool.posX[i] = positionFloatView.get();
            pool.posY[i] = positionFloatView.get();
            pool.posZ[i] = positionFloatView.get();
            pool.age[i] = positionFloatView.get();

            pool.velX[i] = velocityFloatView.get();
            pool.velY[i] = velocityFloatView.get();
            pool.velZ[i] = velocityFloatView.get();
            velocityFloatView.get(); // skip lifetime
        }
    }

    public void packForceFields(List<Model.ParticleForceField> fields, float globalTime, float dt, float damping) {
        if (fields != null && fields.size() > MAX_FORCE_FIELDS) throw new IllegalArgumentException("At most 32 particle force fields are supported");
        int count = Math.min(fields != null ? fields.size() : 0, MAX_FORCE_FIELDS);

        forceFieldIntView.position(0);
        forceFieldIntView.put(count);

        forceFieldFloatView.position(1);
        forceFieldFloatView.put(globalTime);
        forceFieldFloatView.put(dt);
        forceFieldFloatView.put(damping);

        // Header occupies 4 floats (16 bytes). Fields start at float index 4.
        int floatIdx = 4;
        for (int i = 0; i < count; i++) {
            var f = fields.get(i);
            int typeId = switch (f.type()) {
                case ATTRACT -> TYPE_ATTRACT;
                case REPEL -> TYPE_REPEL;
                case VORTEX -> TYPE_VORTEX;
                case WIND -> TYPE_WIND;
                case TURBULENCE -> TYPE_TURBULENCE;
                case RIFT_SUCTION -> TYPE_RIFT_SUCTION;
                case SUPERSONIC_WAKE -> TYPE_SUPERSONIC_WAKE;
            };

            // vec4 param
            forceFieldFloatView.put(floatIdx, (float) typeId);
            forceFieldFloatView.put(floatIdx + 1, (float) f.radius());
            forceFieldFloatView.put(floatIdx + 2, (float) f.strength());
            forceFieldFloatView.put(floatIdx + 3, (float) f.frequency());

            // vec4 posSpeed
            forceFieldFloatView.put(floatIdx + 4, (float) f.position().x());
            forceFieldFloatView.put(floatIdx + 5, (float) f.position().y());
            forceFieldFloatView.put(floatIdx + 6, (float) f.position().z());
            forceFieldFloatView.put(floatIdx + 7, (float) f.temporalSpeed());

            // vec4 axisSeed
            forceFieldFloatView.put(floatIdx + 8, (float) f.axis().x());
            forceFieldFloatView.put(floatIdx + 9, (float) f.axis().y());
            forceFieldFloatView.put(floatIdx + 10, (float) f.axis().z());
            // Preserve all 32 seed bits; GLSL receives CPU-baked phases as uniforms.
            forceFieldIntView.put(floatIdx + 11, f.seed());

            floatIdx += 12; // 12 floats = 48 bytes
        }
    }

    ParticleComputeLayout stageDispatch() {
        if (dispatchLayout == null) dispatchLayout = new ParticleComputeLayout(particleCount);
        dispatchLayout.ensureCapacity(particleCount);
        dispatchLayout.particleCount = particleCount;
        dispatchLayout.accelerationX=accelerationX;dispatchLayout.accelerationY=accelerationY;dispatchLayout.accelerationZ=accelerationZ;
        dispatchLayout.integrateAge=integrateAge;
        dispatchLayout.dampingIsStepFactor=dampingIsStepFactor;
        dispatchLayout.copyStateFrom(this);
        ComputeBufferLayout.copy(forceFieldBuffer, dispatchLayout.forceFieldBuffer, FORCE_FIELD_BUFFER_BYTES);
        return dispatchLayout;
    }

    void commitDispatch(ParticleComputeLayout result) {
        if (result.particleCount != particleCount) throw new IllegalArgumentException("Compute backend changed particle count");
        copyStateFrom(result);
    }

    private void copyStateFrom(ParticleComputeLayout source) {
        int posBytes = Math.multiplyExact(particleCount, BYTES_PER_PARTICLE_POS);
        int velBytes = Math.multiplyExact(particleCount, BYTES_PER_PARTICLE_VEL);
        ComputeBufferLayout.checkCopy(source.positionBuffer, positionBuffer, posBytes);
        ComputeBufferLayout.checkCopy(source.velocityBuffer, velocityBuffer, velBytes);
        ComputeBufferLayout.copy(source.positionBuffer, positionBuffer, posBytes);
        ComputeBufferLayout.copy(source.velocityBuffer, velocityBuffer, velBytes);
    }
}
