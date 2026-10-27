package dev.archetype.vfx.core;

import static dev.archetype.vfx.core.Model.*;

/** Deterministic, allocation-free area sampler for analytic primitive surfaces. */
public final class GeometrySurfaceSpawnSampler {
    private static final int MAX_REJECTION_ATTEMPTS = 64;

    private GeometrySurfaceSpawnSampler() {}

    public static boolean isSupported(GeometrySpec geometry) {
        return geometry instanceof AnnulusGeometry || geometry instanceof ArcBladeGeometry
                || geometry instanceof RingShellGeometry || geometry instanceof SphereGeometry
                || geometry instanceof CubeGeometry || geometry instanceof PyramidGeometry
                || geometry instanceof ConeGeometry;
    }

    /**
     * Writes a local-space point into out[0..2]. Dynamic parameters are inner/outer radii for
     * annuli and centerline radius/width for arc blades and ring shells.
     */
    public static void sampleInto(GeometrySpec geometry, double first, double second,
                                  long seed, long spawnIndex, double[] out) {
        if (geometry == null || out == null || out.length < 3 || !isSupported(geometry))
            throw new IllegalArgumentException("A supported geometry and three output values are required");
        if (geometry instanceof AnnulusGeometry annulus) {
            sampleAnnulus(annulus, first, second, seed, spawnIndex, out);
        } else if (geometry instanceof ArcBladeGeometry blade) {
            sampleArcBlade(blade, first, second, seed, spawnIndex, out);
        } else if (geometry instanceof RingShellGeometry shell) {
            sampleRingShell(shell, first, second, seed, spawnIndex, out, true);
        } else if (geometry instanceof SphereGeometry) {
            sampleSphere(first, seed, spawnIndex, out);
        } else if (geometry instanceof CubeGeometry) {
            sampleCube(first, seed, spawnIndex, out);
        } else if (geometry instanceof PyramidGeometry) {
            samplePyramid(first, second, seed, spawnIndex, out);
        } else {
            sampleCone(first, second, seed, spawnIndex, out);
        }
    }

    private static void sampleSphere(double radius,long seed,long index,double[] out) {
        if(!Double.isFinite(radius)||radius<=0)
            throw new CoreException("CORE_GEOMETRY_SPAWN","sphere","Sphere radius must be positive and finite");
        double z=1.0-2.0*unit(seed,index,32), angle=Math.PI*2.0*unit(seed,index,33);
        double radial=Math.sqrt(Math.max(0.0,1.0-z*z))*radius;
        out[0]=radial*Math.cos(angle);out[1]=radius*z;out[2]=radial*Math.sin(angle);
    }

    private static void sampleCube(double size,long seed,long index,double[] out) {
        if(!Double.isFinite(size)||size<=0)
            throw new CoreException("CORE_GEOMETRY_SPAWN","cube","Cube size must be positive and finite");
        double half=size*0.5;
        out[0]=(2.0*unit(seed,index,35)-1.0)*half;
        out[1]=(2.0*unit(seed,index,36)-1.0)*half;
        out[2]=(2.0*unit(seed,index,37)-1.0)*half;
        int face=Math.min(5,(int)(unit(seed,index,34)*6.0));
        double sign=(face&1)==0?-half:half;
        switch(face/2){case 0->out[0]=sign;case 1->out[1]=sign;default->out[2]=sign;}
    }

    private static void samplePyramid(double baseSize,double height,long seed,long index,double[] out) {
        validatePrimitiveDimensions(baseSize,height,"pyramid");
        double half=baseSize*0.5,sideSlant=Math.hypot(half,height);
        double baseArea=baseSize*baseSize,totalArea=baseArea+2.0*baseSize*sideSlant;
        double pick=unit(seed,index,38)*totalArea;
        if(pick<baseArea){
            out[0]=(2.0*unit(seed,index,39)-1.0)*half;out[1]=-height*0.5;
            out[2]=(2.0*unit(seed,index,40)-1.0)*half;return;
        }
        int face=Math.min(3,(int)(unit(seed,index,39)*4.0));
        double root=Math.sqrt(unit(seed,index,40)),along=unit(seed,index,41);
        double wa=1.0-root,wb=root*(1.0-along),wc=root*along;
        double ax,bx,az,bz;
        switch(face){
            case 0->{ax=-half;az=-half;bx=half;bz=-half;}
            case 1->{ax=half;az=-half;bx=half;bz=half;}
            case 2->{ax=half;az=half;bx=-half;bz=half;}
            default->{ax=-half;az=half;bx=-half;bz=-half;}
        }
        out[0]=wa*ax+wb*bx;out[1]=-height*0.5*(wa+wb)+height*0.5*wc;
        out[2]=wa*az+wb*bz;
    }

