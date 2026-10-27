package dev.vdfrunrender.network;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import java.util.function.Consumer;

/** Common registration never resolves Minecraft client classes on a dedicated server. */
public final class VfxNetwork{
    private VfxNetwork(){}
    private static Consumer<VfxPayloads.Control> controls=p->{};
    private static Consumer<VfxPayloads.Start> starts=p->{};private static Consumer<VfxPayloads.Stop> stops=p->{};
    public static void clientHandlers(Consumer<VfxPayloads.Start> start,Consumer<VfxPayloads.Stop> stop,Consumer<VfxPayloads.Control> control){starts=start;stops=stop;controls=control;}
    public static void register(RegisterPayloadHandlersEvent event){
        // Protocol 3: execution-law revision (tear conversion at adapters, nodal rod
        // mass, shear topology classification, mesh budgets, force-field policies).
        // Clients on protocol 2 ran the pre-repair physics law and must not replay
        // shared effects under a different law than the host.
        var registrar=event.registrar("3").optional();
        registrar.playToClient(VfxPayloads.Start.TYPE,VfxPayloads.Start.CODEC,(p,c)->starts.accept(p));
        registrar.playToClient(VfxPayloads.Stop.TYPE,VfxPayloads.Stop.CODEC,(p,c)->stops.accept(p));
        registrar.playToClient(VfxPayloads.Control.TYPE,VfxPayloads.Control.CODEC,(p,c)->controls.accept(p));
        dev.vdfrunrender.VdfRunRenderMod.LOGGER.info("RunRender multiplayer payloads registered (protocol 3)");
    }
}
