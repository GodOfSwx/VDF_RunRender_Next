package dev.archetype.vfx.core;

import java.util.Arrays;

/** Allocation-free SPH with a spatial hash, poly6 density and symmetric pressure/viscosity pairs. */
public final class SphFluidSolver {
    private SphFluidSpec spec;
    private final int capacity;
    private final SpatialHashGrid grid;
    private final double[] density, pressure, ax, ay, az;
    private final double[] nx,ny,nz;

    public SphFluidSolver(int capacity, SphFluidSpec spec) {
        if (capacity<1 || capacity>SphFluidSpec.MAX_CAPACITY) throw new IllegalArgumentException("SPH capacity");
        this.capacity=capacity;
        this.spec=java.util.Objects.requireNonNull(spec);
        grid=new SpatialHashGrid(capacity);
        density=new double[capacity]; pressure=new double[capacity];
        ax=new double[capacity]; ay=new double[capacity]; az=new double[capacity];
        nx=new double[capacity];ny=new double[capacity];nz=new double[capacity];
    }
    public void reconfigure(SphFluidSpec nextSpec) { spec=java.util.Objects.requireNonNull(nextSpec); }
    public double density(int index) { return density[index]; }
    public double accelerationX(int index) { return ax[index]; }
    public double accelerationY(int index) { return ay[index]; }
    public double accelerationZ(int index) { return az[index]; }

    /** CFL and explicit viscosity bound; recomputed each substep using current velocity. */
    public double stableStep(GpuParticleBuffer pool) {
        double speed=0;
        for(int i=0;i<pool.aliveCount;i++) speed=Math.max(speed,
                Math.sqrt(pool.velX[i]*pool.velX[i]+pool.velY[i]*pool.velY[i]+pool.velZ[i]*pool.velZ[i]));
        double h=spec.smoothingRadius();
        double cfl=.2*h/(speed+Math.sqrt(spec.stiffness())+1e-9);
        double visc=spec.viscosity()>0 ? .1*spec.restDensity()*h*h/spec.viscosity() : Double.POSITIVE_INFINITY;
        // Projection velocity contains dt-dependent constraint corrections. Feeding it back into
        // an explicit-pressure CFL causes a shrinking-step feedback loop; PBF has no pressure CFL.
        if(spec.solver()==SphFluidSpec.Solver.PBF)cfl=Double.POSITIVE_INFINITY;
        double capillary=spec.surfaceTension()>0?.1*Math.sqrt(spec.restDensity()*h*h*h/spec.surfaceTension()):Double.POSITIVE_INFINITY;
        return Math.min(spec.maxStepSeconds(),Math.min(capillary,Math.min(cfl,visc)));
    }

