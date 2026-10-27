package dev.vdfrunrender.runtime;
import net.minecraft.world.phys.Vec3;
/** Client-thread attachment input. Null position means the owner has disappeared. */
@FunctionalInterface public interface AttachmentTarget {
    Vec3 position();
    /** Null keeps the original effect orientation. */
    default Vec3 direction(){return null;}
    default Vec3 position(float fraction){return position();}
    default Vec3 direction(float fraction){return direction();}
    /** Entity/model adapters can provide the same sub-tick pose used by the visible model. */
    default boolean hasRenderPose(){return false;}
    default java.util.UUID collisionOwner(){return null;}
}
