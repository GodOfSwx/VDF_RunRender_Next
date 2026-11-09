package dev.vdfrunrender.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * The owner-only K charge bar, drawn from the existing {@code RenderGuiEvent.Post} hook with
 * {@link GuiGraphics}. It performs no extra render pass and no GPU state change: two {@code fill}
 * quads and a minimum marker, all in GUI-scaled coordinates, so the bar respects the interface scale.
 *
 * <p>It is readable just above the hotbar, centered like the hotbar itself. The bar clamps to 100%
 * at the server-sent cap, shows a distinct marker where the minimum hold becomes launchable and
 * switches to a ready colour at the cap. No text is drawn and nothing is allocated per frame.
 *
 * <p>The bar is shown only while {@link ChargedOrbHudState} holds a server-accepted charge, the
 * player is alive and no screen, lost focus, hidden GUI (F1) or world change has superseded it.
 */
public final class ChargedOrbHudOverlay {
    private static final int WIDTH = 182;
    private static final int HEIGHT = 5;
    private static final int ABOVE_HOTBAR = 40;
    private static final int TRACK = 0xB0101018;
    private static final int OUTLINE = 0x90E1EAF6;
    private static final int CHARGING = 0xFFE8B45A;
    private static final int READY = 0xFF9BE3A8;
    private static final int FULL = 0xFF7FE6FF;
    private static final int MARKER = 0xFFF2F6FF;

    private ChargedOrbHudOverlay() {}

    public static void render(GuiGraphics graphics) {
        if (graphics == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null || minecraft.level == null) return;
        if (minecraft.screen != null || minecraft.options.hideGui || !minecraft.isWindowActive()) return;
        if (!ChargedOrbHudState.visible() || !minecraft.player.isAlive()) return;

        int screenWidth = minecraft.getWindow().getGuiScaledWidth();
        int screenHeight = minecraft.getWindow().getGuiScaledHeight();
        int left = (screenWidth - WIDTH) / 2;
        int top = screenHeight - ABOVE_HOTBAR;

        long now = System.currentTimeMillis();
        float progress = ChargedOrbHudState.progress(now);
        boolean ready = ChargedOrbHudState.ready(now);
        boolean full = progress >= 1.0F;
        int filled = Math.round(progress * WIDTH);

        graphics.fill(left - 1, top - 1, left + WIDTH + 1, top + HEIGHT + 1, OUTLINE);
        graphics.fill(left, top, left + WIDTH, top + HEIGHT, TRACK);
        if (filled > 0) {
            graphics.fill(left, top, left + filled, top + HEIGHT, full ? FULL : ready ? READY : CHARGING);
        }
        // Minimum marker: the first held tick at which a release would actually launch.
        int markerX = left + Math.round(ChargedOrbHudState.minChargeTicks()
                / (float) ChargedOrbHudState.maxChargeTicks() * WIDTH);
        graphics.fill(markerX, top - 2, markerX + 1, top + HEIGHT + 2, MARKER);
    }
}
