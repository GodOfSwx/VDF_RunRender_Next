package dev.vdfrunrender.client;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

/** Pure projection using AFTER_LEVEL world matrices, never vanilla hand matrices. */
public final class VdfPlaybackGizmoProjection {
    private static final double NEAR_W = 1e-4;
    public record Point(double x, double y, boolean visible, boolean behind) {}
    public record Segment(double x1, double y1, double x2, double y2) {}
    private VdfPlaybackGizmoProjection() {}
    private static Vector4f clip(Vec3 point, Vec3 camera, Matrix4fc view, Matrix4fc projection) {
        Vector4f value = new Vector4f((float)(point.x-camera.x), (float)(point.y-camera.y), (float)(point.z-camera.z), 1);
        view.transform(value); projection.transform(value);
        return value;
    }
    private static boolean finite(Vector4f p) {
        return Float.isFinite(p.x) && Float.isFinite(p.y) && Float.isFinite(p.z) && Float.isFinite(p.w);
    }
    public static Point project(Vec3 point, Vec3 camera, Matrix4fc view, Matrix4fc projection,
                                int width, int height, int visibleRight) {
        if (point == null || camera == null || view == null || projection == null || width <= 0 || height <= 0) return null;
        Vector4f p = clip(point, camera, view, projection);
        if (!finite(p)) return null;
        boolean behind = p.w < -NEAR_W;
        double divisor = Math.max(NEAR_W, Math.abs(p.w));
        double sx = (p.x/divisor + 1) * width/2.0, sy = (1-p.y/divisor) * height/2.0;
        int right = Math.clamp(visibleRight, 0, width);
        boolean visible = p.w > NEAR_W && p.z >= -p.w && p.z <= p.w
                && sx >= 0 && sx <= right && sy >= 0 && sy <= height;
        if (visible) return new Point(sx, sy, true, false);
        double cx = Math.clamp(width/2.0, 12, Math.max(12, right-12)), cy = height/2.0;
        double dx = p.x, dy = -p.y;
        if (Math.abs(dx)+Math.abs(dy) < 1e-8) dy = 1;
        double tx = Math.abs(dx) < 1e-8 ? Double.POSITIVE_INFINITY
                : (dx > 0 ? Math.max(0,right-12-cx) : Math.max(0,cx-12))/Math.abs(dx);
        double ty = Math.abs(dy) < 1e-8 ? Double.POSITIVE_INFINITY
                : (dy > 0 ? Math.max(0,height-12-cy) : Math.max(0,cy-12))/Math.abs(dy);
        double t = Math.min(tx, ty);
        return new Point(Math.clamp(cx+dx*t, 12, Math.max(12,right-12)),
                Math.clamp(cy+dy*t, 12, Math.max(12,height-12)), false, behind);
    }
    /** Clips a world-space axis against the near/far planes and unobscured GUI rectangle. */
    public static Segment segment(Vec3 start, Vec3 end, Vec3 camera, Matrix4fc view, Matrix4fc projection,
                                  int width, int height, int visibleRight) {
        if (width <= 0 || height <= 0 || start == null || end == null || camera == null || view == null || projection == null) return null;
        Vector4f a = clip(start, camera, view, projection), b = clip(end, camera, view, projection);
        if (!finite(a) || !finite(b)) return null;
        double rightNdc = 2.0 * Math.clamp(visibleRight,0,width)/width-1;
        double[] fa = {a.w-NEAR_W,a.x+a.w,rightNdc*a.w-a.x,a.y+a.w,a.w-a.y,a.z+a.w,a.w-a.z};
        double[] fb = {b.w-NEAR_W,b.x+b.w,rightNdc*b.w-b.x,b.y+b.w,b.w-b.y,b.z+b.w,b.w-b.z};
        double lo=0, hi=1;
        for(int i=0;i<fa.length;i++) {
            if(fa[i]<0 && fb[i]<0)return null;
            if(fa[i]<0)lo=Math.max(lo,fa[i]/(fa[i]-fb[i]));
            else if(fb[i]<0)hi=Math.min(hi,fa[i]/(fa[i]-fb[i]));
            if(lo>hi)return null;
        }
        double aw=a.w+(b.w-a.w)*lo, bw=a.w+(b.w-a.w)*hi;
        return new Segment(((a.x+(b.x-a.x)*lo)/aw+1)*width/2,
                (1-(a.y+(b.y-a.y)*lo)/aw)*height/2,
                ((a.x+(b.x-a.x)*hi)/bw+1)*width/2,
                (1-(a.y+(b.y-a.y)*hi)/bw)*height/2);
    }
}

