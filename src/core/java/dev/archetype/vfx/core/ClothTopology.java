package dev.archetype.vfx.core;
import java.util.Arrays;

/** Irreversible edge cuts split incident face fans; vertices are duplicated from a preallocated pool. */
public final class ClothTopology {
    public final int[] indices,edgeA,edgeB,faceA,faceB,faceEdges,original;
    public final boolean[] cut;
    private final int[] oldIndices,offsets,incident,queue;
    private final int[] restIndices;
    private final boolean[] visited,claimed;
    public final int baseNodes,capacity,edgeCount;
    private int nodeCount,version;
    public ClothTopology(int width,int height) {
        baseNodes=width*height;int triangles=(width-1)*(height-1)*2;
        capacity=triangles*3;indices=new int[capacity];oldIndices=new int[capacity];original=new int[capacity];
        int t=0;for(int y=0;y<height-1;y++)for(int x=0;x<width-1;x++){int a=y*width+x,b=a+1,c=a+width,d=c+1;indices[t++]=a;indices[t++]=b;indices[t++]=c;indices[t++]=b;indices[t++]=d;indices[t++]=c;}
        restIndices=indices.clone();
        offsets=new int[baseNodes+1];for(int v:indices)offsets[v+1]++;for(int i=1;i<offsets.length;i++)offsets[i]+=offsets[i-1];
        incident=new int[capacity];int[] cursor=offsets.clone();for(int i=0;i<indices.length;i++)incident[cursor[indices[i]]++]=i/3;
        edgeA=new int[capacity];edgeB=new int[capacity];faceA=new int[capacity];faceB=new int[capacity];faceEdges=new int[capacity];Arrays.fill(faceB,-1);
        var edges=new java.util.HashMap<Long,Integer>();int e=0;
        for(int i=0;i<triangles;i++)for(int j=0;j<3;j++) {
            int a=indices[i*3+j],b=indices[i*3+(j+1)%3];long key=((long)Math.min(a,b)<<32)|Math.max(a,b);
            Integer known=edges.get(key);if(known==null){edges.put(key,e);edgeA[e]=a;edgeB[e]=b;faceA[e]=i;faceEdges[i*3+j]=e++;}else{faceB[known]=i;faceEdges[i*3+j]=known;}
        }
        edgeCount=e;cut=new boolean[e];queue=new int[triangles];visited=new boolean[triangles];claimed=new boolean[capacity];reset();
    }
    public int nodeCount(){return nodeCount;}
    public int version(){return version;}
    public void reset(){System.arraycopy(restIndices,0,indices,0,indices.length);for(int i=0;i<baseNodes;i++)original[i]=i;Arrays.fill(cut,false);nodeCount=baseNodes;version++;}
    public boolean cutEdge(int edge){if(edge<0||edge>=edgeCount)throw new IllegalArgumentException("Cloth edge");if(cut[edge])return false;cut[edge]=true;return true;}
    public int stateSize(){return 1+indices.length+original.length+cut.length;}
    public int saveState(double[] out,int offset){out[offset++]=nodeCount;for(int v:indices)out[offset++]=v;for(int v:original)out[offset++]=v;for(boolean v:cut)out[offset++]=v?1:0;return offset;}
    public int restoreState(double[] in,int offset){
        int n=(int)in[offset++];if(n<baseNodes||n>capacity)throw new IllegalArgumentException("Cloth topology node count");nodeCount=n;
        for(int j=0;j<indices.length;j++){double v=in[offset++];if(v!=(int)v||v<0||v>=n)throw new IllegalArgumentException("Cloth triangle index");indices[j]=(int)v;}
        for(int j=0;j<original.length;j++){double v=in[offset++];if(v!=(int)v||v<0||v>=baseNodes)throw new IllegalArgumentException("Cloth original node");original[j]=(int)v;}
        for(int j=0;j<cut.length;j++){double v=in[offset++];if(v!=0&&v!=1)throw new IllegalArgumentException("Cloth cut flag");cut[j]=v==1;}
        version++;return offset;
    }
    /** Copies all physical/rest values of new nodes; masses are repartitioned over each original vertex's fans. */
    public void rebuild(double[] p,double[] previous,double[] velocity,double[] localX,double[] localY,double[] localZ,
            boolean[] pinned,double[] inverseMass,double baseInverseMass) {
        System.arraycopy(indices,0,oldIndices,0,indices.length);Arrays.fill(claimed,false);
        for(int v=0;v<baseNodes;v++) {
            for(int k=offsets[v];k<offsets[v+1];k++)visited[incident[k]]=false;
            int fans=0;
            for(int k=offsets[v];k<offsets[v+1];k++) {
                int seed=incident[k];if(visited[seed])continue;
                int corner=corner(seed,v),source=oldIndices[corner],destination=source;
                if(claimed[source]) {
                    if(nodeCount==capacity)throw new CoreException("CORE_TEAR_CAPACITY","cloth","Vertex pool exhausted");
                    destination=nodeCount++;original[destination]=v;
                    System.arraycopy(p,source*3,p,destination*3,3);System.arraycopy(previous,source*3,previous,destination*3,3);System.arraycopy(velocity,source*3,velocity,destination*3,3);
                    localX[destination]=localX[source];localY[destination]=localY[source];localZ[destination]=localZ[source];pinned[destination]=pinned[source];
                }
                claimed[destination]=true;fans++;
                int head=0,tail=0;queue[tail++]=seed;visited[seed]=true;
                while(head<tail) {
                    int face=queue[head++];indices[corner(face,v)]=destination;
                    for(int j=0;j<3;j++) {
                        int edge=faceEdges[face*3+j];if(cut[edge]||(edgeA[edge]!=v&&edgeB[edge]!=v))continue;
                        int next=faceA[edge]==face?faceB[edge]:faceA[edge];
                        if(next>=0&&!visited[next]){visited[next]=true;queue[tail++]=next;}
                    }
                }
            }
            for(int k=offsets[v];k<offsets[v+1];k++){int node=indices[corner(incident[k],v)];inverseMass[node]=pinned[node]?0:baseInverseMass*fans;}
        }
        version++;
    }
    private int corner(int face,int v){int o=face*3;for(int j=0;j<3;j++)if(original[oldIndices[o+j]]==v)return o+j;throw new IllegalStateException("Cloth fan incidence");}
}
