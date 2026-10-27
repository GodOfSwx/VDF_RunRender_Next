package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.GpuParticleBuffer;
import dev.archetype.vfx.core.Model.GpuParticleGeometry;
import dev.archetype.vfx.core.ParticleFrameIndex;
import dev.archetype.vfx.core.ParticleRenderBuffer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.Arrays;

/**
 * Isolated renderer for GPU_PARTICLE geometry (Phase 2).
 * Emits camera-facing billboard quads with double-precision camera-relative positioning
 * to eliminate precision loss at 30M world coordinates.
 * Supports inter-snapshot interpolation across rebase origins in double,
 * particle rotation around camera normal, signed scale, color/opacity tinting and LUT curves,
 * strict skipping of non-visible (alpha <= 0) or culled particles,
 * and 4-vertex quad / 8-vertex real wireframe edge topology.
 *
 * Lưu ý: Hạn chế tạo rác heap trong steady-state là mục tiêu thiết kế cần đo kiểm thực tế,
 * chưa có dữ liệu profiler/telemetry xác nhận.
 */
public final class GpuParticleRenderer {

    @FunctionalInterface
    public interface ParticleQualityPredicate {
        boolean test(int particleIndex);
    }

    private final float[] scratchColor = new float[4];
    private final ParticleIdentityIndex identityIndex = new ParticleIdentityIndex(4096);

    /**
     * Reusable open-addressing hash index for particle identities (spawnIndices, phaseVisits).
     * Rebuilt once per previous snapshot to replace O(N^2) full-pool scans with O(1) average lookup probes
     * (độ phức tạp O(1) trung bình, không bảo đảm O(1) cho mọi trường hợp do xung đột băm trong bảng mở).
     * Tái sử dụng mảng nguyên thủy nội bộ với mục tiêu thiết kế tránh cấp phát heap trong steady-state
     * (chưa có đo kiểm profiler/telemetry xác nhận).
     */
    public static final class ParticleIdentityIndex {
        private int capacity;
        private int[] rows;
        private long[] spawns;
        private long[] visits;
        private int mask;
        private long probeCount;

        public ParticleIdentityIndex(int initialCapacity) {
            this.capacity = Math.max(initialCapacity, 64);
            int size = 1;
            while (size < this.capacity * 2) size <<= 1;
            this.rows = new int[size];
            this.spawns = new long[size];
            this.visits = new long[size];
            this.mask = size - 1;
            Arrays.fill(this.rows, -1);
        }

        private void ensureCapacity(int requiredCapacity) {
            if (requiredCapacity * 2 > rows.length) {
                int size = rows.length;
                while (size < requiredCapacity * 2) size <<= 1;
                this.rows = new int[size];
                this.spawns = new long[size];
                this.visits = new long[size];
                this.mask = size - 1;
                this.capacity = requiredCapacity;
            }
        }

        public void rebuild(GpuParticleBuffer pool) {
            if (pool == null || pool.aliveCount <= 0) {
                Arrays.fill(rows, -1);
                return;
            }
            ensureCapacity(pool.aliveCount);
            Arrays.fill(rows, -1);
            int n = pool.aliveCount;
            for (int row = 0; row < n; row++) {
                long spawn = pool.spawnIndices[row];
                long visit = pool.phaseVisits[row];
                int slot = hash(spawn, visit) & mask;
                while (rows[slot] >= 0) {
                    slot = (slot + 1) & mask;
                }
                rows[slot] = row;
                spawns[slot] = spawn;
                visits[slot] = visit;
            }
        }

        public int find(long spawn, long visit) {
            int slot = hash(spawn, visit) & mask;
            while (rows[slot] >= 0) {
                probeCount++;
                if (spawns[slot] == spawn && visits[slot] == visit) {
                    return rows[slot];
                }
                slot = (slot + 1) & mask;
            }
            probeCount++;
            return -1;
        }

        public long probeCount() {
            return probeCount;
        }

        public void resetProbeCount() {
            this.probeCount = 0L;
        }

        private static int hash(long spawn, long visit) {
            long value = spawn ^ Long.rotateLeft(visit, 23);
            value ^= value >>> 30; value *= 0xBF58476D1CE4E5B9L;
            value ^= value >>> 27; value *= 0x94D049BB133111EBL;
            value ^= value >>> 31;
            return (int) value;
        }
    }

    /**
     * Adapter wrapping GpuParticleBuffer as a ParticleRenderBuffer to reuse ParticleFrameIndex.
     */
    public static final class GpuParticleFrameAdapter {
        private final ParticleRenderBuffer renderBuffer;
        private final ParticleFrameIndex frameIndex;

