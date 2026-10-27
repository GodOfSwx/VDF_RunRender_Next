package dev.archetype.vfx.core;

import java.util.random.RandomGenerator;

/** Samples platform-neutral particle spawn offsets and velocities from an authored motion model. */
public final class ParticleMotionSampler {
    private ParticleMotionSampler() {}

    /** Writes local position (x, y, z) and velocity (x, y, z) into {@code out[0..5]}. */
    public static void sampleInto(Model.ParticleMotion motion, RandomGenerator random, double[] out) {
        var dimensions = motion != null ? motion.dimensions() : null;
        sampleInto(motion, random, out,
                dimensions != null ? dimensions.x() : 0.0,
                dimensions != null ? dimensions.y() : 0.0,
                dimensions != null ? dimensions.z() : 0.0);
    }

    /** Samples using resolved dimensions, allowing adapters to pass dynamic frame values. */
    public static void sampleInto(Model.ParticleMotion motion, RandomGenerator random, double[] out,
                                  double dimensionX, double dimensionY, double dimensionZ) {
        if (motion == null || out == null || out.length < 6) return;

        double x = 0.0, y = 0.0, z = 0.0;
        var shape = motion.spawnShape();
        if (shape != null) {
            switch (shape) {
                case BOX -> {
                    x = signed(random) * dimensionX;
                    y = signed(random) * dimensionY;
                    z = signed(random) * dimensionZ;
                }
                case RING -> {
                    double angle = unit(random) * (Math.PI * 2.0);
                    x = Math.cos(angle) * dimensionX;
                    z = Math.sin(angle) * dimensionZ;
                    y = signed(random) * dimensionY;
                }
                case CYLINDER -> {
                    double angle = unit(random) * (Math.PI * 2.0);
                    double radius = Math.sqrt(unit(random));
                    x = Math.cos(angle) * radius * dimensionX * 0.5;
                    y = signed(random) * dimensionY;
                    z = Math.sin(angle) * radius * dimensionZ * 0.5;
                }
                case CONE -> {
                    double angle = unit(random) * (Math.PI * 2.0);
                    double radialSample = Math.sqrt(unit(random));
                    double along = 1.0 - StrictMath.cbrt(1.0 - unit(random));
                    double radius = radialSample * (1.0 - along);
                    x = Math.cos(angle) * radius * dimensionX * 0.5;
                    y = (along - 0.5) * dimensionY;
                    z = Math.sin(angle) * radius * dimensionZ * 0.5;
                }
                case DISC -> {
                    double angle = unit(random) * (Math.PI * 2.0);
                    double radius = Math.sqrt(unit(random));
                    x = Math.cos(angle) * radius * dimensionX * 0.5;
                    z = Math.sin(angle) * radius * dimensionZ * 0.5;
                }
                case SPHERE -> {
                    double u = signed(random);
                    double angle = unit(random) * (Math.PI * 2.0);
                    double radius = StrictMath.cbrt(unit(random));
                    double radial = Math.sqrt(Math.max(0.0, 1.0 - u * u)) * radius;
                    x = Math.cos(angle) * radial * dimensionX;
                    y = u * radius * dimensionY;
                    z = Math.sin(angle) * radial * dimensionZ;
                }
                case POINT -> { }
                case SPLINE -> throw new IllegalArgumentException("Spline emission requires its resolved geometry and Core particle simulation");
                case GEOMETRY_SURFACE -> throw new IllegalArgumentException("Geometry-surface emission requires the emitting component's resolved geometry and Core particle simulation");
            }
        }

        var velocity = motion.velocity();
        var variation = motion.velocityVariation();
        double vx = (velocity != null ? velocity.x() : 0.0)
                + signed(random) * (variation != null ? variation.x() : 0.0);
        double vy = (velocity != null ? velocity.y() : 0.0)
                + signed(random) * (variation != null ? variation.y() : 0.0);
        double vz = (velocity != null ? velocity.z() : 0.0)
                + signed(random) * (variation != null ? variation.z() : 0.0);

        out[0] = x; out[1] = y; out[2] = z;
        out[3] = vx; out[4] = vy; out[5] = vz;
    }

    private static double unit(RandomGenerator random) {
        return random == null ? 0.0 : random.nextDouble();
    }

    private static double signed(RandomGenerator random) {
        return random == null ? 0.0 : random.nextDouble() * 2.0 - 1.0;
    }
}
