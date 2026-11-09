package dev.archetype.vfx.core;

import java.util.Arrays;

/** Immutable transported frames and normalized cross-sections, before material twist and dimensions. */
public final class SplineMeshTemplate {
    private final int rings,sides,sideVertices;
    private final double[] frames,sections;
    private final float[] uv;
    private final int[] nodes;
    private final double sampledLength;
    private final double[] parameters;
    private final double[] fixedControlPoints;
    private final double startExtentX,startExtentY,endExtentX,endExtentY;
    private final boolean surfaceTexture;
    private final SplineSectionMorphPlan morph;
    private final double[] morphFactors;
    public SplineMeshTemplate(int rings,int sides,double[] frames,double[] sections,int[] nodes,float[] uv) {
        this(rings,sides,frames,sections,nodes,uv,null);
    }
    public SplineMeshTemplate(int rings,int sides,double[] frames,double[] sections,int[] nodes,float[] uv,double[] parameters) {
        this(rings,sides,frames,sections,nodes,uv,parameters,false);
    }
    public SplineMeshTemplate(int rings,int sides,double[] frames,double[] sections,int[] nodes,float[] uv,double[] parameters,boolean surfaceTexture) {
        this(rings,sides,frames,sections,nodes,uv,parameters,surfaceTexture,null);
    }
    /** Optional immutable control points retain the static centerline contract of an adaptive plan. */
    public SplineMeshTemplate(int rings,int sides,double[] frames,double[] sections,int[] nodes,float[] uv,double[] parameters,boolean surfaceTexture,double[] fixedControlPoints) {
        this(rings,sides,frames,sections,nodes,uv,parameters,surfaceTexture,fixedControlPoints,null,null);
    }
    public SplineMeshTemplate(int rings,int sides,double[] frames,double[] sections,int[] nodes,float[] uv,double[] parameters,boolean surfaceTexture,double[] fixedControlPoints,SplineSectionMorphPlan morph,double[] morphFactors) {
        if(morph!=null && (morph.sides()!=sides || morphFactors==null || morphFactors.length!=sections.length))
            throw new IllegalArgumentException("Morph layout mismatch");
        if(morphFactors!=null)for(double v:morphFactors)if(!Double.isFinite(v))throw new IllegalArgumentException("Invalid morph factor");
        this.morph=morph;this.morphFactors=morphFactors==null?null:morphFactors.clone();
        if(rings<2 || sides<3 || frames.length!=rings*12 || sections.length!=rings*sides*2
                || uv.length!=nodes.length*2 || (nodes.length!=(rings-1)*sides*4
                && nodes.length!=(rings-1)*sides*4+sides*8))
            throw new IllegalArgumentException("Invalid spline template layout");
        if(parameters!=null) {
            if(parameters.length!=rings||parameters[0]!=0||parameters[rings-1]!=1)throw new IllegalArgumentException("Invalid spline parameters");
            for(int i=1;i<rings;i++)if(!Double.isFinite(parameters[i])||parameters[i]<=parameters[i-1])throw new IllegalArgumentException("Invalid spline parameter order");
        }
        this.parameters=parameters==null?null:parameters.clone();
        if(fixedControlPoints!=null){
            if(parameters==null || fixedControlPoints.length%3!=0)throw new IllegalArgumentException("Adaptive point metadata requires a sampling plan");
            SplineControlPoints.validate(fixedControlPoints,0,fixedControlPoints.length/3);
        }
        this.fixedControlPoints=fixedControlPoints==null?null:fixedControlPoints.clone();
        this.surfaceTexture=surfaceTexture;
        for(double v:frames)if(!Double.isFinite(v))throw new IllegalArgumentException("Non-finite frame");
        for(double v:sections)if(!Double.isFinite(v))throw new IllegalArgumentException("Non-finite section");
        for(int node:nodes)if(node<0 || node>=rings*sides+2)throw new IllegalArgumentException("Invalid node");
        for(float v:uv)if(!Float.isFinite(v))throw new IllegalArgumentException("Non-finite UV");
        int cursor=0;
        for(int ring=0;ring<rings-1;ring++)for(int side=0;side<sides;side++) {
            int next=(side+1)%sides;
            if(nodes[cursor++]!=ring*sides+side || nodes[cursor++]!=ring*sides+next
                    ||nodes[cursor++]!=(ring+1)*sides+next ||nodes[cursor++]!=(ring+1)*sides+side)
                throw new IllegalArgumentException("Invalid spline side winding");
        }
        if(cursor<nodes.length)for(int end=0;end<2;end++)for(int side=0;side<sides;side++) {
            int ring=end==0?0:rings-1,next=(side+1)%sides,a=end==0?next:side,b=end==0?side:next;
            if(nodes[cursor++]!=rings*sides+end ||nodes[cursor++]!=ring*sides+a
                    ||nodes[cursor++]!=ring*sides+b ||nodes[cursor++]!=ring*sides+b)
                throw new IllegalArgumentException("Invalid spline cap winding");
        }
        this.rings=rings;this.sides=sides;this.frames=frames.clone();this.sections=sections.clone();
        this.nodes=nodes.clone();this.uv=uv.clone();sideVertices=(rings-1)*sides*4;
        double sx=0,sy=0,ex=0,ey=0;
        for(int side=0;side<sides;side++){
            sx=Math.max(sx,Math.abs(this.sections[side*2]));
            sy=Math.max(sy,Math.abs(this.sections[side*2+1]));
            int q=((rings-1)*sides+side)*2;
            ex=Math.max(ex,Math.abs(this.sections[q]));
            ey=Math.max(ey,Math.abs(this.sections[q+1]));
        }
        startExtentX=sx>0?sx:.5;startExtentY=sy>0?sy:.5;
        endExtentX=ex>0?ex:.5;endExtentY=ey>0?ey:.5;
        double length=0;
        for(int ring=1;ring<rings;ring++) {
            int f=ring*12;
            length+=Math.hypot(Math.hypot(frames[f]-frames[f-12],frames[f+1]-frames[f-11]),frames[f+2]-frames[f-10]);
        }
        if(!(length>0) || !Double.isFinite(length))throw new IllegalArgumentException("Invalid spline centerline length");
        sampledLength=length;
    }
    public int vertexCount() { return nodes.length; }
    public int nodeCount() { return rings*sides+2; }
    public int ringCount(){return rings;}
    public boolean hasMorph(){return morph!=null;}
    public int morphScratchSize(){return morph==null?0:sides*2;}
    /** -1 for body vertices, 0/1 for start/end caps; independent of planar cap UV. */
    public int capEndAt(int vertex){
        if(vertex<0 || vertex>=vertexCount())throw new IndexOutOfBoundsException(vertex);
        return vertex<sideVertices?-1:(vertex-sideVertices)/((nodes.length-sideVertices)/2);
    }
    public double sampledLength(){return sampledLength;}
    public boolean surfaceTexture(){return surfaceTexture;}
    public int surfaceUvScratchSize(){return surfaceTexture?rings:0;}
    public SplineFrameBuffer createFrameBuffer(){return new SplineFrameBuffer(rings,frames,parameters,fixedControlPoints);}
    /** Original centerline wave V, independent of remapped texture V; caps keep their planar coordinate. */
    public void copyWaveCoordinatesInto(float[] out,SplineFrameBuffer dynamicFrames){
        if(out.length<vertexCount() || dynamicFrames!=null && dynamicFrames.ringCount()!=rings)
            throw new IllegalArgumentException("Wave coordinate layout mismatch");
        for(int v=0;v<vertexCount();v++)
            out[v]=dynamicFrames!=null && v<sideVertices?(float)dynamicFrames.longitudinalUv[nodes[v]/sides]:uv[v*2+1];
    }
    public float waveCoordinateAt(int vertex,SplineFrameBuffer dynamicFrames){
        if(vertex<0 || vertex>=vertexCount() || dynamicFrames!=null && dynamicFrames.ringCount()!=rings)
            throw new IllegalArgumentException("Wave coordinate layout mismatch");
        return dynamicFrames!=null && vertex<sideVertices?(float)dynamicFrames.longitudinalUv[nodes[vertex]/sides]:uv[vertex*2+1];
    }
    /**
     * Writes normalized PNG texture UVs into slots 6/7 only; legacy {@code uv}, deform and wave exports stay unchanged.
     * Side U wraps within each ring (the last side maps to U=1, not 0), centerline V follows the prepared frame
     * buffer's longitudinal coordinate (or the authored legacy V when {@code dynamicFrames} is null), and cap
     * vertices use a planar half-UV normalized by the static endpoint section extents. This is neither metric
     * surface UV, repeat/tiling nor scroll.
     */
    public void writeNormalizedTextureUvsInto(float[] interleaved,SplineFrameBuffer dynamicFrames) {
        if(morph!=null)throw new IllegalArgumentException("Normalized texture UVs do not support section morph");
        if(interleaved==null || interleaved.length<vertexCount()*8)
            throw new IllegalArgumentException("Insufficient normalized UV destination");
        if(dynamicFrames!=null && dynamicFrames.ringCount()!=rings)
            throw new IllegalArgumentException("Spline frame layout mismatch");
        for(int v=0;v<vertexCount();v++) {
            int node=nodes[v],o=v*8;
            if(v>=sideVertices) {
                int capVertices=(nodes.length-sideVertices)/2;
                boolean end=(v-sideVertices)>=capVertices;
                double cx=end?endExtentX:startExtentX,cy=end?endExtentY:startExtentY;
                if(node>=rings*sides){interleaved[o+6]=.5f;interleaved[o+7]=.5f;}
                else {
                    interleaved[o+6]=(float)(.5+.5*(sections[node*2]/cx));
                    interleaved[o+7]=(float)(.5-.5*(sections[node*2+1]/cy));
                }
            } else {
                int side=(v/4)%sides;
                int corner=v&3;
                interleaved[o+6]=(float)((side+(corner==1||corner==2?1:0))/(double)sides);
                interleaved[o+7]=(float)(dynamicFrames!=null?dynamicFrames.longitudinalUv[node/sides]:uv[v*2+1]);
            }
        }
    }
    /** Array payload retained by this template, for cache budgeting. Excludes object headers. */
    public long retainedBytes() {
        return (long)(frames.length+sections.length+(parameters==null?0:parameters.length)+(fixedControlPoints==null?0:fixedControlPoints.length)+(morphFactors==null?0:morphFactors.length))*Double.BYTES+(long)uv.length*Float.BYTES+(long)nodes.length*Integer.BYTES+(morph==null?0:morph.retainedBytes());
    }
    /** Caller owns the scratch arrays and output; no allocation or shared mutable state. */
    public void deformInto(double width,double depth,double twistDegrees,double[] positions,double[] normals,float[] out) {
        deformInto(width,depth,twistDegrees,positions,normals,out,null);
    }
    public void deformInto(double width,double depth,double twistDegrees,double[] positions,double[] normals,float[] out,SplineFrameBuffer dynamicFrames) {
        deformInto(width,depth,twistDegrees,positions,normals,out,dynamicFrames,null);
    }
    public void deformInto(double width,double depth,double twistDegrees,double[] positions,double[] normals,float[] out,SplineFrameBuffer dynamicFrames,double[] surfaceUv) {
        deformInto(width,depth,twistDegrees,positions,normals,out,dynamicFrames,surfaceUv,0,null);
    }
    public void deformInto(double width,double depth,double twistDegrees,double[] positions,double[] normals,float[] out,SplineFrameBuffer dynamicFrames,double[] surfaceUv,double morphProgress,double[] morphScratch) {
        if(morph!=null) {
            if(morphScratch==null || morphScratch==positions || morphScratch==normals || morphScratch==surfaceUv)throw new IllegalArgumentException("Independent morph scratch required");
            morph.sampleInto(morphProgress,morphScratch);
        }
        double[] frames=dynamicFrames==null?this.frames:dynamicFrames.frames;
        if(frames.length!=this.frames.length)throw new IllegalArgumentException("Spline frame layout mismatch");
        if(!Double.isFinite(width)||width<=0||width>100||!Double.isFinite(depth)||depth<=0||depth>100
                ||!Double.isFinite(twistDegrees)||Math.abs(twistDegrees)>720)
            throw new IllegalArgumentException("Invalid spline dimensions/twist");
        if(positions==normals || positions.length<nodeCount()*3 || normals.length<nodeCount()*3 || out.length<vertexCount()*8)
            throw new IllegalArgumentException("Insufficient spline buffers");
        if(surfaceTexture && (surfaceUv==null || surfaceUv.length<rings || surfaceUv==positions || surfaceUv==normals))
            throw new IllegalArgumentException("Independent surface UV scratch required");
        Arrays.fill(normals,0,nodeCount()*3,0);
        for(int ring=0;ring<rings;ring++) {
            int f=ring*12;
            double angle=Math.toRadians(parameters==null?twistDegrees*ring/(rings-1.):twistDegrees*parameters[ring]),c=Math.cos(angle),s=Math.sin(angle);
            for(int side=0;side<sides;side++) {
                int node=ring*sides+side,p=node*3,q=node*2;
                double x=(morph==null?sections[q]:morphScratch[side*2]*morphFactors[q])*width;
                double y=(morph==null?sections[q+1]:morphScratch[side*2+1]*morphFactors[q+1])*depth;
                double rx=c*x-s*y,ry=s*x+c*y;
                for(int a=0;a<3;a++) positions[p+a]=frames[f+a]+frames[f+3+a]*rx+frames[f+6+a]*ry;
            }
        }
        for(int end=0;end<2;end++)for(int a=0;a<3;a++)
            positions[(rings*sides+end)*3+a]=frames[(end==0?0:rings-1)*12+a];
        if(surfaceTexture){
            double length=dynamicFrames==null?sampledLength:dynamicFrames.sampledLength();
            double distance=0;surfaceUv[0]=0;
            for(int ring=1;ring<rings;ring++){
                double interval=0;
                for(int side=0;side<sides;side++){
                    int node=ring*sides+side,p=node*3,previous=p-sides*3;
                    interval+=Math.hypot(Math.hypot(positions[p]-positions[previous],positions[p+1]-positions[previous+1]),positions[p+2]-positions[previous+2]);
                }
                // A common ring coordinate preserves phase around the section.
                // Its increment measures the mean sampled surface-meridian stretch.
                distance+=interval/sides;surfaceUv[ring]=distance/length;
            }
        }
        // Sum both triangle area vectors per quad, then weight all four corners equally.
        // This avoids a diagonal-dependent shading bias when longitudinal spans differ.
        for(int v=0;v<sideVertices;v+=4) {
            addQuad(nodes[v],nodes[v+1],nodes[v+2],nodes[v+3],positions,normals);
        }
        for(int node=0;node<rings*sides;node++) {
            int p=node*3;
            double length=Math.hypot(Math.hypot(normals[p],normals[p+1]),normals[p+2]);
            if(length>0 && Double.isFinite(length))for(int a=0;a<3;a++)normals[p+a]/=length;
            else { // A pointed/tapered endpoint can have zero-area neighbors.
                int f=(node/sides)*12;
                for(int a=0;a<3;a++)normals[p+a]=frames[f+3+a];
            }
        }
        for(int v=0;v<nodes.length;v++) {
            int node=nodes[v],p=node*3,o=v*8;
            boolean cap=v>=sideVertices;
            int end=cap && v>=sideVertices+(nodes.length-sideVertices)/2 ? rings-1 : 0;
            for(int a=0;a<3;a++) {
                out[o+a]=(float)positions[p+a];
                out[o+3+a]=(float)(cap ? frames[end*12+9+a]*(end==0?-1:1) : normals[p+a]);
            }
            out[o+6]=uv[v*2];out[o+7]=(float)(surfaceTexture&&!cap?surfaceUv[node/sides]:dynamicFrames!=null&&!cap?dynamicFrames.longitudinalUv[node/sides]:uv[v*2+1]);
        }
    }
    static void addQuad(int a,int b,int c,int d,double[] p,double[] n) {
        int i=a*3,j=b*3,k=c*3,l=d*3;
        double ax=p[j]-p[i],ay=p[j+1]-p[i+1],az=p[j+2]-p[i+2];
        double bx=p[k]-p[i],by=p[k+1]-p[i+1],bz=p[k+2]-p[i+2];
        double cx=p[l]-p[i],cy=p[l+1]-p[i+1],cz=p[l+2]-p[i+2];
        double nx=ay*bz-az*by+by*cz-bz*cy,ny=az*bx-ax*bz+bz*cx-bx*cz,nz=ax*by-ay*bx+bx*cy-by*cx;
        n[i]+=nx;n[i+1]+=ny;n[i+2]+=nz;n[j]+=nx;n[j+1]+=ny;n[j+2]+=nz;
        n[k]+=nx;n[k+1]+=ny;n[k+2]+=nz;n[l]+=nx;n[l+1]+=ny;n[l+2]+=nz;
    }
}