        public GpuParticleFrameAdapter(int capacity) {
            this.renderBuffer = new ParticleRenderBuffer(capacity);
            this.frameIndex = new ParticleFrameIndex(capacity);
        }

        public void rebuild(GpuParticleBuffer pool, String componentId) {
            if (pool == null || pool.aliveCount <= 0) {
                frameIndex.rebuildRenderFrame(null);
                return;
            }
            int n = pool.aliveCount;
            renderBuffer.count = n;
            String cid = componentId != null ? componentId : "gpu";
            for (int i = 0; i < n; i++) {
                renderBuffer.componentIds[i] = cid;
                renderBuffer.spawnIndices[i] = pool.spawnIndices[i];
                renderBuffer.phaseVisits[i] = pool.phaseVisits[i];
            }
            frameIndex.rebuildRenderFrame(renderBuffer);
        }

        public int find(String componentId, long spawn, long visit) {
            return frameIndex.find(componentId != null ? componentId : "gpu", spawn, visit);
        }

        public ParticleFrameIndex frameIndex() {
            return frameIndex;
        }
    }

    public ParticleIdentityIndex identityIndex() {
        return identityIndex;
    }

    public long lastProbeCount() {
        return identityIndex.probeCount();
    }

    public void resetProbeCount() {
        identityIndex.resetProbeCount();
    }

    /**
     * Theoretical vertex cost for quality reservation.
     * Quad mode: 4 vertices per drawn particle.
     * Wire mode: 4 edges * 2 vertices = 8 vertices per drawn particle.
     */
    public static long vertexCost(int drawnParticles, boolean wire) {
        if (drawnParticles <= 0) return 0L;
        return (long) drawnParticles * (wire ? 8L : 4L);
    }

    /**
     * Production sampling and submission bridge used by BasicRenderBackend
     * (G6-D review vòng 3 việc 3): backend và regression dùng CHUNG đường
     * này — test không thể tự truyền tham số sai để tự chứng minh.
     * Fraction nội suy = renderFraction THẬT; opacity component vào tint
     * alpha; spec truyền đủ cho LUT đánh giá tại tuổi nội suy.
     */
    public static int sampleAndSubmit(
            GpuParticleRenderer renderer,
            VertexConsumer vertices,
            dev.vdfrunrender.runtime.VdfInstance e,
            int emitter,
            float renderFraction,
            Vec3 camera,
            Matrix4f view,
            double[] cameraBasis,
            RenderQuality quality,
            boolean wire
    ) {
        var playback = e.core().gpuParticles();
        var componentId = playback.componentIds[emitter];
        var component = e.definition().components().get(componentId);
        if (component == null) return 0;
        // Component transform/opacity: sample row đầu khớp component này.
        int row = -1;
        for (int r = 0; r < e.current.count; r++) {
            if (e.current.ids[r] != null && componentId.equals(e.definition().components().get(e.current.ids[r]).id())) {
                row = r;
                break;
            }
        }
        if (row < 0) return 0;
        e.sampleComponent(row, renderFraction);
        var s = e.sample;
        float opacity = (float) Math.clamp(s.opacity, 0, 1);
        if (opacity <= 0 || s.scaleX == 0 || s.scaleY == 0 || s.scaleZ == 0) return 0;
        if (!quality.gpuEmitterAdmitted(e, emitter)) return 0;
        var pool = e.gpuCurrPool(emitter);
        var prev = e.gpuPrevPool(emitter);
        if (pool == null || pool.aliveCount <= 0) return 0;
        return renderer.submit(vertices, prev,
                e.gpuPrevOriginX(emitter), e.gpuPrevOriginY(emitter), e.gpuPrevOriginZ(emitter),
                pool, e.gpuCurrOriginX(emitter), e.gpuCurrOriginY(emitter), e.gpuCurrOriginZ(emitter),
                playback.specs[emitter],   // spec ĐỦ — LUT đánh giá tại tuổi nội suy
                renderFraction,            // fraction nội suy THẬT (không phải opacity)
                s.scaleX, s.scaleY, s.scaleZ,
                (float) s.colorR, (float) s.colorG, (float) s.colorB, opacity, // opacity → tint alpha
                0.0f, 0.0f, 1.0f, 1.0f,
                cameraBasis, camera, view,
                idx -> quality.gpuParticle(e, emitter, idx), wire);
    }

