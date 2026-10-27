package dev.archetype.vfx.core;

/** Jacobi density projection with regularization, correction limits and rebuilt neighborhoods. */
public final class PositionBasedFluidSolver {
    private SphFluidSpec spec;
    private final SpatialHashGrid grid;
    private final float[] beforeX,beforeY,beforeZ;
    private final double[] lambda,dx,dy,dz;
    public PositionBasedFluidSolver(int capacity,SphFluidSpec spec) {
        this.spec=spec;grid=new SpatialHashGrid(capacity);beforeX=new float[capacity];beforeY=new float[capacity];beforeZ=new float[capacity];
        lambda=new double[capacity];dx=new double[capacity];dy=new double[capacity];dz=new double[capacity];
    }
    public void reconfigure(SphFluidSpec value){spec=value;}
    public void beginPrediction(GpuParticleBuffer p) {
        System.arraycopy(p.posX,0,beforeX,0,p.aliveCount);System.arraycopy(p.posY,0,beforeY,0,p.aliveCount);System.arraycopy(p.posZ,0,beforeZ,0,p.aliveCount);
    }
    public void project(GpuParticleBuffer p,double dt) {
        if(!Double.isFinite(dt)||dt<=0)throw new IllegalArgumentException("PBF timestep");
        int n=p.aliveCount;double h=spec.smoothingRadius(),h2=h*h,m=spec.particleMass(),rho0=spec.restDensity();
        double poly=315/(64*Math.PI*Math.pow(h,9)),spiky=45/(Math.PI*Math.pow(h,6));
        double reference=poly*Math.pow(h2-.09*h2,3);
        for(int iteration=0;iteration<spec.iterations();iteration++) {
            grid.rebuild(n,p.posX,p.posY,p.posZ,h);
            for(int i=0;i<n;i++) {
                double rho=m*poly*h2*h2*h2,gx=0,gy=0,gz=0,sum=0;
                for(int a=-1;a<=1;a++)for(int b=-1;b<=1;b++)for(int c=-1;c<=1;c++) {
                    int x=grid.x(i)+a,y=grid.y(i)+b,z=grid.z(i)+c;
                    for(int j=grid.head(x,y,z);j>=0;j=grid.next(j)) {
                        if(j==i||!grid.matches(j,x,y,z))continue;
                        double rx=(double)p.posX[i]-p.posX[j],ry=(double)p.posY[i]-p.posY[j],rz=(double)p.posZ[i]-p.posZ[j],r2=rx*rx+ry*ry+rz*rz;
                        if(r2>=h2)continue;
                        double q=h2-r2;rho+=m*poly*q*q*q;
                        double r=Math.sqrt(r2),g=r>1e-12?-m/rho0*spiky*(h-r)*(h-r)/r:0;
                        double xg=g*rx,yg=g*ry,zg=g*rz;gx+=xg;gy+=yg;gz+=zg;sum+=xg*xg+yg*yg+zg*zg;
                    }
                }
                // Unilateral density constraint: free-surface/isolated particles must not try to
                // fill missing fluid with tensile pressure. Cohesion belongs to surface tension.
                lambda[i]=-Math.max(0,rho/rho0-1)/(sum+gx*gx+gy*gy+gz*gz+spec.relaxation());
            }
            for(int i=0;i<n;i++) {
                double cx=0,cy=0,cz=0;
                for(int a=-1;a<=1;a++)for(int b=-1;b<=1;b++)for(int c=-1;c<=1;c++) {
                    int x=grid.x(i)+a,y=grid.y(i)+b,z=grid.z(i)+c;
                    for(int j=grid.head(x,y,z);j>=0;j=grid.next(j)) {
                        if(j==i||!grid.matches(j,x,y,z))continue;
                        double rx=(double)p.posX[i]-p.posX[j],ry=(double)p.posY[i]-p.posY[j],rz=(double)p.posZ[i]-p.posZ[j],r2=rx*rx+ry*ry+rz*rz;
                        if(r2>=h2||r2<1e-24)continue;
                        double r=Math.sqrt(r2),ratio=poly*Math.pow(h2-r2,3)/reference;
                        double correction=-spec.artificialPressure()*ratio*ratio*ratio*ratio;
                        double g=-m/rho0*spiky*(h-r)*(h-r)/r*(lambda[i]+lambda[j]+correction);
                        cx+=g*rx;cy+=g*ry;cz+=g*rz;
                    }
                }
                double length=Math.sqrt(cx*cx+cy*cy+cz*cz),limit=.25*h;
                if(length>limit){double scale=limit/length;cx*=scale;cy*=scale;cz*=scale;}
                dx[i]=cx;dy[i]=cy;dz[i]=cz;
            }
            for(int i=0;i<n;i++){p.posX[i]=(float)(p.posX[i]+dx[i]);p.posY[i]=(float)(p.posY[i]+dy[i]);p.posZ[i]=(float)(p.posZ[i]+dz[i]);}
        }
        for(int i=0;i<n;i++){p.velX[i]=(float)((p.posX[i]-beforeX[i])/dt);p.velY[i]=(float)((p.posY[i]-beforeY[i])/dt);p.velZ[i]=(float)((p.posZ[i]-beforeZ[i])/dt);}
    }
}
