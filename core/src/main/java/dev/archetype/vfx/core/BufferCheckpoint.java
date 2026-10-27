package dev.archetype.vfx.core;

import java.lang.reflect.*;
import java.util.*;

/** Immutable copies of public snapshot/SoA arrays. Reflection runs only at checkpoint boundaries. */
public final class BufferCheckpoint {
    private final Class<?> type;
    private final Map<Field,Object> values=new LinkedHashMap<>();
    private long bytes;
    private BufferCheckpoint(Object source){
        if(!(source instanceof GpuParticleBuffer||source instanceof CoreEffectInstance.FrameBuffer||source instanceof ParticleFrameData||source instanceof CoreEffectInstance.ParticleTrailBuffer||source instanceof CoreEffectInstance.ParticleEventBuffer))throw new IllegalArgumentException("Unsupported snapshot buffer");
        type=source.getClass();try{for(Field f:type.getFields()){if(Modifier.isStatic(f.getModifiers()))continue;Object v=f.get(source);if(f.getType().isArray()){int length=Array.getLength(v);Object copy=Array.newInstance(f.getType().getComponentType(),length);System.arraycopy(v,0,copy,0,length);values.put(f,copy);bytes+=(long)length*(f.getType().getComponentType()==float.class||f.getType().getComponentType()==int.class?4:8);}else{values.put(f,v);bytes+=8;}}}catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
    }
    public static BufferCheckpoint capture(Object buffer){return new BufferCheckpoint(buffer);}
    public long estimatedBytes(){return bytes;}
    public void restoreInto(Object target){
        if(target.getClass()!=type)throw new IllegalArgumentException("Snapshot buffer type mismatch");
        try{
            for(var e:values.entrySet()){var f=e.getKey();if(f.getType().isArray()){if(Array.getLength(f.get(target))!=Array.getLength(e.getValue()))throw new IllegalArgumentException("Snapshot capacity mismatch");}else if(Modifier.isFinal(f.getModifiers())&&!Objects.equals(f.get(target),e.getValue()))throw new IllegalArgumentException("Snapshot layout mismatch");}
            for(var e:values.entrySet()){var f=e.getKey();if(f.getType().isArray())System.arraycopy(e.getValue(),0,f.get(target),0,Array.getLength(e.getValue()));else if(!Modifier.isFinal(f.getModifiers()))f.set(target,e.getValue());}
        }catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
    }
}
