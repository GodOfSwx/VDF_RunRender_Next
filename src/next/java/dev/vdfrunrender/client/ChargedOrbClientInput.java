package dev.vdfrunrender.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.vdfrunrender.network.ChargedOrbPayloads;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * Client physical-key boundary for the K charged explosive orb. The remappable key sends START on a
 * fresh physical press, RELEASE when that same hold ends, and CANCEL when a held charge loses the
 * screen, window focus or world. Each fresh press gets a new correlation id so a delayed transition
 * for an older press cannot consume a newer charge on the server.
 *
 * <p>The client never sends position, aim, strength or time. It also hides its local bar on every
 * local cancellation path, so the HUD cannot outlive the server-accepted charge even if the final
 * status packet is still in flight.
 */
@EventBusSubscriber(modid = "vdfrunrender", value = Dist.CLIENT)
public final class ChargedOrbClientInput {
    public static final net.minecraft.client.KeyMapping ORB_KEY = new net.minecraft.client.KeyMapping(
            "key.vdfrunrender.charged_orb", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, "key.categories.vdfrunrender");

    private static Object world;
    private static boolean held;
    private static boolean latched;
    private static int nextCorrelationId = 1;
    private static int activeCorrelationId = ChargedOrbPayloads.Status.CLEAR_ALL;

    private ChargedOrbClientInput() {}

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level != world) {
            if (held) send(minecraft, ChargedOrbPayloads.Action.CANCEL, activeCorrelationId);
            world = minecraft.level;
            held = false;
            latched = true; // never replay a held key into a new world
            activeCorrelationId = ChargedOrbPayloads.Status.CLEAR_ALL;
            ChargedOrbHudState.resetWorld();
        }
        boolean physical = SkillActivationInput.isDownFor("charged_orb", ORB_KEY);
        boolean eligible = minecraft.level != null && minecraft.screen == null && minecraft.isWindowActive();

        if (!eligible) {
            if (held) send(minecraft, ChargedOrbPayloads.Action.CANCEL, activeCorrelationId);
            held = false;
            latched = true;
            ChargedOrbHudState.hide();
            return;
        }
        if (!physical) {
            latched = false;
            if (held) {
                // The hold is over whether the server accepts or rejects it; hide the bar now so it
                // never lingers through the status round trip. A later STARTED is already impossible.
                send(minecraft, ChargedOrbPayloads.Action.RELEASE, activeCorrelationId);
                ChargedOrbHudState.hide();
            }
            held = false;
            return;
        }
        if (!held && !latched) {
            int correlationId = nextCorrelationId();
            // Declare the expected press before sending: only a status for this exact id may show the
            // bar, so a delayed STARTED from an older press or world can never resurrect it.
            ChargedOrbHudState.expectStart(correlationId);
            held = send(minecraft, ChargedOrbPayloads.Action.START, correlationId);
            activeCorrelationId = held ? correlationId : ChargedOrbPayloads.Status.CLEAR_ALL;
            if (!held) ChargedOrbHudState.hide();
        }
    }

    /** Called from client setup registration; the client class stays the only key holder. */
    public static void registerKey(net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent event) {
        event.register(ORB_KEY);
    }

    /** Applies owner-only server status to the local bar mirror. */
    public static void receiveStatus(ChargedOrbPayloads.Status status) {
        ChargedOrbHudState.apply(status);
    }

    /** Death or world unload on the client: never leave a stale bar on screen. */
    public static void clearLocal() {
        ChargedOrbHudState.hide();
        activeCorrelationId = ChargedOrbPayloads.Status.CLEAR_ALL;
    }

    private static int nextCorrelationId() {
        // Keep the id positive and small; the negative CLEAR_ALL sentinel is server status only.
        int id = nextCorrelationId++;
        if (nextCorrelationId <= 0) nextCorrelationId = 1;
        return id <= 0 ? 1 : id;
    }

    private static boolean send(Minecraft minecraft, ChargedOrbPayloads.Action action, int correlationId) {
        // Correlation guard: only a live positive press id may reach the server.
        if (!ChargedOrbPayloads.validInputCorrelationId(correlationId)) return false;
        var connection = minecraft.getConnection();
        if (connection == null || !connection.hasChannel(ChargedOrbPayloads.Input.TYPE)) return false;
        PacketDistributor.sendToServer(new ChargedOrbPayloads.Input(action, correlationId));
        return true;
    }
}
