package dev.archetype.vfx.core;

/**
 * Immutable platform-neutral mesh snapshot provider. Vertex stride is eight:
 * xyz, normal xyz, uv. Samples transformed triangle area, optionally weighted
 * by nonnegative vertex density. Regions are caller-defined triangle labels.
 * Density is linearly interpolated inside each triangle and sampled exactly.
 */
public final class TriangleSurfaceSampler {
    public static final int MAX_VERTICES = 262_144, MAX_TRIANGLES = 524_288;
    private final float[] vertices;
    private final int[] indices;
    private final double[] cdf, density;
    private final double sx, sy, sz, totalArea;

    public TriangleSurfaceSampler(float[] vertices, int[] indices, int[] regions, int region,
                                   double[] density, double sx, double sy, double sz) {
        if(vertices==null||indices==null||vertices.length%8!=0||indices.length%3!=0
                ||vertices.length/8>MAX_VERTICES||indices.length/3>MAX_TRIANGLES
                ||regions!=null&&regions.length!=indices.length/3
                ||density!=null&&density.length!=vertices.length/8
                ||!Double.isFinite(sx)||!Double.isFinite(sy)||!Double.isFinite(sz)||sx==0||sy==0||sz==0)
            throw new IllegalArgumentException("Invalid bounded mesh surface snapshot");
        this.vertices=vertices.clone();this.indices=indices.clone();
        this.density=new double[vertices.length/8];this.cdf=new double[indices.length/3];
        this.sx=sx;this.sy=sy;this.sz=sz;
        for(float value:vertices)if(!Float.isFinite(value))throw new IllegalArgumentException("Nonfinite mesh vertex");
        for(int index:indices)if(index<0||index>=vertices.length/8)throw new IllegalArgumentException("Mesh index outside vertex range");
        for(int i=0;i<this.density.length;i++){
            double d=density==null?1:density[i];
            if(!Double.isFinite(d)||d<0)throw new IllegalArgumentException("Finite nonnegative vertex density required");
            this.density[i]=d;
        }
        double sum=0;
        for(int t=0;t<cdf.length;t++){
            int ia=indices[t*3],ib=indices[t*3+1],ic=indices[t*3+2];
            int a=ia*8,b=ib*8,c=ic*8;
            double ex=(vertices[b]-vertices[a])*sx,ey=(vertices[b+1]-vertices[a+1])*sy,ez=(vertices[b+2]-vertices[a+2])*sz;
            double fx=(vertices[c]-vertices[a])*sx,fy=(vertices[c+1]-vertices[a+1])*sy,fz=(vertices[c+2]-vertices[a+2])*sz;
            double area=.5*Math.hypot(Math.hypot(ey*fz-ez*fy,ez*fx-ex*fz),ex*fy-ey*fx);
            if(regions==null||regions[t]==region)sum+=area*(this.density[ia]+this.density[ib]+this.density[ic])/3;
            if(!Double.isFinite(sum))throw new IllegalArgumentException("Mesh surface area overflow");
            cdf[t]=sum;
        }
        if(!(sum>0))throw new IllegalArgumentException("Selected mesh region has no positive weighted area");
        totalArea=sum;
    }

    public double weightedArea(){return totalArea;}
    public int triangleCount(){return cdf.length;}
    public boolean matchesScale(double x,double y,double z){return sx==x&&sy==y&&sz==z;}