    private static void sampleCone(double radius,double height,long seed,long index,double[] out) {
        validatePrimitiveDimensions(radius,height,"cone");
        double slant=Math.hypot(radius,height),baseArea=Math.PI*radius*radius;
        double lateralArea=Math.PI*radius*slant,angle=Math.PI*2.0*unit(seed,index,43);
        if(unit(seed,index,42)*(baseArea+lateralArea)<baseArea){
            double radial=radius*Math.sqrt(unit(seed,index,44));
            out[0]=radial*Math.cos(angle);out[1]=-height*0.5;out[2]=radial*Math.sin(angle);return;
        }
        double fraction=Math.sqrt(unit(seed,index,44)),sampleRadius=radius*fraction;
        out[0]=sampleRadius*Math.cos(angle);out[1]=height*0.5-height*fraction;out[2]=sampleRadius*Math.sin(angle);
    }

    private static void validatePrimitiveDimensions(double first,double second,String kind) {
        if(!Double.isFinite(first)||!Double.isFinite(second)||first<=0||second<=0)
            throw new CoreException("CORE_GEOMETRY_SPAWN",kind,"Primitive dimensions must be positive and finite");
    }

    private static void sampleAnnulus(AnnulusGeometry geometry, double inner, double outer,
                                      long seed, long index, double[] out) {
        if (!Double.isFinite(inner) || !Double.isFinite(outer) || inner < 0 || outer < inner)
            throw new CoreException("CORE_GEOMETRY_SPAWN", "annulus", "Annulus radii must satisfy 0 <= inner <= outer");
        double radius = Math.sqrt(inner * inner + unit(seed, index, 16) * (outer * outer - inner * inner));
        double angle = Math.PI * 2.0 * unit(seed, index, 17);
        double x = radius * Math.cos(angle), y = radius * Math.sin(angle);
        switch (geometry.plane()) {
            case XY -> { out[0] = x; out[1] = y; out[2] = 0; }
            case XZ -> { out[0] = x; out[1] = 0; out[2] = y; }
            case YZ -> { out[0] = 0; out[1] = x; out[2] = y; }
        }
    }

    private static void sampleArcBlade(ArcBladeGeometry geometry, double radius, double width,
                                       long seed, long index, double[] out) {
        validateShell(radius, width, "arc blade");
        // Integrating the radial Jacobian r dr gives R*W*taper(s), so the angular
        // marginal is exactly proportional to taper and the conditional radius is uniform in r².
        double s = inverseTaperIntegral(geometry.taperStart(), geometry.taperEnd(), unit(seed, index, 20));
        double taper = taper(geometry.taperStart(), geometry.taperEnd(), s);
        double inner = radius - width * taper * 0.5;
        double outer = radius + width * taper * 0.5;
        double sampleRadius = Math.sqrt(inner * inner + unit(seed, index, 21) * (outer * outer - inner * inner));
        double angle = Math.toRadians(geometry.startAngleDegrees() + geometry.arcAngleDegrees() * s);
        double x = Math.cos(angle) * sampleRadius, y = Math.sin(angle) * sampleRadius;
        double halfThickness = geometry.thickness() * taper * 0.5;
        switch (geometry.plane()) {
            case XY -> { out[0] = x; out[1] = y; out[2] = halfThickness; }
            case XZ -> { out[0] = x; out[1] = halfThickness; out[2] = -y; }
            case YZ -> { out[0] = halfThickness; out[1] = x; out[2] = y; }
        }
    }

