package dev.archetype.vfx.core;

/**
 * Allocation-free VFX density, refractive-index gradient and solenoidal wake model.
 * Mach geometry describes small supersonic disturbances; density amplitude and Cd
 * are artistic presets, not a solution of compressible fluid dynamics. Velocities
 * supplied to update are relative to the medium, in metres per second. Instances
 * are mutable and must have a single owning simulation thread.
 */
public final class AerodynamicShockwaveSolver {
    private static final double WAVE_NUMBER = 2.0 * Math.PI * 0.8;
    private double soundSpeed = 343.0;
    private double ambientDensity = 1.225;
    private double gladstoneDaleConst = 2.26e-4;
    private double shockThickness = 0.25;
    private double shockDensityAmplitude = 1.8;
    private double axialDecayRate = 0.08;
    private double noseCapRadius = 0.3;
    private double maxWakeLength = 25.0;
    private double wakeRadius = 2.5;
    private double wakeDecayRate = 0.12;
    private double entrainmentRatio = 0.35;
    private double vorticityStrength = 8.0;
    private double crossSectionArea = 0.05;
    private double maxAirSpeed = 150.0;
    private double posX, posY, posZ, speed;
    private double dirX, dirY, dirZ = 1.0;
    private double machNumber, cotMachAngle;
    private double machAngle = Math.PI * 0.5;
    private double tanMachAngle = Double.POSITIVE_INFINITY;
    private double wakeScale = 1.0;
    // Shared density evaluator output; no temporary arrays on sampling paths.
    private double densityGradientX, densityGradientY, densityGradientZ;

    public AerodynamicShockwaveSolver() { updateWakeScale(); }

    public void configureMedium(double soundSpeed, double ambientDensity, double gladstoneDaleConst) {
        positive(soundSpeed, "soundSpeed");
        positive(ambientDensity, "ambientDensity");
        nonnegative(gladstoneDaleConst, "gladstoneDaleConst");
        finite(speed / soundSpeed, "machNumber");
        this.soundSpeed = soundSpeed;
        this.ambientDensity = ambientDensity;
        this.gladstoneDaleConst = gladstoneDaleConst;
        updateMachGeometry();
    }

    public void configureShockwave(double shockThickness, double densityAmplitude,
                                   double axialDecayRate, double noseCapRadius) {
        positive(shockThickness, "shockThickness");
        nonnegative(densityAmplitude, "densityAmplitude");
        nonnegative(axialDecayRate, "axialDecayRate");
        positive(noseCapRadius, "noseCapRadius");
        this.shockThickness = Math.max(0.01, shockThickness);
        this.shockDensityAmplitude = densityAmplitude;
        this.axialDecayRate = axialDecayRate;
        this.noseCapRadius = Math.max(0.01, noseCapRadius);
    }

    public void configureWake(double maxWakeLength, double wakeRadius, double wakeDecayRate,
                              double entrainmentRatio, double vorticityStrength) {
        positive(maxWakeLength, "maxWakeLength");
        positive(wakeRadius, "wakeRadius");
        nonnegative(wakeDecayRate, "wakeDecayRate");
        nonnegative(entrainmentRatio, "entrainmentRatio");
        if (entrainmentRatio > 1.0) throw new IllegalArgumentException("entrainmentRatio must be <= 1");
        nonnegative(vorticityStrength, "vorticityStrength");
        this.maxWakeLength = Math.max(0.1, maxWakeLength);
        this.wakeRadius = Math.max(0.05, wakeRadius);
        this.wakeDecayRate = wakeDecayRate;
        this.entrainmentRatio = entrainmentRatio;
        this.vorticityStrength = vorticityStrength;
        updateWakeScale();
    }

    /** The second parameter limits AIR VELOCITY (m/s), not acceleration. */
    public void configureProjectile(double crossSectionArea, double maxAirSpeed) {
        positive(crossSectionArea, "crossSectionArea");
        positive(maxAirSpeed, "maxAirSpeed");
        this.crossSectionArea = crossSectionArea;
        this.maxAirSpeed = maxAirSpeed;
        updateWakeScale();
    }

