package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.AirTunnelProfile;
import dev.vdfrunrender.runtime.AirTunnelPlayback;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Emits the short white sheath and the eight expanding translucent pressure caps. */
public final class AirTunnelRenderer {
    public static final int DEFAULT_WAKE_SECTORS = 28;
    public static final int SHEATH_SECTORS = 36;
    private static final int WAKE_RINGS = 7;
    private static final int TRIANGLES_PER_WAKE_SECTOR = 1 + 2 * (WAKE_RINGS - 2);
    private static final int SHEATH_TRIANGLES_PER_SECTOR = 2 * (AirTunnelProfile.SHEATH_POINT_COUNT - 1);
    private final double[] a = new double[3];
    private final double[] b = new double[3];
    private final double[] c = new double[3];
    private final double[] d = new double[3];
    private final double[] center = new double[3];

    public void render(AirTunnelPlayback playback, double effectTime, VertexConsumer out, Vec3 camera,
                       Matrix4f view, boolean sheath, boolean wakes, int wakeSectors) {
        if (playback == null || playback.range() <= 0.0 || effectTime >= playback.endTime() || out == null || camera == null || view == null) return;
        int sectors = Math.clamp(wakeSectors, 6, DEFAULT_WAKE_SECTORS);
        if (sheath) renderSheath(playback, effectTime, out, camera, view);
        if (wakes) renderWakes(playback, effectTime, out, camera, view, sectors);
    }

    public long primitiveCost(AirTunnelPlayback playback, double effectTime,
                              boolean sheath, boolean wakes, int wakeSectors) {
        if (playback == null || playback.range() <= 0.0 || effectTime >= playback.endTime()) return 0;
        long triangles = 0;
        AirTunnelProfile profile = playback.profile();
        if (sheath && profile.sheathActive(effectTime)) {
            boolean visible = false;
            for (int point = 0; point < AirTunnelProfile.SHEATH_POINT_COUNT - 1; point++) {
                if (profile.sheathAlpha(point) > 0.0 || profile.sheathAlpha(point + 1) > 0.0) {
                    visible = true;
                    break;
                }
            }
            if (visible) {
                triangles += (long) SHEATH_TRIANGLES_PER_SECTOR * SHEATH_SECTORS;
            }
        }
        if (wakes && profile.wakeFade(effectTime) > 0.0) {
            int sectors = Math.clamp(wakeSectors, 6, DEFAULT_WAKE_SECTORS);
            int wakeCount = profile.wakeCount();
            for (int wake = 0; wake < wakeCount; wake++) {
                double age = effectTime - profile.wakeBirthTime(wake);
                if (age >= 0.0 && profile.wakeOpacity(age, effectTime) > 0.0) {
                    triangles += (long) TRIANGLES_PER_WAKE_SECTOR * sectors;
                }
            }
        }
        return triangles;
    }

    public long vertexCost(AirTunnelPlayback playback, double effectTime,
                           boolean sheath, boolean wakes, int wakeSectors) {
        return primitiveCost(playback, effectTime, sheath, wakes, wakeSectors) * 3L;
    }

    /** Conservative current-time enclosure for frustum and distance culling. */
    public void accumulateBounds(RenderBounds bounds, AirTunnelPlayback playback, double effectTime,
                                 boolean sheath, boolean wakes) {
        if (bounds == null || playback == null || playback.range() <= 0.0 || effectTime >= playback.endTime()) return;
        AirTunnelProfile profile = playback.profile();
        if (sheath && profile.sheathActive(effectTime)) {
            double nose = playback.distanceAtTime(effectTime);
            for (int point = 0; point < AirTunnelProfile.SHEATH_POINT_COUNT - 1; point++) {
                double alpha0 = profile.sheathAlpha(point), alpha1 = profile.sheathAlpha(point + 1);
                if (alpha0 <= 0.0 && alpha1 <= 0.0) continue;
                double offset0 = profile.sheathOffset(point), offset1 = profile.sheathOffset(point + 1);
                double radius = Math.max(profile.sheathRadius(point), profile.sheathRadius(point + 1));
                double halfSpan = Math.abs(offset1 - offset0) * 0.5;
                playback.pointAtDistance(nose + (offset0 + offset1) * 0.5, 0.0, 0.0, center);
                bounds.includeSphere(center[0], center[1], center[2], radius + halfSpan);
            }
        }
        if (wakes && profile.wakeFade(effectTime) > 0.0) {
            int wakeCount = profile.wakeCount();
            for (int wake = 0; wake < wakeCount; wake++) {
                double age = effectTime - profile.wakeBirthTime(wake);
                if (age < 0.0 || profile.wakeOpacity(age, effectTime) <= 0.0) continue;
                double depth = profile.wakeDepth(age), radius = profile.wakeRadius(age);
                playback.pointAtDistance(profile.wakeDistance(wake) - depth * 0.5, 0.0, 0.0, center);
                bounds.includeSphere(center[0], center[1], center[2], Math.hypot(radius, depth * 0.5));
            }
        }
    }

