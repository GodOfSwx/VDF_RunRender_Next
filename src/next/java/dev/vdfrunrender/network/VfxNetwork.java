package dev.vdfrunrender.network;

import dev.vdfrunrender.gameplay.runtime.ChargedOrbRuntime;
import dev.vdfrunrender.gameplay.runtime.GravityOrbRuntime;
import dev.vdfrunrender.gameplay.runtime.ProjectileRuntime;
import dev.vdfrunrender.gameplay.runtime.LaserRuntime;
import dev.vdfrunrender.gameplay.runtime.SweepRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import java.util.function.Consumer;

/** Common registration never resolves Minecraft client classes on a dedicated server. */
public final class VfxNetwork{
    private VfxNetwork(){}
    private static Consumer<VfxPayloads.Control> controls=p->{};
    private static Consumer<VfxPayloads.Start> starts=p->{};private static Consumer<VfxPayloads.Stop> stops=p->{};
    /** Owner-only charged-orb HUD status consumer; the client installs it, the server leaves it empty. */
    private static Consumer<ChargedOrbPayloads.Status> orbStatuses=p->{};
    public static void clientHandlers(Consumer<VfxPayloads.Start> start,Consumer<VfxPayloads.Stop> stop,Consumer<VfxPayloads.Control> control){starts=start;stops=stop;controls=control;}
    /** Installs the charged-orb status consumer. Common registration never names a client class. */
    public static void chargedOrbStatusHandler(Consumer<ChargedOrbPayloads.Status> status){orbStatuses=status==null?p->{}:status;}
    public static void register(RegisterPayloadHandlersEvent event){
        // Protocol 3: execution-law revision (tear conversion at adapters, nodal rod
        // mass, shear topology classification, mesh budgets, force-field policies).
        // Clients on protocol 2 ran the pre-repair physics law and must not replay
        // shared effects under a different law than the host.
        var registrar=event.registrar("3").optional();
        registrar.playToClient(VfxPayloads.Start.TYPE,VfxPayloads.Start.CODEC,(p,c)->starts.accept(p));
        registrar.playToClient(VfxPayloads.Stop.TYPE,VfxPayloads.Stop.CODEC,(p,c)->stops.accept(p));
        registrar.playToClient(VfxPayloads.Control.TYPE,VfxPayloads.Control.CODEC,(p,c)->controls.accept(p));
        // Gameplay input is a separate optional channel; the client sends only a transition enum.
        registrar.playToServer(SweepPayloads.Input.TYPE,SweepPayloads.Input.CODEC,
                (payload,context)->{if(context.player() instanceof ServerPlayer player)SweepRuntime.input(player,payload.action());});
        registrar.playToServer(ProjectilePayloads.Input.TYPE,ProjectilePayloads.Input.CODEC,
                (payload,context)->{if(context.player() instanceof ServerPlayer player)ProjectileRuntime.input(player,payload.action());});
        registrar.playToServer(LaserPayloads.Input.TYPE,LaserPayloads.Input.CODEC,
                (payload,context)->{if(context.player() instanceof ServerPlayer player)LaserRuntime.input(player,payload.action());});
        registrar.playToServer(GravityOrbPayloads.Input.TYPE,GravityOrbPayloads.Input.CODEC,
(payload,context)->{if(context.player() instanceof ServerPlayer player)GravityOrbRuntime.input(player,payload.action(),payload.correlationId());});
registrar.playToServer(ChargedOrbPayloads.Input.TYPE,ChargedOrbPayloads.Input.CODEC,
                (payload,context)->{if(context.player() instanceof ServerPlayer player)ChargedOrbRuntime.input(player,payload.action(),payload.correlationId());});
        // Owner-only HUD status; the common side holds only a consumer so a dedicated server never
        // resolves a client class. Existing VFX Start/Stop/Control payload contracts are untouched.
        registrar.playToClient(ChargedOrbPayloads.Status.TYPE,ChargedOrbPayloads.Status.CODEC,
                (payload,context)->orbStatuses.accept(payload));
        dev.vdfrunrender.VdfRunRenderMod.LOGGER.info("RunRender multiplayer payloads registered (protocol 3)");
    }
}
