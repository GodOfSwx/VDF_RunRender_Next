package dev.archetype.vfx.core;

import com.google.gson.JsonObject;
import static dev.archetype.vfx.core.VdfLoader.*;

/** Optional procedural geometry for DISTORTION_WAVE; legacy ripple geometry stays unchanged. */
public sealed interface DistortionSolverSpec {
    record Rift(String path,int samples,Model.Vec3 bladeNormal,double halfWidth,double openSeconds,
                double holdUntilSeconds,double closeSeconds,double radius,double suction,double swirl,double blast) implements DistortionSolverSpec {
        public Rift {
            if(path==null||path.isBlank()||samples<3||samples>128||bladeNormal==null||bladeNormal.length()<1e-12
                    ||!Double.isFinite(halfWidth)||halfWidth<=0||halfWidth>32
                    ||!Double.isFinite(openSeconds)||!Double.isFinite(holdUntilSeconds)||!Double.isFinite(closeSeconds)
                    ||openSeconds<=0||holdUntilSeconds<openSeconds||closeSeconds<=holdUntilSeconds||closeSeconds>60
                    ||!Double.isFinite(radius)||radius<=0||radius>4096
                    ||!Double.isFinite(suction)||suction<0||suction>4096||!Double.isFinite(swirl)||Math.abs(swirl)>4096
                    ||!Double.isFinite(blast)||blast<0||blast>4096)
                throw new CoreException("CORE_DISTORTION_SOLVER","solver","Invalid rift specification");
        }
    }
    record Mach(double soundSpeed,double length,double thickness,int facets,int rings) implements DistortionSolverSpec {
        public Mach {
            if(!Double.isFinite(soundSpeed)||soundSpeed<=0||soundSpeed>4096||!Double.isFinite(length)||length<=0||length>32
                    ||!Double.isFinite(thickness)||thickness<.01||thickness>4||facets<8||facets>64||rings<2||rings>32)
                throw new CoreException("CORE_DISTORTION_SOLVER","solver","Invalid Mach specification");
        }
    }
    static DistortionSolverSpec parse(JsonObject o) {
        String kind=token(o,"kind","RIFT","MACH");
        if(kind.equals("RIFT")) {
            exact(o,"geometry.solver","kind","path","samples","blade_normal","half_width","open_seconds","hold_until_seconds","close_seconds","radius","suction","swirl","blast");
            double open=o.has("open_seconds")?number(o,"open_seconds",.001,60):.2;
            double hold=o.has("hold_until_seconds")?number(o,"hold_until_seconds",open,60):.8;
            return new Rift(text(o,"path"),o.has("samples")?(int)integer(o,"samples",3,128):32,
                    o.has("blade_normal")?vec(o.get("blade_normal")):new Model.Vec3(0,0,1),
                    o.has("half_width")?number(o,"half_width",.001,32):.8,open,hold,
                    o.has("close_seconds")?number(o,"close_seconds",hold,60):1.2,
                    o.has("radius")?number(o,"radius",.001,4096):6,
                    o.has("suction")?number(o,"suction",0,4096):40,
                    o.has("swirl")?number(o,"swirl",-4096,4096):2,
                    o.has("blast")?number(o,"blast",0,4096):60);
        }
        exact(o,"geometry.solver","kind","sound_speed","length","thickness","facets","rings");
        return new Mach(o.has("sound_speed")?number(o,"sound_speed",.001,4096):343,
                o.has("length")?number(o,"length",.001,32):4,
                o.has("thickness")?number(o,"thickness",.01,4):.25,
                o.has("facets")?(int)integer(o,"facets",8,64):32,
                o.has("rings")?(int)integer(o,"rings",2,32):12);
    }
}
