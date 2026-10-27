package dev.archetype.vfx.core;

/** Four Catmull-Rom knots for an endpoint beam; bend is projected perpendicular to the chord. */
public final class SplineBeamControls {
    public static final int POINT_COUNT = 4, COORDINATE_COUNT = 12;
    private SplineBeamControls() {}

    /** Writes in the caller's coordinate space. Coincident endpoints are rejected, never guessed. */
    public static void write(double sx, double sy, double sz, double ex, double ey, double ez,
                             double bx, double by, double bz, double[] out, int offset) {
        if (out == null || offset < 0 || offset > out.length - COORDINATE_COUNT)
            throw new IllegalArgumentException("Beam output needs twelve coordinates");
        if (!finite(sx,sy,sz) || !finite(ex,ey,ez) || !finite(bx,by,bz))
            throw new IllegalArgumentException("Finite beam endpoints and bend required");
        double dx=ex-sx, dy=ey-sy, dz=ez-sz;
        double length=Math.hypot(Math.hypot(dx,dy),dz);
        if (!Double.isFinite(length) || length < 1e-4)
            throw new IllegalArgumentException("Beam endpoint separation must be at least 0.0001");
        double ux=dx/length, uy=dy/length, uz=dz/length;
        double axial=bx*ux+by*uy+bz*uz;
        bx-=axial*ux; by-=axial*uy; bz-=axial*uz;
        double x1=sx+dx/3+bx, y1=sy+dy/3+by, z1=sz+dz/3+bz;
        double x2=sx+dx*(2.0/3)+bx, y2=sy+dy*(2.0/3)+by, z2=sz+dz*(2.0/3)+bz;
        if (!finite(x1,y1,z1) || !finite(x2,y2,z2))
            throw new IllegalArgumentException("Beam control calculation overflow");
        out[offset]=sx; out[offset+1]=sy; out[offset+2]=sz;
        out[offset+3]=x1; out[offset+4]=y1; out[offset+5]=z1;
        out[offset+6]=x2; out[offset+7]=y2; out[offset+8]=z2;
        out[offset+9]=ex; out[offset+10]=ey; out[offset+11]=ez;
    }
    private static boolean finite(double x,double y,double z) {
        return Double.isFinite(x)&&Double.isFinite(y)&&Double.isFinite(z);
    }
}
