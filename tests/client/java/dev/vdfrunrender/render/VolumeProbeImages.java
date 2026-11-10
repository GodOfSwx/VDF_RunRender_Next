package dev.vdfrunrender.render;

/**
 * Screenshot-only oracle for the volume probe.
 *
 * <p>The distortion oracle asks "did the foreground stay untouched". That question is wrong here: a
 * volume field is an emitting body, so it is <b>supposed</b> to change pixels. The questions that
 * actually distinguish a working volume from a broken one are:
 *
 * <ul>
 *   <li>Did it change enough pixels to be a visible body rather than a few stray fragments?</li>
 *   <li>Did those pixels take on the field's hue, rather than staying grey?</li>
 *   <li>Did it stay out of the authored-empty region, or did it smear across the frame?</li>
 * </ul>
 *
 * <p><b>Brightness is not a valid criterion.</b> The shipped assets author {@code absorption: 0.9},
 * which attenuates what is behind the field: the composite can be <i>darker</i> than the backdrop
 * while being unmistakably the volume's colour. Measured on {@code volume_test/sphere} the field
 * lands at RGB (14, 55, 75) against a (28, 28, 28) backdrop - far darker in luma, yet with a clear
 * blue-cyan hue matching the authored (0.12, 0.72, 1.0). An oracle demanding "brighter" would fail
 * a correct render, so hue saturation carries that role instead.
 *
 * <p>The backdrop is deliberately grey and unsaturated, and no shipped volume asset is grey, so
 * hue can be attributed from pixels alone without consulting renderer telemetry.
 */
public final class VolumeProbeImages {
    private VolumeProbeImages() {}

    /**
     * @param changedPixels        pixels differing by more than the tolerance
     * @param backdropPixels       grey pixels in the "before" frame, i.e. what was on screen already
     * @param backdropChangedPixels how many of those grey pixels changed - should be a small fraction
     * @param brightPixels         pixels that became clearly brighter than the backdrop
     * @param emittedPixels        pixels with a dominant hue far from grey, i.e. the field's own colour
     */
    public record Difference(int changedPixels, int backdropPixels, int backdropChangedPixels,
                             int brightPixels, int emittedPixels) {
        @Override public String toString() {
            return "Difference[changed=" + changedPixels + ", backdrop=" + backdropPixels
                    + ", backdropChanged=" + backdropChangedPixels + ", bright=" + brightPixels
                    + ", emitted=" + emittedPixels + "]";
        }
    }

    public static Difference compare(int[] before, int[] after) {
        if (before.length != after.length) throw new IllegalArgumentException("Image dimensions differ");
        int changed = 0, backdrop = 0, backdropChanged = 0, bright = 0, emitted = 0;
        for (int i = 0; i < before.length; i++) {
            int b = before[i], a = after[i];
            int diff = Math.max(Math.abs(red(b) - red(a)),
                    Math.max(Math.abs(green(b) - green(a)), Math.abs(blue(b) - blue(a))));
            if (diff > 3) changed++;
            if (isBackdrop(b)) {
                backdrop++;
                if (diff > 3) backdropChanged++;
            }
            int beforeLuma = luma(b), afterLuma = luma(a);
            if (afterLuma > beforeLuma + 12 && afterLuma > 60) bright++;
            if (isEmitted(a)) emitted++;
        }
        return new Difference(changed, backdrop, backdropChanged, bright, emitted);
    }

    /** The probe backdrop is grey with no dominant channel, in two checker shades. */
    private static boolean isBackdrop(int pixel) {
        int r = red(pixel), g = green(pixel), b = blue(pixel);
        int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        return max - min <= 6 && max >= 20 && max <= 60;
    }

    /**
     * A pixel carrying a clear hue - the volume's own colour.
     *
     * <p>Requires both saturation and some brightness, so a dark tinted pixel from the backdrop
     * blending through does not count as emission.
     */
    private static boolean isEmitted(int pixel) {
        int r = red(pixel), g = green(pixel), b = blue(pixel);
        int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        return max - min >= 40 && max >= 70;
    }

    private static int luma(int pixel) {
        return (red(pixel) * 299 + green(pixel) * 587 + blue(pixel) * 114) / 1000;
    }

    /**
     * Dominant channel of the emitted pixels, as a single letter.
     *
     * <p>This is what makes the oracle content-aware rather than generic: each shipped asset has a
     * distinct authored colour, so "the pixels I changed are the colour I authored" is checkable
     * without knowing anything about how the field is rasterized. A renderer that painted the wrong
     * material, or composited the field as grey fog, would show up here.
     */
    public static String dominantChannel(int[] after) {
        long r = 0, g = 0, b = 0;
        for (int pixel : after) {
            if (!isEmitted(pixel)) continue;
            r += red(pixel);
            g += green(pixel);
            b += blue(pixel);
        }
        if (r == 0 && g == 0 && b == 0) return "none";
        if (r >= g && r >= b) return "red";
        return g >= b ? "green" : "blue";
    }

    public static int red(int pixel) { return pixel & 255; }
    public static int green(int pixel) { return (pixel >>> 8) & 255; }
    public static int blue(int pixel) { return (pixel >>> 16) & 255; }
}
