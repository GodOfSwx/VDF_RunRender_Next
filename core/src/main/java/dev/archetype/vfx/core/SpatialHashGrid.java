package dev.archetype.vfx.core;

import java.util.Arrays;

/** Reusable, allocation-free neighbor grid. Hash collisions retain exact cell coordinates. */
public final class SpatialHashGrid {
    private final int[] heads,next,x,y,z;
    private final int mask;
    public SpatialHashGrid(int capacity) {
        if(capacity<1||capacity>65536)throw new IllegalArgumentException("Grid capacity");
        int buckets=1;while(buckets<capacity*2)buckets<<=1;
        heads=new int[buckets];mask=buckets-1;next=new int[capacity];x=new int[capacity];y=new int[capacity];z=new int[capacity];
    }
    public void rebuild(int count,float[] px,float[] py,float[] pz,double cellSize) {
        if(count<0||count>next.length||!Double.isFinite(cellSize)||cellSize<=0)throw new IllegalArgumentException("Grid shape");
        Arrays.fill(heads,-1);
        for(int i=0;i<count;i++) {
            x[i]=(int)Math.floor(px[i]/cellSize);y[i]=(int)Math.floor(py[i]/cellSize);z[i]=(int)Math.floor(pz[i]/cellSize);
            int bucket=hash(x[i],y[i],z[i]);next[i]=heads[bucket];heads[bucket]=i;
        }
    }
    public int head(int cx,int cy,int cz){return heads[hash(cx,cy,cz)];}
    public int next(int i){return next[i];}
    public int capacity(){return next.length;}
    public int x(int i){return x[i];}public int y(int i){return y[i];}public int z(int i){return z[i];}
    public boolean matches(int i,int cx,int cy,int cz){return x[i]==cx&&y[i]==cy&&z[i]==cz;}
    private int hash(int cx,int cy,int cz){return (cx*73856093^cy*19349663^cz*83492791)&mask;}
}
