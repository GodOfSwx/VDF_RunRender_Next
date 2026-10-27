package dev.archetype.vfx.core.authoring;

import com.google.gson.JsonObject;
import dev.archetype.vfx.core.GameplayFlowSpec;
import dev.archetype.vfx.core.GameplayInputSpec;
import dev.archetype.vfx.core.ParameterLayout;
import java.util.List;

/** Compact authoring lowering, isolated from live playback state. */
public final class AuthoringPipeline {
    private AuthoringPipeline() { }

    public static JsonObject lowerGameplay(JsonObject authored) {
        return GameplayVdfAuthoring.lower(authored);
    }

    public static JsonObject lowerPaths(JsonObject authored, ParameterLayout parameters) {
        return WaypointPathAuthoring.lower(RandomPathAuthoring.lower(
                lowerControls(authored, parameters)));
    }

    public static JsonObject lowerControls(JsonObject authored, ParameterLayout parameters) {
        return SharedControlAuthoring.lower(authored, parameters);
    }

    public static void capResolvedDetail(JsonObject quick, JsonObject executable) {
        QuickVdfQualityAuthoring.capResolvedDetail(quick, executable);
    }

    public static void collectGameplay(JsonObject authored, List<GameplayInputSpec> inputs,
                                       List<GameplayFlowSpec> flows) {
        GameplayVdfAuthoring.collect(authored, inputs, flows);
    }

    public static boolean identifier(String value) {
        return GameplayVdfAuthoring.identifier(value);
    }
}
