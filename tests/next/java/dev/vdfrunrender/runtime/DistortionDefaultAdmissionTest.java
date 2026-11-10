package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.render.DistortionRenderPipeline;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class DistortionDefaultAdmissionTest {
    @Test void shippedCapabilitiesEnableDistortion() {
        var shipped=VdfDefinitionRegistry.capabilities();
        assertTrue(shipped.distortionVectorBuffer());
        assertTrue(shipped.geometryKinds().contains("DISTORTION_WAVE"));
    }

    @Test void browserAssetsAdmitAndProduceGeometryWithDefaultCapabilities() throws Exception {
        var root=Path.of(System.getProperty("runrender.next.project"));
        var folder=root.resolve("src/next/resources/assets/vdfrunrender/vdf/distortion_test");
        try(var files=Files.list(folder)){assertEquals(3,files.filter(p->p.toString().endsWith(".vdf.json")).count());}
        var manager=new VdfRuntimeManager(8,8192);
        var pipeline=new DistortionRenderPipeline();
        var view=new Matrix4f();
        var projection=new Matrix4f().perspective((float)Math.toRadians(70),1.6f,.05f,1000);
        try {
            for(String kind:new String[]{"ring","rift","mach"}) {
                var definition=VdfLoader.load(Files.readString(folder.resolve(kind+".vdf.json")));
                assertEquals("vdfrunrender:distortion_test/"+kind,definition.id());
                assertDoesNotThrow(()->VdfDefinitionRegistry.validate(definition));
                var effect=manager.playDefinition(definition,new Vec3(0,0,-12),new Vec3(0,0,-1),Map.of(),499);
                for(int tick=0;tick<10;tick++)effect.tick(.05);
                effect.sampleComponent(0,1);
                pipeline.beginFrame();
                pipeline.prepare(effect,0,effect.sample,view,projection,Vec3.ZERO);
                assertTrue(pipeline.preparedSubmittedVertices(effect,0)>0,kind+" must produce visible clipped geometry");
            }
        } finally {manager.stopAll();}
    }
}
