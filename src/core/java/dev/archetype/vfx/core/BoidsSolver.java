package dev.archetype.vfx.core;

/** Reads one coherent pool state, then computes bounded steering without heap allocation. */
public final class BoidsSolver {
    private BoidsSpec spec;
    private final SpatialHashGrid grid;
    private final double[] ax,ay,az;
    public BoidsSolver(int capacity,BoidsSpec spec){this.spec=spec;grid=new SpatialHashGrid(capacity);ax=new double[capacity];ay=new double[capacity];az=new double[capacity];}
    public void reconfigure(BoidsSpec value){spec=value;}
    public double accelerationX(int i){return ax[i];}public double accelerationY(int i){return ay[i];}public double accelerationZ(int i){return az[i];}
    public void evaluate(GpuParticleBuffer p) {
        double radius=spec.neighborRadius(),r2=radius*radius,s2=spec.separationRadius()*spec.separationRadius();
        grid.rebuild(p.aliveCount,p.posX,p.posY,p.posZ,radius);
        for(int i=0;i<p.aliveCount;i++) {
            int count=0;double sx=0,sy=0,sz=0,vx=0,vy=0,vz=0,cx=0,cy=0,cz=0;
            int ix=grid.x(i),iy=grid.y(i),iz=grid.z(i);
            search:for(int dx=-1;dx<=1;dx++)for(int dy=-1;dy<=1;dy++)for(int dz=-1;dz<=1;dz++) {
                int x=ix+dx,y=iy+dy,z=iz+dz;
                for(int j=grid.head(x,y,z);j>=0;j=grid.next(j)) {
                    if(j==i||!grid.matches(j,x,y,z))continue;
                    double rx=(double)p.posX[i]-p.posX[j],ry=(double)p.posY[i]-p.posY[j],rz=(double)p.posZ[i]-p.posZ[j],d2=rx*rx+ry*ry+rz*rz;
                    if(d2>r2)continue;
                    if(d2<s2) {
                        if(d2<1e-12){rx=i<j?-1:1;ry=0;rz=0;d2=1;}
                        double inv=1/Math.max(d2,1e-6);sx+=rx*inv;sy+=ry*inv;sz+=rz*inv;
                    }
                    vx+=p.velX[j];vy+=p.velY[j];vz+=p.velZ[j];cx+=p.posX[j];cy+=p.posY[j];cz+=p.posZ[j];
                    if(++count>=spec.maxNeighbors())break search;
                }
            }
            double x=0,y=0,z=0;
            if(count>0) {
                x=spec.separation()*sx+spec.alignment()*(vx/count-p.velX[i])+spec.cohesion()*(cx/count-p.posX[i]);
                y=spec.separation()*sy+spec.alignment()*(vy/count-p.velY[i])+spec.cohesion()*(cy/count-p.posY[i]);
                z=spec.separation()*sz+spec.alignment()*(vz/count-p.velZ[i])+spec.cohesion()*(cz/count-p.posZ[i]);
                double length=Math.sqrt(x*x+y*y+z*z);if(length>spec.maxAcceleration()){double f=spec.maxAcceleration()/length;x*=f;y*=f;z*=f;}
            }
            ax[i]=x;ay[i]=y;az[i]=z;
        }
    }
}
