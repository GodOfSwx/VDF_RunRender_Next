package dev.vdfrunrender.runtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class AutoAerodynamicsPlaybackTest {
    private static JsonObject sphere(){
        var document=JsonParser.parseString(FlightDocuments.bundled(ResourceLocation.parse(
                "vdfrunrender:vdf/audit/aero_sphere.vdf.json"))).getAsJsonObject();
        document.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("aerodynamics").remove("preset");
        return document;
    }
    @Test void genericProjectileSphereUsesDynamicAerodynamicsWithoutAFlightProfile(){
        var document=sphere();document.getAsJsonObject("metadata").remove("procedural_profile");
        var definition=VdfLoader.load(document.toString());
        VdfDefinitionRegistry.validate(definition);
        var effect=assertDoesNotThrow(()->new VdfInstance(definition,Vec3.ZERO,new Vec3(0,0,1),Map.of(),19));
        assertEquals("subtle_realistic",effect.definition().components().get("head").aerodynamics().preset());
        assertNull(effect.airTunnelPlayback);
        assertNotNull(effect.aerodynamicMailbox);
    }
    @Test void scaledSphereRemainsLoadableWithDynamicAerodynamics(){
        var document=sphere();document.getAsJsonArray("components").get(0).getAsJsonObject().add("scale",JsonParser.parseString("[2,2,2]"));
        var definition=VdfLoader.load(document.toString());
        assertDoesNotThrow(()->VdfDefinitionRegistry.validate(definition));
        var effect=assertDoesNotThrow(()->new VdfInstance(definition,Vec3.ZERO,new Vec3(0,0,1),Map.of(),20));
        assertNull(effect.airTunnelPlayback);
        assertNotNull(effect.aerodynamicMailbox);
    }
    @Test void supportedFixedSphereStillSelectsAirTunnel(){
        var definition=VdfLoader.load(sphere().toString());
        VdfDefinitionRegistry.validate(definition);
        var effect=new VdfInstance(definition,Vec3.ZERO,new Vec3(0,0,1),Map.of(),21);
        assertNotNull(effect.airTunnelPlayback);
        assertNull(effect.aerodynamicMailbox);
        var rebound=VdfLoader.bind(definition,Map.of("range",36.0,"speed",90.0));
        var launched=new VdfInstance(rebound,Vec3.ZERO,new Vec3(0,0,1),Map.of(),22);
        assertNotNull(launched.airTunnelPlayback);
        assertEquals(.4,launched.airTunnelPlayback.flightEndTime(),1e-12);
    }
}
