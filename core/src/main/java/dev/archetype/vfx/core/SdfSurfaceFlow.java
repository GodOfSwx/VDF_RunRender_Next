package dev.archetype.vfx.core;

/** Bounded Newton projection with backtracking and tangent-only velocity. Rigid emitter frames. */
public final class SdfSurfaceFlow {
    private SurfaceFlowSpec spec;
    private final SdfSampler sampler;
    private final double[] gradient=new double[3];
    private final AffineFieldFrame frame=new AffineFieldFrame();
    private final double[] matrix=frame.matrix,inverse=frame.inverse;
    private double ox,oy,oz;
    public SdfSurfaceFlow(SurfaceFlowSpec spec,SdfSampler sampler){this.spec=spec;this.sampler=java.util.Objects.requireNonNull(sampler);}
    public void reconfigure(SurfaceFlowSpec next){if(!next.geometry().equals(spec.geometry()))throw new CoreException("CORE_LAYOUT_UPDATE","surface_flow","Surface ID cannot change live");spec=next;}
    public void setProgress(double t){sampler.setProgress(Math.clamp(t,0,1));}
    public void setTransform(double x,double y,double z,double a,double b,double c,double d,double e,double f,double g,double h,double i){ox=x;oy=y;oz=z;frame.set(spec.space()==Model.Space.LOCAL,x,y,z,a,b,c,d,e,f,g,h,i);}
    /** Mutates xyz/vxyz packed into a caller-owned six-value buffer. Returns convergence status. */
    public boolean project(double[] state) {
        if(!frame.valid)return false;
        double dx=state[0]-ox,dy=state[1]-oy,dz=state[2]-oz;
        double x=inverse[0]*dx+inverse[1]*dy+inverse[2]*dz,y=inverse[3]*dx+inverse[4]*dy+inverse[5]*dz,z=inverse[6]*dx+inverse[7]*dy+inverse[8]*dz;
        double residual=sampler.distance(x,y,z)-spec.offset();
        for(int it=0;it<spec.iterations()&&Math.abs(residual)>spec.tolerance();it++) {
            sampler.gradientInto(x,y,z,spec.gradientStep(),gradient);
            double gx=gradient[0],gy=gradient[1],gz=gradient[2],g2=gx*gx+gy*gy+gz*gz;
            if(!Double.isFinite(residual)||!Double.isFinite(g2)||g2<1e-16)return false;
            double scale=residual/g2,step=Math.abs(scale)*Math.sqrt(g2);
            if(step>spec.maxStep())scale*=spec.maxStep()/step;
            boolean improved=false;
            for(int backtrack=0;backtrack<6;backtrack++) {
                double nx=x-scale*gx,ny=y-scale*gy,nz=z-scale*gz,nr=sampler.distance(nx,ny,nz)-spec.offset();
                if(Double.isFinite(nr)&&Math.abs(nr)<Math.abs(residual)){x=nx;y=ny;z=nz;residual=nr;improved=true;break;}scale*=.5;
            }
            if(!improved)break;
        }
        sampler.gradientInto(x,y,z,spec.gradientStep(),gradient);
        double nx=inverse[0]*gradient[0]+inverse[3]*gradient[1]+inverse[6]*gradient[2],ny=inverse[1]*gradient[0]+inverse[4]*gradient[1]+inverse[7]*gradient[2],nz=inverse[2]*gradient[0]+inverse[5]*gradient[1]+inverse[8]*gradient[2];
        double n2=nx*nx+ny*ny+nz*nz;
        if(!Double.isFinite(n2)||n2<1e-16)return false;
        double dot=(state[3]*nx+state[4]*ny+state[5]*nz)/n2;
        state[0]=ox+matrix[0]*x+matrix[1]*y+matrix[2]*z;state[1]=oy+matrix[3]*x+matrix[4]*y+matrix[5]*z;state[2]=oz+matrix[6]*x+matrix[7]*y+matrix[8]*z;
        state[3]-=dot*nx;state[4]-=dot*ny;state[5]-=dot*nz;
        return Math.abs(residual)<=spec.tolerance();
    }
}
