import dev.archetype.vfx.core.AerodynamicShockwaveSolver;
import dev.archetype.vfx.core.SpatialRiftSolver;
import java.lang.management.ManagementFactory;
import java.util.Arrays;

/** Headless CPU sampling budget; excludes adapter upload, draw and client FPS. */
public final class RiftAerodynamicsBenchmark {
    private static volatile double sink;
    private final SpatialRiftSolver rift = new SpatialRiftSolver(64);
    private final AerodynamicShockwaveSolver air = new AerodynamicShockwaveSolver();
    private final double[] out = new double[3];

    private RiftAerodynamicsBenchmark() {
        double[] curve = new double[64 * 3];
        for (int i = 0; i < 64; i++) {
            double u = i / 63.0;
            curve[i*3] = 8*u-4; curve[i*3+1] = Math.sin(2*Math.PI*u); curve[i*3+2] = .4*Math.sin(Math.PI*u);
        }
        rift.configure(curve,64,0,1,0,.5,.2,.6,1,3,50,10,80);
        air.update(0,0,0,0,0,686);
    }

    private double batch(int frame) {
        double t = (frame % 240) / 200.0;
        rift.setTime(t);
        double sum=0;
        for (int i=0;i<1000;i++) {
            double x = (i%64)/8.0-4, y=.1+(i%9)*.08, z=.1+(i%7)*.04;
            rift.sampleAcceleration(x,y,z,out); sum += out[0]+out[1]+out[2];
            rift.sampleDistortion(x,y,z,out); sum += out[0]+out[1]+out[2];
            double q = .3+(i%97)*.25, radius=air.coneRadiusAt(q)+.1;
            sum += air.sampleDensity(radius,0,-q);
            air.sampleOpticalDistortion(radius,0,-q,out); sum += out[0]+out[1]+out[2];
            air.sampleAirVelocity(x*.4,y,-q,t,out); sum += out[0]+out[1]+out[2];
        }
        return sum + rift.meshPositions()[6];
    }

    public static void main(String[] args) {
        var b = new RiftAerodynamicsBenchmark();
        for (int i=0;i<400;i++) sink=b.batch(i);
        var mx = (com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if (!mx.isThreadAllocatedMemoryEnabled()) mx.setThreadAllocatedMemoryEnabled(true);
        long id=Thread.currentThread().threadId();
        mx.getThreadAllocatedBytes(id);
        long[] times = new long[480];
        // Prime the timed measurement path as well as the evaluators.
        for (int i=0;i<240;i++) {
            long start=System.nanoTime(); sink=b.batch(i); times[i]=System.nanoTime()-start;
        }
        long before = mx.getThreadAllocatedBytes(id);
        double checksum=0;
        for (int i=0;i<times.length;i++) {
            long start=System.nanoTime(); checksum+=b.batch(i); times[i]=System.nanoTime()-start;
        }
        long bytes=mx.getThreadAllocatedBytes(id)-before;
        sink=checksum;
        Arrays.sort(times);
        System.out.printf("64 curve samples, 1000 queries per API per batch; p50=%.3f ms p95=%.3f ms p99=%.3f ms allocated=%d bytes checksum=%.6f%n",
                times[240]/1e6,times[456]/1e6,times[475]/1e6,bytes,checksum);
    }
}
