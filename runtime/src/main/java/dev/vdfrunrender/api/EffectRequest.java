package dev.vdfrunrender.api;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import java.util.Map;
public record EffectRequest(ResourceLocation effect,Vec3 origin,Vec3 direction,Map<String,Double> parameters,long seed){
    public EffectRequest {if(effect==null||origin==null||direction==null)throw new IllegalArgumentException("Effect, origin and direction required");parameters=parameters==null?Map.of():Map.copyOf(parameters);}
    public EffectRequest(ResourceLocation effect,Vec3 origin,Vec3 direction){this(effect,origin,direction,Map.of(),effect.hashCode());}
}
