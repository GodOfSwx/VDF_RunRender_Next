package dev.vdfrunrender.client;

import dev.archetype.vfx.core.Model;
import dev.vdfrunrender.runtime.FlightDocuments;
import dev.vdfrunrender.runtime.ProjectileFlight;
import dev.vdfrunrender.runtime.ArcProjectileFlight;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BrowserPlaybackRoutingTest {
    private static Model.Definition load(String name){
        return FlightDocuments.load(FlightDocuments.bundled(ResourceLocation.parse(
                "vdfrunrender:vdf/audit/"+name+".vdf.json")));
    }

    @Test void authoredProjectileCompositionsKeepTheirRegularPlayback(){
        for(String name:new String[]{"hollow_purple_channel","hollow_purple_cinematic"}){
            var definition=load(name);
            assertEquals(Model.EffectKind.PROJECTILE,definition.metadata().effectKind());
            assertFalse(ProjectileFlight.enabled(definition));
            assertFalse(ArcProjectileFlight.enabled(definition));
            assertFalse(VdfPlaybackBrowserController.usesFlightProfile(definition),
                    name+" must retain its own authored paths and lifetime");
        }
    }

    @Test void explicitStraightAndArcProfilesKeepTheirTargetedFlightPlayback(){
        var straight=load("aero_sphere");
        var arc=load("projectile_arc_sparks");
        assertTrue(ProjectileFlight.enabled(straight));
        assertTrue(ArcProjectileFlight.enabled(arc));
        assertTrue(VdfPlaybackBrowserController.usesFlightProfile(straight));
        assertTrue(VdfPlaybackBrowserController.usesFlightProfile(arc));
        assertFalse(VdfPlaybackBrowserController.usesFlightProfile(null));
    }
}
