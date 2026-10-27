package dev.archetype.vfx.core.math;

import dev.archetype.vfx.core.Model.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Curve algorithms behind Model.ScalarCurve and Model.ColorGradient; sampling reuses caller storage. */
public final class CurveSampling {
    private CurveSampling() {}

    public static float[] compileScalarLut(List<ScalarKey> keys, Interpolation interpolation, int size) {
        if (interpolation == null) interpolation = Interpolation.SMOOTH_STEP;
        float[] result = new float[size];
        if (keys == null || keys.isEmpty()) {
            Arrays.fill(result, 1.0f);
            return result;
        }
        if (keys.size() == 1) {
            Arrays.fill(result, (float) keys.get(0).value());
            return result;
        }
        List<ScalarKey> sorted = new ArrayList<>(keys);
        sorted.sort(Comparator.comparingDouble(ScalarKey::time));
        for (int i = 0; i < size; i++) {
            double t = (double) i / (size - 1);
            if (t <= sorted.get(0).time()) {
                result[i] = (float) sorted.get(0).value();
            } else if (t >= sorted.get(sorted.size() - 1).time()) {
                result[i] = (float) sorted.get(sorted.size() - 1).value();
            } else {
                for (int k = 0; k < sorted.size() - 1; k++) {
                    ScalarKey k0 = sorted.get(k);
                    ScalarKey k1 = sorted.get(k + 1);
                    if (t >= k0.time() && t <= k1.time()) {
                        double span = k1.time() - k0.time();
                        double frac = span > 1e-6 ? (t - k0.time()) / span : 0.0;
                        double eased = interpolation.apply(frac);
                        result[i] = (float) (k0.value() + eased * (k1.value() - k0.value()));
                        break;
                    }
                }
            }
        }
        return result;
    }

    public static float sampleScalar(List<ScalarKey> keyframes, Interpolation interpolation,
                                     float[] lut, float normalizedAge) {
        // The LUT is a transport/cache representation, not the authored curve.
        // Sampling the actual keys preserves narrow peaks between LUT texels.
        if (!keyframes.isEmpty()) {
            double time = Math.clamp(normalizedAge, 0.0f, 1.0f);
            int low = 0, high = keyframes.size();
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (keyframes.get(mid).time() <= time) low = mid + 1;
                else high = mid;
            }
            if (low == 0) return (float) keyframes.getFirst().value();
            ScalarKey a = keyframes.get(low - 1);
            if (low == keyframes.size() || interpolation == Interpolation.CONSTANT) return (float) a.value();
            ScalarKey b = keyframes.get(low);
            double fraction = interpolation.apply((time - a.time()) / (b.time() - a.time()));
            return (float) (a.value() + fraction * (b.value() - a.value()));
        }
        float pos = Math.clamp(normalizedAge, 0.0f, 1.0f) * (ScalarCurve.LUT_SIZE - 1);
        int idx = Math.min((int) pos, ScalarCurve.LUT_SIZE - 2);
        float frac = pos - idx;
        return lut[idx] * (1.0f - frac) + lut[idx + 1] * frac;
    }

    public static float[] compileGradientLut(List<GradientKey> keys, Interpolation interpolation, int size) {
        if (interpolation == null) interpolation = Interpolation.LINEAR;
        float[] result = new float[size * 4];
        if (keys == null || keys.isEmpty()) {
            Arrays.fill(result, 1.0f);
            return result;
        }
        if (keys.size() == 1) {
            GradientKey single = keys.get(0);
            for (int i = 0; i < size; i++) {
                result[i * 4] = (float) single.r();
                result[i * 4 + 1] = (float) single.g();
                result[i * 4 + 2] = (float) single.b();
                result[i * 4 + 3] = (float) single.a();
            }
            return result;
        }
        List<GradientKey> sorted = new ArrayList<>(keys);
        sorted.sort(Comparator.comparingDouble(GradientKey::time));
        for (int i = 0; i < size; i++) {
            double t = (double) i / (size - 1);
            if (t <= sorted.get(0).time()) {
                GradientKey k = sorted.get(0);
                result[i * 4] = (float) k.r();
                result[i * 4 + 1] = (float) k.g();
                result[i * 4 + 2] = (float) k.b();
                result[i * 4 + 3] = (float) k.a();
            } else if (t >= sorted.get(sorted.size() - 1).time()) {
                GradientKey k = sorted.get(sorted.size() - 1);
                result[i * 4] = (float) k.r();
                result[i * 4 + 1] = (float) k.g();
                result[i * 4 + 2] = (float) k.b();
                result[i * 4 + 3] = (float) k.a();
            } else {
                for (int k = 0; k < sorted.size() - 1; k++) {
                    GradientKey k0 = sorted.get(k);
                    GradientKey k1 = sorted.get(k + 1);
                    if (t >= k0.time() && t <= k1.time()) {
                        double span = k1.time() - k0.time();
                        double frac = span > 1e-6 ? (t - k0.time()) / span : 0.0;
                        double eased = interpolation.apply(frac);
                        result[i * 4] = (float) (k0.r() + eased * (k1.r() - k0.r()));
                        result[i * 4 + 1] = (float) (k0.g() + eased * (k1.g() - k0.g()));
                        result[i * 4 + 2] = (float) (k0.b() + eased * (k1.b() - k0.b()));
                        result[i * 4 + 3] = (float) (k0.a() + eased * (k1.a() - k0.a()));
                        break;
                    }
                }
            }
        }
        return result;
    }

    public static void sampleGradient(List<GradientKey> keyframes, Interpolation interpolation,
                                      float[] lut, float normalizedAge, float[] outRgba, int offset) {
        if (!keyframes.isEmpty()) {
            double time = Math.clamp(normalizedAge, 0.0f, 1.0f);
            int low = 0, high = keyframes.size();
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (keyframes.get(mid).time() <= time) low = mid + 1;
                else high = mid;
            }
            GradientKey a = keyframes.get(Math.max(0, low - 1));
            GradientKey b = low == 0 || low == keyframes.size() || interpolation == Interpolation.CONSTANT
                    ? a : keyframes.get(low);
            double fraction = a == b ? 0 : interpolation.apply((time - a.time()) / (b.time() - a.time()));
            outRgba[offset] = (float) (a.r() + fraction * (b.r() - a.r()));
            outRgba[offset + 1] = (float) (a.g() + fraction * (b.g() - a.g()));
            outRgba[offset + 2] = (float) (a.b() + fraction * (b.b() - a.b()));
            outRgba[offset + 3] = (float) (a.a() + fraction * (b.a() - a.a()));
            return;
        }
        float pos = Math.clamp(normalizedAge, 0.0f, 1.0f) * (ColorGradient.LUT_SIZE - 1);
        int idx = Math.min((int) pos, ColorGradient.LUT_SIZE - 2);
        float frac = pos - idx;
        float invFrac = 1.0f - frac;
        int base0 = idx * 4;
        int base1 = base0 + 4;
        outRgba[offset] = lut[base0] * invFrac + lut[base1] * frac;
        outRgba[offset + 1] = lut[base0 + 1] * invFrac + lut[base1 + 1] * frac;
        outRgba[offset + 2] = lut[base0 + 2] * invFrac + lut[base1 + 2] * frac;
        outRgba[offset + 3] = lut[base0 + 3] * invFrac + lut[base1 + 3] * frac;
    }
}
