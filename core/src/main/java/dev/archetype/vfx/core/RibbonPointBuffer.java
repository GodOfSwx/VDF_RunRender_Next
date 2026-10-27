package dev.archetype.vfx.core;

/**
 * Platform-neutral point history for an emitter-following ribbon.
 *
 * <p>This stores only sampled positions, point ages, and accumulated length. Frame construction,
 * material state, and mesh generation belong to a renderer adapter.</p>
 */
public class RibbonPointBuffer {
    public static final int DEFAULT_MAX_POINTS = 128;

    protected Model.RibbonGeometry spec;
    private final XpbdRodSolver rod;
    private float rodIdleAge;
    public XpbdRodSolver physicalRod(){return rod;}
    public void setRodBasis(double x,double y,double z,double ux,double uy,double uz){if(rod!=null)rod.setBasis(x,y,z,ux,uy,uz);}
    private void copyRod(){pointCount=spec.rod().nodes();headIndex=pointCount-1;float length=0;for(int i=0;i<pointCount;i++){int d=headIndex-i,o=i*3;px[d]=(float)rod.positions[o];py[d]=(float)rod.positions[o+1];pz[d]=(float)rod.positions[o+2];age[d]=rodIdleAge;if(i>0){int p=d+1;float x=px[d]-px[p],y=py[d]-py[p],z=pz[d]-pz[p];length+=(float)Math.sqrt(x*x+y*y+z*z);}lengthAcc[d]=-length;}}
    public void refreshRod(){if(rod!=null)copyRod();}
    public final int maxPoints;
    public int pointCount;
    protected int headIndex;

    public final float[] px;
    public final float[] py;
    public final float[] pz;
    public final float[] age;
    public final float[] lengthAcc;
    private double pendingDistance;
    private float lastInputX;
    private float lastInputY;
    private float lastInputZ;
    public static final class Checkpoint {
        private final float[][] arrays;private final double[] rodState;private final int count,head;private final double distance;private final float x,y,z,idle;
        private Checkpoint(RibbonPointBuffer b){arrays=new float[][]{b.px.clone(),b.py.clone(),b.pz.clone(),b.age.clone(),b.lengthAcc.clone()};rodState=b.rod==null?null:b.rod.saveState();count=b.pointCount;head=b.headIndex;distance=b.pendingDistance;x=b.lastInputX;y=b.lastInputY;z=b.lastInputZ;idle=b.rodIdleAge;}
        public long estimatedBytes(){return arrays[0].length*20L+(rodState==null?0:rodState.length*8L)+64;}
    }
    public Checkpoint checkpoint(){return new Checkpoint(this);}
    public void restore(Checkpoint state){
        if(state.arrays[0].length!=maxPoints||(rod!=null)!=(state.rodState!=null))throw new IllegalArgumentException("Ribbon snapshot layout mismatch");
        float[][] targets={px,py,pz,age,lengthAcc};for(int i=0;i<5;i++)System.arraycopy(state.arrays[i],0,targets[i],0,maxPoints);
        pointCount=state.count;headIndex=state.head;pendingDistance=state.distance;lastInputX=state.x;lastInputY=state.y;lastInputZ=state.z;rodIdleAge=state.idle;if(rod!=null)rod.restoreState(state.rodState);
    }

    public RibbonPointBuffer(Model.RibbonGeometry spec) {
        this.spec = spec;
        rod=spec!=null&&spec.rod()!=null?new XpbdRodSolver(spec.rod()):null;
        this.maxPoints = spec != null ? spec.maxPoints() : DEFAULT_MAX_POINTS;
        this.px = new float[maxPoints];
        this.py = new float[maxPoints];
        this.pz = new float[maxPoints];
        this.age = new float[maxPoints];
        this.lengthAcc = new float[maxPoints];
    }

    public Model.RibbonGeometry spec() {
        return spec;
    }

    /** Rebinds appearance/sampling settings without discarding the existing history. */
    public void reconfigure(Model.RibbonGeometry next) {
        java.util.Objects.requireNonNull(next, "next");
        if (next.maxPoints() != maxPoints || (spec != null && next.smooth() != spec.smooth()))
            throw new CoreException("CORE_LAYOUT_UPDATE", "ribbon", "Ribbon layout cannot change while running");
        if (spec == null || next.pointSpacing() != spec.pointSpacing()) pendingDistance = 0.0;
        if((next.rod()!=null)!=(spec.rod()!=null))throw new CoreException("CORE_LAYOUT_UPDATE","rod","Rod mode cannot change live");
        if(rod!=null)rod.reconfigure(next.rod());
        spec = next;
    }

