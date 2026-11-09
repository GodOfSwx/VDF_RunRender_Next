package dev.vdfrunrender.client;
import com.mojang.blaze3d.platform.InputConstants;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.runtime.*;
import dev.vdfrunrender.render.*;
import net.minecraft.client.*;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import org.lwjgl.glfw.GLFW;
/** Physical-client boundary. Core and the common mod entry point remain server safe. */
public final class VdfRunRenderClient {
    public static final KeyMapping TEST_PANEL_KEY=new KeyMapping("key.vdfrunrender.test_panel",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_F8,"key.categories.vdfrunrender");
    private static final dev.vdfrunrender.diagnostics.VfxProfiler PROFILER=new dev.vdfrunrender.diagnostics.VfxProfiler();
    private static final BasicRenderBackend RENDERER=new BasicRenderBackend(PROFILER);private static Object world;private static int keyCooldown;
    public static dev.vdfrunrender.diagnostics.VfxProfiler profiler(){return PROFILER;}
    public static RenderVisibility visibility(){return RENDERER.visibility();}
    public static RenderQuality quality(){return RENDERER.quality();}
    private static final dev.vdfrunrender.render.compute.Gl43ComputeBackend COMPUTE_BACKEND=new dev.vdfrunrender.render.compute.Gl43ComputeBackend();
    public static GpuFrameTimer gpuTimer(){return RENDERER.gpuTimer();}
    public static dev.vdfrunrender.render.compute.Gl43ComputeBackend computeBackend(){return COMPUTE_BACKEND;}
    private VdfRunRenderClient(){}
    @EventBusSubscriber(modid=VdfRunRenderMod.MOD_ID,value=Dist.CLIENT,bus=EventBusSubscriber.Bus.MOD)
    public static final class ModEvents {
        @SubscribeEvent public static void clientSetup(net.neoforged.fml.event.lifecycle.FMLClientSetupEvent e){
            dev.archetype.vfx.core.compute.ComputeRegistry.register(COMPUTE_BACKEND);
            e.enqueueWork(()->{
                if(COMPUTE_BACKEND.checkGl43Supported()){
                    COMPUTE_BACKEND.init();
                }
            });
        }
        @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers e){PlayerHandPose.initialize(e.getContext());}
        @SubscribeEvent public static void keys(RegisterKeyMappingsEvent e){e.register(TEST_PANEL_KEY);SweepClientInput.registerKey(e);e.register(SkillRadialInput.CYCLE_KEY);SkillActivationInput.register(e);ProjectileClientInput.registerKey(e);LaserClientInput.registerKey(e);ChargedOrbClientInput.registerKey(e);ClientVfxNetwork.initialize();}
        @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent e){e.registerReloadListener(VdfDefinitionRegistry.INSTANCE);}
    }
    @EventBusSubscriber(modid=VdfRunRenderMod.MOD_ID,value=Dist.CLIENT)
    public static final class GameEvents {
        @SubscribeEvent public static void tick(ClientTickEvent.Post event){
            var mc=Minecraft.getInstance();if(world!=mc.level){VdfRuntimeManager.INSTANCE.stopAll();VdfRuntimeManager.INSTANCE.setParticleCollisionQuery(mc.level==null?ParticleCollisionQuery.NONE:new MinecraftParticleCollisions(mc.level));VdfPlaybackBrowserController.INSTANCE.onWorldUnload();VdfPlaybackMarkerOverlay.clear();ChargedOrbClientInput.clearLocal();world=mc.level;ClientVfxNetwork.worldChanged(mc.level);PROFILER.reset();RENDERER.resetWorld();COMPUTE_BACKEND.close();}
            // The server clears a held charge on death; drop the local bar on the same transition even
            // if that final status packet never arrives.
            if(mc.player!=null&&!mc.player.isAlive())ChargedOrbClientInput.clearLocal();
if(mc.player!=null&&!mc.player.isAlive())GravityOrbClientInput.clearLocal();
GravityOrbClientInput.tick();
            if(mc.level!=null&&!mc.isPaused()){
                long start=PROFILER.start();try{ClientVfxNetwork.tick();}finally{PROFILER.end(dev.vdfrunrender.diagnostics.VfxProfiler.Stage.NETWORK_TICK,start);}
                start=PROFILER.start();try{VdfRuntimeManager.INSTANCE.tick(.05);}finally{PROFILER.end(dev.vdfrunrender.diagnostics.VfxProfiler.Stage.LOCAL_TICK,start);}
                VdfPlaybackBrowserController.INSTANCE.tick();
            }
            if(keyCooldown>0){keyCooldown--;while(TEST_PANEL_KEY.consumeClick()){};}else if(mc.screen==null){while(TEST_PANEL_KEY.consumeClick())if(mc.level!=null){keyCooldown=4;mc.setScreen(new VdfEffectBrowserScreen());}}else if(mc.screen instanceof VdfEffectBrowserScreen)while(TEST_PANEL_KEY.consumeClick()){}
        }
        @SubscribeEvent public static void render(RenderLevelStageEvent event){
            if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL||Minecraft.getInstance().level==null)return;
            float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);VdfPlaybackMarkerOverlay.capture(event.getCamera().getPosition(),event.getModelViewMatrix(),event.getProjectionMatrix(),partial,Minecraft.getInstance().level);
            try{RENDERER.render(VdfRuntimeManager.INSTANCE.active(),event.getCamera(),partial,RENDERER.ownedBuffers(),event.getModelViewMatrix(),event.getFrustum(),event.getProjectionMatrix(),Minecraft.getInstance().getWindow().getHeight());}catch(RuntimeException error){VdfRunRenderMod.LOGGER.error("VFX render failed",error);}
        }
        @SubscribeEvent public static void shutdown(net.neoforged.neoforge.event.GameShuttingDownEvent event){
            shutdown(event, VdfDefinitionRegistry.INSTANCE);
        }
        /** Shared terminal cleanup body. The registry owner is injectable ONLY so lifecycle
         *  unit tests can exercise this real cleanup without closing the process-wide
         *  singleton that later tests in the same JVM still need; production always passes
         *  {@link VdfDefinitionRegistry#INSTANCE}. Cleanup is never skipped. */
        public static void shutdown(net.neoforged.neoforge.event.GameShuttingDownEvent event,
                                    VdfDefinitionRegistry registryOwner){
            java.util.Objects.requireNonNull(registryOwner, "registryOwner");
            try{
                RENDERER.close();
                COMPUTE_BACKEND.close();
                dev.archetype.vfx.core.compute.ComputeRegistry.resetToCpu();
                Object cpuBackend = dev.archetype.vfx.core.compute.CpuFallbackComputeBackend.INSTANCE;
                if (cpuBackend instanceof AutoCloseable resource) {
                    try { resource.close(); }
                    catch (Exception error) { VdfRunRenderMod.LOGGER.error("CPU compute cleanup failed", error); }
                }
            } finally {
                // The registry owns the procedural mesh cache and must release its bounded
                // workers, queue and payloads even when an earlier cleanup step throws.
                // World changes do NOT close it; it survives level transitions.
                registryOwner.close();
            }
        }
        @SubscribeEvent public static void gui(RenderGuiEvent.Post e){VdfPlaybackMarkerOverlay.renderHud(e.getGuiGraphics());ChargedOrbHudOverlay.render(e.getGuiGraphics());SkillHubHud.render(e.getGuiGraphics());GravityOrbHudOverlay.render(e.getGuiGraphics());SkillRadialMenu.render(e.getGuiGraphics());}
        @SubscribeEvent public static void commands(RegisterClientCommandsEvent e){VdfCommand.register(e.getDispatcher());}
    }
}
