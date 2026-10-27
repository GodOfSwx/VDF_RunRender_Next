package dev.archetype.vfx.core;

import java.util.Arrays;
import java.util.Objects;

import static dev.archetype.vfx.core.CoreEffectInstance.*;

/** Reusable, platform-neutral interpolation of two simulation frames. */
public final class CoreFrameInterpolator {
    /** Caller-owned result; numeric values retain Core's units and coordinate space. */
    public static final class ComponentSample {
        public String id;
        public Model.ComponentStatus status;
        public int previousRow;
        public double age, progress, effectTime, phaseTime;
        public double x, y, z, scaleX, scaleY, scaleZ, rotationX, rotationY, rotationZ;
        public double forwardX, forwardY, forwardZ, rightX, rightY, rightZ, upX, upY, upZ;
        public double opacity, dissolve, colorR, colorG, colorB, emission;
        public double roughness, normalStrength, alphaCutoff;
        public final double[] presentation=new double[PresentationChannels.COUNT];
        public final double[] splineControlPoints=new double[SplineControlPoints.STRIDE];
        public int splineControlPointCount;
        public double motionDimX, motionDimY, motionDimZ, motionDrag, geomParam0, geomParam1;
    }

    private final int capacity;
    private final int[] previousRows;
    private final int mask;
    private FrameBuffer previous;
    private FrameBuffer current;
    private final double[] basisMatrix = new double[9];
    private final double[] basisQuaternions = new double[12];

    public CoreFrameInterpolator(int capacity) {
        VdfLoader.require(capacity > 0 && capacity <= 4096, "CORE_BUFFER_SIZE", "interpolation.capacity",
                "Component capacity must be between 1 and 4096");
        this.capacity = capacity;
        int size = 1;
        while (size < capacity * 2) size <<= 1;
        previousRows = new int[size];
        mask = size - 1;
    }

    /** Prepare once per pair of frames; re-prepare after their contents change. */
    public void prepare(FrameBuffer previousFrame, FrameBuffer currentFrame) {
        Objects.requireNonNull(currentFrame, "currentFrame");
        VdfLoader.require(currentFrame.count >= 0 && currentFrame.count <= capacity
                        && (previousFrame == null || previousFrame.count >= 0 && previousFrame.count <= capacity),
                "CORE_BUFFER_SIZE", "interpolation.frames", "Frames exceed component capacity");
        previous = previousFrame;
        current = currentFrame;
        Arrays.fill(previousRows, -1);
        if (previous == null || previous.phaseVisit != current.phaseVisit) return;
        for (int row = 0; row < previous.count; row++) {
            if (previous.states[row] != Model.ComponentStatus.ACTIVE) continue;
            int slot = previous.ids[row].hashCode() & mask;
            while (previousRows[slot] >= 0) slot = (slot + 1) & mask;
            previousRows[slot] = row;
        }
    }