    public void update(double px, double py, double pz, double vx, double vy, double vz) {
        finite(px, "px"); finite(py, "py"); finite(pz, "pz");
        finite(vx, "vx"); finite(vy, "vy"); finite(vz, "vz");
        double newSpeed = Math.hypot(Math.hypot(vx, vy), vz);
        finite(newSpeed, "speed");
        finite(newSpeed / soundSpeed, "machNumber");
        this.posX = px; this.posY = py; this.posZ = pz;
        this.speed = newSpeed;
        if (speed > 0.0) {
            dirX = vx / speed; dirY = vy / speed; dirZ = vz / speed;
        }
        updateMachGeometry();
        updateWakeScale();
    }

    private void updateMachGeometry() {
        machNumber = speed / soundSpeed;
        if (machNumber > 1.0) {
            machAngle = Math.asin(1.0 / machNumber);
            cotMachAngle = Math.sqrt((machNumber - 1.0) * (machNumber + 1.0));
            tanMachAngle = 1.0 / cotMachAngle;
        } else {
            machAngle = Math.PI * 0.5;
            cotMachAngle = 0.0;
            tanMachAngle = Double.POSITIVE_INFINITY;
        }
    }

    public double sampleDensity(double px, double py, double pz) {
        return ambientDensity + evaluateDensityDelta(px, py, pz);
    }

    /** Complete world-space grad(rho), including axial, blend and support derivatives. */
    public void sampleDensityGradient(double px, double py, double pz, double[] out) {
        output(out);
        evaluateDensityDelta(px, py, pz);
        out[0] = densityGradientX; out[1] = densityGradientY; out[2] = densityGradientZ;
    }

    /**
     * World-space grad(n) = K_GD * grad(rho). An adapter must project/integrate
     * this vector to obtain screen-space UV offsets; it is not a UV displacement.
     */
    public void sampleOpticalDistortion(double px, double py, double pz, double[] out) {
        output(out);
        evaluateDensityDelta(px, py, pz);
        out[0] = gladstoneDaleConst * densityGradientX;
        out[1] = gladstoneDaleConst * densityGradientY;
        out[2] = gladstoneDaleConst * densityGradientZ;
    }

    private double evaluateDensityDelta(double px, double py, double pz) {
        finite(px, "px"); finite(py, "py"); finite(pz, "pz");
        densityGradientX = densityGradientY = densityGradientZ = 0.0;
        if (speed == 0.0) return 0.0;
        double dx = px - posX, dy = py - posY, dz = pz - posZ;
        double q = -(dx * dirX + dy * dirY + dz * dirZ);
        if (q <= -noseCapRadius || q >= maxWakeLength) return 0.0;
        double rx = dx + q * dirX, ry = dy + q * dirY, rz = dz + q * dirZ;
        double r2 = rx * rx + ry * ry + rz * rz;
        // Makes the radial shell differentiable at the flight axis.
        double eps = shockThickness * 1e-4;
        double radial = Math.sqrt(r2 + eps * eps);
        double sigma2 = shockThickness * shockThickness;
        double capDistance = Math.sqrt(r2 + q * q + eps * eps);
        double capOffset = capDistance - noseCapRadius;
        double cap = shockDensityAmplitude * Math.min(machNumber, 2.5)
                * Math.exp(-capOffset * capOffset / (2.0 * sigma2));
        double capRadial = -capOffset * cap / sigma2 * radial / capDistance;
        double capAxial = -capOffset * cap / sigma2 * q / capDistance;
        double value, dr, dq;
        if (q < 0.0) {
            double u = (q + noseCapRadius) / noseCapRadius;
            double w = smooth(u), dw = smoothDerivative(u) / noseCapRadius;
            value = w * cap;
            dr = w * capRadial;
            dq = w * capAxial + dw * cap;
        } else {
            double decay = Math.exp(-axialDecayRate * q);
            double sub = shockDensityAmplitude * 0.3 * machNumber
                    * Math.exp(-r2 / (2.0 * wakeRadius * wakeRadius)) * decay;
            double subDr = -radial / (wakeRadius * wakeRadius) * sub;
            double subDq = -axialDecayRate * sub;
            double cone = 0.0, coneDr = 0.0, coneDq = 0.0;
            double machBlend = smooth((machNumber - 1.0) / 0.2);
            if (machBlend > 0.0) {
                double delta = radial - q * tanMachAngle;
                cone = shockDensityAmplitude * Math.exp(-delta * delta / (2.0 * sigma2)) * decay;
                if (cone > 0.0) {
                    coneDr = -delta / sigma2 * cone;
                    coneDq = (delta * tanMachAngle / sigma2 - axialDecayRate) * cone;
                }
            }
            double base = (1.0 - machBlend) * sub + machBlend * cone;
            double baseDr = (1.0 - machBlend) * subDr + machBlend * coneDr;
            double baseDq = (1.0 - machBlend) * subDq + machBlend * coneDq;
            double noseBlend = smooth(q / noseCapRadius);
            double noseBlendDq = smoothDerivative(q / noseCapRadius) / noseCapRadius;
            value = (1.0 - noseBlend) * cap + noseBlend * base;
            dr = (1.0 - noseBlend) * capRadial + noseBlend * baseDr;
            dq = (1.0 - noseBlend) * capAxial + noseBlend * baseDq + noseBlendDq * (base - cap);
        }
        // Density and its gradient share the same C2 finite-length support.
        double tailU = (q / maxWakeLength - 0.8) / 0.2;
        double tail = 1.0 - smooth(tailU);
        double tailDq = -smoothDerivative(tailU) / (0.2 * maxWakeLength);
        dq = dq * tail + value * tailDq;
        value *= tail;
        dr *= tail;
        double radialCoefficient = dr / radial;
        densityGradientX = radialCoefficient * rx - dq * dirX;
        densityGradientY = radialCoefficient * ry - dq * dirY;
        densityGradientZ = radialCoefficient * rz - dq * dirZ;
        return value;
    }