    public void evaluate(GpuParticleBuffer pool) {
        int n=pool.aliveCount;
        if(n>capacity) throw new IllegalArgumentException("SPH pool exceeds solver capacity");
        double h=spec.smoothingRadius(), h2=h*h, mass=spec.particleMass();
        double poly6=315/(64*Math.PI*Math.pow(h,9));
        double self=mass*poly6*h2*h2*h2;
        grid.rebuild(n,pool.posX,pool.posY,pool.posZ,h);
        Arrays.fill(density,0,n,self); Arrays.fill(ax,0,n,0); Arrays.fill(ay,0,n,0); Arrays.fill(az,0,n,0);
        // Each pair contributes once to both particles, preserving symmetry even with hash collisions.
        for(int i=0;i<n;i++) for(int dx=-1;dx<=1;dx++) for(int dy=-1;dy<=1;dy++) for(int dz=-1;dz<=1;dz++) {
            int x=grid.x(i)+dx,y=grid.y(i)+dy,z=grid.z(i)+dz;
            for(int j=grid.head(x,y,z);j>=0;j=grid.next(j)) {
                if(j<=i || !grid.matches(j,x,y,z)) continue;
                double rx=(double)pool.posX[i]-pool.posX[j],ry=(double)pool.posY[i]-pool.posY[j],rz=(double)pool.posZ[i]-pool.posZ[j];
                double q=h2-rx*rx-ry*ry-rz*rz;
                if(q>0) { double contribution=mass*poly6*q*q*q; density[i]+=contribution; density[j]+=contribution; }
            }
        }
        for(int i=0;i<n;i++) pressure[i]=spec.solver()==SphFluidSpec.Solver.PBF?0:spec.stiffness()*Math.max(0,density[i]-spec.restDensity());
        if(spec.surfaceTension()>0)normals(pool,h,poly6,mass);
        double spiky=45/(Math.PI*Math.pow(h,6));
        double cohesionScale=32/(Math.PI*Math.pow(h,9)),cohesionOffset=cohesionScale*Math.pow(h,6)/64;
        for(int i=0;i<n;i++) for(int dx=-1;dx<=1;dx++) for(int dy=-1;dy<=1;dy++) for(int dz=-1;dz<=1;dz++) {
            int x=grid.x(i)+dx,y=grid.y(i)+dy,z=grid.z(i)+dz;
            for(int j=grid.head(x,y,z);j>=0;j=grid.next(j)) {
                if(j<=i || !grid.matches(j,x,y,z)) continue;
                double rx=(double)pool.posX[i]-pool.posX[j],ry=(double)pool.posY[i]-pool.posY[j],rz=(double)pool.posZ[i]-pool.posZ[j];
                double r=Math.sqrt(rx*rx+ry*ry+rz*rz);
                if(r>=h) continue;
                double force=r>1e-12 ? mass*(pressure[i]+pressure[j])/(2*density[i]*density[j])*spiky*(h-r)*(h-r)/r : 0;
                double visc=spec.viscosity()*mass/(density[i]*density[j])*spiky*(h-r);
                double fx=force*rx+visc*((double)pool.velX[j]-pool.velX[i]);
                double fy=force*ry+visc*((double)pool.velY[j]-pool.velY[i]);
                double fz=force*rz+visc*((double)pool.velZ[j]-pool.velZ[i]);
                if(spec.surfaceTension()>0&&r>1e-12) {
                    double q=h-r;
                    double kernel=cohesionScale*q*q*q*r*r*r;
                    if(r<=h*.5)kernel=2*kernel-cohesionOffset;
                    double gamma=spec.surfaceTension()*2*spec.restDensity()/(density[i]+density[j]);
                    // Akinci cohesion + curvature; symmetric acceleration for equal particle masses.
                    fx-=gamma*(mass*kernel*rx/r+nx[i]-nx[j]);
                    fy-=gamma*(mass*kernel*ry/r+ny[i]-ny[j]);
                    fz-=gamma*(mass*kernel*rz/r+nz[i]-nz[j]);
                }
                ax[i]+=fx; ay[i]+=fy; az[i]+=fz; ax[j]-=fx; ay[j]-=fy; az[j]-=fz;
            }
        }
    }
    private void normals(GpuParticleBuffer p,double h,double poly6,double mass) {
        int n=p.aliveCount;Arrays.fill(nx,0,n,0);Arrays.fill(ny,0,n,0);Arrays.fill(nz,0,n,0);
        for(int i=0;i<n;i++)for(int dx=-1;dx<=1;dx++)for(int dy=-1;dy<=1;dy++)for(int dz=-1;dz<=1;dz++) {
            int x=grid.x(i)+dx,y=grid.y(i)+dy,z=grid.z(i)+dz;
            for(int j=grid.head(x,y,z);j>=0;j=grid.next(j)) {
                if(j<=i||!grid.matches(j,x,y,z))continue;
                double rx=(double)p.posX[i]-p.posX[j],ry=(double)p.posY[i]-p.posY[j],rz=(double)p.posZ[i]-p.posZ[j],q=h*h-rx*rx-ry*ry-rz*rz;
                if(q<=0)continue;
                double g=6*h*mass*poly6*q*q,wi=g/density[j],wj=g/density[i];
                nx[i]+=wi*rx;ny[i]+=wi*ry;nz[i]+=wi*rz;nx[j]-=wj*rx;ny[j]-=wj*ry;nz[j]-=wj*rz;
            }
        }
    }
}
