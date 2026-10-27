package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Coordinates typed decoding stages and constructs an immutable effect definition. */
final class VdfDefinitionDecoder {
    private VdfDefinitionDecoder() {}

    static Definition decode(JsonObject authored,Map<String,Double> parameters) {
        var prepared=VdfAuthoringPreparation.prepare(authored,parameters);
        var root=prepared.root();
        var layout=prepared.parameterLayout();
        var paths=VdfPathDecoder.decode(root,prepared.executableAuthored(),layout);
        var geometries=VdfGeometryDecoder.decode(root,paths,layout);
        var materials=VdfMaterialDecoder.decode(root,layout);
        var components=VdfComponentDecoder.decode(root,prepared.executableAuthored(),paths,geometries,materials,layout);
        var composition=VdfCompositionDecoder.decode(root,components.components(),components.repeatedComponents(),layout);
        var result=new Definition(text(root,"id"),composition.initial(),
                new GsonBuilder().setPrettyPrinting().create().toJson(root)+"\n",prepared.authoredJson(),
                paths,geometries,materials,components.components(),composition.phases(),composition.transitions(),
                prepared.metadata(),prepared.parameterSpecs(),prepared.defaultParameters(),
                prepared.dynamicParameters(),layout);
        return result;
    }
}
