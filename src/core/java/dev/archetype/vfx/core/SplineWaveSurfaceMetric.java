package dev.archetype.vfx.core;

/** Owner-local, sampled mean meridian metric after the material shader's normal wave.
 * Only body texture V changes. Original centerline wave V and planar cap UV stay separate.
 * Float arithmetic approximates GLSL; this is not a continuous surface arc-length solver. */
public final class SplineWaveSurfaceMetric {
    public static final int MAX_VERTICES = 65_536;
    private static final float TAU = (float)(Math.PI * 2);
    private final int rings, sides, vertices;
    private final float[] baseline, result, previous;
    private boolean captured;

    public SplineWaveSurfaceMetric(SplineMeshTemplate template) {
        if (!template.surfaceTexture() || template.vertexCount() > MAX_VERTICES)
            throw new IllegalArgumentException("Surface-wave metric topology exceeds budget");
        rings = template.ringCount(); sides = (template.nodeCount() - 2) / rings;
        vertices = template.vertexCount();
        baseline = new float[rings]; result = new float[rings]; previous = new float[sides * 3];
    }
    private int vertex(int ring, int side) {
        return ring == 0 ? side * 4 : ((ring - 1) * sides + side) * 4 + 3;
    }
    /** Call immediately after base geometry deformation, before any post-wave UV update. */
    public void captureBase(float[] mesh) {
        if (mesh.length != vertices * 8) throw new IllegalArgumentException("Metric mesh layout mismatch");
        for (int ring = 0; ring < rings; ring++) {
            float v = mesh[vertex(ring, 0) * 8 + 7];
            if (!Float.isFinite(v)) throw new IllegalArgumentException("Non-finite base metric");
            result[ring] = v;
        }
        System.arraycopy(result, 0, baseline, 0, rings); captured = true;
    }
    /** No allocation after construction. Validate and compute all ring metrics before publishing UV. */
    public boolean update(SplineMeshTemplate template, SplineFrameBuffer frames, float[] mesh, double centerLength,
                          float amplitude, float frequency, float phase, float speed, float time, float fade) {
        if (!captured || mesh.length != vertices * 8 || template.vertexCount() != vertices
                || template.ringCount() != rings || template.nodeCount() != rings * sides + 2
                || !template.surfaceTexture() || !(centerLength > 0) || !Double.isFinite(centerLength)
                || !Float.isFinite(amplitude) || amplitude < 0 || amplitude > .25f
                || !Float.isFinite(frequency) || frequency < 0 || frequency > 32
                || !Float.isFinite(phase) || !Float.isFinite(speed) || Math.abs(speed) > 64
                || !Float.isFinite(time) || !Float.isFinite(fade) || fade < 0 || fade > .5f)
            throw new IllegalArgumentException("Invalid surface-wave metric input");
        if (amplitude == 0) System.arraycopy(baseline, 0, result, 0, rings);
        else {
            double distance = 0;
            for (int ring = 0; ring < rings; ring++) {
                double interval = 0;
                for (int side = 0; side < sides; side++) {
                    int v = vertex(ring, side), p = v * 8, q = side * 3;
                    float waveV = template.waveCoordinateAt(v, frames);
                    float wavePhase = waveV * frequency * TAU + mesh[p + 6] * TAU + time * speed + phase;
                    float envelope = 1;
                    if (fade > 0) {
                        float a = Math.max(0, Math.min(1, waveV / fade));
                        float b = Math.max(0, Math.min(1, (1 - waveV) / fade));
                        envelope = a * a * (3 - 2 * a) * b * b * (3 - 2 * b);
                    }
                    float displacement = amplitude * (float)Math.sin(wavePhase) * envelope;
                    float nx = mesh[p + 3], ny = mesh[p + 4], nz = mesh[p + 5];
                    float length = (float)Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (length > .0001f) { nx /= length; ny /= length; nz /= length; }
                    else { nx = 0; ny = 1; nz = 0; }
                    float x = mesh[p] + nx * displacement, y = mesh[p + 1] + ny * displacement,
                            z = mesh[p + 2] + nz * displacement;
                    if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z))
                        throw new IllegalArgumentException("Non-finite waved metric position");
                    if (ring > 0) {
                        // Finite float endpoints give |delta| <= 2 * Float.MAX_VALUE.
                        // Their squares/sum fit double, even for subnormal float deltas;
                        // hypot's general double overflow/underflow scaling is unnecessary here.
                        double dx = (double)x - previous[q], dy = (double)y - previous[q + 1],
                                dz = (double)z - previous[q + 2];
                        interval += Math.sqrt(dx * dx + dy * dy + dz * dz);
                    }
                    previous[q] = x; previous[q + 1] = y; previous[q + 2] = z;
                }
                distance += interval / sides;
                result[ring] = (float)(distance / centerLength);
                if (!Float.isFinite(result[ring])) throw new IllegalArgumentException("Metric overflow");
            }
        }
        boolean changed = false;
        for (int ring = 0; ring < rings - 1; ring++) for (int side = 0; side < sides; side++) {
            int v = (ring * sides + side) * 4;
            for (int corner = 0; corner < 4; corner++) {
                int p = (v + corner) * 8 + 7; float value = result[ring + (corner < 2 ? 0 : 1)];
                changed |= Float.floatToIntBits(mesh[p]) != Float.floatToIntBits(value);
                mesh[p] = value;
            }
        }
        return changed;
    }
    public long retainedBytes() { return (long)(baseline.length + result.length + previous.length) * Float.BYTES; }
}
