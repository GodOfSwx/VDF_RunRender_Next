package dev.vdfrunrender.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Remappable key that opens the radial skill selector while held.
 *
 * <p>This class deliberately does <em>not</em> own {@code RegisterKeyMappingsEvent}. An earlier
 * version declared itself {@code @EventBusSubscriber} and was also called from
 * {@code VdfRunRenderClient.keys}, which registered the same {@link KeyMapping} instance twice and
 * produced two identical "key.vdfrunrender.skill_cycle" rows in the controls list. Registration now
 * happens in exactly one place.
 *
 * <p>The mouse is released while the selector is open. A grabbed mouse feeds pointer movement into
 * the camera, so a radial menu drawn over a grabbed mouse spins the view instead of pointing at a
 * slot. Releasing on open and re-grabbing on close is what makes the pointer mean "which slot".
 */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class SkillRadialInput {
    public static final KeyMapping CYCLE_KEY = new KeyMapping(
            "key.vdfrunrender.skill_cycle", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R,
            "key.categories.vdfrunrender");

    private static Object world;
    private static boolean cycling;
    private static boolean releasedMouse;

    private SkillRadialInput() {}

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();

        if (minecraft.level != world) {
            world = minecraft.level;
            if (cycling) {
                finish(minecraft, false);
            }
            SkillSlotState.resetTransient();
            return;
        }

        // A screen opening cancels the gesture without committing, and must restore the mouse grab
        // the screen expects.
        if (minecraft.screen != null || minecraft.player == null) {
            if (cycling) finish(minecraft, false);
            return;
        }

        boolean down = CYCLE_KEY.isDown();

        if (down && !cycling) {
            cycling = true;
            SkillSlotState.openRadial();
            releaseMouse(minecraft);
            return;
        }

        if (!down && cycling) {
            int hovered = SkillRadialMenu.hoveredSlot(minecraft);
            finish(minecraft, hovered >= 0);
            if (hovered >= 0) {
                SkillSlotState.select(hovered);
            }
        }
    }

    private static void finish(Minecraft minecraft, boolean commit) {
        cycling = false;
        SkillSlotState.closeRadial(commit);
        grabMouse(minecraft);
    }

    private static void releaseMouse(Minecraft minecraft) {
        if (releasedMouse) return;
        if (minecraft.mouseHandler.isMouseGrabbed()) {
            minecraft.mouseHandler.releaseMouse();
            releasedMouse = true;
        }
    }

    private static void grabMouse(Minecraft minecraft) {
        if (!releasedMouse) return;
        releasedMouse = false;
        // Only re-grab when nothing else took the pointer; a screen that opened while the menu was
        // up owns it now, and grabbing underneath the screen would trap the cursor.
        if (minecraft.screen == null) {
            minecraft.mouseHandler.grabMouse();
        }
    }

    /** True while the selector is open; the HUD uses this to decide whether to draw it. */
    static boolean isCycling() {
        return cycling;
    }
}
