package dev.vdfrunrender.network;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.ParameterMutability;
import dev.vdfrunrender.runtime.*;
import dev.vdfrunrender.api.MovingEffectRequest;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

/** Loads declarations only. Server does not allocate a Core effect, particle pool, texture or renderer. */
public final class NetworkParameters{
    private final Map<ResourceLocation,Model.Definition> definitions=new HashMap<>();
    public void register(Model.Definition definition){var id=ResourceLocation.parse(definition.id());if(!definitions.containsKey(id)&&definitions.size()>=128)throw new IllegalStateException("Server VFX declaration budget reached");definitions.put(id,definition);}
    public Model.Definition definition(EffectSpawn spawn){
        var d=definitions.get(spawn.effect());if(d==null){d=FlightDocuments.load(FlightDocuments.bundled(FlightDocuments.effectFile(spawn.effect())));register(d);}
        if(spawn.kind()==EffectSpawn.Kind.MOVING)d=MovingEffects.prepare(d,new MovingEffectRequest(spawn.effect(),spawn.origin(),spawn.target(),spawn.speed(),spawn.motion(),spawn.seed()));return d;
    }
    public Map<String,Double> validate(EffectSpawn spawn,Map<String,Double> patch){return validate(definition(spawn),patch);}
    public static Map<String,Double> validate(Model.Definition d,Map<String,Double> patch){
        patch=VfxTimeline.parameters(patch);for(var value:patch.entrySet()){
            var spec=d.parameterSpecs().get(value.getKey());if(spec==null)throw new IllegalArgumentException("Undeclared VFX parameter: "+value.getKey());
            if(spec.mutability()!=ParameterMutability.RUNTIME||d.dynamicParameters().contains(value.getKey()))throw new IllegalArgumentException("Parameter requires a rebuild: "+value.getKey());
            if(value.getValue()<spec.min()||value.getValue()>spec.max())throw new IllegalArgumentException(value.getKey()+" must be within "+spec.min()+".."+spec.max());
        }return patch;
    }
}
