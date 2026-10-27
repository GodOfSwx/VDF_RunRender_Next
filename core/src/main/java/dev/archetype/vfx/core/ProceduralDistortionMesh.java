package dev.archetype.vfx.core;

/** Solver-backed optical surface, rebuilt from absolute pose/time; no replay state or per-update allocation. */
public final class ProceduralDistortionMesh {
    private final DistortionSolverSpec spec;
    private final SpatialRiftSolver rift;
    private final AerodynamicShockwaveSolver shock;
    private final double[] curve,scratch=new double[3];
    private final double[] positions,optical;
    private final float[] normals;
    private final int[] indices;
    private int vertexCount,indexCount;
    private double boundingRadius=64;
    private boolean solverPoseValid;

    public ProceduralDistortionMesh(DistortionSolverSpec spec) {
        this.spec=java.util.Objects.requireNonNull(spec);
        if(spec instanceof DistortionSolverSpec.Rift r) {
            rift=new SpatialRiftSolver(r.samples());shock=null;curve=new double[r.samples()*3];
            positions=rift.aperturePositions();normals=rift.meshNormals();indices=rift.meshIndices();
            optical=new double[r.samples()*6];
        } else {
            var m=(DistortionSolverSpec.Mach)spec;
            rift=null;shock=new AerodynamicShockwaveSolver();curve=null;
            shock.configureMedium(m.soundSpeed(),1.225,2.26e-4);
            shock.configureShockwave(m.thickness(),1.8,.08,.3);
            positions=new double[m.facets()*m.rings()*2*3];optical=new double[positions.length];normals=new float[positions.length];
            indices=new int[(m.rings()-1)*m.facets()*2*6];
            int out=0;
            for(int shell=0;shell<2;shell++)for(int ring=0;ring<m.rings()-1;ring++)for(int f=0;f<m.facets();f++) {
                int a=shell*m.rings()*m.facets()+ring*m.facets()+f;
                int b=shell*m.rings()*m.facets()+ring*m.facets()+(f+1)%m.facets();
                int c=a+m.facets(),d=b+m.facets();
                indices[out++]=a;indices[out++]=b;indices[out++]=c;
                indices[out++]=c;indices[out++]=b;indices[out++]=d;
            }
        }
    }

