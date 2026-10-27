package dev.vdfrunrender.network;

import dev.vdfrunrender.api.ServerVfxPlayback;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid="vdfrunrender")
public final class VfxServerEvents{
    @SubscribeEvent public static void tick(ServerTickEvent.Post e){ServerVfxPlayback.tick(e.getServer());}
    @SubscribeEvent public static void stopped(ServerStoppedEvent e){ServerVfxPlayback.serverStopped(e.getServer());}
    @SubscribeEvent public static void commands(RegisterCommandsEvent e){VfxServerCommand.register(e.getDispatcher());}
}