    /** The support is independent of air velocity, which can also be zero inside the wake. */
    public boolean containsWakePoint(double px, double py, double pz) {
        finite(px, "px"); finite(py, "py"); finite(pz, "pz");
        if (speed == 0.0) return false;
        double dx = px - posX, dy = py - posY, dz = pz - posZ;
        double q = -(dx * dirX + dy * dirY + dz * dirZ);
        if (q <= 0.0 || q >= maxWakeLength) return false;
        double rx = dx + q * dirX, ry = dy + q * dirY, rz = dz + q * dirZ;
        return rx * rx + ry * ry + rz * rz < wakeRadius * wakeRadius;
    }

    /**
     * Solenoidal compact wake, curl(Psi_jet + w*A). Forward entrainment has a
     * surrounding return flow. A spatially constant scale bounds the entire
     * field, preserving divergence-free flow; there is no per-point clamp.
     */
    public void sampleAirVelocity(double px, double py, double pz, double time, double[] out) {
        output(out);
        finite(px, "px"); finite(py, "py"); finite(pz, "pz"); finite(time, "time");
        out[0] = out[1] = out[2] = 0.0;
        if (speed == 0.0) return;
        double dx = px - posX, dy = py - posY, dz = pz - posZ;
        double q = -(dx * dirX + dy * dirY + dz * dirZ);
        if (q <= 0.0 || q >= maxWakeLength) return;
        double rx = dx + q * dirX, ry = dy + q * dirY, rz = dz + q * dirZ;
        double s = (rx * rx + ry * ry + rz * rz) / (wakeRadius * wakeRadius);
        if (s >= 1.0) return;
        double u = q / maxWakeLength, a = u * (1.0 - u);
        double longitudinal = 64.0 * a * a * a;
        double longitudinalDq = 192.0 * a * a * (1.0 - 2.0 * u) / maxWakeLength;
        double decay = Math.exp(-wakeDecayRate * q);
        double axial = longitudinal * decay;
        double axialDq = (longitudinalDq - wakeDecayRate * longitudinal) * decay;
        double radial = 1.0 - s, radial2 = radial * radial, radial3 = radial2 * radial;
        double jet = speed * entrainmentRatio * wakeScale;
        // curl(0.5*jet*axial*radial^3*(v_hat cross r_perp)).
        double forward = jet * axial * radial2 * (1.0 - 4.0 * s);
        double returning = 0.5 * jet * axialDq * radial3;
        double vx = dirX * forward + rx * returning;
        double vy = dirY * forward + ry * returning;
        double vz = dirZ * forward + rz * returning;
        if (vorticityStrength > 0.0) {
            double w = radial3 * axial;
            double radialGradient = -6.0 * radial2 * axial / (wakeRadius * wakeRadius);
            double gwX = radialGradient * rx - radial3 * axialDq * dirX;
            double gwY = radialGradient * ry - radial3 * axialDq * dirY;
            double gwZ = radialGradient * rz - radial3 * axialDq * dirZ;
            double temporal = 2.0 * Math.PI * 1.5 * time;
            double sx = Math.sin(WAVE_NUMBER * px + temporal), sy = Math.sin(WAVE_NUMBER * py + temporal), sz = Math.sin(WAVE_NUMBER * pz + temporal);
            double cx = Math.cos(WAVE_NUMBER * px + temporal), cy = Math.cos(WAVE_NUMBER * py + temporal), cz = Math.cos(WAVE_NUMBER * pz + temporal);
            double ax = sy * cz / WAVE_NUMBER, ay = sz * cx / WAVE_NUMBER, az = sx * cy / WAVE_NUMBER;
            double scale = vorticityStrength * wakeScale;
            vx += scale * (w * (-sx * sy - cz * cx) + gwY * az - gwZ * ay);
            vy += scale * (w * (-sy * sz - cx * cy) + gwZ * ax - gwX * az);
            vz += scale * (w * (-sz * sx - cy * cz) + gwX * ay - gwY * ax);
        }
        out[0] = vx; out[1] = vy; out[2] = vz;
    }

