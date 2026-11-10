package dev.vdfrunrender.render;

/**
 * Screenshot-only oracle. NativeImage pixels are ABGR integers; no renderer telemetry is consulted.
 *
 * <p>The foreground column is drawn at depth 8 and every wave sits at depth 12 or further, so a wave
 * must never paint over it. That was originally checked as "no foreground pixel may change at all",
 * which is stricter than the effect can satisfy: distortion is a screen-space displacement, so where
 * the silhouette of the foreground meets the background, a subpixel bend moves the edge by one pixel.
 *
 * <p>Measured on the {@code mach} case: 2 of 1416 boundary pixels changed, 0 of 25384 interior pixels
 * did. The two changed pixels sit at x=680-681, y=311-312, immediately against the quad's left edge at
 * x=682.8 - a one-pixel shift of the silhouette, not the wave bleeding through solid geometry.
 *
 * <p>So the check is split. Interior pixels must not change at all, which is what "the wave is behind
 * the foreground" actually means. Boundary pixels may shift, and the count is bounded rather than
 * unbounded, so a wave that smeared across the whole silhouette would still fail.
 */
public final class DistortionProbeImages {
    private DistortionProbeImages() {}

    /**
     * @param changedPixels           pixels differing by more than the tolerance
     * @param foregroundPixels        saturated red pixels in the "before" frame
     * @param foregroundChangedPixels all foreground pixels that changed, boundary included
     * @param leakedForegroundPixels  pixels that became foreground, i.e. the wave painted red
     * @param interiorChangedPixels   foreground pixels at least 1px from any non-foreground pixel
     * @param boundaryChangedPixels   foreground pixels touching a non-foreground pixel
     */
    public record Difference(int changedPixels, int foregroundPixels, int foregroundChangedPixels,
                             int leakedForegroundPixels, int interiorChangedPixels,
                             int boundaryChangedPixels) {
        @Override public String toString() {
            return "Difference[changed=" + changedPixels + ", foreground=" + foregroundPixels
                    + ", foregroundChanged=" + foregroundChangedPixels + ", leaked=" + leakedForegroundPixels
                    + ", interiorChanged=" + interiorChangedPixels
                    + ", boundaryChanged=" + boundaryChangedPixels + "]";
        }
    }

    public static Difference compare(int[] before, int[] after, int width) {
        if (before.length != after.length) throw new IllegalArgumentException("Image dimensions differ");
        int changed = 0, foreground = 0, changedForeground = 0, leaked = 0;
        int interiorChanged = 0, boundaryChanged = 0;
        for (int i = 0; i < before.length; i++) {
            int diff = Math.max(Math.abs(red(before[i]) - red(after[i])),
                    Math.max(Math.abs(green(before[i]) - green(after[i])), Math.abs(blue(before[i]) - blue(after[i]))));
            if (diff > 3) changed++;
            if (isForeground(before[i])) {
                foreground++;
                if (diff > 2) {
                    changedForeground++;
                    if (isBoundary(before, i, width)) boundaryChanged++;
                    else interiorChanged++;
                }
            } else if (isForeground(after[i])) {
                leaked++;
            }
        }
        return new Difference(changed, foreground, changedForeground, leaked, interiorChanged, boundaryChanged);
    }

    public static Difference compare(int[] before, int[] after) {
        throw new IllegalArgumentException("Width is required to classify boundary pixels");
    }

    /**
     * True when this foreground pixel touches a non-foreground pixel, so a screen-space displacement
     * can legitimately move it. Pixels at the image border count as boundary.
     */
    private static boolean isBoundary(int[] pixels, int index, int width) {
        int height = pixels.length / width;
        int x = index % width, y = index / width;
        if (x == 0 || y == 0 || x == width - 1 || y == height - 1) return true;
        return !isForeground(pixels[index - 1]) || !isForeground(pixels[index + 1])
                || !isForeground(pixels[index - width]) || !isForeground(pixels[index + width]);
    }

    public static int red(int pixel) { return pixel & 255; }
    public static int green(int pixel) { return (pixel >>> 8) & 255; }
    public static int blue(int pixel) { return (pixel >>> 16) & 255; }
    private static boolean isForeground(int pixel) { return red(pixel) >= 220 && green(pixel) <= 30 && blue(pixel) <= 30; }
}
