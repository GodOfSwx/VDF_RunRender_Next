package dev.vdfrunrender.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.vdfrunrender.network.ProjectilePayloads;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * Client physical-key boundary for the explosive projectile. The remappable J key sends exactly one
 * FIRE on a fresh physical press: holding it does not repeat, and closing a screen, losing focus,
 * changing world or disconnecting latches until the next fresh press. Aim, position and tick are
 * never sent by the client.
 */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class ProjectileClientInput {
    public static final net.minecraft.client.KeyMapping PROJECTILE_KEY = new net.minecraft.client.KeyMapping(
            "key.vdfrunrender.projectile", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, "key.categories.vdfrunrender");

    private static Object world;
    private static boolean latched;

    private ProjectileClientInput() {}

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level != world) {
            world = minecraft.level;
            latched = true; // never replay a held key into a new world
        }
        boolean eligible = minecraft.level != null && minecraft.screen == null && minecraft.isWindowActive();
        if (!eligible) {
            latched = true;
            return;
        }
        if (!SkillActivationInput.isDownFor("projectile", PROJECTILE_KEY)) {
            latched = false;
            return;
        }
        if (!latched) {
            // Latch before the attempt: one FIRE per fresh physical press even if the channel was
            // not ready on the first tick of that press.
            latched = true;
            send(minecraft);
        }
    }

    /** Called from client setup registration; the client class stays the only holder. */
    public static void registerKey(net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent event) {
        event.register(PROJECTILE_KEY);
    }

    private static boolean send(Minecraft minecraft) {
        var connection = minecraft.getConnection();
        if (connection == null || !connection.hasChannel(ProjectilePayloads.Input.TYPE)) return false;
        PacketDistributor.sendToServer(new ProjectilePayloads.Input(ProjectilePayloads.Action.FIRE));
        return true;
    }
}