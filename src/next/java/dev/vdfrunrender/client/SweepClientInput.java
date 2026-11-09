package dev.vdfrunrender.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.vdfrunrender.network.SweepPayloads;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * Client physical-key boundary for the sweep. The server never sees a held repeat: only the START,
 * RELEASE and CANCEL transitions are sent. Any screen, focus loss, world change or disconnect
 * cancels and latches until a fresh physical press, so closing a screen or rejoining cannot cast.
 */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class SweepClientInput {
    public static final net.minecraft.client.KeyMapping SWEEP_KEY = new net.minecraft.client.KeyMapping(
            "key.vdfrunrender.sweep", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, "key.categories.vdfrunrender");

    private static Object world;
    private static boolean held;
    private static boolean latched;

    private SweepClientInput() {}

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level != world) {
            world = minecraft.level;
            held = false;
            latched = true; // never replay a held key into a new world
        }
        boolean physical = SkillActivationInput.isDownFor("sweep", SWEEP_KEY);
        boolean eligible = minecraft.level != null && minecraft.screen == null && minecraft.isWindowActive();

        if (!eligible) {
            // Only a held charge is cancelled; an already released contact stays scheduled.
            if (held) send(minecraft, SweepPayloads.Action.CANCEL);
            held = false;
            latched = true;
            return;
        }
        if (!physical) {
            latched = false;
            if (held) send(minecraft, SweepPayloads.Action.RELEASE);
            held = false;
            return;
        }
        if (!held && !latched) {
            held = send(minecraft, SweepPayloads.Action.START);
        }
    }

    /** Called from client setup registration; kept here so the client class stays the only holder. */
    public static void registerKey(net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent event) {
        event.register(SWEEP_KEY);
    }

    private static boolean send(Minecraft minecraft, SweepPayloads.Action action) {
        var connection = minecraft.getConnection();
        if (connection == null || !connection.hasChannel(SweepPayloads.Input.TYPE)) return false;
        PacketDistributor.sendToServer(new SweepPayloads.Input(action));
        return true;
    }
}
