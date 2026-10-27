package dev.archetype.vfx.core;

/** Render output: double timing/space and float appearance, without an intermediate double snapshot. */
public final class ParticleRenderBuffer extends ParticleFrameData {
    public final float[] normalizedAge, size, opacity, rotationRadians, colorR, colorG, colorB, colorA, flipbookBlend;
    public ParticleRenderBuffer(int capacity) {
        super(capacity);
        normalizedAge=new float[capacity]; size=new float[capacity]; opacity=new float[capacity];
        rotationRadians=new float[capacity]; colorR=new float[capacity]; colorG=new float[capacity];
        colorB=new float[capacity]; colorA=new float[capacity]; flipbookBlend=new float[capacity];
    }
    @Override void appearance(int row,double normalized,double sizeValue,double opacityValue,double rotation,
                              float red,float green,float blue,float alpha,double blend) {
        normalizedAge[row]=(float)normalized; size[row]=(float)sizeValue; opacity[row]=(float)opacityValue;
        rotationRadians[row]=(float)rotation; colorR[row]=red; colorG[row]=green; colorB[row]=blue;
        colorA[row]=alpha; flipbookBlend[row]=(float)blend;
    }
    @Override public double normalizedAge(int row){return normalizedAge[row];}
    @Override public double size(int row){return size[row];}
    @Override public double opacity(int row){return opacity[row];}
    @Override public double rotation(int row){return rotationRadians[row];}
    @Override public double red(int row){return colorR[row];}
    @Override public double green(int row){return colorG[row];}
    @Override public double blue(int row){return colorB[row];}
    @Override public double alpha(int row){return colorA[row];}
    @Override public double flipbookBlend(int row){return flipbookBlend[row];}

    /** Explicit compatibility export, never used in the render loop. Visual values have float precision. */
    public void copyInto(CoreEffectInstance.ParticleFrameBuffer out) {
        if(out.age.length<count)throw new IllegalArgumentException("Insufficient particle capacity");
        out.count=count; out.droppedCount=droppedCount; out.effectTime=effectTime;
        System.arraycopy(componentIds,0,out.componentIds,0,count); System.arraycopy(particleTypes,0,out.particleTypes,0,count);
        System.arraycopy(spawnIndices,0,out.spawnIndices,0,count); System.arraycopy(phaseVisits,0,out.phaseVisits,0,count);
        System.arraycopy(age,0,out.age,0,count); System.arraycopy(lifetime,0,out.lifetime,0,count);
        System.arraycopy(x,0,out.x,0,count); System.arraycopy(y,0,out.y,0,count); System.arraycopy(z,0,out.z,0,count);
        System.arraycopy(velocityX,0,out.velocityX,0,count); System.arraycopy(velocityY,0,out.velocityY,0,count); System.arraycopy(velocityZ,0,out.velocityZ,0,count);
        System.arraycopy(flipbookFrame,0,out.flipbookFrame,0,count); System.arraycopy(flipbookNextFrame,0,out.flipbookNextFrame,0,count);
        for(int i=0;i<count;i++)out.appearance(i,normalizedAge[i],size[i],opacity[i],rotationRadians[i],colorR[i],colorG[i],colorB[i],colorA[i],flipbookBlend[i]);
    }
}
