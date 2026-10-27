package dev.archetype.vfx.core;

import dev.archetype.vfx.core.authoring.AuthoringPipeline;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

class GameplayVdfAuthoringTest {
    private static final String EXPANDED="""
        {"vdf_version":1,"id":"test:expanded_gameplay",
         "parameters":{"shared_speed":{"default":4,"min":0,"max":12,"mutability":"RUNTIME"}},
         "gameplay":{
           "inputs":{"branch":{"kind":"GRAPH","graph":"tree","root":"root","edge":"trunk",
             "source":"root","target":"tip","bend":[0,0.15,0],"loss":"HIDE","visibility_parameter":"branch_visible"}},
           "flows":{"sparks":{"graph":"tree","weights":{"trunk":1},"speed":5,"spin":180,
             "distribution":"LENGTH","orbit":{"radius":0.3,"phase_degrees":0,"spread_degrees":45,
               "turns_per_unit":0.25,"junction_blend":0.6},"controls":{"speed":"shared_speed"}}}
         }}
        """;

    @Test void expandedGameplayLowersControlsAndRoundTripsDeclarations() {
        JsonObject authored=JsonParser.parseString(EXPANDED).getAsJsonObject();
        JsonObject lowered=AuthoringPipeline.lowerGameplay(authored);
        assertFalse(lowered.has("gameplay"));
        assertTrue(lowered.getAsJsonObject("parameters").has("shared_speed"));
        assertEquals(180,lowered.getAsJsonObject("parameters").getAsJsonObject("flow_sparks_spin").get("default").getAsDouble());
        assertEquals("RUNTIME",lowered.getAsJsonObject("parameters").getAsJsonObject("flow_sparks_spin").get("mutability").getAsString());
        assertFalse(lowered.getAsJsonObject("parameters").has("flow_sparks_speed"));

        var inputs=new ArrayList<GameplayInputSpec>();var flows=new ArrayList<GameplayFlowSpec>();
        AuthoringPipeline.collectGameplay(authored,inputs,flows);
        assertEquals("branch_visible",inputs.getFirst().visibilityParameter());
        assertEquals("shared_speed",flows.getFirst().control("speed"));
        assertEquals("flow_sparks_spin",flows.getFirst().control("spin"));
        assertEquals(0.3,flows.getFirst().orbit().radius());
        assertEquals(SplineGraphSpawnSampler.Distribution.LENGTH,flows.getFirst().distribution());
    }

    @Test void expandedGameplayRejectsUnknownEdgesAndMissingControlAliases() {
        String unknownEdge=EXPANDED.replace("\"trunk\":1","\"missing\":1");
        CoreException invalidWeights=assertThrows(CoreException.class,()->AuthoringPipeline.lowerGameplay(JsonParser.parseString(unknownEdge).getAsJsonObject()));
        assertEquals("CORE_GAMEPLAY_FLOW",invalidWeights.code());

        JsonObject missingAlias=JsonParser.parseString(EXPANDED).getAsJsonObject();
        missingAlias.getAsJsonObject("parameters").remove("shared_speed");
        CoreException invalidControl=assertThrows(CoreException.class,()->AuthoringPipeline.lowerGameplay(missingAlias));
        assertEquals("CORE_GAMEPLAY_FLOW",invalidControl.code());
    }

    @Test void compactAndExpandedGameplayCannotBeMixed() {
        JsonObject mixed=JsonParser.parseString(EXPANDED).getAsJsonObject();
        mixed.add("quick",new JsonObject());
        CoreException conflict=assertThrows(CoreException.class,()->AuthoringPipeline.lowerGameplay(mixed));
        assertEquals("CORE_GAMEPLAY_CONFLICT",conflict.code());
    }
}
