package dev.archetype.vfx.core;

import static dev.archetype.vfx.core.Model.*;

/**
 * Analytic surface frame: position[0..2], outward normal[3..5], tangent[6..8],
 * UV[9..10]. Edge regions use uniform angular parameter (not surface area).
 * Caller owns the output; no per-sample allocations.
 */
public final class GeometrySurfaceFrameSampler {
    private static final GeometrySurfaceSpawnSpec SURFACE_SPEC=new GeometrySurfaceSpawnSpec(GeometrySurfaceRegion.SURFACE,0,0);
    private static final GeometrySurfaceSpawnSpec INNER_SPEC=new GeometrySurfaceSpawnSpec(GeometrySurfaceRegion.INNER_EDGE,0,0);
    private static final GeometrySurfaceSpawnSpec OUTER_SPEC=new GeometrySurfaceSpawnSpec(GeometrySurfaceRegion.OUTER_EDGE,0,0);
    private static final GeometrySurfaceSpawnSpec SIDE_SPEC=new GeometrySurfaceSpawnSpec(GeometrySurfaceRegion.SIDE,0,0);
    private static final GeometrySurfaceSpawnSpec START_SPEC=new GeometrySurfaceSpawnSpec(GeometrySurfaceRegion.CAP_START,0,0);
    private static final GeometrySurfaceSpawnSpec END_SPEC=new GeometrySurfaceSpawnSpec(GeometrySurfaceRegion.CAP_END,0,0);
    private GeometrySurfaceFrameSampler() {}

    public static boolean supportsRegion(GeometrySpec shape, GeometrySurfaceRegion region) {
        return region == GeometrySurfaceRegion.SURFACE && GeometrySurfaceSpawnSampler.isSupported(shape)
                || (region==GeometrySurfaceRegion.INNER_EDGE||region==GeometrySurfaceRegion.OUTER_EDGE)
                   && (shape instanceof AnnulusGeometry || shape instanceof ArcBladeGeometry || shape instanceof RingShellGeometry)
                || (region==GeometrySurfaceRegion.SIDE||region==GeometrySurfaceRegion.CAP_START)
                   && (shape instanceof CubeGeometry||shape instanceof ConeGeometry||shape instanceof PyramidGeometry)
                || region==GeometrySurfaceRegion.CAP_END&&shape instanceof CubeGeometry;
    }

