package dev.vdfrunrender.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.vdfrunrender.network.LaserPayloads;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * Client physical-key boundary for the H charged laser. The remappable key sends START on a fresh
 * physical press, RELEASE when that same hold ends, and CANCEL when a held charge loses the screen,
 * window focus or the world. The server never sees a held-key repeat, and a latched press cannot
 * replay itself into a reopened screen or a new world.
 */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class LaserClientInput {
    public static final net.minecraft.client.KeyMapping LASER_KEY = new net.minecraft.client.KeyMapping(
            "key.vdfrunrender.laser", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, "key.categories.vdfrunrender");

    private static Object world;
    private static boolean held;
    private static boolean latched;

    private LaserClientInput() {}

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level != world) {
            // World loss is a cancel for a held charge. An already released beam is server-owned and
            // is stopped by the server's dimension/world lifecycle rules.
            if (held) send(minecraft, LaserPayloads.Action.CANCEL);
            world = minecraft.level;
            held = false;
            latched = true; // never replay a held key into a new world
        }
        boolean physical = SkillActivationInput.isDownFor("laser", LASER_KEY);
        boolean eligible = minecraft.level != null && minecraft.screen == null && minecraft.isWindowActive();

        if (!eligible) {
            // A held charge is cancelled; an already released beam keeps running on the server.
            if (held) send(minecraft, LaserPayloads.Action.CANCEL);
            held = false;
            latched = true;
            return;
        }
        if (!physical) {
            latched = false;
            if (held) send(minecraft, LaserPayloads.Action.RELEASE);
            held = false;
            return;
        }
        if (!held && !latched) {
            held = send(minecraft, LaserPayloads.Action.START);
        }
    }

    /** Called from client setup registration; the client class stays the only key holder. */
    public static void registerKey(net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent event) {
        event.register(LASER_KEY);
    }

    private static boolean send(Minecraft minecraft, LaserPayloads.Action action) {
        var connection = minecraft.getConnection();
        if (connection == null || !connection.hasChannel(LaserPayloads.Input.TYPE)) return false;
        PacketDistributor.sendToServer(new LaserPayloads.Input(action));
        return true;
    }
}
