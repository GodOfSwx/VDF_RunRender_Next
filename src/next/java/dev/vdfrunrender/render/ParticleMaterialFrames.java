package dev.vdfrunrender.render;

import dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample;
import dev.archetype.vfx.core.Model.Blend;
import dev.vdfrunrender.runtime.VdfInstance;
import java.util.*;

/** Particle appearance curves multiply the emitter's sampled material, rather than replacing it. */
final class ParticleMaterialFrames {
    private final Map<String,float[]> tints=new HashMap<>();
    private final ComponentSample sample=new ComponentSample();
    ParticleMaterialFrames(VdfInstance effect) {
        for(var component:effect.definition().components().values()) {
            if(component.emission().particleSimulation()==null)continue;
            var material=effect.definition().materials().get(component.material());var color=material.spec().color();
            tints.put(component.id(),new float[]{(float)color.red(),(float)color.green(),(float)color.blue(),(float)material.opacity()});
        }
    }
    void sample(VdfInstance effect,float fraction,int pass) {
        for(int row=0;row<effect.current.count;row++) {
            String id=effect.current.ids[row];float[] tint=tints.get(id);if(tint==null)continue;
            var component=effect.definition().components().get(id);
            if(effect.definition().materials().get(component.material()).spec().blend().ordinal()!=pass)continue;
            effect.interpolator.sampleInto(row,fraction,sample);
            effect.core().refinePresentationControls(effect.previous,effect.current,row,sample);
            tint[0]=(float)sample.colorR;tint[1]=(float)sample.colorG;tint[2]=(float)sample.colorB;tint[3]=(float)sample.opacity;
        }
    }
    /** Last sampled tint remains available for particles left behind by a completed phase. */
    float[] tint(String component){return tints.get(component);}
}