    public int pointCount() {
        return pointCount;
    }

    public int headIndex() {
        return headIndex;
    }

    /** Returns physical index for logical index k (0 is newest, pointCount-1 is oldest). */
    public int ringIndex(int k) {
        return (headIndex - k + maxPoints) % maxPoints;
    }

    /** Appends a fixed ribbon sample after movement reaches the authored spacing. */
    public void appendPoint(float x, float y, float z) {
        if(rod!=null){rodIdleAge=0;rod.setAnchor(x,y,z);copyRod();return;}
        double minSpacing = spec != null ? spec.pointSpacing() : 0.05;

        if (pointCount == 0) {
            headIndex = 0;
            px[0] = x;
            py[0] = y;
            pz[0] = z;
            age[0] = 0.0f;
            lengthAcc[0] = 0.0f;
            pendingDistance = 0.0;
            lastInputX = x;
            lastInputY = y;
            lastInputZ = z;
            pointCount = 1;
            return;
        }

        int curHead = headIndex;
        double dx = (double) x - lastInputX;
        double dy = (double) y - lastInputY;
        double dz = (double) z - lastInputZ;
        double segmentDistance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double accumulatedDistance = pendingDistance + segmentDistance;
        lastInputX = x;
        lastInputY = y;
        lastInputZ = z;

        double crossings = Math.floor(accumulatedDistance / minSpacing);
        if (crossings < 1.0) {
            pendingDistance = accumulatedDistance;
            return;
        }

        // Keep only the newest samples when a single movement segment crosses many spacings.
        // The ring advances as if every crossing had been stored, while work stays bounded by
        // the authored maximum point count.
        double remainder = accumulatedDistance % minSpacing;
        if (remainder < 0.0) remainder = 0.0;
        if (remainder >= minSpacing) remainder = 0.0;
        int samplesToAppend = (int) Math.min(crossings, maxPoints);
        double skippedCrossings = crossings - samplesToAppend;
        float baseLength = lengthAcc[curHead];

        if (skippedCrossings > 0.0) {
            int skippedSlots = (int) (skippedCrossings % maxPoints);
            headIndex = (headIndex + skippedSlots) % maxPoints;
            pointCount = maxPoints;
        }

        double lastSampleDistance = segmentDistance - remainder;
        double firstSampleDistance = lastSampleDistance - (samplesToAppend - 1) * minSpacing;
        for (int i = 0; i < samplesToAppend; i++) {
            double distanceAlongSegment = firstSampleDistance + i * minSpacing;
            double t = segmentDistance > 0.0
                    ? Math.max(0.0, Math.min(1.0, distanceAlongSegment / segmentDistance))
                    : 1.0;
            float sampleX = (float) (lastInputX - dx + dx * t);
            float sampleY = (float) (lastInputY - dy + dy * t);
            float sampleZ = (float) (lastInputZ - dz + dz * t);
            double distanceSinceLastSample = (skippedCrossings + i + 1) * minSpacing;
            appendStoredPoint(sampleX, sampleY, sampleZ,
                    (float) (baseLength + distanceSinceLastSample));
        }
        pendingDistance = remainder;
    }

    private void appendStoredPoint(float x, float y, float z, float accumulatedLength) {
        int nextHead = (headIndex + 1) % maxPoints;
        headIndex = nextHead;
        px[nextHead] = x;
        py[nextHead] = y;
        pz[nextHead] = z;
        age[nextHead] = 0.0f;
        lengthAcc[nextHead] = accumulatedLength;
        if (pointCount < maxPoints) pointCount++;
    }

    /** Ages points and removes expired segments in amortized O(1) time. */
    public void step(float dt) {
        if(rod!=null){if(!Float.isFinite(dt)||dt<0)throw new IllegalArgumentException("Finite ribbon step");if(pointCount==0||dt==0)return;rodIdleAge+=dt;if(rodIdleAge>=spec.lifetime()){clear();return;}rod.step(dt);copyRod();return;}
        if (dt <= 0.0f || pointCount == 0 || spec == null) {
            return;
        }

        float lifetime = (float) spec.lifetime();
        for (int k = 0; k < pointCount; k++) {
            age[ringIndex(k)] += dt;
        }

        while (pointCount > 0 && age[ringIndex(pointCount - 1)] >= lifetime) {
            pointCount--;
        }
    }

    public void clear() {
        if(rod!=null)rod.clear();rodIdleAge=0;
        pointCount = 0;
        headIndex = 0;
        pendingDistance = 0.0;
        lastInputX = 0.0f;
        lastInputY = 0.0f;
        lastInputZ = 0.0f;
    }
}