    public static void sampleInto(GeometrySpec shape, double first, double second, GeometrySurfaceRegion region,
                                  long seed, long index, double[] out) {
        if (out == null || out.length < 11 || !supportsRegion(shape, region))
            throw new IllegalArgumentException("Supported surface region and eleven output values required");
        if(shape instanceof RingShellGeometry shell)GeometrySurfaceSpawnSampler.sampleRingShell(shell,first,second,seed,index,out,false);
        else GeometrySurfaceSpawnSampler.sampleInto(shape, first, second, seed, index, out);
        if(region==GeometrySurfaceRegion.INNER_EDGE&&shape instanceof AnnulusGeometry&&first==0)
            throw new CoreException("CORE_GEOMETRY_SPAWN","region","A collapsed annular inner edge has no oriented circumference");
        if(region==GeometrySurfaceRegion.SIDE) {
            for(int attempt=0;isCap(shape,first,second,out);attempt++) {
                if(attempt==255)throw new CoreException("CORE_GEOMETRY_SPAWN","region","Side sampling exhausted its bounded budget");
                seed+=0x632BE59BD9B4E019L;
                GeometrySurfaceSpawnSampler.sampleInto(shape,first,second,seed,index,out);
            }
        } else if(region==GeometrySurfaceRegion.CAP_START||region==GeometrySurfaceRegion.CAP_END) {
            double u=GeometrySurfaceSpawnSampler.unit(seed,index,39),v=GeometrySurfaceSpawnSampler.unit(seed,index,40);
            if(shape instanceof ConeGeometry) {
                double radius=first*Math.sqrt(u),angle=v*Math.PI*2;
                out[0]=radius*Math.cos(angle);out[2]=radius*Math.sin(angle);
            }else{out[0]=(u-.5)*first;out[2]=(v-.5)*first;}
            out[1]=(region==GeometrySurfaceRegion.CAP_END?.5:-.5)*(shape instanceof CubeGeometry?first:second);
        }
        double nx = 0, ny = 0, nz = 0, tx = 0, ty = 0, tz = 0, u = 0, v = 0;
        if (shape instanceof AnnulusGeometry annulus) {
            double a = GeometrySurfaceSpawnSampler.unit(seed, index, 17) * Math.PI * 2;
            double r = region == GeometrySurfaceRegion.INNER_EDGE ? first : second;
            if (region != GeometrySurfaceRegion.SURFACE) point(annulus.plane(), r * Math.cos(a), r * Math.sin(a), 0, false, out);
            u = a / (Math.PI * 2);
            double radial = Math.hypot(annulus.plane() == GeometryPlane.YZ ? out[1] : out[0],
                    annulus.plane() == GeometryPlane.XY ? out[1] : out[2]);
            v = second == first ? 0 : (radial - first) / (second - first);
            // Annulus uses +sin in XZ; its outward face normal remains +Y.
            switch (annulus.plane()) {
                case XY -> { nz = 1; tx = -Math.sin(a); ty = Math.cos(a); }
                case XZ -> { ny = 1; tx = -Math.sin(a); tz = Math.cos(a); }
                case YZ -> { nx = 1; ty = -Math.sin(a); tz = Math.cos(a); }
            }
            if (region != GeometrySurfaceRegion.SURFACE) {
                double sign = region == GeometrySurfaceRegion.INNER_EDGE ? -1 : 1;
                switch (annulus.plane()) {
                    case XY -> { nx = sign * Math.cos(a); ny = sign * Math.sin(a); nz = 0; }
                    case XZ -> { nx = sign * Math.cos(a); ny = 0; nz = sign * Math.sin(a); }
                    case YZ -> { nx = 0; ny = sign * Math.cos(a); nz = sign * Math.sin(a); }
                }
            }
        } else if (shape instanceof ArcBladeGeometry blade) {
            double s = region == GeometrySurfaceRegion.SURFACE
                    ? GeometrySurfaceSpawnSampler.inverseTaperIntegral(blade.taperStart(), blade.taperEnd(), GeometrySurfaceSpawnSampler.unit(seed,index,20))
                    : GeometrySurfaceSpawnSampler.unit(seed,index,20);
            double taper = GeometrySurfaceSpawnSampler.taper(blade.taperStart(), blade.taperEnd(), s);
            double taperDerivative = derivative(blade.taperStart(), blade.taperEnd(), s);
            double angularRate = Math.toRadians(blade.arcAngleDegrees());
            double a = Math.toRadians(blade.startAngleDegrees()) + angularRate * s;
            double r = Math.hypot(blade.plane()==GeometryPlane.YZ?out[1]:out[0],
                    blade.plane()==GeometryPlane.XY?out[1]:out[2]);
            double across = second * taper == 0 ? 0 : (r-first)/(second*taper);
            if (region != GeometrySurfaceRegion.SURFACE) {
                across = region == GeometrySurfaceRegion.INNER_EDGE ? -0.5 : 0.5;
                r = first + second * taper * across;
                point(blade.plane(),r*Math.cos(a),r*Math.sin(a),blade.thickness()*taper*0.5,true,out);
            }
            double radialRate = second * across * taperDerivative;
            double axialRate = blade.thickness() * taperDerivative * 0.5;
            double ca=Math.cos(a),sa=Math.sin(a);
            double localTx=radialRate*ca-r*angularRate*sa,localTy=radialRate*sa+r*angularRate*ca;
            double localNx,localNy,localNz;
            if(region==GeometrySurfaceRegion.SURFACE) {
                double slope = axialRate/(r*angularRate);
                localNx = slope*sa; localNy = -slope*ca; localNz = 1;
            } else {
                double sign=region==GeometrySurfaceRegion.INNER_EDGE?-1:1;
                localNx=sign*(r*angularRate*ca+radialRate*sa);
                localNy=sign*(r*angularRate*sa-radialRate*ca);localNz=0;
            }
            vectors(blade.plane(),localNx,localNy,localNz,localTx,localTy,axialRate,out);
            nx=out[3];ny=out[4];nz=out[5];tx=out[6];ty=out[7];tz=out[8];
            // Arc mesh UV is radial first, longitudinal second.
            u=across+0.5;v=s;
        } else if(shape instanceof RingShellGeometry shell) {
            GeometryPlane plane=shell.plane();
            double x=plane==GeometryPlane.YZ?out[1]:out[0],y=plane==GeometryPlane.XY?out[1]:plane==GeometryPlane.XZ?-out[2]:out[2];
            double a=Math.atan2(y,x);if(a<0)a+=Math.PI*2;
            double axial=plane==GeometryPlane.XY?out[2]:plane==GeometryPlane.XZ?out[1]:out[0];
            double radial=Math.hypot(x,y),height=shell.topology()==RingShellTopology.DOME?shell.height():shell.height()*0.5;
            if(region!=GeometrySurfaceRegion.SURFACE) {
                radial=first+(region==GeometrySurfaceRegion.INNER_EDGE?-0.5:0.5)*second;
                axial=0;point(plane,radial*Math.cos(a),radial*Math.sin(a),0,true,out);
            }
            double q=(radial-first)/(second*0.5),h=axial/height;
            double profile=shell.topology()==RingShellTopology.DOME?Math.acos(Math.clamp(-q,-1,1)):Math.atan2(h,q);
            if(profile<0)profile+=Math.PI*2;
            vectors(plane,q/(second*0.5)*Math.cos(a),q/(second*0.5)*Math.sin(a),h/height,-Math.sin(a),Math.cos(a),0,out);
            nx=out[3];ny=out[4];nz=out[5];tx=out[6];ty=out[7];tz=out[8];
            u=a/(Math.PI*2);v=profile/(shell.topology()==RingShellTopology.DOME?Math.PI:Math.PI*2);
        } else if(shape instanceof SphereGeometry) {
            nx=out[0]/first;ny=out[1]/first;nz=out[2]/first;
            tx=-nz;tz=nx;u=Math.atan2(nz,nx)/(Math.PI*2);if(u<0)u+=1;v=Math.acos(Math.clamp(ny,-1,1))/Math.PI;
        } else if(shape instanceof CubeGeometry) {
            int face=region==GeometrySurfaceRegion.CAP_START?2:region==GeometrySurfaceRegion.CAP_END?3:
                    Math.min(5,(int)(GeometrySurfaceSpawnSampler.unit(seed,index,34)*6));
            double sign=(face&1)==0?-1:1;
            switch(face/2){case 0->{nx=sign;tz=1;u=out[2]/first+.5;v=out[1]/first+.5;}
                case 1->{ny=sign;tx=1;u=out[0]/first+.5;v=out[2]/first+.5;}
                default->{nz=sign;tx=1;u=out[0]/first+.5;v=out[1]/first+.5;}}
        } else {
            boolean base=out[1]==-second*.5;
            if(base){ny=-1;tx=1;u=out[0]/first+.5;v=out[2]/first+.5;}
            else if(shape instanceof ConeGeometry){
                double a=Math.atan2(out[2],out[0]);nx=second*Math.cos(a);ny=first;nz=second*Math.sin(a);
                tx=-Math.sin(a);tz=Math.cos(a);u=a/(Math.PI*2);if(u<0)u+=1;v=(out[1]+second*.5)/second;
            } else {
                if(Math.abs(out[0])>Math.abs(out[2])){nx=Math.copySign(second,out[0]);ny=first*.5;tz=1;}
                else{nz=Math.copySign(second,out[2]);ny=first*.5;tx=1;}
                u=(out[0]/first)+.5;v=(out[1]+second*.5)/second;
            }
        }
        out[3]=nx;out[4]=ny;out[5]=nz;out[6]=tx;out[7]=ty;out[8]=tz;out[9]=u;out[10]=v;
        orthonormalize(out);
    }

