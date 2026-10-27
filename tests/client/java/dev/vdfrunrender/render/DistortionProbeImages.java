package dev.vdfrunrender.render;

/** Screenshot-only oracle. NativeImage pixels are ABGR integers; no renderer telemetry is consulted. */
public final class DistortionProbeImages {
    private DistortionProbeImages() {}
    public record Difference(int changedPixels, int foregroundPixels, int foregroundChangedPixels, int leakedForegroundPixels) {}
    public static Difference compare(int[] before, int[] after) {
        if (before.length != after.length) throw new IllegalArgumentException("Image dimensions differ");
        int changed=0, foreground=0, changedForeground=0, leaked=0;
        for (int i=0; i<before.length; i++) {
            int diff=Math.max(Math.abs(red(before[i])-red(after[i])),
                    Math.max(Math.abs(green(before[i])-green(after[i])), Math.abs(blue(before[i])-blue(after[i]))));
            if (diff>3) changed++;
            if (isForeground(before[i])) { foreground++; if (diff>2) changedForeground++; }
            else if (isForeground(after[i])) leaked++;
        }
        return new Difference(changed, foreground, changedForeground, leaked);
    }
    public static int red(int pixel) { return pixel & 255; }
    public static int green(int pixel) { return (pixel >>> 8) & 255; }
    public static int blue(int pixel) { return (pixel >>> 16) & 255; }
    private static boolean isForeground(int pixel) { return red(pixel)>=220 && green(pixel)<=30 && blue(pixel)<=30; }
}
