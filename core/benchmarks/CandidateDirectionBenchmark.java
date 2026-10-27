import dev.archetype.vfx.core.v2.collision.CandidateDirection;
import java.util.Locale;
import java.util.Random;

/** Standalone CPU microbenchmark; no machine-dependent assertion in CI. */
public final class CandidateDirectionBenchmark {
    private static final int COUNT=5_000_000;
    private static volatile double blackhole;

    private static double oldLengths(double[] p) {
        double sum=0;
        for(int i=0;i<COUNT;i++) {int o=(i&4095)*3;sum+=Math.hypot(Math.hypot(p[o],p[o+1]),p[o+2]);}
        return sum;
    }

    private static double newLengths(double[] p) {
        double sum=0;
        for(int i=0;i<COUNT;i++) {int o=(i&4095)*3;sum+=CandidateDirection.length(p[o],p[o+1],p[o+2]);}
        return sum;
    }

    private static void measure(double[] p,int round,boolean baseline) {
        long start=System.nanoTime();
        double sum=baseline ? oldLengths(p) : newLengths(p);
        long elapsed=System.nanoTime()-start;blackhole=sum;
        System.out.printf(Locale.ROOT,"round=%d variant=%s ns_per_length=%.3f checksum=%.9g%n",
                round,baseline?"hypot":"hybrid",(double)elapsed/COUNT,blackhole);
    }

    public static void main(String[] args) {
        double[] p=new double[4096*3];var random=new Random(93281);
        for(int i=0;i<p.length;i++) p[i]=random.nextDouble()-.5;
        // Both paths are compiled before any reported window. Every measured
        // call reads the same preallocated, nonconstant input population.
        for(int i=0;i<3;i++) {blackhole=oldLengths(p);blackhole=newLengths(p);}
        for(int round=0;round<6;round++) {
            measure(p,round,round%2==0);measure(p,round,round%2!=0);
        }
    }
}