    static void sampleRingShell(RingShellGeometry geometry, double radius, double width,
                                        long seed, long index, double[] out, boolean legacyFallback) {
        validateShell(radius, width, "ring shell");
        double radialEnvelope = radius + width * 0.5;
        double axialScale = geometry.topology() == RingShellTopology.DOME
                ? geometry.height() : geometry.height() * 0.5;
        double jacobianEnvelope = radialEnvelope * Math.max(width * 0.5, axialScale);
        double theta = 0, phi = 0, profileCos = 0, profileSin = 0;
        boolean accepted = false;
        for (int attempt = 0; attempt < MAX_REJECTION_ATTEMPTS; attempt++) {
            int channel = 220 + attempt * 3;
            theta = Math.PI * 2.0 * unit(seed, index, channel);
            double profileUnit = unit(seed, index, channel + 1);
            phi = geometry.topology() == RingShellTopology.DOME ? Math.PI * profileUnit : Math.PI * 2.0 * profileUnit;
            profileCos = Math.cos(phi);
            profileSin = Math.sin(phi);
            double signedCos = geometry.topology() == RingShellTopology.DOME ? -profileCos : profileCos;
            double sampleRadius = radius + width * 0.5 * signedCos;
            double jacobian = sampleRadius * Math.hypot(width * 0.5 * profileSin, axialScale * profileCos);
            if (unit(seed, index, channel + 2) <= jacobian / jacobianEnvelope) {
                accepted = true;
                break;
            }
        }
        if (!accepted) {
            if(!legacyFallback)throw new CoreException("CORE_GEOMETRY_SPAWN","ring shell","Surface area sampling exhausted its bounded budget");
            theta = Math.PI * 2.0 * unit(seed, index, 430);
            if (axialScale >= width * 0.5)
                phi = geometry.topology() == RingShellTopology.DOME ? Math.PI : 0.0;
            else phi = Math.PI * 0.5;
            profileCos = Math.cos(phi);
            profileSin = Math.sin(phi);
        }
        double signedCos = geometry.topology() == RingShellTopology.DOME ? -profileCos : profileCos;
        double sampleRadius = radius + width * 0.5 * signedCos;
        double axial = axialScale * profileSin;
        double x = sampleRadius * Math.cos(theta), y = sampleRadius * Math.sin(theta);
        switch (geometry.plane()) {
            case XY -> { out[0] = x; out[1] = y; out[2] = axial; }
            case XZ -> { out[0] = x; out[1] = axial; out[2] = -y; }
            case YZ -> { out[0] = axial; out[1] = x; out[2] = y; }
        }
    }

    private static void validateShell(double radius, double width, String kind) {
        if (!Double.isFinite(radius) || !Double.isFinite(width) || radius <= 0 || width <= 0 || width >= 2.0 * radius)
            throw new CoreException("CORE_GEOMETRY_SPAWN", kind, "Geometry requires finite positive radius and width < 2 * radius");
    }

    /** Shared blade taper profile: smoothstep ramp-in over [0,start], full width across the
     *  middle, smoothstep ramp-out over [1-end,1]. Runtime render adapters must use this
     *  same profile so emitted geometry matches Core spawn sampling (BASIC_GEOMETRY_REPAIR_PLAN §4.2). */
    public static double taper(double start, double end, double s) {
        if (start > 0 && s < start) return smooth(s / start);
        if (end > 0 && s > 1.0 - end) return smooth((1.0 - s) / end);
        return 1.0;
    }

    private static double smooth(double value) { return value * value * (3.0 - 2.0 * value); }

    static double inverseTaperIntegral(double start, double end, double sample) {
        double total = 1.0 - 0.5 * (start + end);
        double target = sample * total;
        double low = 0, high = 1;
        for (int i = 0; i < 40; i++) {
            double middle = (low + high) * 0.5;
            if (taperIntegral(start, end, middle) < target) low = middle;
            else high = middle;
        }
        return (low + high) * 0.5;
    }

    private static double taperIntegral(double start, double end, double s) {
        if (start > 0 && s < start) {
            double t = s / start;
            return start * (t * t * t - 0.5 * t * t * t * t);
        }
        double startArea = start * 0.5;
        double middleEnd = 1.0 - end;
        if (s <= middleEnd) return startArea + Math.max(0, s - start);
        double middleArea = Math.max(0, middleEnd - start);
        double t = Math.clamp((s - middleEnd) / end, 0, 1);
        return startArea + middleArea + end * (t - t * t * t + 0.5 * t * t * t * t);
    }

    static double unit(long seed, long index, int channel) {
        long value = seed + 0x9E3779B97F4A7C15L * (index + 1)
                + 0xD1B54A32D192ED03L * (channel + 1L);
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        value ^= value >>> 31;
        return ((value >>> 11) + 0.5) * 0x1.0p-53;
    }
}
