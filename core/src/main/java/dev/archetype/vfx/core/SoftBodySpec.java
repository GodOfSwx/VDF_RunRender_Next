package dev.archetype.vfx.core;
import com.google.gson.JsonElement;
import static dev.archetype.vfx.core.VdfLoader.*;

/** Optional contact/fracture settings, shared by cloth and rods. */
public record SoftBodySpec(double thickness,boolean selfCollision,double friction,boolean worldCollision,boolean tearing,
        double tearStrain,double plasticYield,double plasticCreep,String couplingGroup) {
    public static final SoftBodySpec DEFAULT=new SoftBodySpec(.02,false,.1,false,false,0,0,0,"");
    public SoftBodySpec {
        require(Double.isFinite(thickness)&&thickness>=.0001&&thickness<=2,"CORE_SOFT_BODY","thickness","Expected .0001..2");
        require(Double.isFinite(friction)&&friction>=0&&friction<=1,"CORE_SOFT_BODY","friction","Expected 0..1");
        for(double v:new double[]{tearStrain,plasticYield})require(Double.isFinite(v)&&(v==0||v>=1.01&&v<=100),"CORE_SOFT_BODY","strain","Disabled (0) or 1.01..100 stretch ratio");
        require(Double.isFinite(plasticCreep)&&plasticCreep>=0&&plasticCreep<=10,"CORE_SOFT_BODY","plastic_creep","Expected 0..10 per second");
        couplingGroup=couplingGroup==null?"":couplingGroup;
        require(couplingGroup.length()<=128,"CORE_SOFT_BODY","coupling_group","Group length <=128");
    }
    public boolean enabled(){return selfCollision||worldCollision||tearing||tearStrain>0||plasticYield>0||!couplingGroup.isEmpty();}
    public static SoftBodySpec parse(JsonElement json) {
        var o=object(json,"soft_body","thickness","self_collision","friction","world_collision","tearing","tear_strain","plastic_yield","plastic_creep","coupling_group");
        return new SoftBodySpec(o.has("thickness")?number(o,"thickness",.0001,2):.02,
                o.has("self_collision")&&o.get("self_collision").getAsBoolean(),o.has("friction")?number(o,"friction",0,1):.1,
                o.has("world_collision")&&o.get("world_collision").getAsBoolean(),o.has("tearing")?o.get("tearing").getAsBoolean():o.has("tear_strain")&&o.get("tear_strain").getAsDouble()>0,o.has("tear_strain")?number(o,"tear_strain",0,100):0,
                o.has("plastic_yield")?number(o,"plastic_yield",0,100):0,o.has("plastic_creep")?number(o,"plastic_creep",0,10):0,
                o.has("coupling_group")?text(o,"coupling_group"):"");
    }
}
