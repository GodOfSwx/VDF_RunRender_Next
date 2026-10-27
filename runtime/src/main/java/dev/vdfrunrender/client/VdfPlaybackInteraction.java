package dev.vdfrunrender.client;

import net.minecraft.resources.ResourceLocation;

/** Activation uses two deliberate clicks, rather than selection state alone. */
public final class VdfPlaybackInteraction {
    private ResourceLocation previous;
    private long previousMillis;
    private double previousX, previousY;
    public boolean click(ResourceLocation id, double x, double y, long millis) {
        long elapsed = millis - previousMillis;
        boolean activate = id != null && id.equals(previous) && elapsed >= 0 && elapsed <= 300
                && Math.abs(x - previousX) <= 6 && Math.abs(y - previousY) <= 6;
        if (activate) reset();
        else { previous = id; previousMillis = millis; previousX = x; previousY = y; }
        return activate;
    }
    public void reset() { previous = null; }
    /** Immutable effect lists reject indexOf(null); an empty/filtered browser has no selected row. */
    public static int initialListOffset(java.util.List<ResourceLocation> ids, ResourceLocation selected, int rows) {
        if(selected==null)return 0;
        return Math.max(0,ids.indexOf(selected)-Math.max(1,rows)+1);
    }
    public static double sliderBlocks(double position) {
        if (!Double.isFinite(position)) return 0;
        return Math.round((Math.clamp(position, 0, 1) * 20 - 10) * 10) / 10.0;
    }
    public static double sliderPosition(double blocks) {
        if (!Double.isFinite(blocks)) return 0.5;
        return (Math.clamp(blocks, -10, 10) + 10) / 20;
    }
}
