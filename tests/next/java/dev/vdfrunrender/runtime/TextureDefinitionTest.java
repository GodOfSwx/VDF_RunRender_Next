package dev.vdfrunrender.runtime;

import com.google.gson.*;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.*;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;

class TextureDefinitionTest {
    private static final Path ROOT=Path.of(System.getProperty("runrender.next.project"));
    private static final Path ASSETS=ROOT.resolve("src/next/resources/assets");
    private static String text(String name)throws IOException{return Files.readString(ASSETS.resolve("vdfrunrender/vdf/audit/"+name+".vdf.json"));}
    private static Map<ResourceLocation,String> document(String name)throws IOException{return Map.of(ResourceLocation.parse("vdfrunrender:audit/"+name),text(name));}
    private static ResourceLocation ring(){return TextureResources.location("vdfrunrender:textures/vfx/ring_soft.png");}
    private static Resources resources()throws IOException {
        var result=new Resources();for(String name:List.of("spark_soft","smoke_soft","ring_soft","beam_soft","aura_wisp","lightning_strip","fire_natural","explosion_stylized","orb_plasma","orb_surface","orb_energy_core","hollow_purple_core","hollow_blue_core","hollow_red_core","hollow_purple_ring","hollow_purple_lightning")) {
            var id=TextureResources.location("vdfrunrender:textures/vfx/"+name+".png");
            result.bytes.put(id,Files.readAllBytes(ASSETS.resolve(id.getNamespace()+"/"+id.getPath())));
        }
        for(String file:List.of("vfx_templates/projectile_blue.json","vfx_templates/orb_core.json","vfx_templates/orb_aura.json","vfx_templates/orb_energy.json","vdf/audit/explosion_burst.vdf.json"))result.bytes.put(ResourceLocation.parse("vdfrunrender:"+file),Files.readAllBytes(ASSETS.resolve("vdfrunrender/"+file)));
        return result;
    }
    @Test void everyBundledSceneAndItsPngReferencesValidateTogether()throws Exception {
        var docs=new LinkedHashMap<ResourceLocation,String>();
        try(var files=Files.list(ASSETS.resolve("vdfrunrender/vdf/audit"))) {
            for(var path:files.filter(p->p.toString().endsWith(".vdf.json")).toList()) {
                String name=path.getFileName().toString().replace(".vdf.json","");docs.put(ResourceLocation.parse("vdfrunrender:audit/"+name),Files.readString(path));
            }
        }
        var resources=resources();var parsed=VdfDefinitionRegistry.parse(docs,1,resources);
        assertTrue(parsed.errors().isEmpty(),parsed.errors().toString());assertEquals(docs.size(),parsed.definitions().size());
        assertEquals(16,resources.opens);
    }
    @Test void atlasDimensionsAreValidatedAndPublishedWithoutDecodingTwice()throws Exception {
        var resources=resources();var parsed=VdfDefinitionRegistry.parse(document("flipbook_loop"),1,resources);
        assertTrue(parsed.errors().isEmpty(),parsed.errors().toString());assertEquals(1,resources.opens);
        var texture=TextureResources.location("vdfrunrender:textures/vfx/explosion_stylized.png");
        assertEquals(1254,parsed.textures().get(texture).width());assertEquals(1254,parsed.textures().get(texture).height());
        var bytes=new ByteArrayOutputStream();javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(1,1,java.awt.image.BufferedImage.TYPE_INT_ARGB),"png",bytes);
        resources.bytes.put(texture,bytes.toByteArray());var tiny=VdfDefinitionRegistry.parse(document("flipbook_loop"),2,resources);
        assertTrue(tiny.definitions().isEmpty());assertTrue(tiny.errors().values().iterator().next().contains("2 x 2"));
    }
    @Test void invalidJsonRetainsTheDimensionsUsedByItsLastValidAtlas()throws Exception {
        var resources=resources();var previous=VdfDefinitionRegistry.parse(document("flipbook_loop"),1,resources);
        var id=ResourceLocation.parse("vdfrunrender:audit/flipbook_loop");var broken=VdfDefinitionRegistry.parse(Map.of(id,"{"),2,resources);
        var retained=VdfDefinitionRegistry.retainTextureInfo(broken,previous,resources);
        var texture=TextureResources.location("vdfrunrender:textures/vfx/explosion_stylized.png");
        assertEquals(previous.textures().get(texture),retained.textures().get(texture));assertEquals(1,retained.errors().size());
        resources.bytes.remove(texture);
        var missing=VdfDefinitionRegistry.retainTextureInfo(VdfDefinitionRegistry.parse(document("flipbook_loop"),3,resources),previous,resources);
        assertEquals(previous.textures().get(texture),missing.textures().get(texture));
    }
    @Test void retiredAtlasReferencesCanStillBeInspectedOnceForExistingInstances()throws Exception {
        var resources=resources();var texture=TextureResources.location("vdfrunrender:textures/vfx/explosion_stylized.png");
        var checked=new HashMap<ResourceLocation,TextureResources.ImageInfo>();
        var a=TextureResources.cachedInfo(checked,resources,texture);var b=TextureResources.cachedInfo(checked,resources,texture);
        assertSame(a,b);assertEquals(1,resources.opens);assertEquals(1254,a.width());assertTrue(a.problem().isEmpty());
    }
    @Test void sharedPngIsDecodedOnlyOncePerReload()throws Exception {
        String original=text("texture_halo"),copy=original.replace("vdfrunrender:audit/texture_halo","vdfrunrender:audit/halo_copy");
        var docs=Map.of(ResourceLocation.parse("vdfrunrender:audit/texture_halo"),original,ResourceLocation.parse("vdfrunrender:audit/halo_copy"),copy);
        var resources=resources();var parsed=VdfDefinitionRegistry.parse(docs,1,resources);
        assertTrue(parsed.errors().isEmpty(),parsed.errors().toString());assertEquals(2,parsed.definitions().size());assertEquals(1,resources.opens);
    }
    @Test void missingAndCorruptPngsProduceEffectErrorsBeforeRendering()throws Exception {
        var resources=resources();resources.bytes.remove(ring());var missing=VdfDefinitionRegistry.parse(document("texture_halo"),1,resources);
        assertTrue(missing.definitions().isEmpty());assertEquals(1,missing.errors().size());assertTrue(missing.errors().values().iterator().next().contains("Missing PNG"));
        resources.bytes.put(ring(),new byte[]{1,2,3});var corrupt=VdfDefinitionRegistry.parse(document("texture_halo"),2,resources);
        assertTrue(corrupt.definitions().isEmpty());assertTrue(corrupt.errors().values().iterator().next().contains("Invalid PNG"));
        resources.bytes.put(ring(),new byte[]{(byte)137,80,78,71,13,10,26,10,0,0,0});
        assertTrue(VdfDefinitionRegistry.parse(document("texture_halo"),3,resources).definitions().isEmpty());
    }
    @Test void fixedPngCanBeLoadedOnTheNextReload()throws Exception {
        var resources=resources();byte[] png=resources.bytes.remove(ring());
        assertFalse(VdfDefinitionRegistry.parse(document("texture_halo"),1,resources).errors().isEmpty());
        resources.bytes.put(ring(),png);var fixed=VdfDefinitionRegistry.parse(document("texture_halo"),2,resources);
        assertTrue(fixed.errors().isEmpty(),fixed.errors().toString());assertEquals(1,fixed.definitions().size());
    }
    @Test void solidPngMetadataIsRevalidatedAcrossReloadAndRetainedOnFailure()throws Exception {
        for(String shape:List.of("\"kind\":\"CUBE\",\"size\":2",
                "\"kind\":\"DIRECTIONAL_HULL\",\"length\":2,\"radial_scale\":0.5,\"facets\":8,\"profile\":[{\"time\":0,\"value\":1},{\"time\":1,\"value\":0.5}],\"pivot\":\"CENTER\"",
                "\"kind\":\"CONE\",\"radius\":0.5,\"height\":2,\"facets\":16")) {
        var resources=resources();
        var id=ResourceLocation.parse("test:solid_texture_reload");
        var texture=TextureResources.location("vdfrunrender:textures/vfx/orb_surface.png");
        String source="""
                {"vdf_version":1,"id":"test:solid_texture_reload","parameters":{},"paths":[],
                 "geometries":[{"id":"g",%s}],
                 "materials":[{"id":"m","texture":"vdfrunrender:textures/vfx/orb_surface.png",
                   "color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"body","role":"CORE","geometry":"g","material":"m",
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":2},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["body"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(shape);
        var documents=Map.of(id,source);
        var first=VdfDefinitionRegistry.parse(documents,1,resources);
        assertTrue(first.errors().isEmpty(),first.errors().toString());
        assertTrue(first.definitions().containsKey(id));
        assertTrue(first.textures().get(texture).width()>0);
        resources.bytes.put(texture,new byte[]{1,2,3});
        var broken=VdfDefinitionRegistry.parse(documents,2,resources);
        assertFalse(broken.definitions().containsKey(id));
        assertTrue(broken.errors().get(id).contains("Invalid PNG"));
        var retained=VdfDefinitionRegistry.retainTextureInfo(broken,first,resources);
        assertEquals(first.textures().get(texture),retained.textures().get(texture));
        var bytes=new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(8,4,java.awt.image.BufferedImage.TYPE_INT_ARGB),"png",bytes);
        resources.bytes.put(texture,bytes.toByteArray());
        var repaired=VdfDefinitionRegistry.parse(documents,3,resources);
        assertTrue(repaired.errors().isEmpty(),repaired.errors().toString());
        assertEquals(8,repaired.textures().get(texture).width());
        assertEquals(4,repaired.textures().get(texture).height());
        }
    }
    @Test void textureOnUnsupportedMeshAndInvalidResourcePathsAreRejected()throws Exception {
        var doc=JsonParser.parseString(text("texture_halo")).getAsJsonObject();var geometry=doc.getAsJsonArray("geometries").get(0).getAsJsonObject();
        // Genuinely unsupported PNG target: a VALID minimal ELECTRIC_ARC_FIELD (fields
        // from ElectricArcSupportTest), not a decode/capability failure.
        geometry.addProperty("kind","ELECTRIC_ARC_FIELD");geometry.remove("width");geometry.remove("height");
        geometry.addProperty("distribution","SPHERE");geometry.addProperty("arc_count",4);
        geometry.addProperty("segments",8);geometry.addProperty("min_radius",0.5);
        geometry.addProperty("max_radius",1.5);geometry.addProperty("width",0.02);
        geometry.addProperty("glow_width",2.0);geometry.addProperty("core_ratio",0.5);
        geometry.addProperty("jitter",0.1);geometry.addProperty("fork_chance",0.5);
        geometry.addProperty("pulse_frequency",4.0);geometry.addProperty("seed",499);
        assertInstanceOf(dev.archetype.vfx.core.Model.ElectricArcFieldGeometry.class,
                VdfLoader.load(doc.toString()).geometries().values().iterator().next().spec());
        var parsed=VdfDefinitionRegistry.parse(Map.of(ResourceLocation.parse("vdfrunrender:audit/texture_halo"),doc.toString()),1);
        assertTrue(parsed.definitions().isEmpty());
        assertTrue(parsed.errors().values().iterator().next().contains(
                "PNG textures currently require BILLBOARD, SPHERE, CUBE, CONE, PYRAMID, ANNULUS, ARC_BLADE, "
                        + "RING_SHELL, SPLINE_MESH, DIRECTIONAL_HULL, camera RIBBON, CLOTH, ROD or GPU_PARTICLE geometry: ring"),
                parsed.errors().values().iterator().next());
        var opaque=JsonParser.parseString(text("texture_halo")).getAsJsonObject();
        opaque.getAsJsonArray("materials").get(0).getAsJsonObject().addProperty("blend","OPAQUE");
        var wrongBlend=VdfDefinitionRegistry.parse(Map.of(ResourceLocation.parse("vdfrunrender:audit/texture_halo"),opaque.toString()),1);
        assertTrue(wrongBlend.definitions().isEmpty());assertTrue(wrongBlend.errors().values().iterator().next().contains("ALPHA or ADDITIVE"));
        assertThrows(IllegalArgumentException.class,()->TextureResources.location("vdfrunrender:particles/spark.png"));
        assertThrows(IllegalArgumentException.class,()->TextureResources.location("vdfrunrender:textures/spark.jpg"));
        assertThrows(IllegalArgumentException.class,()->TextureResources.location("https://example.org/spark.png"));
    }
    @Test void texturedParticleScenesUseTheSameCoreLifecycle()throws Exception {
        for(String name:List.of("texture_sparks","texture_smoke","aura_flow")) {
            var e=new VdfInstance(VdfLoader.load(text(name)),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
            e.tick(.5);assertTrue(e.currentParticles.count>0);assertTrue(e.currentParticles.size[0]>0);assertFalse(e.isFinished());
            for(int i=0;i<32;i++)e.tick(.5);assertTrue(e.isFinished(),name);
        }
    }
    private static final class Resources implements ResourceManager {
        final Map<ResourceLocation,byte[]> bytes=new HashMap<>();int opens;
        @Override public Optional<Resource> getResource(ResourceLocation id) {
            byte[] data=bytes.get(id);return data==null?Optional.empty():Optional.of(new Resource(null,()->{if(id.getPath().endsWith(".png"))opens++;return new ByteArrayInputStream(data);}));
        }
        @Override public Set<String> getNamespaces(){return Set.of("vdfrunrender");}
        @Override public List<Resource> getResourceStack(ResourceLocation id){return getResource(id).map(List::of).orElse(List.of());}
        @Override public Map<ResourceLocation,Resource> listResources(String path,Predicate<ResourceLocation> filter){return Map.of();}
        @Override public Map<ResourceLocation,List<Resource>> listResourceStacks(String path,Predicate<ResourceLocation> filter){return Map.of();}
        @Override public Stream<PackResources> listPacks(){return Stream.empty();}
    }
}
