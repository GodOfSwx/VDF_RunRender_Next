package dev.vdfrunrender.render;
import java.util.*;
import dev.archetype.vfx.core.Model.*;
/** Shared immutable unit meshes, built once per topology. Vertices are XYZW-free XYZ quads. */
public final class BasicMeshes {
    public static final float[] BILLBOARD={-.5f,-.5f,0,.5f,-.5f,0,.5f,.5f,0,-.5f,.5f,0};
    public static final float[] CUBE={
        -.5f,-.5f,-.5f,.5f,-.5f,-.5f,.5f,.5f,-.5f,-.5f,.5f,-.5f,
        -.5f,-.5f,.5f,-.5f,.5f,.5f,.5f,.5f,.5f,.5f,-.5f,.5f,
        -.5f,-.5f,-.5f,-.5f,.5f,-.5f,-.5f,.5f,.5f,-.5f,-.5f,.5f,
        .5f,-.5f,-.5f,.5f,-.5f,.5f,.5f,.5f,.5f,.5f,.5f,-.5f,
        -.5f,.5f,-.5f,.5f,.5f,-.5f,.5f,.5f,.5f,-.5f,.5f,.5f,
        -.5f,-.5f,-.5f,-.5f,-.5f,.5f,.5f,-.5f,.5f,.5f,-.5f,-.5f};
    private static final Map<Integer,float[]> SPHERES=new HashMap<>();
    private static final float[][] CONES=new float[129][];
    // Definitions own the cache keys; removed resources can release their meshes.
    private static final Map<DirectionalHullGeometry,Map<Integer,float[]>> HULLS=new WeakHashMap<>();
    private static final float[] PYRAMID=buildPyramid();
    private BasicMeshes(){}

    /** Unit square-based pyramid: base 1×1 at y=-0.5, apex at y=+0.5; 4 side quads + 1 base quad. */
    public static float[] pyramid(){return PYRAMID;}
    private static float[] buildPyramid(){
        float[] p=new float[5*12];int at=0;
        // Base quad (bottom face, wound so its outward normal points down)
        at=quad(p,at, -.5f,-.5f,-.5f,  .5f,-.5f,-.5f,  .5f,-.5f, .5f,  -.5f,-.5f, .5f);
        // Four side quads; each base edge to apex. Repeated apex forms triangles as degenerate quads.
        at=quad(p,at, -.5f,-.5f, .5f,  .5f,-.5f, .5f,  0, .5f, 0,  0, .5f, 0);
        at=quad(p,at,  .5f,-.5f, .5f,  .5f,-.5f,-.5f,  0, .5f, 0,  0, .5f, 0);
        at=quad(p,at,  .5f,-.5f,-.5f,  -.5f,-.5f,-.5f,  0, .5f, 0,  0, .5f, 0);
        at=quad(p,at,  -.5f,-.5f,-.5f,  -.5f,-.5f, .5f,  0, .5f, 0,  0, .5f, 0);
        return p;
    }
    private static int quad(float[] p,int at,float ax,float ay,float az,float bx,float by,float bz,float cx,float cy,float cz,float dx,float dy,float dz){
        p[at++]=ax;p[at++]=ay;p[at++]=az;p[at++]=bx;p[at++]=by;p[at++]=bz;
        p[at++]=cx;p[at++]=cy;p[at++]=cz;p[at++]=dx;p[at++]=dy;p[at++]=dz;return at;
    }

    /** Unit cone (radius 1, y −0.5→+0.5) in local space; mantle fan-quads + base fan-quads.
     *  Unit radius is 1 so the backend multiplies geomParam0 (authored radius) exactly once. */
    public static float[] cone(int facets){
        if(facets<3||facets>128)throw new IllegalArgumentException("Cone facets must be in [3,128]");
        var mesh=CONES[facets];
        if(mesh==null){mesh=buildCone(facets);CONES[facets]=mesh;}
        return mesh;
    }
    private static float[] buildCone(int facets){
        float[] p=new float[facets*2*12];int at=0;
        for(int slice=0;slice<facets;slice++){
            double a=2*Math.PI*slice/facets,b=2*Math.PI*((slice+1)%facets)/facets;
            double ax=Math.cos(a),az=Math.sin(a),bx=Math.cos(b),bz=Math.sin(b);
            // Mantle: reverse the base edge so its outward normal points away from the axis.
            at=quad(p,at,(float)bx,-.5f,(float)bz,(float)ax,-.5f,(float)az, 0,.5f,0, 0,.5f,0);
            // Base fan is wound for the outward -Y normal.
            at=quad(p,at, 0,-.5f,0, (float)ax,-.5f,(float)az, (float)bx,-.5f,(float)bz, (float)bx,-.5f,(float)bz);
        }
        return p;
    }

