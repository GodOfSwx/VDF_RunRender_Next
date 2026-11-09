package dev.vdfrunrender.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import org.lwjgl.glfw.GLFW;

/**
 * One remappable key that drives whichever skill the hub has selected.
 *
 * <p>This class owns the binding but <em>not</em> the skill logic. Each skill's existing client
 * input already knows how to press and release itself, including its correlation ids, cancellation
 * paths and hold semantics; duplicating any of that here would create a second implementation that
 * could drift. Instead every input asks {@link #isDownFor(String)} in place of reading its own
 * binding, so the same code path serves both the dedicated key and the hub key.
 *
 * <p>A skill stays reachable through its own dedicated binding. That is deliberate: the hub is an
 * additional route, not a replacement, so a player who has learned {@code K} loses nothing and does
 * not have to rebind on day one.
 */
public final class SkillActivationInput {
    public static final KeyMapping ACTIVATE_KEY = new KeyMapping(
            "key.vdfrunrender.skill_activate", InputConstants.Type.MOUSE,
            GLFW.GLFW_MOUSE_BUTTON_RIGHT, "key.categories.vdfrunrender");

    private SkillActivationInput() {}

    /**
     * Registers the binding. Called from exactly one place — {@code VdfRunRenderClient.keys} — and
     * this class is deliberately <em>not</em> an {@code @EventBusSubscriber}: a class that carries
     * the annotation but no {@code @SubscribeEvent} method makes NeoForge refuse to construct the
     * mod at all, and carrying both the annotation and a manual call registers the same
     * {@link KeyMapping} twice, which vanilla rejects with
     * {@code Duplicate key key_key.vdfrunrender.skill_activate}.
     */
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(ACTIVATE_KEY);
    }

    /**
     * True when the activation key is held and {@code skillId} is the selected hub slot.
     *
     * <p>Also false while the radial selector is open: the release that commits a slot would
     * otherwise fire the newly selected skill, which reads as an accidental cast.
     */
    static boolean isDownFor(String skillId) {
        if (SkillSlotState.modal()) return false;
        if (!SkillSlotState.isSelected(skillId)) return false;
        return ACTIVATE_KEY.isDown();
    }

    /** Convenience for inputs that also keep their own binding: either source may activate. */
    static boolean isDownFor(String skillId, KeyMapping dedicated) {
        if (dedicated != null && dedicated.isDown()) return true;
        return isDownFor(skillId);
    }
}