    private void updateWakeScale() {
        // B(u)=64*u^3*(1-u)^3: |B|<=1 and |dB/dq|<=12/L.
        double axialGradientBound = wakeDecayRate + 12.0 / maxWakeLength;
        double jetBound = speed * entrainmentRatio * (1.0 + 0.5 * wakeRadius * axialGradientBound);
        double potentialBound = Math.sqrt(3.0) / WAVE_NUMBER;
        double curlBound = 2.0 * Math.sqrt(3.0);
        double turbulenceBound = vorticityStrength * (curlBound + (6.0 / wakeRadius + axialGradientBound) * potentialBound);
        double bound = jetBound + turbulenceBound;
        wakeScale = bound > maxAirSpeed ? maxAirSpeed / bound : 1.0;
    }

    /** Artistic transonic Cd preset, C1 at Mach .8 and 1.2; not NASA measured data. */
    public double dragCoefficient() {
        if (machNumber <= 0.8) return 0.28;
        if (machNumber <= 1.2) return 0.28 + 0.52 * smooth((machNumber - 0.8) / 0.4);
        double d = (machNumber - 1.2) / 0.9;
        return 0.35 + 0.45 * Math.exp(-d * d);
    }

    /** Force in newtons opposing the velocity relative to the medium. */
    public void computeAerodynamicDrag(double[] out) {
        output(out);
        double magnitude = 0.5 * ambientDensity * speed * speed * dragCoefficient() * crossSectionArea;
        out[0] = -dirX * magnitude; out[1] = -dirY * magnitude; out[2] = -dirZ * magnitude;
    }

    public double coneRadiusAt(double distanceBehind) {
        finite(distanceBehind, "distanceBehind");
        return machNumber > 1.0 && distanceBehind > 0.0 ? distanceBehind * tanMachAngle : 0.0;
    }

    private static double smooth(double u) {
        if (u <= 0.0) return 0.0;
        if (u >= 1.0) return 1.0;
        return u * u * u * (10.0 + u * (-15.0 + 6.0 * u));
    }
    private static double smoothDerivative(double u) {
        if (u <= 0.0 || u >= 1.0) return 0.0;
        double a = u * (1.0 - u);
        return 30.0 * a * a;
    }
    private static void finite(double value, String name) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException(name + " must be finite");
    }
    private static void positive(double value, String name) {
        finite(value, name);
        if (value <= 0.0) throw new IllegalArgumentException(name + " must be positive");
    }
    private static void nonnegative(double value, String name) {
        finite(value, name);
        if (value < 0.0) throw new IllegalArgumentException(name + " must be nonnegative");
    }
    private static void output(double[] out) {
        if (out == null || out.length < 3) throw new IllegalArgumentException("output requires three components");
    }

    public double speed() { return speed; }
    public double machNumber() { return machNumber; }
    public double machAngle() { return machAngle; }
    public double tanMachAngle() { return tanMachAngle; }
    public double cotMachAngle() { return cotMachAngle; }
    public boolean isSupersonic() { return machNumber > 1.0; }
    public boolean isHypersonic() { return machNumber >= 5.0; }
    public double soundSpeed() { return soundSpeed; }
    public double shockThickness() { return shockThickness; }
    public double wakeRadius() { return wakeRadius; }
    public double maxWakeLength() { return maxWakeLength; }
    public double noseCapRadius() { return noseCapRadius; }
    /** Compatibility entry point; the sampled field is the same compact solenoidal wake. */
    public void sampleWakeVelocity(double px,double py,double pz,double[] out,double time) {
        sampleAirVelocity(px,py,pz,time,out);
    }
}