    /** AREA samples are corrected by |det S| |S^-T n|; collapsed/extreme scales are rejected. */
    public static void sampleScaledInto(GeometrySpec shape,double first,double second,GeometrySurfaceRegion region,
                                         double sx,double sy,double sz,long seed,long index,double[] out) {
        sampleScaledInto(shape,first,second,switch(region){case SURFACE->SURFACE_SPEC;case INNER_EDGE->INNER_SPEC;
            case OUTER_EDGE->OUTER_SPEC;case SIDE->SIDE_SPEC;case CAP_START->START_SPEC;case CAP_END->END_SPEC;},sx,sy,sz,seed,index,out);
    }
    public static void sampleScaledInto(GeometrySpec shape,double first,double second,GeometrySurfaceSpawnSpec spec,
                                         double sx,double sy,double sz,long seed,long index,double[] out) {
        GeometrySurfaceRegion region=spec.region();
        boolean edge=region==GeometrySurfaceRegion.INNER_EDGE||region==GeometrySurfaceRegion.OUTER_EDGE;
        double min=Math.min(Math.abs(sx),Math.min(Math.abs(sy),Math.abs(sz)));
        double max=Math.max(Math.abs(sx),Math.max(Math.abs(sy),Math.abs(sz)));
        if(!Double.isFinite(max)||min<=0||min/max<1.0/1024)
            throw new CoreException("CORE_GEOMETRY_SPAWN","scale","Surface frames require nonzero scale with anisotropy <= 1024");
        double envelope=Math.max(Math.abs(sx*sy),Math.max(Math.abs(sx*sz),Math.abs(sy*sz)));
        boolean accepted=false;
        for(int attempt=0;attempt<256;attempt++){
            long candidateSeed=seed+0x632BE59BD9B4E019L*attempt;
            sampleInto(shape,first,second,region,candidateSeed,index,out);
            double weight=!edge
                    ?Math.abs(sx*sy*sz)*Math.hypot(Math.hypot(out[3]/sx,out[4]/sy),out[5]/sz)
                    :Math.hypot(Math.hypot(out[6]*sx,out[7]*sy),out[8]*sz);
            double bound=!edge?envelope:max;
            double density=spec.densityStart()+(spec.densityEnd()-spec.densityStart())*Math.clamp(out[10],0,1);
            double areaCorrection=1;
            if(shape instanceof ArcBladeGeometry blade&&!edge) {
                double radial=Math.hypot(blade.plane()==GeometryPlane.YZ?out[1]:out[0],blade.plane()==GeometryPlane.XY?out[1]:out[2]);
                double angular=Math.toRadians(blade.arcAngleDegrees());
                double slope=blade.thickness()*.5*derivative(blade.taperStart(),blade.taperEnd(),out[10])/(radial*angular);
                double maxDerivative=Math.max(blade.taperStart()==0?0:1.5/blade.taperStart(),blade.taperEnd()==0?0:1.5/blade.taperEnd());
                double maxSlope=blade.thickness()*.5*maxDerivative/((first-second*.5)*angular);
                areaCorrection=Math.hypot(1,slope)/Math.hypot(1,maxSlope);
            }
            if(GeometrySurfaceSpawnSampler.unit(candidateSeed,index,900)<weight/bound*areaCorrection*density/Math.max(spec.densityStart(),spec.densityEnd())){accepted=true;break;}
        }
        if(!accepted)throw new CoreException("CORE_GEOMETRY_SPAWN","scale","Surface area sampling exhausted its bounded budget");
        out[0]*=sx;out[1]*=sy;out[2]*=sz;
        out[3]/=sx;out[4]/=sy;out[5]/=sz;
        out[6]*=sx;out[7]*=sy;out[8]*=sz;
        orthonormalize(out);
    }