    /** New components and phase visits use the current pose without blending unrelated state. */
    public void sampleInto(int row, double fraction, ComponentSample out) {
        Objects.requireNonNull(out, "out");
        VdfLoader.require(current != null && row >= 0 && row < current.count,
                "CORE_BUFFER_SIZE", "interpolation.row", "Prepare frames and select a valid row");
        double t = fraction(fraction);
        int prior = -1;
        int slot = current.ids[row].hashCode() & mask;
        while (previousRows[slot] >= 0) {
            int candidate = previousRows[slot];
            if (previous.ids[candidate].equals(current.ids[row])) { prior = candidate; break; }
            slot = (slot + 1) & mask;
        }
        FrameBuffer p = prior < 0 ? current : previous;
        out.previousRow = prior;
        int j = prior < 0 ? row : prior;
        if (prior < 0) t = 1.0;
        FrameBuffer c = current;
        out.id = c.ids[row]; out.status = c.states[row];
        out.age = mix(p.age[j], c.age[row], t);
        out.progress = mix(p.progress[j], c.progress[row], t);
        out.effectTime = mix(p.effectTime, c.effectTime, t);
        out.phaseTime = mix(p.phaseTime, c.phaseTime, t);
        out.x = mix(p.x[j], c.x[row], t); out.y = mix(p.y[j], c.y[row], t); out.z = mix(p.z[j], c.z[row], t);
        out.scaleX = mix(p.scaleX[j], c.scaleX[row], t);
        out.scaleY = mix(p.scaleY[j], c.scaleY[row], t);
        out.scaleZ = mix(p.scaleZ[j], c.scaleZ[row], t);
        out.rotationX = mix(p.rotationX[j], c.rotationX[row], t);
        out.rotationY = mix(p.rotationY[j], c.rotationY[row], t);
        out.rotationZ = mix(p.rotationZ[j], c.rotationZ[row], t);
        sampleBasis(p,j,c,row,t,out);
        out.opacity = mix(p.opacity[j], c.opacity[row], t);
        out.dissolve = mix(p.dissolve[j], c.dissolve[row], t);
        out.colorR = mix(p.colorR[j], c.colorR[row], t);
        out.colorG = mix(p.colorG[j], c.colorG[row], t);
        out.colorB = mix(p.colorB[j], c.colorB[row], t);
        out.emission = mix(p.emission[j], c.emission[row], t);
        for(int channel=0;channel<PresentationChannels.COUNT;channel++)
            out.presentation[channel]=mix(p.presentation[j*PresentationChannels.COUNT+channel],c.presentation[row*PresentationChannels.COUNT+channel],t);
        out.splineControlPointCount=c.splineControlPointCounts[row];
        boolean sameControls=p.splineControlPointCounts[j]==out.splineControlPointCount;
        for(int a=0;a<out.splineControlPointCount*3;a++)
            out.splineControlPoints[a]=sameControls?mix(p.splineControlPoints[j*SplineControlPoints.STRIDE+a],c.splineControlPoints[row*SplineControlPoints.STRIDE+a],t)
                    :c.splineControlPoints[row*SplineControlPoints.STRIDE+a];
        out.roughness = mix(p.roughness[j], c.roughness[row], t);
        out.normalStrength = mix(p.normalStrength[j], c.normalStrength[row], t);
        out.alphaCutoff = mix(p.alphaCutoff[j], c.alphaCutoff[row], t);
        out.motionDimX = mix(p.motionDimX[j], c.motionDimX[row], t);
        out.motionDimY = mix(p.motionDimY[j], c.motionDimY[row], t);
        out.motionDimZ = mix(p.motionDimZ[j], c.motionDimZ[row], t);
        out.motionDrag = mix(p.motionDrag[j], c.motionDrag[row], t);
        out.geomParam0 = mix(p.geomParam0[j], c.geomParam0[row], t);
        out.geomParam1 = mix(p.geomParam1[j], c.geomParam1[row], t);
    }

    /** Interpolate rotations, not axis vectors: antiparallel vectors have a zero midpoint. */
    private void sampleBasis(FrameBuffer a,int ar,FrameBuffer b,int br,double t,ComponentSample out) {
        double signA=basisQuaternion(a,ar,0), signB=basisQuaternion(b,br,4);
        double dot=0;
        for(int i=0;i<4;i++)dot+=basisQuaternions[i]*basisQuaternions[4+i];
        if(dot<0){dot=-dot;for(int i=4;i<8;i++)basisQuaternions[i]=-basisQuaternions[i];}
        dot=Math.clamp(dot,0,1);
        double wa=1-t,wb=t;
        if(dot<.999999) {
            double angle=Math.acos(dot),inverseSin=1/Math.sin(angle);
            wa=Math.sin((1-t)*angle)*inverseSin;wb=Math.sin(t*angle)*inverseSin;
        }
        for(int i=0;i<4;i++)basisQuaternions[8+i]=wa*basisQuaternions[i]+wb*basisQuaternions[4+i];
        QuaternionRodMath.normalize(basisQuaternions,8);
        QuaternionRodMath.matrix(basisQuaternions,8,basisMatrix);
        // A reflection cannot change continuously without a singular transform.
        // Keep its parity over the interval and switch only at the new endpoint.
        double sign=t<1?signA:signB;
        out.rightX=basisMatrix[0];out.rightY=basisMatrix[3];out.rightZ=basisMatrix[6];
        out.upX=sign*basisMatrix[1];out.upY=sign*basisMatrix[4];out.upZ=sign*basisMatrix[7];
        out.forwardX=basisMatrix[2];out.forwardY=basisMatrix[5];out.forwardZ=basisMatrix[8];
    }

