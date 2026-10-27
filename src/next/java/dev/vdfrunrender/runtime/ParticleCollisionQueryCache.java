package dev.vdfrunrender.runtime;

import java.util.Arrays;
import java.util.List;
import net.minecraft.world.phys.AABB;

/** Per-pass broad phase. A cached cell contains every short particle sweep assigned to it. */
public final class ParticleCollisionQueryCache<T> {
    @FunctionalInterface public interface Query<T> { List<T> find(AABB bounds); }
    @FunctionalInterface public interface FillQuery<T> {
        void find(double minX,double minY,double minZ,double maxX,double maxY,double maxZ,List<T> destination);
    }
    private static final int CAPACITY=512;
    private static final double REUSABLE_CELL_MARGIN=8.0;
    private final int[] xs=new int[CAPACITY],ys=new int[CAPACITY],zs=new int[CAPACITY];
    private final int[] generations=new int[CAPACITY];
    private final Object[] candidates=new Object[CAPACITY];
    private final List<T> fallback=new java.util.ArrayList<>();
    private int generation=1,used;

    public void clear(){used=0;if(++generation==0){Arrays.fill(generations,0);generation=1;}}
    /** Reserve reusable mutable result lists before a hot query pass starts. */
    public void prepareReusableCandidates(int initialCapacity){
        if(initialCapacity<0)throw new IllegalArgumentException("initialCapacity must be nonnegative");
        for(int i=0;i<CAPACITY;i++)if(candidates[i]==null)candidates[i]=new java.util.ArrayList<T>(initialCapacity);
    }
    @SuppressWarnings("unchecked")
    public List<T> candidates(double sx,double sy,double sz,double ex,double ey,double ez,double radius,Query<T> query){
        int x=cell(sx),y=cell(sy),z=cell(sz);
        if(!Double.isFinite(radius)||radius<0||radius>1.25
                ||Math.abs(sx)>3.0e10||Math.abs(sy)>3.0e10||Math.abs(sz)>3.0e10
                ||cell(ex)!=x||cell(ey)!=y||cell(ez)!=z||used==CAPACITY)
            return query.find(new AABB(sx,sy,sz,ex,ey,ez).inflate(radius));
        int slot=(x*73428767^y*912931^z*19349663)&(CAPACITY-1);
        while(generations[slot]==generation){
            if(xs[slot]==x&&ys[slot]==y&&zs[slot]==z)return (List<T>)candidates[slot];
            slot=(slot+1)&(CAPACITY-1);
        }
        List<T> found=query.find(new AABB(x*16.0,y*16.0,z*16.0,(x+1)*16.0,(y+1)*16.0,(z+1)*16.0).inflate(1.25));
        xs[slot]=x;ys[slot]=y;zs[slot]=z;candidates[slot]=found;generations[slot]=generation;used++;
        return found;
    }

    /** Reuses each cell's list and broad-phase bounds while refreshing live entity candidates every pass. */
    @SuppressWarnings("unchecked")
    public List<T> candidatesInto(double sx,double sy,double sz,double ex,double ey,double ez,double radius,FillQuery<T> query){
        int x=cell(sx),y=cell(sy),z=cell(sz);
        if(!Double.isFinite(radius)||radius<0||radius>REUSABLE_CELL_MARGIN
                ||Math.abs(sx)>3.0e10||Math.abs(sy)>3.0e10||Math.abs(sz)>3.0e10
                ||cell(ex)!=x||cell(ey)!=y||cell(ez)!=z||used==CAPACITY){
            fallback.clear();
            query.find(Math.min(sx,ex)-radius,Math.min(sy,ey)-radius,Math.min(sz,ez)-radius,
                    Math.max(sx,ex)+radius,Math.max(sy,ey)+radius,Math.max(sz,ez)+radius,fallback);
            return fallback;
        }
        int slot=(x*73428767^y*912931^z*19349663)&(CAPACITY-1);
        while(generations[slot]==generation){
            if(xs[slot]==x&&ys[slot]==y&&zs[slot]==z)return (List<T>)candidates[slot];
            slot=(slot+1)&(CAPACITY-1);
        }
        List<T> found=(List<T>)candidates[slot];
        if(found==null){found=new java.util.ArrayList<>();candidates[slot]=found;}
        found.clear();
        query.find(x*16.0-REUSABLE_CELL_MARGIN,y*16.0-REUSABLE_CELL_MARGIN,z*16.0-REUSABLE_CELL_MARGIN,
                (x+1)*16.0+REUSABLE_CELL_MARGIN,(y+1)*16.0+REUSABLE_CELL_MARGIN,(z+1)*16.0+REUSABLE_CELL_MARGIN,found);
        xs[slot]=x;ys[slot]=y;zs[slot]=z;generations[slot]=generation;used++;
        return found;
    }
    private static int cell(double value){return (int)Math.floor(value/16.0);}
}
