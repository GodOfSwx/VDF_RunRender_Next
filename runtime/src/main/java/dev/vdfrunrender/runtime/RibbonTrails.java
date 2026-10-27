package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.Model.*;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** Tick-owned point histories; render sampling reads them without appending or aging any point. */
public final class RibbonTrails {
    public static final int MAX_POINTS_PER_COMPONENT=1024;
    public static final double TELEPORT_DISTANCE=16,SAMPLES_PER_SECOND=120;
    private final List<Channel> channels;private double previousTime,time;private long phaseVisit=-1;
    public RibbonTrails(Definition definition){
        var list=new ArrayList<Channel>();for(var c:definition.components().values())if(definition.geometries().get(c.geometry()).spec() instanceof RibbonGeometry ribbon)list.add(new Channel(c.id(),c.material(),ribbon));channels=List.copyOf(list);
    }
    public void collapseInterpolation(){previousTime=time;}
    public List<Channel> channels(){return channels;}
    public boolean hasTail(){for(var channel:channels)if(channel.history.pointCount()>1)return true;return false;}
    public void clear(){for(var channel:channels)channel.clear();}
    public void advance(VdfInstance effect,double delta){
        previousTime=time;time+=delta;
        if(phaseVisit!=effect.current.phaseVisit){clear();phaseVisit=effect.current.phaseVisit;}
        int steps=Math.max(1,Math.min(64,(int)Math.ceil(delta*SAMPLES_PER_SECOND)));double step=delta/steps;
        for(int i=1;i<=steps;i++){
            float fraction=(float)i/steps;effect.prepareRender(fraction);
            for(var c:channels){
                c.history.step((float)step);int row=find(effect,c.component);c.row=row;
                c.emitting=row>=0&&effect.current.states[row]==ComponentStatus.ACTIVE&&effect.current.emitted[row]>0;
                if(!c.emitting)continue;
                effect.sampleComponent(row,fraction);var s=effect.sample;
                // Do not create samples before a delayed component becomes active inside this tick.
                double at=effect.previous.effectTime+(effect.current.effectTime-effect.previous.effectTime)*fraction;
                if(at+1e-9<effect.current.effectTime-effect.current.age[row])continue;
                // Keep invisible samples too, so opacity pulses do not reconnect a bright strip across the hidden interval.
                c.append(s.x,s.y,s.z,step,s.scaleX,s.colorR,s.colorG,s.colorB,s.opacity);
            }
        }
    }
    private static int find(VdfInstance effect,String component){for(int row=0;row<effect.current.count;row++)if(component.equals(effect.current.ids[row]))return row;return -1;}
    public TrailFrame frame(Channel channel,VdfInstance effect,float fraction){
        double display=previousTime+(time-previousTime)*fraction,ageOffset=display-time;
        var frame=channel.frame;frame.count=0;var h=channel.history;
        for(int k=h.pointCount()-1;k>=0;k--){int at=h.ringIndex(k);double age=h.age[at]+ageOffset;if(age< -1e-7||age>=channel.spec.lifetime())continue;
            channel.vertex(frame,channel.reference.x+h.px[at],channel.reference.y+h.py[at],channel.reference.z+h.pz[at],Math.max(0,age),channel.birth[at*5],channel.birth[at*5+1],channel.birth[at*5+2],channel.birth[at*5+3],channel.birth[at*5+4]);
        }
        // The exact sub-tick emitter is a transient head only. It is never written into the history.
        if(channel.emitting&&channel.row>=0){
            effect.sampleComponent(channel.row,fraction);var s=effect.sample;
            double at=effect.previous.effectTime+(effect.current.effectTime-effect.previous.effectTime)*fraction;
            if(at+1e-9>=effect.current.effectTime-effect.current.age[channel.row]&&s.opacity>0&&s.scaleX>0){
                int last=frame.count-1;double distance=last<0?0:Math.sqrt(Math.pow(s.x-frame.x[last],2)+Math.pow(s.y-frame.y[last],2)+Math.pow(s.z-frame.z[last],2));
                if(last<0||distance>1e-6&&distance<=TELEPORT_DISTANCE)channel.vertex(frame,s.x,s.y,s.z,0,s.scaleX,s.colorR,s.colorG,s.colorB,s.opacity);
            }
        }
        return frame;
    }
    public static final class TrailFrame {
        public int count;public final double[] x,y,z,width,r,g,b,a;
        public TrailFrame(int capacity){x=new double[capacity];y=new double[capacity];z=new double[capacity];width=new double[capacity];r=new double[capacity];g=new double[capacity];b=new double[capacity];a=new double[capacity];}
    }
    public static final class Channel {
        public final String component,material;public final RibbonGeometry spec;
        private final RelativeHistory history;private final double[] birth;private final float[] color=new float[4];private final TrailFrame frame;
        private Vec3 reference,lastInput;private int row=-1;private boolean emitting;
        Channel(String component,String material,RibbonGeometry spec){this.component=component;this.material=material;this.spec=spec;history=new RelativeHistory(spec);birth=new double[spec.maxPoints()*5];frame=new TrailFrame(spec.maxPoints()+1);}
        public int storedPoints(){return history.pointCount();}
        public void clear(){history.clear();reference=null;lastInput=null;emitting=false;}
        void append(double x,double y,double z,double dt,double scale,double r,double g,double b,double a){
            var point=new Vec3(x,y,z);boolean jump=lastInput!=null&&point.distanceToSqr(lastInput)>TELEPORT_DISTANCE*TELEPORT_DISTANCE;
            if(jump)clear();if(reference==null)reference=point;
            if(point.distanceToSqr(reference)>256*256){var nextReference=lastInput==null?point:lastInput;var delta=reference.subtract(nextReference);history.rebase((float)delta.x,(float)delta.y,(float)delta.z);reference=nextReference;}
            history.appendPoint((float)(x-reference.x),(float)(y-reference.y),(float)(z-reference.z));
            for(int k=0;k<history.pointCount();k++){int at=history.ringIndex(k);if(history.age[at]!=0)break;
                birth[at*5]=scale;birth[at*5+1]=r;birth[at*5+2]=g;birth[at*5+3]=b;birth[at*5+4]=a;
                if(lastInput!=null&&!jump&&dt>0){double dx=x-lastInput.x,dy=y-lastInput.y,dz=z-lastInput.z,length=dx*dx+dy*dy+dz*dz;
                    if(length>1e-14){double px=reference.x+history.px[at]-lastInput.x,py=reference.y+history.py[at]-lastInput.y,pz=reference.z+history.pz[at]-lastInput.z;double f=Math.clamp((px*dx+py*dy+pz*dz)/length,0,1);history.age[at]=(float)(dt*(1-f));}
                }
            }
            lastInput=point;
        }
        private void vertex(TrailFrame out,double x,double y,double z,double age,double scale,double r,double g,double b,double a){
            int at=out.count++;float life=(float)Math.clamp(age/spec.lifetime(),0,1);spec.colorOverLife().sample(life,color,0);
            out.x[at]=x;out.y[at]=y;out.z[at]=z;out.width[at]=Math.max(0,spec.widthOverLife().sample(life))*scale;
            out.r[at]=r*color[0];out.g[at]=g*color[1];out.b[at]=b*color[2];out.a[at]=a*color[3];
        }
    }
    /** Relative float samples retain Core's ring behavior; the world reference remains double. */
    private static final class RelativeHistory extends RibbonPointBuffer {
        RelativeHistory(RibbonGeometry spec){super(spec);}
        void rebase(float x,float y,float z){
            int count=pointCount,head=headIndex;
            for(int i=0;i<maxPoints;i++){px[i]+=x;py[i]+=y;pz[i]+=z;}
            float ax=px[0],ay=py[0],az=pz[0],a=age[0],length=lengthAcc[0];
            clear();appendPoint(0,0,0);px[0]=ax;py[0]=ay;pz[0]=az;age[0]=a;lengthAcc[0]=length;pointCount=count;headIndex=head;
        }
    }
}
