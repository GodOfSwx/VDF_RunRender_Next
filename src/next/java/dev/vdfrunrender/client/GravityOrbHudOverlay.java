package dev.vdfrunrender.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Charge bar for the gravity orb, drawn just above the hotbar the way the charged orb's bar is.
 *
 * <p>Unlike the charged orb, this bar has no server round trip to wait for: the skill is driven by
 * the hub's activation key, and {@link GravityOrbClientInput#isCharging()} is set the moment the
 * press packet is sent. A local-only bar would desync if the server rejected the press, so the bar
 * is gated on that flag and the flag is cleared on every local cancellation path — but it still
 * starts immediately, because waiting for a status packet would make a 0.4-second minimum charge
 * feel unresponsive.
 *
 * <p>Colour encodes readiness rather than only position: the bar is amber while below the minimum
 * hold, green once a release would launch, and cyan at full charge. A player who only glances at the
 * colour still knows whether releasing does anything.
 */
final class GravityOrbHudOverlay {
    private static final int WIDTH = 182;
    private static final int HEIGHT = 5;
    private static final int ABOVE_HOTBAR = 52;

    private static final int TRACK = 0xB0101018;
    private static final int OUTLINE = 0x90E1EAF6;
    private static final int CHARGING = 0xFFE8B45A;
    private static final int READY = 0xFF9BE3A8;
    private static final int FULL = 0xFF7FE6FF;
    private static final int MARKER = 0xFFF2F6FF;

    private GravityOrbHudOverlay() {}

    static void render(GuiGraphics graphics) {
        if (!GravityOrbClientInput.isCharging()) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (!visible(minecraft)) return;

        int screenWidth = graphics.guiWidth();
        int screenHeight = graphics.guiHeight();
        int left = (screenWidth - WIDTH) / 2;
        int top = screenHeight - ABOVE_HOTBAR;

        graphics.fill(left, top, left + WIDTH, top + HEIGHT, TRACK);
        graphics.fill(left, top, left + WIDTH, top + 1, OUTLINE);
        graphics.fill(left, top + HEIGHT - 1, left + WIDTH, top + HEIGHT, OUTLINE);

        float progress = GravityOrbClientInput.chargeProgress();
        int filled = (int) (WIDTH * progress);
        int colour = progress >= 1.0F ? FULL : (GravityOrbClientInput.ready() ? READY : CHARGING);
        if (filled > 0) graphics.fill(left, top, left + filled, top + HEIGHT, colour);

        // The minimum-hold marker: releasing before it fires nothing, so the player needs to see it.
        float minimum = GravityOrbClientInput.minimumProgress();
        int markerX = left + (int) (WIDTH * minimum);
        if (markerX > left && markerX < left + WIDTH) {
            graphics.fill(markerX, top - 1, markerX + 1, top + HEIGHT + 1, MARKER);
        }
    }

    private static boolean visible(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null) return false;
        if (minecraft.screen != null) return false;
        if (!minecraft.mouseHandler.isMouseGrabbed()) return false;
        if (minecraft.options.hideGui) return false;
        return minecraft.player.isAlive();
    }
}
