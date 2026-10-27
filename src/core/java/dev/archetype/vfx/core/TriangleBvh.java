package dev.archetype.vfx.core;

import java.util.Arrays;

/** Fixed-capacity triangle BVH. Build/refit/query reuse arrays; each instance has one query cursor. */
public final class TriangleBvh {
    private final int[] order,left,right,start,end,stack;
    private final double[] bounds;
    private double[] positions;
    private int[] triangles;
    private boolean boxes;
    private int count,nodes,top;
    private double qx0,qy0,qz0,qx1,qy1,qz1;
    public TriangleBvh(int capacity) {
        if(capacity<1||capacity>100000)throw new IllegalArgumentException("BVH triangle capacity");
        order=new int[capacity];int n=capacity*2;left=new int[n];right=new int[n];start=new int[n];end=new int[n];stack=new int[n];bounds=new double[n*6];
    }
    public void rebuild(double[] p,int[] indices,int triangleCount) {
        if(triangleCount<0||triangleCount>order.length||indices.length<triangleCount*3)throw new IllegalArgumentException("BVH layout");
        positions=p;triangles=indices;boxes=false;count=triangleCount;nodes=0;
        for(int i=0;i<count;i++)order[i]=i;
        if(count>0)build(0,count);top=0;
    }
    /** The same hierarchy can index minXYZ/maxXYZ box rows without proxy triangles. */
    public void rebuildBounds(double[] minMax,int boxCount){
        if(boxCount<0||boxCount>order.length||minMax.length<boxCount*6)throw new IllegalArgumentException("BVH box layout");
        positions=minMax;triangles=null;boxes=true;count=boxCount;nodes=0;for(int i=0;i<count;i++)order[i]=i;if(count>0)build(0,count);top=0;
    }
    private int build(int lo,int hi) {
        int node=nodes++;start[node]=lo;end[node]=hi;left[node]=right[node]=-1;measure(node);
        if(hi-lo>4) {
            int o=node*6,axis=bounds[o+3]-bounds[o]>bounds[o+4]-bounds[o+1]?0:1;
            if(bounds[o+5]-bounds[o+2]>bounds[o+3+axis]-bounds[o+axis])axis=2;
            sort(lo,hi-1,axis);int mid=(lo+hi)>>>1;
            left[node]=build(lo,mid);right[node]=build(mid,hi);
        }
        return node;
    }
    private double center(int triangle,int axis) {if(boxes)return positions[triangle*6+axis]+positions[triangle*6+axis+3];int o=triangle*3;return positions[triangles[o]*3+axis]+positions[triangles[o+1]*3+axis]+positions[triangles[o+2]*3+axis];}
    private void sort(int lo,int hi,int axis) {
        int i=lo,j=hi;double pivot=center(order[(lo+hi)>>>1],axis);
        while(i<=j){while(center(order[i],axis)<pivot)i++;while(center(order[j],axis)>pivot)j--;if(i<=j){int t=order[i];order[i++]=order[j];order[j--]=t;}}
        if(lo<j)sort(lo,j,axis);if(i<hi)sort(i,hi,axis);
    }
    private void measure(int node) {
        int o=node*6;Arrays.fill(bounds,o,o+3,Double.POSITIVE_INFINITY);Arrays.fill(bounds,o+3,o+6,Double.NEGATIVE_INFINITY);
        if(boxes){for(int i=start[node];i<end[node];i++){int b=order[i]*6;for(int a=0;a<3;a++){bounds[o+a]=Math.min(bounds[o+a],positions[b+a]);bounds[o+3+a]=Math.max(bounds[o+3+a],positions[b+3+a]);}}return;}
        for(int i=start[node];i<end[node];i++)for(int v=0;v<3;v++) {
            int p=triangles[order[i]*3+v]*3;
            for(int a=0;a<3;a++){bounds[o+a]=Math.min(bounds[o+a],positions[p+a]);bounds[o+3+a]=Math.max(bounds[o+3+a],positions[p+a]);}
        }
    }
    public void refit() {
        for(int node=nodes-1;node>=0;node--) {
            if(left[node]<0)measure(node);
            else for(int a=0;a<3;a++) {bounds[node*6+a]=Math.min(bounds[left[node]*6+a],bounds[right[node]*6+a]);bounds[node*6+3+a]=Math.max(bounds[left[node]*6+3+a],bounds[right[node]*6+3+a]);}
        }
    }
    public void query(double minX,double minY,double minZ,double maxX,double maxY,double maxZ) {
        qx0=minX;qy0=minY;qz0=minZ;qx1=maxX;qy1=maxY;qz1=maxZ;top=0;if(count>0)stack[top++]=0;
    }
    /** Returns a leaf's candidate triangle IDs through caller-owned output, or zero at end. */
    public int nextLeaf(int[] output) {
        while(top>0) {
            int node=stack[--top],o=node*6;
            if(bounds[o]>qx1||bounds[o+1]>qy1||bounds[o+2]>qz1||bounds[o+3]<qx0||bounds[o+4]<qy0||bounds[o+5]<qz0)continue;
            if(left[node]>=0){stack[top++]=right[node];stack[top++]=left[node];}
            else {int n=end[node]-start[node];if(output.length<n)throw new IllegalArgumentException("BVH query scratch needs four entries");System.arraycopy(order,start[node],output,0,n);return n;}
        }
        return 0;
    }
}
