package dev.vdfrunrender.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Five-slot skill hub drawn immediately to the right of the vanilla hotbar.
 *
 * <p>No per-frame allocation: the slot rectangles are arithmetic on the hotbar position and the
 * labels come from the constant slot list. No render-state change either: every visual is a
 * {@code fill} quad plus a {@code drawString}, so the hub shares the existing
 * {@code RenderGuiEvent.Post} hook instead of starting a pass.
 *
 * <p>Slot width is derived from the widest label rather than a constant. A fixed 18-pixel slot with
 * the labels "Laser" and "Sweep" at the vanilla font's 6-pixel advance produced adjacent slots whose
 * text ran together into "LaserSweep"; sizing from the font is what prevents that at every GUI
 * scale.
 *
 * <p>The hub hides on the same conditions as the charge bar, plus one: while the radial selector is
 * open the hub is not drawn, because the selector already shows the same five slots at the centre of
 * the screen and two live copies of one control is confusing.
 */
final class SkillHubHud {
    private static final int SLOT_HEIGHT = 18;
    private static final int GAP = 2;
    private static final int PADDING = 3;
    private static final int HOTBAR_WIDTH = 182;
    private static final int BELOW_HOTBAR = 22;

    private static final int BACKDROP = 0xC0101018;
    private static final int SLOT_IDLE = 0x60FFFFFF;
    private static final int SLOT_SELECTED = 0xFF7FE6FF;
    private static final int LABEL = 0xFFE1EAF6;
    private static final int LABEL_SELECTED = 0xFF7FE6FF;
    private static final int HINT = 0x90E1EAF6;

    /** Cached slot width, recomputed only when the font or the label set changes. */
    private static int cachedSlotWidth = -1;
    private static Object cachedFontOwner;

    private SkillHubHud() {}

    static void render(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!visible(minecraft)) return;

        int slotWidth = slotWidth(minecraft);
        int screenWidth = graphics.guiWidth();
        int screenHeight = graphics.guiHeight();

        int hotbarLeft = (screenWidth - HOTBAR_WIDTH) / 2;
        int hotbarTop = screenHeight - BELOW_HOTBAR;

        int totalWidth = SkillSlotState.COUNT * slotWidth + (SkillSlotState.COUNT - 1) * GAP;
        int left = hotbarLeft + HOTBAR_WIDTH + GAP;
        int top = hotbarTop - SLOT_HEIGHT / 2;

        // Very narrow GUI scales cannot fit the hub beside the hotbar. Stack it above instead of
        // letting it run off the right edge, where it would be unreachable rather than merely ugly.
        if (left + totalWidth > screenWidth - 2) {
            left = hotbarLeft + (HOTBAR_WIDTH - totalWidth) / 2;
            top = hotbarTop - SLOT_HEIGHT - 22;
        }

        int selected = SkillSlotState.selected();

        for (int i = 0; i < SkillSlotState.COUNT; i++) {
            int x = left + i * (slotWidth + GAP);
            graphics.fill(x, top, x + slotWidth, top + SLOT_HEIGHT, BACKDROP);
            boolean isSelected = i == selected;
            if (isSelected) {
                // A one-pixel border, not a filled slot: a filled selected slot hides the label
                // behind a bright background at small GUI scales.
                graphics.fill(x, top, x + slotWidth, top + 1, SLOT_SELECTED);
                graphics.fill(x, top + SLOT_HEIGHT - 1, x + slotWidth, top + SLOT_HEIGHT, SLOT_SELECTED);
                graphics.fill(x, top, x + 1, top + SLOT_HEIGHT, SLOT_SELECTED);
                graphics.fill(x + slotWidth - 1, top, x + slotWidth, top + SLOT_HEIGHT, SLOT_SELECTED);
            } else {
                graphics.fill(x, top + SLOT_HEIGHT - 1, x + slotWidth, top + SLOT_HEIGHT, SLOT_IDLE);
            }

            String label = SkillSlotState.SLOTS.get(i).label();
            int labelWidth = minecraft.font.width(label);
            graphics.drawString(minecraft.font, label,
                    x + (slotWidth - labelWidth) / 2, top + (SLOT_HEIGHT - 8) / 2,
                    isSelected ? LABEL_SELECTED : LABEL, false);
        }

        // The activation binding is unreadable from the hub alone: nothing on screen said which key
        // actually casts. Print it once, centred under the hub, using whatever the player has bound.
        String activation = SkillActivationInput.ACTIVATE_KEY.getTranslatedKeyMessage().getString();
        int hintWidth = minecraft.font.width(activation);
        graphics.drawString(minecraft.font, activation,
                left + (totalWidth - hintWidth) / 2, top - 11, HINT, false);
    }

    /** Slot width from the widest label plus padding, so labels never touch across the gap. */
    private static int slotWidth(Minecraft minecraft) {
        Object owner = minecraft.font;
        if (cachedSlotWidth > 0 && cachedFontOwner == owner) return cachedSlotWidth;

        int widest = 0;
        for (SkillSlotState.Slot slot : SkillSlotState.SLOTS) {
            widest = Math.max(widest, minecraft.font.width(slot.label()));
        }
        cachedFontOwner = owner;
        cachedSlotWidth = widest + PADDING * 2;
        return cachedSlotWidth;
    }

    private static boolean visible(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null) return false;
        if (minecraft.screen != null) return false;
        if (!minecraft.mouseHandler.isMouseGrabbed()) return false;
        if (minecraft.options.hideGui) return false;
        if (SkillRadialInput.isCycling()) return false;
        return minecraft.player.isAlive();
    }
}
