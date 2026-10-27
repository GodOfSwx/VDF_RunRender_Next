package dev.vdfrunrender.render;

import com.google.gson.*;
import dev.vdfrunrender.api.*;
import dev.vdfrunrender.client.ClientVfxNetwork;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Opt-in LAN integration test: two real Minecraft processes, payload codecs and existing renderer. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class MultiplayerRenderProbe{
    private static final Path OUT=Path.of(System.getProperty("vdfrunrender.multiplayerProbeOutput","D:/VFX-Test/VDF_RunRender_Next/runtime/build/reports/multiplayer-probe"));
    private static final ResourceLocation ORB=ResourceLocation.parse("vdfrunrender:audit/orb_energy");
    private static final String ROLE=System.getProperty("vdfrunrender.multiplayerRole","host");
    private static final String RUN_ID=System.getProperty("vdfrunrender.multiplayerProbeRunId","");
    private static final long BOOT=System.nanoTime();
    private static boolean published,launched,stopped,done,connecting,guestWorldReadyPublished,hostAcceptedGuestWorldReady,runDirectoryVerified;
    private static int guestWorldReadyFrames;
    private static JsonObject guestWorldReadyAck;
    private static long readyTick,launchTick;private static UUID moving,controlled,controlledFluid;private static boolean initialPaused;private static String pausedHash,pausedFluidHash;private static boolean pauseStable,latePausedSeen,fluidPauseStable,fluidLatePausedSeen;
    private static final Set<Long> SEEN=new TreeSet<>();private static final Map<String,String> STATES=new TreeMap<>();private static final Map<String,Integer> PIXELS=new TreeMap<>();private static final BitSet FLUID_HASH_AGES=new BitSet(76);
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void tick(ClientTickEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.multiplayerProbe")||done)return;
        var mc=Minecraft.getInstance();if(mc.level==null||mc.player==null||mc.getOverlay()!=null)return;
        try{
            for(var e:VdfRuntimeManager.INSTANCE.active()){
                long seed=e.core().particleRandomSeed();if(seed<88005L||seed>88011L)continue;
                int tick=(int)Math.round(e.core().effectTimeSeconds()*20);
                if(tick>=20&&tick<=75)recordStateHash(seed,tick,e);
            }
        }catch(Throwable failure){finish(false,failure.toString());}
    }
    @SubscribeEvent public static void server(ServerTickEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.multiplayerProbe")||!ROLE.equals("host"))return;
        var server=event.getServer();var level=server.overworld();if(server.getPlayerList().getPlayers().isEmpty())return;
        try{
            verifyRunDirectory();
            if(!published){
                var host=server.getPlayerList().getPlayers().getFirst();if(Minecraft.getInstance().player==null)return;
                if(!server.publishServer(GameType.CREATIVE,true,25578))throw new IllegalStateException("Cannot publish private LAN probe");
                published=true;readyTick=level.getGameTime();
                controlled=ServerVfxPlayback.play(level,new EffectRequest(ORB,host.position().add(0,1,3),new Vec3(0,0,1),Map.of(),88001),1200);
                controlledFluid=ServerVfxPlayback.play(level,new EffectRequest(ResourceLocation.parse("vdfrunrender:audit/fluid_drop"),host.position().add(0,5,3),new Vec3(0,0,1),Map.of(),88011),1200);
                writeAtomically("host-ready.json",Map.of("port",25578,"tick",readyTick,"runId",RUN_ID));
            }
            if(published&&!initialPaused&&level.getGameTime()-readyTick>=20){
                initialPaused=true;ServerVfxPlayback.pause(server,controlled);ServerVfxPlayback.pause(server,controlledFluid);
                ServerVfxPlayback.updateParameters(server,controlled,Map.of("core_red",.85,"core_green",.2,"core_blue",.4));
                ServerVfxPlayback.updateParameters(server,controlled,Map.of("surface_scale",1.2));
                var info=ServerVfxPlayback.inspect(server,controlled);if(!info.paused()||info.ageTicks()!=18)throw new IllegalStateException("Incorrect paused server age");
            }
            if(!hostAcceptedGuestWorldReady&&server.getPlayerList().getPlayerCount()>=2&&Files.isRegularFile(OUT.resolve("guest-world-ready.json"))){
                guestWorldReadyAck=JsonParser.parseString(Files.readString(OUT.resolve("guest-world-ready.json"))).getAsJsonObject();
                if(!isJsonTrue(guestWorldReadyAck.get("renderReady"))||!isJsonIntegerAtLeast(guestWorldReadyAck.get("worldRenderedFrames"),2)
                        ||!isJsonString(guestWorldReadyAck.get("dimension"),"minecraft:overworld")
                        ||!isJsonNonBlankString(guestWorldReadyAck.get("playerUuid"))
                        ||!isJsonString(guestWorldReadyAck.get("runId"),RUN_ID)
                        ||!isJsonIntegerAtLeast(guestWorldReadyAck.get("clientGameTime"),0)
                        ||!isJsonTrue(guestWorldReadyAck.get("noOverlay"))||!isJsonTrue(guestWorldReadyAck.get("noScreen"))
                        ||!isJsonTrue(guestWorldReadyAck.get("connectionPresent"))){
                    throw new IllegalStateException("Invalid or stale guest render-ready acknowledgement: "+guestWorldReadyAck);
                }
                hostAcceptedGuestWorldReady=true;
                System.out.println("[host] Guest render-ready acknowledgement accepted after "+guestWorldReadyAck.get("worldRenderedFrames").getAsInt()+" rendered world frames");
            }
            if(!launched&&hostAcceptedGuestWorldReady&&server.getPlayerList().getPlayerCount()>=2&&level.getGameTime()-readyTick>60){
                launched=true;launchTick=level.getGameTime();var host=server.getPlayerList().getPlayers().getFirst();var from=host.position().add(2,1,3);
                moving=ServerVfxPlayback.playMoving(level,new MovingEffectRequest(ORB,from,from.add(0,0,8),2,FlightMotion.helix(.5,2),88002),240);
                ServerVfxPlayback.playAttached(level,host,new EffectRequest(ORB,host.getEyePosition(),new Vec3(0,0,1),Map.of(),88003),AttachmentPoint.RIGHT_HAND,AttachmentOrientation.KEEP_INITIAL,ParticleAttachmentMode.STAY_IN_WORLD,VdfAttachmentTransform.IDENTITY,240);
                ServerVfxPlayback.play(level,new EffectRequest(ORB,from.add(2,0,0),new Vec3(0,0,1),Map.of(),88004),80);
                ServerVfxPlayback.play(level,new EffectRequest(ResourceLocation.parse("vdfrunrender:audit/fluid_drop"),from.add(5,6,0),new Vec3(0,0,1),Map.of(),88005),80);
                ServerVfxPlayback.play(level,new EffectRequest(ResourceLocation.parse("vdfrunrender:audit/liquid_water"),from.add(5,10,0),new Vec3(0,0,1),Map.of(),88006),80);
                ServerVfxPlayback.play(level,new EffectRequest(ResourceLocation.parse("vdfrunrender:audit/liquid_oil"),from.add(5,14,0),new Vec3(0,0,1),Map.of(),88007),80);
                ServerVfxPlayback.play(level,new EffectRequest(ResourceLocation.parse("vdfrunrender:audit/liquid_slime"),from.add(5,18,0),new Vec3(0,0,1),Map.of(),88008),80);
                ServerVfxPlayback.play(level,new EffectRequest(ResourceLocation.parse("vdfrunrender:test/mesh_whip"),from.add(5,22,0),new Vec3(0,0,1),Map.of(),88009),80);
                ServerVfxPlayback.play(level,new EffectRequest(ResourceLocation.parse("vdfrunrender:test/mesh_cloth"),from.add(5,26,0),new Vec3(0,0,1),Map.of(),88010),80);
                write("server-launch.json",Map.of("tick",launchTick,"players",server.getPlayerList().getPlayerCount(),"runId",RUN_ID,"guestWorldReadyAck",guestWorldReadyAck,"guestWorldReadyAckAccepted",hostAcceptedGuestWorldReady));
            }
            if(launched&&level.getGameTime()-launchTick==45){ServerVfxPlayback.resume(server,controlled);ServerVfxPlayback.resume(server,controlledFluid);}
            if(launched&&level.getGameTime()-launchTick==65){ServerVfxPlayback.pause(server,moving);ServerVfxPlayback.updateParameters(server,moving,Map.of("core_red",.7,"core_blue",.35));}
            if(launched&&level.getGameTime()-launchTick==85)ServerVfxPlayback.resume(server,moving);
            if(launched&&level.getGameTime()-launchTick==110)ServerVfxPlayback.stop(server,moving);
            if(launched&&!stopped&&level.getGameTime()-launchTick>=120){stopped=true;ServerVfxPlayback.stopAll(server);write("server-stopped.json",Map.of("active",ServerVfxPlayback.activeCount(server),"tick",level.getGameTime()));}
        }catch(Throwable failure){finish(false,failure.toString());}
    }
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.multiplayerProbe")||done)return;
        var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;
        try{
            verifyRunDirectory();
            if((System.nanoTime()-BOOT)/1e9>150){finish(false,"Probe timed out");return;}
            if(ROLE.equals("guest")&&!connecting&&mc.getOverlay()==null&&Files.exists(OUT.resolve("host-ready.json"))){
                var hostReady=JsonParser.parseString(Files.readString(OUT.resolve("host-ready.json"))).getAsJsonObject();
                if(!isJsonString(hostReady.get("runId"),RUN_ID)||!isJsonIntegerAtLeast(hostReady.get("port"),25578)
                        ||hostReady.get("port").getAsInt()!=25578){
                    throw new IllegalStateException("Host-ready signal belongs to another or invalid probe run: "+hostReady);
                }
                connecting=true;ConnectScreen.startConnecting(mc.screen,mc,ServerAddress.parseString("127.0.0.1:25578"),new ServerData("Private VFX probe","127.0.0.1:25578",ServerData.Type.LAN),false,null);return;
            }
            if(ROLE.equals("guest")&&!guestWorldReadyPublished){
                if(mc.level!=null&&mc.player!=null&&mc.getConnection()!=null&&mc.getOverlay()==null&&mc.screen==null){
                    guestWorldReadyFrames++;
                    if(guestWorldReadyFrames>=2){
                        guestWorldReadyAck=new JsonObject();
                        guestWorldReadyAck.addProperty("renderReady",true);
                        guestWorldReadyAck.addProperty("worldRenderedFrames",guestWorldReadyFrames);
                        guestWorldReadyAck.addProperty("dimension",mc.level.dimension().location().toString());
                        guestWorldReadyAck.addProperty("playerUuid",mc.player.getUUID().toString());
                        guestWorldReadyAck.addProperty("clientGameTime",mc.level.getGameTime());
                        guestWorldReadyAck.addProperty("noOverlay",mc.getOverlay()==null);
                        guestWorldReadyAck.addProperty("noScreen",mc.screen==null);
                        guestWorldReadyAck.addProperty("connectionPresent",mc.getConnection()!=null);
                        guestWorldReadyAck.addProperty("runId",RUN_ID);
                        writeAtomically("guest-world-ready.json",guestWorldReadyAck);
                        guestWorldReadyPublished=true;
                        System.out.println("[guest] Published render-ready acknowledgement at client tick "+mc.level.getGameTime()+" after "+guestWorldReadyFrames+" completed world frames");
                    }
                }else guestWorldReadyFrames=0;
            }
            if(mc.level==null||mc.player==null||mc.getOverlay()!=null)return;
            for(var e:VdfRuntimeManager.INSTANCE.active()){
                long seed=e.core().particleRandomSeed();if(seed<88001||seed>88011)continue;SEEN.add(seed);
                int tick=(int)Math.round(e.core().effectTimeSeconds()*20);
                if(tick>=20&&tick<=75)recordStateHash(seed,tick,e);
                if(seed==88001&&e.isPaused()&&e.isPresentationReady()&&e.core().parameterVersion()==2){
                    if(tick!=18)throw new IllegalStateException("Paused client age changed");
                    String state=e.core().exportCheckpointJson();if(pausedHash==null)pausedHash=state;else if(!pausedHash.equals(state))throw new IllegalStateException("Pause advanced Core");else pauseStable=true;
                    if(ROLE.equals("guest"))latePausedSeen=true;
                    var params=e.core().activeParameters();if(Math.abs(params.get("core_red")-.85)>1e-9||Math.abs(params.get("surface_scale")-1.2)>1e-9)throw new IllegalStateException("Late join lost runtime parameters");
                    String key="paused-initial";if(!STATES.containsKey(key))STATES.put(key,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(state.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
                }
                if(seed==88011&&e.isPaused()&&e.isPresentationReady()){
                    if(tick!=18||e.currentParticles.count!=512)throw new IllegalStateException("Paused fluid lost age or authored 512 particles");
                    String state=e.core().exportCheckpointJson();if(pausedFluidHash==null)pausedFluidHash=state;else if(!pausedFluidHash.equals(state))throw new IllegalStateException("Pause advanced fluid Core");else fluidPauseStable=true;
                    if(ROLE.equals("guest"))fluidLatePausedSeen=true;
                    if(!STATES.containsKey("paused-fluid"))STATES.put("paused-fluid",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(state.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
                }
                if(seed!=88001&&seed!=88011&&tick>=40&&e.isPresentationReady()&&!PIXELS.containsKey(Long.toString(seed))){
                    Vec3 center=Vec3.ZERO;for(int row=0;row<e.current.count;row++)if("head".equals(e.current.ids[row])){e.prepareRender(1);e.sampleComponent(row,1);center=new Vec3(e.sample.x,e.sample.y,e.sample.z);}
                    if(seed>=88005&&seed<=88008&&e.currentParticles.count>0)center=new Vec3(e.currentParticles.x[0],e.currentParticles.y[0],e.currentParticles.z[0]);
                    if(seed>=88009&&seed<=88010)center=e.placementPosition(1);
                    int pixels=SceneRenderProbe.render(e,ROLE+"-"+seed+".png",center.add(2,1,3),center,1,OUT);if(pixels<30)throw new IllegalStateException("Invisible synced effect "+seed);PIXELS.put(Long.toString(seed),pixels);
                }
            }
            if(Files.exists(OUT.resolve("server-stopped.json"))&&ClientVfxNetwork.trackedCount()==0&&VdfRuntimeManager.INSTANCE.activeCount()==0){
                // The host observes repeated paused frames. A late guest may render only one before
                // resume; its reconstructed checkpoint is compared with the host by the launcher.
                boolean pauseVerified=ROLE.equals("guest")?latePausedSeen:pauseStable;
                boolean fluidPauseVerified=ROLE.equals("guest")?fluidLatePausedSeen:fluidPauseStable;
                boolean success=ClientVfxNetwork.receivedStarts()>=11&&ClientVfxNetwork.receivedStops()>=11&&ClientVfxNetwork.receivedControls()>=5&&pauseVerified&&fluidPauseVerified&&PIXELS.size()==9&&SEEN.containsAll(List.of(88002L,88003L,88004L,88005L,88006L,88007L,88008L,88009L,88010L,88011L));finish(success,success?"":"Missing starts/stops/visible effects or paused fluid late join");
            }
        }catch(Throwable failure){finish(false,failure.toString());}
    }
    private static synchronized void finish(boolean success,String failure){
        if(done)return;done=true;
        try{verifyRunDirectory();var result=new LinkedHashMap<String,Object>();result.put("success",success);result.put("failure",failure);result.put("runId",RUN_ID);result.put("starts",ClientVfxNetwork.receivedStarts());result.put("stops",ClientVfxNetwork.receivedStops());result.put("seenSeeds",SEEN);result.put("stateHashes",STATES);result.put("pixels",PIXELS);result.put("remaining",ClientVfxNetwork.trackedCount());result.put("controls",ClientVfxNetwork.receivedControls());result.put("guestWorldReadyPublished",guestWorldReadyPublished);result.put("guestWorldReadyFrames",guestWorldReadyFrames);result.put("guestWorldReadyAck",guestWorldReadyAck);result.put("hostAcceptedGuestWorldReady",hostAcceptedGuestWorldReady);result.put("pauseEvidence",Map.of("stableRepeated",pauseStable,"latePausedSeen",latePausedSeen));result.put("fluidPauseEvidence",Map.of("stableRepeated",fluidPauseStable,"latePausedSeen",fluidLatePausedSeen,"authoredParticles",512));write(ROLE+"-result.json",result);}catch(Exception ignored){}
        Minecraft.getInstance().execute(()->Minecraft.getInstance().stop());
    }
    private static void recordStateHash(long seed,int tick,VdfInstance instance)throws Exception{
        // duplicate check via STATES.containsKey
        String key=seed+":"+tick+":"+instance.core().parameterVersion()+":"+instance.isPaused();
        if(!STATES.containsKey(key))STATES.put(key,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(instance.core().exportCheckpointJson().getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        // duplicate check via STATES.containsKey
    }
    private static void writeAtomically(String file,Object value)throws Exception{
        Files.createDirectories(OUT);
        Path target=OUT.resolve(file),temporary=OUT.resolve("."+file+"."+RUN_ID+".tmp");
        Files.writeString(temporary,new GsonBuilder().setPrettyPrinting().create().toJson(value));
        try{Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(AtomicMoveNotSupportedException unsupported){Files.move(temporary,target,StandardCopyOption.REPLACE_EXISTING);}
    }
    private static void verifyRunDirectory()throws Exception{
        if(runDirectoryVerified)return;
        if(RUN_ID.isBlank())throw new IllegalStateException("Missing unique multiplayer probe run ID");
        Path manifestPath=OUT.resolve("manifest.json");
        if(!Files.isRegularFile(manifestPath))throw new IllegalStateException("Missing per-run manifest at "+manifestPath);
        JsonObject manifest=JsonParser.parseString(Files.readString(manifestPath)).getAsJsonObject();
        if(!isJsonString(manifest.get("runId"),RUN_ID)
                ||!isJsonIntegerAtLeast(manifest.get("schemaVersion"),1)||manifest.get("schemaVersion").getAsInt()!=1
                ||!isJsonNonBlankString(manifest.get("reportDirectory"))
                ||!OUT.toAbsolutePath().normalize().equals(Path.of(manifest.get("reportDirectory").getAsString()).toAbsolutePath().normalize())){
            throw new IllegalStateException("Probe output directory does not match its run manifest: "+manifest);
        }
        runDirectoryVerified=true;
    }
    private static boolean isJsonTrue(JsonElement value){return value!=null&&value.isJsonPrimitive()&&value.getAsJsonPrimitive().isBoolean()&&value.getAsBoolean();}
    private static boolean isJsonIntegerAtLeast(JsonElement value,int minimum){return value!=null&&value.isJsonPrimitive()&&value.getAsJsonPrimitive().isNumber()&&value.getAsDouble()==Math.rint(value.getAsDouble())&&value.getAsInt()>=minimum;}
    private static boolean isJsonString(JsonElement value,String expected){return value!=null&&value.isJsonPrimitive()&&value.getAsJsonPrimitive().isString()&&expected.equals(value.getAsString());}
    private static boolean isJsonNonBlankString(JsonElement value){return value!=null&&value.isJsonPrimitive()&&value.getAsJsonPrimitive().isString()&&!value.getAsString().isBlank();}
    private static void write(String file,Object value)throws Exception{Files.createDirectories(OUT);Files.writeString(OUT.resolve(file),new GsonBuilder().setPrettyPrinting().create().toJson(value));}
}