    /**
     * Diagnostic digest of the data that actually decides sampling output.
     *
     * <p>Triangle count and total area are not enough to identify a surface: translating the whole
     * mesh keeps both identical while every spawned position changes. This folds the vertex
     * positions, the index order, the per-vertex density and the sampling scale into one value, so
     * a checkpoint comparator can tell two samplers apart without exposing the arrays.
     *
     * <p>Intended for on-demand diagnostics only; it walks the whole mesh and is not a hot path.
     */
    public String contentDigest() {
        java.security.MessageDigest digest;
        try {
            digest = java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException unsupported) {
            throw new IllegalStateException("SHA-256 is required for surface digests", unsupported);
        }
        // Fold each lane in its own raw bit form; no rounding through text.
        java.nio.ByteBuffer vertexBytes = java.nio.ByteBuffer.allocate(vertices.length * 4);
        for (float value : vertices) vertexBytes.putInt(Float.floatToRawIntBits(value));
        digest.update(vertexBytes.array());
        java.nio.ByteBuffer indexBytes = java.nio.ByteBuffer.allocate(indices.length * 4);
        for (int value : indices) indexBytes.putInt(value);
        digest.update(indexBytes.array());
        java.nio.ByteBuffer densityBytes = java.nio.ByteBuffer.allocate(density.length * 8);
        for (double value : density) densityBytes.putLong(Double.doubleToRawLongBits(value));
        digest.update(densityBytes.array());
        // The CDF is what sampling actually bisects, and it is built per selected region. Two
        // vertex sets can share vertices, indices and density while a different region selection
        // yields a different CDF and therefore different spawn positions.
        java.nio.ByteBuffer cdfBytes = java.nio.ByteBuffer.allocate(cdf.length * 8);
        for (double value : cdf) cdfBytes.putLong(Double.doubleToRawLongBits(value));
        digest.update(cdfBytes.array());
        java.nio.ByteBuffer scaleBytes = java.nio.ByteBuffer.allocate(32);
        scaleBytes.putLong(Double.doubleToRawLongBits(sx));
        scaleBytes.putLong(Double.doubleToRawLongBits(sy));
        scaleBytes.putLong(Double.doubleToRawLongBits(sz));
        scaleBytes.putLong(Double.doubleToRawLongBits(totalArea));
        digest.update(scaleBytes.array());
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest.digest()) hex.append(String.format("%02x", b));
        return hex.toString();
    }

    /** Writes xyz, outward normal xyz, tangent xyz, uv into caller-owned eleven lanes. */
    public void sampleInto(long seed,long index,double[] out) {
        if(out==null||out.length<11)throw new IllegalArgumentException("Eleven surface frame lanes required");
        double target=GeometrySurfaceSpawnSampler.unit(seed,index,1000)*totalArea;
        int low=0,high=cdf.length-1;
        while(low<high){int middle=(low+high)>>>1;if(cdf[middle]>target)high=middle;else low=middle+1;}
        int ia=indices[low*3],ib=indices[low*3+1],ic=indices[low*3+2],a=ia*8,b=ib*8,c=ic*8;
        double sumDensity=density[ia]+density[ib]+density[ic];
        double pick=GeometrySurfaceSpawnSampler.unit(seed,index,1001)*sumDensity;
        int chosen=pick<density[ia]?0:pick<density[ia]+density[ib]?1:2;
        double wa=-StrictMath.log(GeometrySurfaceSpawnSampler.unit(seed,index,1002));
        double wb=-StrictMath.log(GeometrySurfaceSpawnSampler.unit(seed,index,1003));
        double wc=-StrictMath.log(GeometrySurfaceSpawnSampler.unit(seed,index,1004));
        double extra=-StrictMath.log(GeometrySurfaceSpawnSampler.unit(seed,index,1005));
        switch(chosen){case 0->wa+=extra;case 1->wb+=extra;default->wc+=extra;}
        double sum=wa+wb+wc;wa/=sum;wb/=sum;wc/=sum;
        out[0]=(wa*vertices[a]+wb*vertices[b]+wc*vertices[c])*sx;
        out[1]=(wa*vertices[a+1]+wb*vertices[b+1]+wc*vertices[c+1])*sy;
        out[2]=(wa*vertices[a+2]+wb*vertices[b+2]+wc*vertices[c+2])*sz;
        out[3]=(wa*vertices[a+3]+wb*vertices[b+3]+wc*vertices[c+3])/sx;
        out[4]=(wa*vertices[a+4]+wb*vertices[b+4]+wc*vertices[c+4])/sy;
        out[5]=(wa*vertices[a+5]+wb*vertices[b+5]+wc*vertices[c+5])/sz;
        double ex=(vertices[b]-vertices[a])*sx,ey=(vertices[b+1]-vertices[a+1])*sy,ez=(vertices[b+2]-vertices[a+2])*sz;
        double fx=(vertices[c]-vertices[a])*sx,fy=(vertices[c+1]-vertices[a+1])*sy,fz=(vertices[c+2]-vertices[a+2])*sz;
        double length=Math.hypot(Math.hypot(out[3],out[4]),out[5]);
        if(length<1e-12){out[3]=ey*fz-ez*fy;out[4]=ez*fx-ex*fz;out[5]=ex*fy-ey*fx;length=Math.hypot(Math.hypot(out[3],out[4]),out[5]);}
        for(int i=3;i<6;i++)out[i]/=length;
        double du1=vertices[b+6]-vertices[a+6],dv1=vertices[b+7]-vertices[a+7],du2=vertices[c+6]-vertices[a+6],dv2=vertices[c+7]-vertices[a+7];
        double determinant=du1*dv2-du2*dv1;
        double tx=ex,ty=ey,tz=ez;
        if(Math.abs(determinant)>1e-12){tx=(ex*dv2-fx*dv1)/determinant;ty=(ey*dv2-fy*dv1)/determinant;tz=(ez*dv2-fz*dv1)/determinant;}
        double dot=tx*out[3]+ty*out[4]+tz*out[5];tx-=dot*out[3];ty-=dot*out[4];tz-=dot*out[5];
        length=Math.hypot(Math.hypot(tx,ty),tz);
        if(length<1e-12){if(Math.abs(out[4])<.9){tx=-out[5];ty=0;tz=out[3];}else{tx=out[4];ty=-out[3];tz=0;}length=Math.hypot(Math.hypot(tx,ty),tz);}
        out[6]=tx/length;out[7]=ty/length;out[8]=tz/length;
        out[9]=wa*vertices[a+6]+wb*vertices[b+6]+wc*vertices[c+6];
        out[10]=wa*vertices[a+7]+wb*vertices[b+7]+wc*vertices[c+7];
    }
}
