package dev.archetype.vfx.core;
import com.google.gson.JsonElement;
import static dev.archetype.vfx.core.VdfLoader.*;

public record FluidCouplingSpec(String group,double radius,double drag,double restitution,int iterations) {
    public FluidCouplingSpec {require(group!=null&&!group.isBlank()&&group.length()<=128,"CORE_COUPLING","group","Named coupling group required");require(Double.isFinite(radius)&&radius>=.001&&radius<=2&&Double.isFinite(drag)&&drag>=0&&drag<=100&&Double.isFinite(restitution)&&restitution>=0&&restitution<=1&&iterations>=1&&iterations<=8,"CORE_COUPLING","parameters","Bounded coupling parameters required");}
    public static FluidCouplingSpec parse(JsonElement v){var o=object(v,"fluid.coupling","group","radius","drag","restitution","iterations");return new FluidCouplingSpec(text(o,"group"),o.has("radius")?number(o,"radius",.001,2):.05,o.has("drag")?number(o,"drag",0,100):1,o.has("restitution")?number(o,"restitution",0,1):0,o.has("iterations")?(int)integer(o,"iterations",1,8):2);}
}
