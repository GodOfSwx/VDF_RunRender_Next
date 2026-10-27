import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Deterministic work comparison; reflection/setup are outside latency measurements. */
public class CertifiedPrefixComparison {
    record Outcome(String status,double toi,long evaluations) {}
    private static List<Outcome> run(Path production,Path tests) throws Exception {
        try(var loader=new URLClassLoader(new java.net.URL[]{production.toUri().toURL(),tests.toUri().toURL()},
                ClassLoader.getPlatformClassLoader())) {
            String prefix="dev.archetype.vfx.core.v2.";
            var corpus=loader.loadClass(prefix+"benchmark.CcdBenchmarkCorpus");
            var queries=loader.loadClass(prefix+"collision.ContinuousCapsuleQuery");
            var workspace=loader.loadClass(prefix+"collision.ContinuousCapsuleWorkspace");
            var result=loader.loadClass(prefix+"collision.ContinuousCapsuleResult");
            Method query=null;
            for(var method:queries.getMethods())if(method.getName().equals("queryContinuous"))query=method;
            if(query==null)throw new IllegalStateException("CCD entry point missing");
            var cases=(List<?>)corpus.getMethod("generateStandardCorpus").invoke(null);
            var outcomes=new ArrayList<Outcome>();
            Object scratch=workspace.getConstructor().newInstance(),out=result.getConstructor().newInstance();
            workspace.getField("trackEvaluations").setBoolean(scratch,true);
            for(Object c:cases) {
                Object[] inputs=new Object[33];int i=0;
                for(var component:c.getClass().getRecordComponents())if(component.getType()==double.class)
                    inputs[i++]=component.getAccessor().invoke(c);
                if(i!=31)throw new IllegalStateException("Unexpected corpus layout");
                inputs[i++]=scratch;inputs[i]=out;query.invoke(null,inputs);
                outcomes.add(new Outcome(result.getField("status").get(out).toString(),
                        result.getField("toi").getDouble(out),workspace.getField("distanceEvaluations").getInt(scratch)));
            }
            return outcomes;
        }
    }
    public static void main(String[] args) throws Exception {
        if(args.length!=3)throw new IllegalArgumentException("baseline.jar current-classes test-classes");
        var old=run(Path.of(args[0]),Path.of(args[2]));var current=run(Path.of(args[1]),Path.of(args[2]));
        if(old.size()!=current.size())throw new AssertionError("Corpus size changed");
        long oldWork=0,newWork=0;int statusChanges=0,toiBitChanges=0;double maxToiChange=0;
        var transitions=new java.util.TreeMap<String,Integer>();int example=-1;
        for(int i=0;i<old.size();i++) {
            var a=old.get(i);var b=current.get(i);oldWork+=a.evaluations;newWork+=b.evaluations;
            transitions.merge(a.status+" -> "+b.status,1,Integer::sum);
            if(example<0&&i<100&&a.evaluations-b.evaluations>=3)example=i;
            if(!a.status.equals(b.status))statusChanges++;
            if(a.status.equals("CONTACT")&&b.status.equals("CONTACT")) {
                if(Double.doubleToRawLongBits(a.toi)!=Double.doubleToRawLongBits(b.toi))toiBitChanges++;
                maxToiChange=Math.max(maxToiChange,Math.abs(a.toi-b.toi));
            }
        }
        System.out.printf(Locale.ROOT,"cases=%d distance_evaluations=%d->%d reduction=%.3f%% status_changes=%d contact_toi_bit_changes=%d max_contact_toi_change=%.17g%n",
                old.size(),oldWork,newWork,100.0*(oldWork-newWork)/oldWork,statusChanges,toiBitChanges,maxToiChange);
        System.out.println("status_transitions="+transitions);
        if(example>=0)System.out.println("direct_impact_example_index="+example+" before="+old.get(example)+" after="+current.get(example));
        System.out.println("Counters establish work for this fixed corpus, not latency/FPS or universal correctness.");
    }
}
