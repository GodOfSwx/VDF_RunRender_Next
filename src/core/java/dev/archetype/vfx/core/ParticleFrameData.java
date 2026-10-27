package dev.archetype.vfx.core;

/** Shared particle identity, timing and spatial state. World coordinates retain double precision. */
public abstract class ParticleFrameData {
    public final String[] componentIds, particleTypes;
    public final long[] spawnIndices, phaseVisits;
    public final double[] age, lifetime, x, y, z, velocityX, velocityY, velocityZ;
    public final int[] flipbookFrame, flipbookNextFrame;
    public int count;
    public long droppedCount;
    public double effectTime;

    protected ParticleFrameData(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("Positive particle capacity required");
        componentIds=new String[capacity]; particleTypes=new String[capacity];
        spawnIndices=new long[capacity]; phaseVisits=new long[capacity];
        age=new double[capacity]; lifetime=new double[capacity];
        x=new double[capacity]; y=new double[capacity]; z=new double[capacity];
        velocityX=new double[capacity]; velocityY=new double[capacity]; velocityZ=new double[capacity];
        flipbookFrame=new int[capacity]; flipbookNextFrame=new int[capacity];
    }
    /** Writes one caller-owned output row without an intermediate particle snapshot. */
    public final void writeAppearance(int row,double normalized,double size,double opacity,double rotation,
                                      float red,float green,float blue,float alpha,double blend) {
        appearance(row,normalized,size,opacity,rotation,red,green,blue,alpha,blend);
    }
    abstract void appearance(int row,double normalized,double size,double opacity,double rotation,
                             float red,float green,float blue,float alpha,double blend);
    public abstract double normalizedAge(int row);
    public abstract double size(int row);
    public abstract double opacity(int row);
    public abstract double rotation(int row);
    public abstract double red(int row);
    public abstract double green(int row);
    public abstract double blue(int row);
    public abstract double alpha(int row);
    public abstract double flipbookBlend(int row);
}