    /** Compatibility builder for tests/tools; the backend uses its bounded cache and sample. */
    public static float[] annulus(AnnulusGeometry geometry,int segments){
        return materialize(geometry,segments,geometry.innerRadius(),geometry.outerRadius());
    }

    /** Compatibility builder for tests/tools; dimensions are taken from the geometry record. */
    public static float[] arcBlade(ArcBladeGeometry geometry){
        return materialize(geometry,0,geometry.centerlineRadius(),geometry.width());
    }

    /** Compatibility builder for tests/tools; dimensions are taken from the geometry record. */
    public static float[] ringShell(RingShellGeometry geometry){
        return materialize(geometry,0,geometry.centerlineRadius(),geometry.width());
    }

    private static float[] materialize(GeometrySpec geometry,int detail,double first,double second){
        int vertices=ParametricBasicMesh.vertexCount(geometry,detail);
        float[] positions=new float[Math.multiplyExact(vertices,3)];
        double[] point=new double[3];
        for(int vertex=0;vertex<vertices;vertex++){
            ParametricBasicMesh.positionInto(geometry,detail,vertex,first,second,point);
            int offset=vertex*3;
            positions[offset]=(float)point[0];
            positions[offset+1]=(float)point[1];
            positions[offset+2]=(float)point[2];
        }
        return positions;
    }
    public static float[] sphere(int requested){return SPHERES.computeIfAbsent(requested,BasicMeshes::buildSphere);}
    /** Axis is local +Z; radial XY and unit length are scaled from Core presentation values. */
    public static float[] directionalHull(DirectionalHullGeometry geometry) {
        return directionalHull(geometry,geometry.facets());
    }
    public static float[] directionalHull(DirectionalHullGeometry geometry,int facets) {
        var details=HULLS.get(geometry);
        if(details==null){details=new HashMap<>();HULLS.put(geometry,details);}
        var mesh=details.get(facets);
        if(mesh==null){mesh=buildDirectionalHull(geometry,facets);details.put(facets,mesh);}
        return mesh;
    }
    private static float[] buildDirectionalHull(DirectionalHullGeometry geometry,int facets) {
        var profile=geometry.profile();
        float[] points=new float[(profile.size()-1+2)*facets*12];int at=0;
        double pivot=geometry.pivot()==GeometryPivot.CENTER?.5:0;
        for(int ring=0;ring<profile.size()-1;ring++) {
            var start=profile.get(ring);var end=profile.get(ring+1);
            for(int slice=0;slice<facets;slice++) {
                double a=2*Math.PI*slice/facets,b=2*Math.PI*((slice+1)%facets)/facets;
                at=hullVertex(points,at,start.value(),a,start.time()-pivot);
                at=hullVertex(points,at,start.value(),b,start.time()-pivot);
                at=hullVertex(points,at,end.value(),b,end.time()-pivot);
                at=hullVertex(points,at,end.value(),a,end.time()-pivot);
            }
        }
        // Triangle fans encoded as quads with the last vertex repeated, for the shared QUADS pass.
        for(int cap=0;cap<2;cap++) {
            var key=profile.get(cap==0?0:profile.size()-1);double z=key.time()-pivot;
            for(int slice=0;slice<facets;slice++) {
                double a=2*Math.PI*slice/facets,b=2*Math.PI*((slice+1)%facets)/facets;
                at=hullVertex(points,at,0,0,z);
                at=hullVertex(points,at,key.value(),cap==0?b:a,z);
                at=hullVertex(points,at,key.value(),cap==0?a:b,z);
                at=hullVertex(points,at,key.value(),cap==0?a:b,z);
            }
        }
        return points;
    }
    private static int hullVertex(float[] points,int at,double radius,double angle,double z) {
        points[at++]=(float)(radius*Math.cos(angle));points[at++]=(float)(radius*Math.sin(angle));points[at++]=(float)z;return at;
    }
    private static float[] buildSphere(int facets){int rings=Math.max(3,facets/2);float[] points=new float[facets*rings*12];int at=0;
        for(int ring=0;ring<rings;ring++)for(int slice=0;slice<facets;slice++)for(int corner=0;corner<4;corner++){
            double latitude=Math.PI*(ring+(corner>=2?1:0))/rings;double longitude=2*Math.PI*(slice+(corner==1||corner==2?1:0))/facets;
            points[at++]=(float)(Math.sin(latitude)*Math.cos(longitude));points[at++]=(float)Math.cos(latitude);points[at++]=(float)(Math.sin(latitude)*Math.sin(longitude));
        }return points;
    }
}