    /** Basis is column-major right/up/forward; velocity is the actual world velocity of the projectile. */
    public void update(Model.Path centerline,double time,double x,double y,double z,double[] basis,
                       double vx,double vy,double vz) {
        if(rift!=null) {
            var r=(DistortionSolverSpec.Rift)spec;
            if(centerline==null||centerline.space()!=Model.Space.LOCAL)throw new IllegalArgumentException("LOCAL rift centerline required");
            for(int i=0;i<r.samples();i++) {
                centerline.evaluateInto((double)i/(r.samples()-1),scratch);
                int p=i*3;
                curve[p]=x+basis[0]*scratch[0]+basis[3]*scratch[1]+basis[6]*scratch[2];
                curve[p+1]=y+basis[1]*scratch[0]+basis[4]*scratch[1]+basis[7]*scratch[2];
                curve[p+2]=z+basis[2]*scratch[0]+basis[5]*scratch[1]+basis[8]*scratch[2];
            }
            double length=0;
            for(int i=3;i<curve.length;i+=3)
                length+=Math.hypot(Math.hypot(curve[i]-curve[i-3],curve[i+1]-curve[i-2]),curve[i+2]-curve[i-1]);
            if(length<=1e-9) {solverPoseValid=false;vertexCount=indexCount=0;return;}
            var n=r.bladeNormal();
            rift.configure(curve,r.samples(),basis[0]*n.x()+basis[3]*n.y()+basis[6]*n.z(),
                    basis[1]*n.x()+basis[4]*n.y()+basis[7]*n.z(),basis[2]*n.x()+basis[5]*n.y()+basis[8]*n.z(),
                    r.halfWidth(),r.openSeconds(),r.holdUntilSeconds(),r.closeSeconds(),r.radius(),r.suction(),r.swirl(),r.blast());
            rift.setTime(time);
            solverPoseValid=true;
            vertexCount=rift.currentOpeningRatio()>1e-6?rift.activeVertexCount():0;
            indexCount=vertexCount>0?rift.activeIndexCount():0;
            for(int i=0;i<vertexCount;i++) {
                int p=i*3;rift.sampleDistortion(positions[p],positions[p+1],positions[p+2],scratch);
                optical[p]=scratch[0];optical[p+1]=scratch[1];optical[p+2]=scratch[2];
            }
            return;
        }
        var m=(DistortionSolverSpec.Mach)spec;
        shock.update(x,y,z,vx,vy,vz);
        solverPoseValid=true;
        vertexCount=indexCount=0;
        if(!shock.isSupersonic()) return;
        double k=shock.tanMachAngle(),a=.5*m.thickness();
        if(boundingRadius<=a) return;
        // Clip the outer shell to an authored sphere without changing the Mach slope.
        double qMax=Math.min(m.length(),(-k*a+Math.sqrt((1+k*k)*boundingRadius*boundingRadius-a*a))/(1+k*k));
        if(qMax<=1e-9) return;
        double speed=shock.speed(),dx=vx/speed,dy=vy/speed,dz=vz/speed;
        double dot=basis[0]*dx+basis[1]*dy+basis[2]*dz;
        double rx=basis[0]-dot*dx,ry=basis[1]-dot*dy,rz=basis[2]-dot*dz;
        double len=Math.hypot(Math.hypot(rx,ry),rz);
        if(len<1e-9) {
            rx=Math.abs(dx)<.9?1:0;ry=rx==0?1:0;rz=0;
            dot=rx*dx+ry*dy;rx-=dot*dx;ry-=dot*dy;rz-=dot*dz;
            len=Math.hypot(Math.hypot(rx,ry),rz);
        }
        rx/=len;ry/=len;rz/=len;
        double ux=dy*rz-dz*ry,uy=dz*rx-dx*rz,uz=dx*ry-dy*rx;
        for(int shell=0;shell<2;shell++)for(int ring=0;ring<m.rings();ring++) {
            double q=qMax*(ring+1)/m.rings();
            double radius=Math.max(.001,shock.coneRadiusAt(q)+(shell==0?-.5:.5)*m.thickness());
            for(int f=0;f<m.facets();f++) {
                double angle=f*2*Math.PI/m.facets(),cs=Math.cos(angle),sn=Math.sin(angle);
                double nx=rx*cs+ux*sn,ny=ry*cs+uy*sn,nz=rz*cs+uz*sn;
                int p=(shell*m.rings()*m.facets()+ring*m.facets()+f)*3;
                positions[p]=x-q*dx+radius*nx;positions[p+1]=y-q*dy+radius*ny;positions[p+2]=z-q*dz+radius*nz;
                normals[p]=(float)nx;normals[p+1]=(float)ny;normals[p+2]=(float)nz;
                shock.sampleOpticalDistortion(positions[p],positions[p+1],positions[p+2],scratch);
                optical[p]=scratch[0];optical[p+1]=scratch[1];optical[p+2]=scratch[2];
            }
        }
        vertexCount=positions.length/3;indexCount=indices.length;
    }
    public SpatialRiftSolver riftSolver(){return rift;}
    /** False when a collapsed centerline cannot define a field; old solver buffers must not be sampled. */
    public boolean solverPoseValid(){return solverPoseValid;}
    public DistortionSolverSpec spec(){return spec;}
    public void setBoundingRadius(double value) {
        if(!Double.isFinite(value)||value<=0)throw new IllegalArgumentException("Positive finite bounding radius required");
        boundingRadius=value;
    }
    public AerodynamicShockwaveSolver shockSolver(){return shock;}
    public double[] positions(){return positions;}
    public double[] opticalVectors(){return optical;}
    public float[] normals(){return normals;}
    public int[] indices(){return indices;}
    public int vertexCount(){return vertexCount;}
    public int indexCount(){return indexCount;}
}
