package dev.archetype.vfx.core;

import java.util.Arrays;

/** Immutable local control points for allocating snapshots. Buffered callers use flat arrays. */
public final class SplineControlValues {
    public static final SplineControlValues EMPTY=new SplineControlValues(new double[0],0,0);
    private final double[] xyz;
    public SplineControlValues(double[] source,int offset,int count) {
        if(count!=0)SplineControlPoints.validate(source,offset,count);
        xyz=Arrays.copyOfRange(source,offset,offset+count*3);
    }
    public int count(){return xyz.length/3;}
    public Model.Vec3 get(int point){int o=point*3;return new Model.Vec3(xyz[o],xyz[o+1],xyz[o+2]);}
    public void copyInto(double[] target){System.arraycopy(xyz,0,target,0,xyz.length);}
    @Override public boolean equals(Object other){return other instanceof SplineControlValues p&&Arrays.equals(xyz,p.xyz);}
    @Override public int hashCode(){return Arrays.hashCode(xyz);}
}
