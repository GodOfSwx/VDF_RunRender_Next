package dev.vdfrunrender;
import com.google.gson.*;
import dev.archetype.vfx.core.*;
import dev.vdfrunrender.runtime.*;
import dev.vdfrunrender.client.*;
import dev.vdfrunrender.render.BasicMeshes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import java.security.MessageDigest;
class RuntimeBridgeTest {
    private static final Path ROOT=Path.of(System.getProperty("runrender.next.project"));
    private static String text(String name)throws Exception{return dev.vdfrunrender.TestScenes.read(ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json"));}
    private static VdfInstance instance(String name)throws Exception{return new VdfInstance(VdfLoader.load(text(name)),new Vec3(10000,80,-12000),new Vec3(0,0,1),Map.of(),499);}
    @Test void sampleScenesMatchTheImplementedCapabilities()throws Exception {
        var docs=new LinkedHashMap<ResourceLocation,String>();
        try(var files=Files.list(ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit"))) {
            for(var file:files.filter(p->p.getFileName().toString().endsWith(".vdf.json")).sorted().toList()) {
                String name=file.getFileName().toString().replace(".vdf.json","");
                docs.put(ResourceLocation.fromNamespaceAndPath("vdfrunrender","audit/"+name),dev.vdfrunrender.TestScenes.read(file));
            }
        }
        assertFalse(docs.isEmpty());
        var parsed=VdfDefinitionRegistry.parse(docs,1);assertEquals(docs.size(),parsed.definitions().size());assertTrue(parsed.errors().isEmpty(),parsed.errors().toString());
    }
    @Test void completionInsideATickAdvancesTheRemainingParticleTime()throws Exception {
        var e=instance("endpoint_velocity");e.tick(2.25);assertEquals(2.25,e.core().effectTimeSeconds(),1e-12);assertEquals(8,e.currentParticles.count);
        for(int i=0;i<8;i++)assertEquals(5,e.currentParticles.velocityX[i],1e-8);
        assertEquals(10011.25,e.currentParticles.x[7],1e-8);assertEquals(-12000,e.currentParticles.z[7],1e-8);
        e.tick(4);assertEquals(0,e.currentParticles.count);assertTrue(e.isFinished());
    }
    @Test void tickPartitionAndRestoreRemainCoreOwned()throws Exception {
        var a=instance("force_499");var b=instance("force_499");a.tick(.5);for(int i=0;i<10;i++)b.tick(.05);
        assertEquals(a.currentParticles.count,b.currentParticles.count);for(int i=0;i<a.currentParticles.count;i++)assertEquals(a.currentParticles.x[i],b.currentParticles.x[i],1e-8);
        var saved=a.core().checkpoint();a.tick(.1);a.core().restore(saved);assertEquals(.5,a.core().effectTimeSeconds(),0);
    }
    @Test void presentationSamplingDoesNotAdvanceSimulation()throws Exception {
        var e=instance("tangent_threshold");e.tick(.05);double clock=e.core().effectTimeSeconds();String state=e.core().exportCheckpointJson();
        for(int i=0;i<10;i++)assertFalse(e.interpolatedComponents(i/10F).isEmpty());
        assertEquals(clock,e.core().effectTimeSeconds(),0);assertEquals(JsonParser.parseString(state),JsonParser.parseString(e.core().exportCheckpointJson()));
    }
    @Test void previousParticleLookupUsesComponentSpawnAndPhaseIdentity()throws Exception {
        var e=instance("endpoint_velocity");e.tick(.5);e.tick(.25);
        assertEquals(-1,e.previousParticleIndex.find("inherited_sparks",2,e.currentParticles.phaseVisits[2]));
        assertTrue(e.previousParticleIndex.find("inherited_sparks",1,e.currentParticles.phaseVisits[1])>=0);
        assertEquals(-1,e.previousParticleIndex.find("other",1,e.currentParticles.phaseVisits[1]));
    }
    @Test void poseRetainsDoubleWorldCoordinatesAndWorldLocalContracts(){
        var pose=new EffectPose(new Vec3(1e9,80,-1e9),new Vec3(1,0,0));double[] p={0,0,2};pose.toWorldInto(Model.Space.LOCAL,p,1e9,80,-1e9,0);assertArrayEquals(new double[]{1e9+2,80,-1e9},p,0);
        p=new double[]{1,2,3};pose.toWorldInto(Model.Space.WORLD,p,10,20,30,0);assertArrayEquals(new double[]{11,22,33},p,0);
    }
    @Test void preservedPanelAxesStayHorizontalAndTwoBlocksAhead(){
        var p=VdfPlaybackPlacement.playerModelPoint(new Vec3(100,70,200),90,VdfPlaybackPlacement.modelOffset(1,2,3));assertEquals(95,p.x,1e-12);assertEquals(72,p.y,0);assertEquals(201,p.z,1e-12);
        assertThrows(IllegalArgumentException.class,()->VdfPlaybackPlacement.modelOffset(11,0,0));
    }
    @Test void panelDoubleClickAndSlidersKeepTheirExistingSemantics(){
        var interaction=new VdfPlaybackInteraction();var id=ResourceLocation.parse("vdfrunrender:audit/force_499");assertFalse(interaction.click(id,10,20,100));assertTrue(interaction.click(id,12,21,250));assertFalse(interaction.click(id,12,21,260));
        assertEquals(-10,VdfPlaybackInteraction.sliderBlocks(0));assertEquals(10,VdfPlaybackInteraction.sliderBlocks(1));assertEquals(.5,VdfPlaybackInteraction.sliderPosition(0));assertEquals(0,VdfPlaybackInteraction.initialListOffset(List.of(id),null,5));
    }
    @Test void panelSnapshotOnlyHasTheDeclaredMarkerCorrections()throws Exception {
        var provenance=JsonParser.parseString(dev.vdfrunrender.TestScenes.read(ROOT.resolve("source-provenance.json"))).getAsJsonObject();var data=provenance.getAsJsonObject("panelFiles");var amendments=provenance.getAsJsonObject("panelAmendments");
        assertEquals(Set.of("VdfPlaybackMarkerOverlay.java","VdfEffectBrowserScreen.java","VdfPlaybackPanelLayout.java"),amendments.keySet());
        for(var item:data.entrySet()){byte[] bytes=Files.readAllBytes(ROOT.resolve("runtime/src/main/java/dev/vdfrunrender/client/"+item.getKey()));String expected=amendments.has(item.getKey())?amendments.getAsJsonObject(item.getKey()).get("sha256").getAsString():item.getValue().getAsString();assertEquals(expected,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));}
    }
    @Test void runtimeEmbedsTheCurrentCoreClassesWithoutStaleCopies()throws Exception {
        Path compiled=ROOT.resolve("core/build/classes/java/main/dev/archetype/vfx/core");
        Path embedded=ROOT.resolve("runtime/build/generated/coreClasses/dev/archetype/vfx/core");
        Set<String> expected;
        Set<String> actual;
        try(var files=Files.walk(compiled)) {
            expected=new TreeSet<>(files.filter(Files::isRegularFile)
                    .filter(path->path.toString().endsWith(".class"))
                    .map(path->compiled.relativize(path).toString()).toList());
        }
        try(var files=Files.walk(embedded)) {
            actual=new TreeSet<>(files.filter(Files::isRegularFile)
                    .filter(path->path.toString().endsWith(".class"))
                    .map(path->embedded.relativize(path).toString()).toList());
        }
        assertFalse(expected.isEmpty(),"Core compilation must produce classes to embed");
        assertEquals(expected,actual,"Runtime must embed every current Core class and remove stale classes");
        for(String name:expected)
            assertArrayEquals(Files.readAllBytes(compiled.resolve(name)),Files.readAllBytes(embedded.resolve(name)),name);
    }
    @Test void unsupportedFeaturesAreVisibleRatherThanDropped()throws Exception {
        // Characterization updated for G4: SPLINE_MESH is now an admitted kind
        // (its own SplineMeshSupportTest pins the variant rejects), so the
        // still-unsupported METABALL_MESH exercises the visible-error path.
        var d=JsonParser.parseString(text("hierarchy")).getAsJsonObject();var g=d.getAsJsonArray("geometries").get(0).getAsJsonObject();
        g.addProperty("kind","DISTORTION_WAVE");g.remove("size");
        g.addProperty("period",1.0);
        g.addProperty("min_radius",0.1);
        g.addProperty("max_radius",1.0);
        g.addProperty("max_alpha",0.5);
        var parsed=VdfDefinitionRegistry.parse(Map.of(ResourceLocation.parse(d.get("id").getAsString()),d.toString()),1);assertEquals(1,parsed.errors().size());assertEquals(0,parsed.definitions().size());
        assertTrue(parsed.errors().values().iterator().next().contains("UNSUPPORTED"),
                "diagnostic phải là capability UNSUPPORTED, không phải parse lỗi: "+parsed.errors().values().iterator().next());
    }
    @Test void mixedPrecisionFramesAndSharedMeshesAreReused()throws Exception {
        var e=instance("endpoint_velocity");var a=e.currentParticles;var b=e.previousParticles;e.tick(.05);e.tick(.05);assertSame(a,e.currentParticles);assertSame(b,e.previousParticles);assertSame(BasicMeshes.sphere(16),BasicMeshes.sphere(16));
        for(float x:BasicMeshes.sphere(16))assertTrue(Float.isFinite(x));
    }
    @Test void pauseKeepsClocksAndStopTerminatesTheHandle()throws Exception {
        var e=instance("endpoint_velocity");e.tick(.5);e.setPaused(true);e.tick(.5);assertEquals(.5,e.core().effectTimeSeconds(),0);assertEquals(1,e.renderFraction(0),0);e.setPaused(false);e.tick(.25);assertEquals(.75,e.core().effectTimeSeconds(),0);e.stop();assertTrue(e.isFinished());
    }
    @Test void structuralParametersCannotBypassTheSceneBudget()throws Exception {
        var doc=JsonParser.parseString(text("force_499")).getAsJsonObject();
        var params=new JsonObject();var pool=new JsonObject();pool.addProperty("default",32);pool.addProperty("min",1);pool.addProperty("max",4096);pool.addProperty("mutability","STRUCTURAL");params.add("pool",pool);doc.add("parameters",params);
        var reference=new JsonObject();reference.addProperty("parameter","pool");doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("particle_simulation").add("capacity",reference);
        var manager=new VdfRuntimeManager(4,8192);
        try{var definition=VdfLoader.load(doc.toString());manager.playDefinition(definition,Vec3.ZERO,new Vec3(0,0,1),Map.of("pool",4096D),1);manager.playDefinition(definition,Vec3.ZERO,new Vec3(0,0,1),Map.of("pool",4032D),2);assertThrows(IllegalStateException.class,()->manager.playDefinition(definition,Vec3.ZERO,new Vec3(0,0,1),Map.of("pool",128D),3));assertEquals(2,manager.activeCount());}finally{manager.stopAll();}
    }
    @Test void stoppedEffectsReleaseTheirSlotBeforeTheNextTick()throws Exception {
        var manager=VdfRuntimeManager.INSTANCE;manager.stopAll();var definition=VdfLoader.load(text("hierarchy"));
        try{for(int i=0;i<VdfRuntimeManager.MAX_EFFECTS;i++)manager.playDefinition(definition,Vec3.ZERO,new Vec3(0,0,1),Map.of(),i);assertThrows(IllegalStateException.class,()->manager.playDefinition(definition,Vec3.ZERO,new Vec3(0,0,1),Map.of(),1));manager.active().get(0).stop();assertDoesNotThrow(()->manager.playDefinition(definition,Vec3.ZERO,new Vec3(0,0,1),Map.of(),1));assertEquals(VdfRuntimeManager.MAX_EFFECTS,manager.activeCount());}finally{manager.stopAll();}
    }

    @Test void markerStaysAtPlacementWhileTheEffectMovesAndCompletes()throws Exception {
        var e=instance("endpoint_velocity");var anchor=new Vec3(10000,80,-12000);
        assertEquals(anchor,VdfPlaybackMarkerOverlay.samplePosition(e,0));e.tick(.5);
        assertEquals(10002.5,e.current.x[0],1e-8);assertEquals(anchor,VdfPlaybackMarkerOverlay.samplePosition(e,.1F));assertEquals(anchor,VdfPlaybackMarkerOverlay.samplePosition(e,.9F));
        e.tick(7);assertTrue(e.isFinished());assertEquals(anchor,VdfPlaybackMarkerOverlay.samplePosition(e,1));
    }
    @Test void auditRootsBeginAtAuthoredOffsetsForDifferentPlayerYaws()throws Exception {
        var roots=Map.of("force_499","force_emitter","force_499_small","force_emitter","endpoint_velocity","emitter_marker","hierarchy","root","tangent_threshold","tilting_bar","scale_sphere","sphere","scale_cube","cube","scale_cylinder","cylinder","scale_compare","cube");var anchor=new Vec3(10000,80,-12000);
        for(var entry:roots.entrySet())for(int yaw:new int[]{0,90,-90,180}){
            var e=new VdfInstance(VdfLoader.load(text(entry.getKey())),anchor,VdfPlaybackPlacement.forward(yaw),Map.of(),499);int row=-1;
            for(int i=0;i<e.current.count;i++)if(e.current.ids[i].equals(entry.getValue()))row=i;
            assertTrue(row>=0);var component=e.definition().components().get(entry.getValue());var path=e.core().resolvedPath(component.path());var local=path.evaluate(0).add(component.staticOffset());var expected=new double[]{local.x(),local.y(),local.z()};e.pose.toWorldInto(path.space(),expected,anchor.x,anchor.y,anchor.z,0);
            assertEquals(expected[0],e.current.x[row],1e-8,entry.getKey());assertEquals(expected[1],e.current.y[row],1e-8,entry.getKey());assertEquals(expected[2],e.current.z[row],1e-8,entry.getKey());assertEquals(yaw,e.placementYaw(),1e-5);
        }
    }

}
