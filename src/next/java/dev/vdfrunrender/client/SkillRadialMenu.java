package dev.vdfrunrender.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Radial skill selector, shown while the cycle key is held.
 *
 * <p>Layout is a circle of five axis-aligned rectangles. A rectangle needs only {@code fill}, so no
 * tessellation or mask is involved, and it is easier to hit at speed than a wedge whose area
 * shrinks toward the centre.
 *
 * <p>Hit-testing uses the circular-wedge rule the layout suggests: the pointer's angle selects a
 * slot, and its distance from the centre decides whether a slot is selected at all. A pointer near
 * the centre commits nothing, which gives the player a way to cancel by returning to the middle.
 *
 * <p>The view is not dimmed. A full-screen quad here would fight the world render for no benefit and
 * made the menu feel sluggish: the dimming was drawn every frame over the entire viewport and was
 * the largest single cost in the first version of this menu.
 */
final class SkillRadialMenu {
    private static final int SLOT_WIDTH = 52;
    private static final int SLOT_HEIGHT = 26;
    private static final int RADIUS = 74;
    private static final int DEAD_ZONE = 22;

    private static final int SLOT_IDLE = 0xB0101018;
    private static final int SLOT_HOVER = 0xD81A2733;
    private static final int SLOT_SELECTED = 0xFF7FE6FF;
    private static final int LABEL = 0xFFE1EAF6;
    private static final int LABEL_SELECTED = 0xFF7FE6FF;
    private static final int CENTRE_HINT = 0x90E1EAF6;

    private SkillRadialMenu() {}

    /** Returns the slot index under the pointer, or {@code -1} when the pointer is in the dead zone. */
    static int hitTest(double mouseX, double mouseY, int screenWidth, int screenHeight) {
        double centreX = screenWidth / 2.0;
        double centreY = screenHeight / 2.0;
        double dx = mouseX - centreX;
        double dy = mouseY - centreY;
        double distance = Math.sqrt(dx * dx + dy * dy);
        if (distance < DEAD_ZONE) return -1;

        // Screen coordinates have +Y downward, so a pointer at the top gives -PI/2. Shifting by the
        // half-step of one slot centres slot 0 at the top, which is where it is drawn, so the visual
        // and the hit test agree.
        double angle = Math.atan2(dy, dx) + Math.PI / 2.0;
        double step = (Math.PI * 2.0) / SkillSlotState.COUNT;
        int index = (int) Math.round(angle / step);
        return Math.floorMod(index, SkillSlotState.COUNT);
    }

    /**
     * The slot the pointer is over right now, converting the raw cursor position into GUI-scaled
     * coordinates. Returns {@code -1} when the pointer is in the dead zone or the window is not
     * measurable.
     */
    static int hoveredSlot(Minecraft minecraft) {
        if (minecraft.getWindow() == null) return -1;
        int guiWidth = minecraft.getWindow().getGuiScaledWidth();
        int guiHeight = minecraft.getWindow().getGuiScaledHeight();
        int screenWidth = minecraft.getWindow().getScreenWidth();
        int screenHeight = minecraft.getWindow().getScreenHeight();
        if (screenWidth <= 0 || screenHeight <= 0 || guiWidth <= 0 || guiHeight <= 0) return -1;

        double mouseX = minecraft.mouseHandler.xpos() * guiWidth / (double) screenWidth;
        double mouseY = minecraft.mouseHandler.ypos() * guiHeight / (double) screenHeight;
        return hitTest(mouseX, mouseY, guiWidth, guiHeight);
    }

    static void render(GuiGraphics graphics) {
        if (!SkillSlotState.radialOpen()) return;
        Minecraft minecraft = Minecraft.getInstance();

        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        double centreX = width / 2.0;
        double centreY = height / 2.0;

        int hovered = hoveredSlot(minecraft);
        int selected = SkillSlotState.selected();

        double step = (Math.PI * 2.0) / SkillSlotState.COUNT;
        for (int i = 0; i < SkillSlotState.COUNT; i++) {
            double angle = -Math.PI / 2.0 + i * step;
            int slotX = (int) Math.round(centreX + Math.cos(angle) * RADIUS) - SLOT_WIDTH / 2;
            int slotY = (int) Math.round(centreY + Math.sin(angle) * RADIUS) - SLOT_HEIGHT / 2;

            boolean isHovered = i == hovered;
            boolean isSelected = i == selected;

            graphics.fill(slotX, slotY, slotX + SLOT_WIDTH, slotY + SLOT_HEIGHT,
                    isHovered ? SLOT_HOVER : SLOT_IDLE);
            if (isSelected || isHovered) {
                int border = isHovered ? SLOT_SELECTED : SLOT_HOVER;
                graphics.fill(slotX, slotY, slotX + SLOT_WIDTH, slotY + 1, border);
                graphics.fill(slotX, slotY + SLOT_HEIGHT - 1, slotX + SLOT_WIDTH, slotY + SLOT_HEIGHT, border);
                graphics.fill(slotX, slotY, slotX + 1, slotY + SLOT_HEIGHT, border);
                graphics.fill(slotX + SLOT_WIDTH - 1, slotY, slotX + SLOT_WIDTH, slotY + SLOT_HEIGHT, border);
            }

            String label = SkillSlotState.SLOTS.get(i).label();
            int labelWidth = minecraft.font.width(label);
            graphics.drawString(minecraft.font, label,
                    slotX + (SLOT_WIDTH - labelWidth) / 2, slotY + (SLOT_HEIGHT - 8) / 2,
                    (isSelected || isHovered) ? LABEL_SELECTED : LABEL, false);
        }

        // The dead zone is a real affordance, not an accident: it is how the player cancels. Say so,
        // otherwise returning the pointer to the middle looks like the menu is broken.
        String hint = "release at centre = cancel";
        int hintWidth = minecraft.font.width(hint);
        graphics.drawString(minecraft.font, hint,
                (int) (centreX - hintWidth / 2.0), (int) (centreY + DEAD_ZONE / 2.0), CENTRE_HINT, false);
    }
}
