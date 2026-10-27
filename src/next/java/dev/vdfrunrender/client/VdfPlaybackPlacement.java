package dev.vdfrunrender.client;
import dev.vdfrunrender.runtime.VdfAttachmentTransform;
import net.minecraft.world.phys.Vec3;
/** Preserved panel convention: eye height, two blocks forward, horizontal view-yaw axes. */
public final class VdfPlaybackPlacement {
    private VdfPlaybackPlacement(){}
    public static VdfAttachmentTransform modelOffset(double x,double y,double z){if(!Double.isFinite(x+y+z)||Math.max(Math.max(Math.abs(x),Math.abs(y)),Math.abs(z))>10)throw new IllegalArgumentException("XYZ outside ±10 blocks");return new VdfAttachmentTransform(x,y,z);}
    public static Vec3 offsetFromPlayerAxes(Vec3 base,double yaw,VdfAttachmentTransform p){double a=Math.toRadians(yaw),s=Math.sin(a),c=Math.cos(a);return base.add(c*p.right()-s*p.forward(),p.up(),s*p.right()+c*p.forward());}
    public static Vec3 playerModelPoint(Vec3 head,double yaw,VdfAttachmentTransform p){return offsetFromPlayerAxes(head,yaw,new VdfAttachmentTransform(p.right(),p.up(),p.forward()+2));}
    public static Vec3 forward(double yaw){double a=Math.toRadians(yaw);return new Vec3(-Math.sin(a),0,Math.cos(a));}
}