    private static boolean isCap(GeometrySpec shape,double first,double second,double[] out) {
        return shape instanceof CubeGeometry?Math.abs(out[1])==first*.5:out[1]==-second*.5;
    }
    private static void orthonormalize(double[] out) {
        double nl=Math.hypot(Math.hypot(out[3],out[4]),out[5]);
        for(int i=3;i<6;i++)out[i]/=nl;
        double dot=out[3]*out[6]+out[4]*out[7]+out[5]*out[8];
        for(int i=0;i<3;i++)out[6+i]-=dot*out[3+i];
        double tl=Math.hypot(Math.hypot(out[6],out[7]),out[8]);
        if(tl<1e-12){
            if(Math.abs(out[4])<.9){out[6]=-out[5];out[7]=0;out[8]=out[3];}
            else{out[6]=out[4];out[7]=-out[3];out[8]=0;}
            tl=Math.hypot(Math.hypot(out[6],out[7]),out[8]);
        }
        for(int i=6;i<9;i++)out[i]/=tl;
    }
    private static double derivative(double start,double end,double s){
        if(start>0&&s<start){double t=s/start;return 6*t*(1-t)/start;}
        if(end>0&&s>1-end){double t=(1-s)/end;return -6*t*(1-t)/end;}
        return 0;
    }
    private static void point(GeometryPlane plane,double x,double y,double z,boolean rightHanded,double[] out){
        switch(plane){case XY->{out[0]=x;out[1]=y;out[2]=z;}
            case XZ->{out[0]=x;out[1]=z;out[2]=rightHanded?-y:y;}
            case YZ->{out[0]=z;out[1]=x;out[2]=y;}}
    }
    private static void vectors(GeometryPlane plane,double nx,double ny,double nz,double tx,double ty,double tz,double[] out){
        switch(plane){case XY->{out[3]=nx;out[4]=ny;out[5]=nz;out[6]=tx;out[7]=ty;out[8]=tz;}
            case XZ->{out[3]=nx;out[4]=nz;out[5]=-ny;out[6]=tx;out[7]=tz;out[8]=-ty;}
            case YZ->{out[3]=nz;out[4]=nx;out[5]=ny;out[6]=tz;out[7]=tx;out[8]=ty;}}
    }
}
