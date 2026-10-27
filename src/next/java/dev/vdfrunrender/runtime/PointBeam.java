package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model.*;

/** Endpoint component IDs are an explicit contract of this optional presentation profile. */
public final class PointBeam {
    public static final String PROFILE="runrender:point_beam",SOURCE="beam_source",TARGET="beam_target";
    private PointBeam(){}
    public static boolean enabled(Definition d){return PROFILE.equals(d.metadata().proceduralProfile());}
    public static boolean isPort(String id){return SOURCE.equals(id)||TARGET.equals(id);}
    public static final class Frame {
        public double sx,sy,sz,tx,ty,tz,length,cx,cy,cz;
        public boolean visible;
    }
    public static void sample(VdfInstance e,float fraction,Frame out) {
        out.visible=false;if(e.beamBinding!=null&&!e.beamBinding.renderValid)return;
        int source=-1,target=-1;
        for(int i=0;i<e.current.count;i++){if(SOURCE.equals(e.current.ids[i]))source=i;else if(TARGET.equals(e.current.ids[i]))target=i;}
        if(!active(e,source)||!active(e,target))return;
        e.sampleComponent(source,fraction);out.sx=e.sample.x;out.sy=e.sample.y;out.sz=e.sample.z;
        e.sampleComponent(target,fraction);out.tx=e.sample.x;out.ty=e.sample.y;out.tz=e.sample.z;
        double dx=out.tx-out.sx,dy=out.ty-out.sy,dz=out.tz-out.sz;
        out.length=Math.hypot(Math.hypot(dx,dy),dz);
        if(!Double.isFinite(out.length)||out.length<1e-7)return;
        out.cx=out.sx+dx*.5;out.cy=out.sy+dy*.5;out.cz=out.sz+dz*.5;out.visible=true;
    }
    private static boolean active(VdfInstance e,int row){return row>=0&&e.current.states[row]==ComponentStatus.ACTIVE&&e.current.emitted[row]>0;}
}