    /**
     * Submit quads with default full-image UVs [0, 0, 1, 1].
     */
    public int submit(
            VertexConsumer vertices,
            GpuParticleBuffer pool,
            GpuParticleGeometry spec,
            double originPrevX, double originPrevY, double originPrevZ,
            double originCurrX, double originCurrY, double originCurrZ,
            float alpha,
            double scaleX, double scaleY, double scaleZ,
            float tintR, float tintG, float tintB, float tintA,
            double[] cameraBasis,
            Vec3 camera,
            Matrix4f view,
            ParticleQualityPredicate quality,
            boolean wire
    ) {
        return submit(
                vertices,
                null, originPrevX, originPrevY, originPrevZ,
                pool, originCurrX, originCurrY, originCurrZ,
                spec, alpha,
                scaleX, scaleY, scaleZ,
                tintR, tintG, tintB, tintA,
                0.0f, 0.0f, 1.0f, 1.0f,
                cameraBasis, camera, view,
                quality, wire
        );
    }

    /**
     * Submit quads using evaluated attributes from the pool (spec == null).
     */
    public int submit(
            VertexConsumer vertices,
            GpuParticleBuffer pool,
            double originPrevX, double originPrevY, double originPrevZ,
            double originCurrX, double originCurrY, double originCurrZ,
            float alpha,
            double scaleX, double scaleY, double scaleZ,
            float tintR, float tintG, float tintB, float tintA,
            double[] cameraBasis,
            Vec3 camera,
            Matrix4f view,
            ParticleQualityPredicate quality,
            boolean wire
    ) {
        return submit(
                vertices, pool, null,
                originPrevX, originPrevY, originPrevZ,
                originCurrX, originCurrY, originCurrZ,
                alpha, scaleX, scaleY, scaleZ,
                tintR, tintG, tintB, tintA,
                cameraBasis, camera, view, quality, wire
        );
    }

    /**
     * Convenience overload for stationary emitter (originPrev == originCurr).
     */
    public int submit(
            VertexConsumer vertices,
            GpuParticleBuffer pool,
            double originX, double originY, double originZ,
            float alpha,
            double scaleX, double scaleY, double scaleZ,
            float tintR, float tintG, float tintB, float tintA,
            double[] cameraBasis,
            Vec3 camera,
            Matrix4f view,
            ParticleQualityPredicate quality,
            boolean wire
    ) {
        return submit(
                vertices, pool, null,
                originX, originY, originZ,
                originX, originY, originZ,
                alpha, scaleX, scaleY, scaleZ,
                tintR, tintG, tintB, tintA,
                cameraBasis, camera, view, quality, wire
        );
    }

