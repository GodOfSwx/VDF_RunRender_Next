package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static dev.archetype.vfx.core.Model.*;
import static org.junit.jupiter.api.Assertions.*;

class QuickVdfQualityTest {
    private static final String SOURCE="""
      {"vdf_version":1,"id":"test:quality","quick":{"path":{"kind":"LINEAR","space":"WORLD","start":[0,0,0],"end":[0,0,0]},"layers":[
        {"id":"ring","shape":{"kind":"RING_SHELL","centerline_radius":2,"width":0.5,"height":0.8,
          "topology":"TORUS","ring_segments":128,"profile_segments":32},"life":2,
          "emit":{"count":256,"rate":300,"motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[0,0,0],"acceleration":[0,0,0]},
          "particles":{"capacity":4096,"simulation_space":"WORLD","particle_lifetime_seconds":2}}}
      ]}}
      """;
    @Test void qualityIsOptInAndCapsOnlyDetailAndEmissionBudget(){
        var root=JsonParser.parseString(SOURCE).getAsJsonObject();
        var base=VdfLoader.load(SOURCE);
        assertEquals(128,((RingShellGeometry)base.geometries().get(base.components().get("ring").geometry()).spec()).ringSegments());
        for(var level:new String[]{"LOW","MEDIUM","HIGH"}){
            root.getAsJsonObject("quick").addProperty("quality",level);
            var d=VdfLoader.load(root.toString());
            var component=d.components().get("ring");
            var geometry=(RingShellGeometry)d.geometries().get(component.geometry()).spec();
            assertEquals(level.equals("LOW")?32:level.equals("MEDIUM")?64:128,geometry.ringSegments());
            assertEquals(level.equals("LOW")?4:level.equals("MEDIUM")?8:16,geometry.profileSegments());
            assertEquals(2,geometry.centerlineRadius());assertEquals(.5,geometry.width());assertEquals(.8,geometry.height());
            assertEquals(2,component.emission().elementLifetimeSeconds());
            assertEquals(level.equals("LOW")?128:level.equals("MEDIUM")?512:2048,component.emission().particleSimulation().capacity());
            var instance=CoreEffectInstance.start(d);
            var particles=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(particles);
            int birthCount=level.equals("LOW")?32:level.equals("MEDIUM")?128:256;
            assertEquals(birthCount,particles.count);
            instance.advance(.5);instance.snapshotParticlesInto(particles);
            assertEquals(birthCount+(level.equals("LOW")?6:level.equals("MEDIUM")?64:128),particles.count);
        }
        root.getAsJsonObject("quick").addProperty("quality","ULTRA");
        assertThrows(CoreException.class,()->VdfLoader.load(root.toString()));
    }
    @Test void parameterizedBudgetsCannotBypassQualityAndFractionalCountsStayInvalid(){
        var root=JsonParser.parseString(SOURCE).getAsJsonObject();
        root.add("parameters",JsonParser.parseString("{\"n\":{\"default\":256,\"min\":1,\"max\":4096,\"mutability\":\"STRUCTURAL\"}}"));
        var quick=root.getAsJsonObject("quick");quick.addProperty("quality","LOW");
        var layer=quick.getAsJsonArray("layers").get(0).getAsJsonObject();
        var parameter=JsonParser.parseString("{\"parameter\":\"n\"}");
        layer.getAsJsonObject("shape").add("ring_segments",parameter.deepCopy());
        layer.getAsJsonObject("emit").add("count",parameter.deepCopy());
        var d=VdfLoader.load(root.toString());var component=d.components().get("ring");
        assertEquals(32,component.emission().burstCount());
        assertEquals(32,((RingShellGeometry)d.geometries().get(component.geometry()).spec()).ringSegments());
        var rebound=VdfLoader.bind(d,java.util.Map.of("n",4096.0));
        assertEquals(32,rebound.components().get("ring").emission().burstCount());
        assertEquals(32,((RingShellGeometry)rebound.geometries().get(component.geometry()).spec()).ringSegments());
        assertThrows(CoreException.class,()->VdfLoader.bind(d,java.util.Map.of("n",2.5)));
        layer.getAsJsonObject("emit").addProperty("count",2.5);
        assertThrows(CoreException.class,()->VdfLoader.load(root.toString()));
        layer.getAsJsonObject("emit").add("count",JsonParser.parseString("{\"unexpected\":1}"));
        assertThrows(CoreException.class,()->VdfLoader.load(root.toString()));
    }
}
