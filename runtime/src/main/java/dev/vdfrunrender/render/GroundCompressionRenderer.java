package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.GroundCompressionMath;
import dev.vdfrunrender.runtime.GroundCompressionPlayback;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Cosmetic, terrain-sampled trough, raised shoulders, dust and small clods for the air-tunnel VFX. */
public final class GroundCompressionRenderer {
    private static final int DEBRIS_STATION_STRIDE = 2;
    private static final int DUST_STATION_STRIDE = 3;
    private static final double SURFACE_BIAS = 0.018;
    private static final double MAX_RECESS_OVERLAY = 0.010;

    /** Upper bound for per-effect quality budgeting at the playback's cached station count. */
    public int vertexCost(GroundCompressionPlayback playback) {
        if (playback == null || !playback.enabled()) return 0;
        int stations = playback.stationCount();
        int surface = (stations - 1) * (GroundCompressionPlayback.CROSS_SAMPLES - 1) * 6;
        int debris = ((stations + DEBRIS_STATION_STRIDE - 1) / DEBRIS_STATION_STRIDE) * 2 * 12;
        int dust = ((stations + DUST_STATION_STRIDE - 1) / DUST_STATION_STRIDE) * 12;
        return surface + debris + dust;
    }

    /** Time-aware budget overload: expired, disabled or invisible ground reserves zero cost. */
    public int vertexCost(GroundCompressionPlayback playback, double effectTime) {
        if (playback == null || !playback.enabled() || playback.spec().opacityScale() <= 0.0 || effectTime >= playback.endTime()) return 0;
        return vertexCost(playback);
    }

    /** Emits bounded vanilla POSITION_COLOR triangles; the caller selects WAKE_DOME_ALPHA. */
    public void render(GroundCompressionPlayback playback, double effectTime, VertexConsumer out,
                       Vec3 camera, Matrix4f view, float alpha, boolean wire) {
        if (playback == null || !playback.enabled() || out == null || camera == null || view == null
                || alpha <= 0.0f || playback.spec().opacityScale() <= 0.0 || effectTime >= playback.endTime()) return;
        int stations = playback.stationCount();
        for (int station = 0; station < stations; station++) {
            if (!playback.validStation(station)) continue;
            double normalizedAge = playback.normalizedAge(effectTime, station);
            double envelope = GroundCompressionMath.envelope(normalizedAge);
            if (envelope <= 1e-5) continue;
            if (station + 1 < stations && playback.validSegment(station)) {
                renderSurfaceSegment(playback, station, effectTime, out, camera, view, alpha);
            }
            if (station % DEBRIS_STATION_STRIDE == 0) {
                renderClod(playback, station, 0, normalizedAge, out, camera, view, alpha);
                renderClod(playback, station, 1, normalizedAge, out, camera, view, alpha);
            }
            if (station % DUST_STATION_STRIDE == 0) {
                renderDust(playback, station, normalizedAge, out, camera, view, alpha);
            }
        }
    }

    /** Includes the active cosmetic surface and the bounded vertical range of its debris. */
    public void accumulateBounds(GroundCompressionPlayback playback, double effectTime, RenderBounds bounds) {
        if (playback == null || !playback.enabled() || bounds == null
                || playback.spec().opacityScale() <= 0.0 || effectTime >= playback.endTime()) return;
        for (int station = 0; station < playback.stationCount(); station++) {
            if (!playback.validStation(station)) continue;
            boolean visible = GroundCompressionMath.envelope(playback.normalizedAge(effectTime, station)) > 1e-5;
            if (!visible && station > 0 && playback.validSegment(station - 1)) {
                // The previous live segment submits this station as its future endpoint
                // with zero alpha, so include it for frustum and vertex enclosure.
                visible = GroundCompressionMath.envelope(playback.normalizedAge(effectTime, station - 1)) > 1e-5;
            }
            if (!visible) continue;
            for (int column = 0; column < GroundCompressionPlayback.CROSS_SAMPLES; column++) {
                if (!playback.validSample(station, column)) continue;
                double radiusScale = Math.clamp(playback.radius() / 0.42, 0.25, 4.0);
                double maxDebrisHeight = 0.55 * radiusScale;
                double maxRelief = playback.radius() * 0.40 * Math.max(1.0, playback.spec().surfaceReliefScale());
                double verticalReach = Math.max(0.55, maxRelief + maxDebrisHeight + SURFACE_BIAS + 0.05);
                double horizExtent = Math.max(0.70, 1.20 * radiusScale);
                bounds.include(playback.sampleX(station, column), playback.sampleY(station, column) + verticalReach * 0.5,
                        playback.sampleZ(station, column), horizExtent, verticalReach * 0.5, horizExtent);
            }
        }
    }

