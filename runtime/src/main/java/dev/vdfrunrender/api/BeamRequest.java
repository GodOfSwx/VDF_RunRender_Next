package dev.vdfrunrender.api;

import dev.vdfrunrender.runtime.AttachmentTarget;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import java.util.Map;
import java.util.Objects;

/** Two independent world-space endpoints. Providers run on the client thread; null means lost owner. */
public record BeamRequest(ResourceLocation effect,AttachmentTarget source,AttachmentTarget target,Map<String,Double> parameters,long seed) {
    public BeamRequest {
        Objects.requireNonNull(effect,"effect");Objects.requireNonNull(source,"source");Objects.requireNonNull(target,"target");
        parameters=parameters==null?Map.of():Map.copyOf(parameters);
    }
    public BeamRequest(ResourceLocation effect,AttachmentTarget source,AttachmentTarget target){this(effect,source,target,Map.of(),effect.hashCode());}
    public BeamRequest(ResourceLocation effect,Vec3 source,Vec3 target){this(effect,fixed(source),fixed(target));}
    public static AttachmentTarget fixed(Vec3 point){Objects.requireNonNull(point,"point");return ()->point;}
}
