package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model.*;
import dev.archetype.vfx.core.ParameterMutability;
import dev.vdfrunrender.api.ProjectileRequest;
import java.util.Map;

/** Core owns the LINEAR flight and terminal-pose handoff; this adapter binds launch inputs only. */
public final class ProjectileFlight {
    public static final String PROFILE="runrender:straight_projectile";
    private ProjectileFlight(){}
    public static boolean enabled(Definition d){return PROFILE.equals(d.metadata().proceduralProfile());}
    public static void validate(Definition d){
        if(d.metadata().effectKind()!=EffectKind.PROJECTILE)throw new IllegalArgumentException("Straight projectile requires effect_kind PROJECTILE");
        for(String key:new String[]{"range","speed"}) {
            var spec=d.parameterSpecs().get(key);
            if(spec==null||spec.mutability()!=ParameterMutability.STRUCTURAL)throw new IllegalArgumentException("Straight projectile requires STRUCTURAL range / speed parameters");
        }
    }
    public static Map<String,Double> parameters(Definition d,ProjectileRequest request){
        if(!enabled(d))throw new IllegalArgumentException("playProjectile requires the straight_projectile profile");
        validate(d);
        var values=Map.of("range",request.distance(),"speed",request.speed());
        for(var entry:values.entrySet()) {
            var spec=d.parameterSpecs().get(entry.getKey());
            if(entry.getValue()<spec.min()||entry.getValue()>spec.max())throw new IllegalArgumentException("Projectile parameter outside definition range: "+entry.getKey());
        }
        return values;
    }
}