    private void renderSurfaceSegment(GroundCompressionPlayback p, int station, double time, VertexConsumer out,
                                      Vec3 camera, Matrix4f view, float globalAlpha) {
        int next = station + 1;
        double age0 = p.normalizedAge(time, station);
        double age1 = p.normalizedAge(time, next);
        double env0 = GroundCompressionMath.envelope(age0);
        double env1 = GroundCompressionMath.envelope(age1);
        for (int column = 0; column < GroundCompressionPlayback.CROSS_SAMPLES - 1; column++) {
            if (!p.validSample(station, column) || !p.validSample(station, column + 1)
                    || !p.validSample(next, column) || !p.validSample(next, column + 1)) continue;
            surfaceVertex(p, station, column, age0, env0, out, camera, view, globalAlpha);
            surfaceVertex(p, station, column + 1, age0, env0, out, camera, view, globalAlpha);
            surfaceVertex(p, next, column + 1, age1, env1, out, camera, view, globalAlpha);
            surfaceVertex(p, station, column, age0, env0, out, camera, view, globalAlpha);
            surfaceVertex(p, next, column + 1, age1, env1, out, camera, view, globalAlpha);
            surfaceVertex(p, next, column, age1, env1, out, camera, view, globalAlpha);
        }
    }

    private void surfaceVertex(GroundCompressionPlayback p, int station, int column, double age, double envelope,
                               VertexConsumer out, Vec3 camera, Matrix4f view, float globalAlpha) {
        double lateral = GroundCompressionPlayback.crossFraction(column);
        double shape = GroundCompressionMath.surfaceOffset(lateral, p.radius(), age, p.spec().surfaceReliefScale());
        // Keep the decal in front of the sampled voxel surface. Its dark center and raised rim
        // imply compression while normal depth testing keeps the real terrain fully occluding it.
        double y = p.sampleY(station, column) + Math.max(-MAX_RECESS_OVERLAY, shape) + SURFACE_BIAS;
        float r, g, b, opacity;
        double abs = Math.abs(lateral);
        if (abs < 0.3) {
            r = p.sampleRed(station, column) * 0.32f + 0.02f;
            g = p.sampleGreen(station, column) * 0.28f + 0.02f;
            b = p.sampleBlue(station, column) * 0.22f + 0.02f;
            opacity = 0.32f;
        } else if (abs < 0.9) {
            r = p.sampleRed(station, column) * 0.52f;
            g = p.sampleGreen(station, column) * 0.43f;
            b = p.sampleBlue(station, column) * 0.34f;
            opacity = 0.24f;
        } else {
            r = p.sampleRed(station, column) * 0.38f + 0.12f;
            g = p.sampleGreen(station, column) * 0.30f + 0.08f;
            b = p.sampleBlue(station, column) * 0.23f + 0.04f;
            opacity = 0.14f;
        }
        float finalAlpha = (float) Math.clamp(opacity * (float) envelope * globalAlpha * p.spec().opacityScale(), 0.0, 1.0);
        vertex(out, view, p.sampleX(station, column) - camera.x, y - camera.y,
                p.sampleZ(station, column) - camera.z, r, g, b, finalAlpha);
    }

    private void renderClod(GroundCompressionPlayback p, int station, int piece, double age, VertexConsumer out,
                            Vec3 camera, Matrix4f view, float globalAlpha) {
        int column = piece == 0 ? 0 : GroundCompressionPlayback.CROSS_SAMPLES - 1;
        if (!p.validSample(station, column)) return;
        double opacity = GroundCompressionMath.debrisOpacity(age, p.seed(), station, piece) * p.spec().opacityScale();
        if (opacity <= 1e-4) return;
        double radiusScale = Math.clamp(p.radius() / 0.42, 0.25, 4.0);
        double along = (GroundCompressionMath.unit(p.seed(), station, piece, 3) * 0.8 - 0.4) * radiusScale;
        double lateral = (GroundCompressionMath.unit(p.seed(), station, piece, 4) * 0.5 - 0.25) * radiusScale;
        double size = (0.035 + 0.05 * GroundCompressionMath.unit(p.seed(), station, piece, 5)) * radiusScale;
        double lift = GroundCompressionMath.debrisLift(age, p.seed(), station, piece) * radiusScale;
        var air = p.air();
        double sideX = -air.axisZ() / Math.max(0.05, Math.hypot(air.axisX(), air.axisZ()));
        double sideZ = air.axisX() / Math.max(0.05, Math.hypot(air.axisX(), air.axisZ()));
        double forwardX = air.axisX(), forwardZ = air.axisZ();
        double suction = Math.clamp(age * 0.5, 0.0, 1.0) * radiusScale;
        double cx = p.sampleX(station, column) + forwardX * (along - suction * 0.25) + sideX * (lateral * (1.0 - suction * 0.4));
        double cy = p.sampleY(station, column) + SURFACE_BIAS + lift;
        double cz = p.sampleZ(station, column) + forwardZ * (along - suction * 0.25) + sideZ * (lateral * (1.0 - suction * 0.4));
        double ax = cx + sideX * size;
        double az = cz + sideZ * size;
        double bx = cx - sideX * size * 0.5 + forwardX * size * 0.8;
        double bz = cz - sideZ * size * 0.5 + forwardZ * size * 0.8;
        double dx = cx - sideX * size * 0.5 - forwardX * size * 0.8;
        double dz = cz - sideZ * size * 0.5 - forwardZ * size * 0.8;
        double tipX = cx + sideX * size * 0.2;
        double tipY = cy + size * (1.0 + 0.6 * GroundCompressionMath.unit(p.seed(), station, piece, 6));
        double tipZ = cz + sideZ * size * 0.2;
        float red = Math.clamp(0.70f * p.sampleRed(station, column) + 0.12f, 0.0f, 1.0f);
        float green = Math.clamp(0.70f * p.sampleGreen(station, column) + 0.10f, 0.0f, 1.0f);
        float blue = Math.clamp(0.70f * p.sampleBlue(station, column) + 0.08f, 0.0f, 1.0f);
        float a = (float) Math.clamp(opacity * globalAlpha, 0.0, 1.0);
        triangle(out, view, camera, tipX, tipY, tipZ, red * 1.15f, green * 1.12f, blue * 1.08f, a,
                ax, cy, az, red, green, blue, a, bx, cy, bz, red, green, blue, a);
        triangle(out, view, camera, tipX, tipY, tipZ, red * 1.15f, green * 1.12f, blue * 1.08f, a,
                bx, cy, bz, red, green, blue, a, dx, cy, dz, red, green, blue, a);
        triangle(out, view, camera, tipX, tipY, tipZ, red * 1.15f, green * 1.12f, blue * 1.08f, a,
                dx, cy, dz, red, green, blue, a, ax, cy, az, red, green, blue, a);
        triangle(out, view, camera, ax, cy, az, red * 0.65f, green * 0.62f, blue * 0.58f, a,
                dx, cy, dz, red * 0.65f, green * 0.62f, blue * 0.58f, a,
                bx, cy, bz, red * 0.65f, green * 0.62f, blue * 0.58f, a);
    }