    private void renderWakes(AirTunnelPlayback playback, double effectTime, VertexConsumer out,
                             Vec3 camera, Matrix4f view, int sectors) {
        AirTunnelProfile profile = playback.profile();
        double fade = profile.wakeFade(effectTime);
        if (fade <= 0.0) return;
        int wakeCount = profile.wakeCount();
        for (int wake = 0; wake < wakeCount; wake++) {
            double age = effectTime - profile.wakeBirthTime(wake);
            if (age < 0.0) continue;
            double opacity = profile.wakeOpacity(age, effectTime);
            if (opacity <= 0.0) continue;
            double radius = profile.wakeRadius(age), depth = profile.wakeDepth(age);
            double distance = profile.wakeDistance(wake);

            for (int sector = 0; sector < sectors; sector++) {
                double angle0 = sector * Math.PI * 2.0 / sectors;
                double angle1 = (sector + 1) * Math.PI * 2.0 / sectors;
                double mask = profile.wakeAngularMask((angle0 + angle1) * 0.5, wake);
                double alpha0 = opacity * mask * profile.wakeLayerAlpha(0);
                double alpha1 = opacity * mask * profile.wakeLayerAlpha(1);
                capPoint(playback, distance, depth, radius, 0.0, angle0, a);
                capPoint(playback, distance, depth, radius, profile.wakeRadialFraction(1), angle0, b);
                capPoint(playback, distance, depth, radius, profile.wakeRadialFraction(1), angle1, c);
                vertex(out, view, camera, a, alpha0);
                vertex(out, view, camera, c, alpha1);
                vertex(out, view, camera, b, alpha1);

                for (int ring = 1; ring < WAKE_RINGS - 1; ring++) {
                    double u0 = profile.wakeRadialFraction(ring), u1 = profile.wakeRadialFraction(ring + 1);
                    double alphaOld = opacity * mask * profile.wakeLayerAlpha(ring);
                    double alphaNew = opacity * mask * profile.wakeLayerAlpha(ring + 1);
                    capPoint(playback, distance, depth, radius, u0, angle0, a);
                    capPoint(playback, distance, depth, radius, u1, angle0, b);
                    capPoint(playback, distance, depth, radius, u1, angle1, c);
                    capPoint(playback, distance, depth, radius, u0, angle1, d);
                    vertex(out, view, camera, a, alphaOld);
                    vertex(out, view, camera, c, alphaNew);
                    vertex(out, view, camera, b, alphaNew);
                    vertex(out, view, camera, a, alphaOld);
                    vertex(out, view, camera, d, alphaOld);
                    vertex(out, view, camera, c, alphaNew);
                }
            }
        }
    }

    private void renderSheath(AirTunnelPlayback playback, double effectTime, VertexConsumer out,
                              Vec3 camera, Matrix4f view) {
        AirTunnelProfile profile = playback.profile();
        if (!profile.sheathActive(effectTime)) return;
        double nose = playback.distanceAtTime(effectTime);
        for (int point = 0; point < AirTunnelProfile.SHEATH_POINT_COUNT - 1; point++) {
            double oldAlpha = profile.sheathAlpha(point), newAlpha = profile.sheathAlpha(point + 1);
            if (oldAlpha <= 0.0 && newAlpha <= 0.0) continue;
            for (int sector = 0; sector < SHEATH_SECTORS; sector++) {
                double angle0 = sector * Math.PI * 2.0 / SHEATH_SECTORS;
                double angle1 = (sector + 1) * Math.PI * 2.0 / SHEATH_SECTORS;
                sheathPoint(playback, profile, nose, point, angle0, a);
                sheathPoint(playback, profile, nose, point + 1, angle0, b);
                sheathPoint(playback, profile, nose, point + 1, angle1, c);
                sheathPoint(playback, profile, nose, point, angle1, d);
                vertex(out, view, camera, a, oldAlpha);
                vertex(out, view, camera, c, newAlpha);
                vertex(out, view, camera, b, newAlpha);
                vertex(out, view, camera, a, oldAlpha);
                vertex(out, view, camera, d, oldAlpha);
                vertex(out, view, camera, c, newAlpha);
            }
        }
    }

    private void sheathPoint(AirTunnelPlayback playback, AirTunnelProfile profile, double nose,
                             int point, double angle, double[] out) {
        double r = profile.sheathRadius(point);
        playback.pointAtDistance(nose + profile.sheathOffset(point), r * Math.sin(angle), r * Math.cos(angle), out);
    }

    private void capPoint(AirTunnelPlayback playback, double distance, double depth, double radius,
                          double radial, double angle, double[] out) {
        playback.pointAtDistance(distance - depth * radial * radial,
                radius * radial * Math.sin(angle), radius * radial * Math.cos(angle), out);
    }

    private static void vertex(VertexConsumer out, Matrix4f view, Vec3 camera, double[] point, double alpha) {
        out.addVertex(view, (float) (point[0] - camera.x), (float) (point[1] - camera.y),
                        (float) (point[2] - camera.z))
                .setColor(1.0f, 1.0f, 1.0f, (float) Math.clamp(alpha, 0.0, 1.0));
    }
}
