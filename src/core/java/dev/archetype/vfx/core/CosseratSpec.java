package dev.archetype.vfx.core;
import com.google.gson.JsonElement;
import static dev.archetype.vfx.core.VdfLoader.*;

public record CosseratSpec(StiffnessTensor stretchShear,StiffnessTensor bendTwist) {
    public CosseratSpec {if(stretchShear==null||bendTwist==null)throw new IllegalArgumentException("Cosserat tensors required");}
    public static CosseratSpec parse(JsonElement value) {var o=object(value,"rod.cosserat","stretch_shear_stiffness","bend_twist_stiffness");return new CosseratSpec(StiffnessTensor.parse(o.get("stretch_shear_stiffness")),StiffnessTensor.parse(o.get("bend_twist_stiffness")));}
}