    /**
     * Full submission method supporting separate previous/current pools, explicit UV coordinates,
     * inter-snapshot origin rebase interpolation in double precision, với mục tiêu thiết kế
     * hạn chế rác heap trong steady-state (chưa đo kiểm profiler/telemetry xác nhận).
     *
     * @return total number of vertices submitted (drawnParticles * (wire ? 8 : 4))
     */
    public int submit(
            VertexConsumer vertices,
            GpuParticleBuffer prevPool, double originPrevX, double originPrevY, double originPrevZ,
            GpuParticleBuffer currPool, double originCurrX, double originCurrY, double originCurrZ,
            GpuParticleGeometry spec,
            float alpha,
            double scaleX, double scaleY, double scaleZ,
            float tintR, float tintG, float tintB, float tintA,
            float u0, float v0, float u1, float v1,
            double[] cameraBasis,
            Vec3 camera,
            Matrix4f view,
            ParticleQualityPredicate quality,
            boolean wire
    ) {
        if (vertices == null || currPool == null || currPool.aliveCount <= 0) {
            return 0;
        }

        double scaleMax = Math.max(Math.abs(scaleX), Math.max(Math.abs(scaleY), Math.abs(scaleZ)));
        if (scaleMax <= 0.0) {
            return 0;
        }

        // Camera origin in double
        double camX = camera != null ? camera.x : 0.0;
        double camY = camera != null ? camera.y : 0.0;
        double camZ = camera != null ? camera.z : 0.0;

        // Anchor offsets in double (subtract camera once at component level to cancel 30M world coordinates)
        double deltaPrevX = originPrevX - camX;
        double deltaPrevY = originPrevY - camY;
        double deltaPrevZ = originPrevZ - camZ;

        double deltaCurrX = originCurrX - camX;
        double deltaCurrY = originCurrY - camY;
        double deltaCurrZ = originCurrZ - camZ;

        // Camera-facing basis vectors: Right = (c0, c1, c2), Up = (c3, c4, c5)
        double rx = (cameraBasis != null && cameraBasis.length >= 3) ? cameraBasis[0] : 1.0;
        double ry = (cameraBasis != null && cameraBasis.length >= 3) ? cameraBasis[1] : 0.0;
        double rz = (cameraBasis != null && cameraBasis.length >= 3) ? cameraBasis[2] : 0.0;

        double ux = (cameraBasis != null && cameraBasis.length >= 6) ? cameraBasis[3] : 0.0;
        double uy = (cameraBasis != null && cameraBasis.length >= 6) ? cameraBasis[4] : 1.0;
        double uz = (cameraBasis != null && cameraBasis.length >= 6) ? cameraBasis[5] : 0.0;

        double interp = Math.clamp((double) alpha, 0.0, 1.0);
        double invInterp = 1.0 - interp;

        if (prevPool != null && prevPool != currPool) {
            identityIndex.rebuild(prevPool);
        }

        int n = currPool.aliveCount;
        int submittedVertices = 0;

        for (int i = 0; i < n; i++) {
            // 1. Quality cull check
            if (quality != null && !quality.test(i)) {
                continue;
            }

            // 2. Identify and match particle in previous snapshot by unique identity (spawnIndices, phaseVisits)
            double prevCamX, prevCamY, prevCamZ;
            float prevA;

            if (prevPool != null && prevPool != currPool) {
                long id = currPool.spawnIndices[i];
                long visit = currPool.phaseVisits[i];
                int matchIndex = identityIndex.find(id, visit);

                if (matchIndex >= 0) {
                    prevCamX = deltaPrevX + (double) prevPool.posX[matchIndex];
                    prevCamY = deltaPrevY + (double) prevPool.posY[matchIndex];
                    prevCamZ = deltaPrevZ + (double) prevPool.posZ[matchIndex];
                    prevA = prevPool.age[matchIndex];
                } else {
                    // Newly born particle in currPool: fallback to its own initial/previous position in currPool space
                    prevCamX = deltaCurrX + (double) currPool.previousPosX[i];
                    prevCamY = deltaCurrY + (double) currPool.previousPosY[i];
                    prevCamZ = deltaCurrZ + (double) currPool.previousPosZ[i];
                    prevA = (currPool.previousAge != null) ? currPool.previousAge[i] : currPool.age[i];
                }
            } else {
                // Single pool: Core has already converted both previousPosX and posX to originCurr during rebase
                prevCamX = deltaCurrX + (double) currPool.previousPosX[i];
                prevCamY = deltaCurrY + (double) currPool.previousPosY[i];
                prevCamZ = deltaCurrZ + (double) currPool.previousPosZ[i];
                prevA = (currPool.previousAge != null) ? currPool.previousAge[i] : currPool.age[i];
            }

            // 3. Determine visual size and color
            float pSize;
            float pColorR, pColorG, pColorB, pColorA;

            if (spec != null) {
                float currA = currPool.age[i];
                float renderAge = (float) (prevA * invInterp + currA * interp);
                float lifetime = currPool.lifetime[i];
                float normAge = (lifetime > 0.0f) ? Math.clamp(renderAge / lifetime, 0.0f, 1.0f) : 0.0f;

                if (spec.sizeOverLife() != null) {
                    pSize = currPool.baseSize[i] * spec.sizeOverLife().sample(normAge);
                } else {
                    pSize = currPool.size[i];
                }

                float alphaMult = (spec.opacityOverLife() != null) ? spec.opacityOverLife().sample(normAge) : 1.0f;
                if (spec.colorOverLife() != null) {
                    spec.colorOverLife().sample(normAge, scratchColor, 0);
                    pColorR = scratchColor[0];
                    pColorG = scratchColor[1];
                    pColorB = scratchColor[2];
                    pColorA = scratchColor[3] * currPool.baseAlpha[i] * alphaMult;
                } else {
                    pColorR = currPool.colorR[i];
                    pColorG = currPool.colorG[i];
                    pColorB = currPool.colorB[i];
                    pColorA = currPool.baseAlpha[i] * alphaMult;
                }
            } else {
                pSize = currPool.size[i];
                pColorR = currPool.colorR[i];
                pColorG = currPool.colorG[i];
                pColorB = currPool.colorB[i];
                pColorA = currPool.colorA[i];
            }

            // 4. Apply tint
            float r = pColorR * tintR;
            float g = pColorG * tintG;
            float b = pColorB * tintB;
            float finalAlpha = pColorA * tintA;

            // 5. Skip check: alpha must be > 0.0f and size > 0.0f
            if (finalAlpha <= 0.0f || pSize <= 0.0f) {
                continue;
            }

            finalAlpha = Math.clamp(finalAlpha, 0.0f, 1.0f);
            r = Math.clamp(r, 0.0f, 1.0f);
            g = Math.clamp(g, 0.0f, 1.0f);
            b = Math.clamp(b, 0.0f, 1.0f);

            // 6. Current position and linear interpolation in double precision
            double currCamX = deltaCurrX + (double) currPool.posX[i];
            double currCamY = deltaCurrY + (double) currPool.posY[i];
            double currCamZ = deltaCurrZ + (double) currPool.posZ[i];

            double cx = invInterp * prevCamX + interp * currCamX;
            double cy = invInterp * prevCamY + interp * currCamY;
            double cz = invInterp * prevCamZ + interp * currCamZ;

            // 6. Particle rotation & billboard basis
            double prx, pry, prz;
            double pux, puy, puz;
            float rot = (currPool.rotation != null && i < currPool.rotation.length) ? currPool.rotation[i] : 0.0f;
            if (rot != 0.0f) {
                double cosR = Math.cos(rot);
                double sinR = Math.sin(rot);
                prx = rx * cosR + ux * sinR;
                pry = ry * cosR + uy * sinR;
                prz = rz * cosR + uz * sinR;

                pux = ux * cosR - rx * sinR;
                puy = uy * cosR - ry * sinR;
                puz = uz * cosR - rz * sinR;
            } else {
                prx = rx; pry = ry; prz = rz;
                pux = ux; puy = uy; puz = uz;
            }

            // 7. Billboard half-size
            double hs = 0.5 * (double) pSize * scaleMax;

            // Corner 0: bottom-left (-hs * Right - hs * Up)
            float c0x = (float) (cx - hs * prx - hs * pux);
            float c0y = (float) (cy - hs * pry - hs * puy);
            float c0z = (float) (cz - hs * prz - hs * puz);

            // Corner 1: bottom-right (+hs * Right - hs * Up)
            float c1x = (float) (cx + hs * prx - hs * pux);
            float c1y = (float) (cy + hs * pry - hs * puy);
            float c1z = (float) (cz + hs * prz - hs * puz);

            // Corner 2: top-right (+hs * Right + hs * Up)
            float c2x = (float) (cx + hs * prx + hs * pux);
            float c2y = (float) (cy + hs * pry + hs * puy);
            float c2z = (float) (cz + hs * prz + hs * puz);

            // Corner 3: top-left (-hs * Right + hs * Up)
            float c3x = (float) (cx - hs * prx + hs * pux);
            float c3y = (float) (cy - hs * pry + hs * puy);
            float c3z = (float) (cz - hs * prz + hs * puz);

            // 8. Emit vertices
            if (wire) {
                // 4 real edges (8 vertices per quad)
                // Edge 0: c0 -> c1
                emitVertex(vertices, view, c0x, c0y, c0z, r, g, b, finalAlpha, u0, v1);
                emitVertex(vertices, view, c1x, c1y, c1z, r, g, b, finalAlpha, u1, v1);
                // Edge 1: c1 -> c2
                emitVertex(vertices, view, c1x, c1y, c1z, r, g, b, finalAlpha, u1, v1);
                emitVertex(vertices, view, c2x, c2y, c2z, r, g, b, finalAlpha, u1, v0);
                // Edge 2: c2 -> c3
                emitVertex(vertices, view, c2x, c2y, c2z, r, g, b, finalAlpha, u1, v0);
                emitVertex(vertices, view, c3x, c3y, c3z, r, g, b, finalAlpha, u0, v0);
                // Edge 3: c3 -> c0
                emitVertex(vertices, view, c3x, c3y, c3z, r, g, b, finalAlpha, u0, v0);
                emitVertex(vertices, view, c0x, c0y, c0z, r, g, b, finalAlpha, u0, v1);
                submittedVertices += 8;
            } else {
                // Quad: c0, c1, c2, c3 (4 vertices)
                emitVertex(vertices, view, c0x, c0y, c0z, r, g, b, finalAlpha, u0, v1);
                emitVertex(vertices, view, c1x, c1y, c1z, r, g, b, finalAlpha, u1, v1);
                emitVertex(vertices, view, c2x, c2y, c2z, r, g, b, finalAlpha, u1, v0);
                emitVertex(vertices, view, c3x, c3y, c3z, r, g, b, finalAlpha, u0, v0);
                submittedVertices += 4;
            }
        }

        return submittedVertices;
    }

    private static void emitVertex(
            VertexConsumer out, Matrix4f view,
            float x, float y, float z,
            float r, float g, float b, float a,
            float u, float v
    ) {
        if (view != null) {
            out.addVertex(view, x, y, z).setColor(r, g, b, a).setUv(u, v).setUv2(240, 240);
        } else {
            out.addVertex(x, y, z).setColor(r, g, b, a).setUv(u, v).setUv2(240, 240);
        }
    }
}