    private double basisQuaternion(FrameBuffer frame,int row,int offset) {
        double fx=frame.forwardX[row],fy=frame.forwardY[row],fz=frame.forwardZ[row];
        double norm=Math.hypot(Math.hypot(fx,fy),fz);
        if(norm<1e-12){fx=0;fy=0;fz=1;}else{fx/=norm;fy/=norm;fz/=norm;}
        double rx=frame.rightX[row],ry=frame.rightY[row],rz=frame.rightZ[row];
        double dot=rx*fx+ry*fy+rz*fz;rx-=dot*fx;ry-=dot*fy;rz-=dot*fz;
        norm=Math.hypot(Math.hypot(rx,ry),rz);
        if(norm<1e-12) {
            if(Math.abs(fy)<.95){rx=fz;ry=0;rz=-fx;}else{rx=0;ry=-fz;rz=fy;}
            norm=Math.hypot(Math.hypot(rx,ry),rz);
        }
        rx/=norm;ry/=norm;rz/=norm;
        double ux=fy*rz-fz*ry,uy=fz*rx-fx*rz,uz=fx*ry-fy*rx;
        double sign=ux*frame.upX[row]+uy*frame.upY[row]+uz*frame.upZ[row]<0?-1:1;
        basisMatrix[0]=rx;basisMatrix[1]=ux;basisMatrix[2]=fx;
        basisMatrix[3]=ry;basisMatrix[4]=uy;basisMatrix[5]=fy;
        basisMatrix[6]=rz;basisMatrix[7]=uz;basisMatrix[8]=fz;
        QuaternionRodMath.fromMatrix(basisMatrix,basisQuaternions,offset);
        return sign;
    }

    /** Rows must identify the same particle; a missing previous row represents a new birth. */
    public static void particlePositionInto(ParticleFrameBuffer previous, int previousRow,
                                           ParticleFrameBuffer current, int currentRow,
                                           double fraction, float[] out) {
        particleRenderPositionInto(previous,previousRow,current,currentRow,fraction,out);
    }
    public static void particleRenderPositionInto(ParticleFrameData previous,int previousRow,
                                                 ParticleFrameData current,int currentRow,double fraction,float[] out) {
        Objects.requireNonNull(current, "current");
        VdfLoader.require(out != null && out.length >= 3 && currentRow >= 0 && currentRow < current.count
                        && (previous == null || previousRow < previous.count),
                "CORE_BUFFER_SIZE", "interpolation.particle", "Valid particle rows and three output values required");
        double t = fraction(fraction);
        if (previous == null || previousRow < 0) {
            out[0] = (float) current.x[currentRow]; out[1] = (float) current.y[currentRow]; out[2] = (float) current.z[currentRow];
        } else {
            out[0] = (float) mix(previous.x[previousRow], current.x[currentRow], t);
            out[1] = (float) mix(previous.y[previousRow], current.y[currentRow], t);
            out[2] = (float) mix(previous.z[previousRow], current.z[currentRow], t);
        }
    }

    private static double fraction(double value) {
        VdfLoader.require(Double.isFinite(value), "CORE_INTERPOLATION", "interpolation.fraction", "Finite fraction required");
        return Math.clamp(value, 0.0, 1.0);
    }

    private static double mix(double a, double b, double t) { return a + (b - a) * t; }
}