    private void renderDust(GroundCompressionPlayback p, int station, double age, VertexConsumer out,
                            Vec3 camera, Matrix4f view, float globalAlpha) {
        int column = (station & 1) == 0 ? 1 : 3;
        if (!p.validSample(station, column)) return;
        double opacity = GroundCompressionMath.dustOpacity(age) * globalAlpha;
        if (opacity <= 1e-4) return;
        double radiusScale = Math.clamp(p.radius() / 0.42, 0.25, 4.0);
        double phase = GroundCompressionMath.unit(p.seed(), station, 0, 7) * Math.PI * 2.0;
        double lift = (0.06 + 0.18 * GroundCompressionMath.unit(p.seed(), station, 0, 8)) * radiusScale;
        double cx = p.sampleX(station, column) - camera.x;
        double cy = p.sampleY(station, column) + SURFACE_BIAS + lift - camera.y;
        double cz = p.sampleZ(station, column) - camera.z;
        double radius = (0.12 + 0.15 * GroundCompressionMath.unit(p.seed(), station, 0, 9)) * radiusScale;
        float r = Math.clamp(0.72f * p.sampleRed(station, column) + 0.18f, 0.0f, 1.0f);
        float g = Math.clamp(0.72f * p.sampleGreen(station, column) + 0.15f, 0.0f, 1.0f);
        float b = Math.clamp(0.72f * p.sampleBlue(station, column) + 0.12f, 0.0f, 1.0f);
        float legacyAlpha = (float) Math.clamp(opacity * 0.25, 0.0, 0.22);
        float a = (float) Math.clamp(legacyAlpha * p.spec().opacityScale(), 0.0, 1.0);
        for (int sector = 0; sector < 4; sector++) {
            double a0 = phase + sector * Math.PI * 0.5;
            double a1 = phase + (sector + 1) * Math.PI * 0.5;
            vertex(out, view, cx, cy, cz, r, g, b, a);
            vertex(out, view, cx + Math.cos(a0) * radius, cy, cz + Math.sin(a0) * radius, r, g, b, a);
            vertex(out, view, cx + Math.cos(a1) * radius, cy, cz + Math.sin(a1) * radius, r, g, b, a);
        }
    }

    private static void triangle(VertexConsumer out, Matrix4f view, Vec3 camera,
                                 double ax, double ay, double az, float ar, float ag, float ab, float aa,
                                 double bx, double by, double bz, float br, float bg, float bb, float ba,
                                 double cx, double cy, double cz, float cr, float cg, float cb, float ca) {
        vertex(out, view, ax - camera.x, ay - camera.y, az - camera.z, ar, ag, ab, aa);
        vertex(out, view, bx - camera.x, by - camera.y, bz - camera.z, br, bg, bb, ba);
        vertex(out, view, cx - camera.x, cy - camera.y, cz - camera.z, cr, cg, cb, ca);
    }

    private static void vertex(VertexConsumer out, Matrix4f view, double x, double y, double z,
                               float red, float green, float blue, float alpha) {
        out.addVertex(view, (float) x, (float) y, (float) z).setColor(red, green, blue, Math.clamp(alpha, 0.0f, 1.0f));
    }
}
