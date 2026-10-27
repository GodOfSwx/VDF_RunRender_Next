import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;

/** Alternating, primed whole-fixture A/B; invoke through cloth-comparison.gradle in RunRender. */
public final class ClothComparison {
    private static final String BENCHMARK = "dev.vdfrunrender.verification.V2ClothPerformanceBenchmark";

    private static void run(URLClassLoader loader) throws Exception {
        loader.loadClass(BENCHMARK).getMethod("main", String[].class).invoke(null, (Object) new String[0]);
    }

    public static void main(String[] args) throws Exception {
        String baseline = System.getProperty("clothComparisonBaseline");
        if (baseline == null) throw new IllegalArgumentException("Set -DclothComparisonBaseline to a saved Core JAR");
        int rounds = Integer.getInteger("clothComparisonRounds", 4);
        if (rounds < 2) throw new IllegalArgumentException("At least two alternating rounds are required");
        var paths = Arrays.stream(System.getProperty("java.class.path").split(java.io.File.pathSeparator))
                .map(Path::of).toList();
        var old = new ArrayList<URL>();
        var current = new ArrayList<URL>();
        old.add(Path.of(baseline).toUri().toURL());
        current.add(Path.of(System.getProperty("clothComparisonCurrent",
                "../VFXRebuild/core/build/classes/java/main")).toUri().toURL());
        for (var path : paths) {
            old.add(path.toUri().toURL());
            current.add(path.toUri().toURL());
        }
        System.setProperty("vdfrunrender.clothBenchmarkRuns", "1");
        try (var before = new URLClassLoader(old.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
             var after = new URLClassLoader(current.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            for (var loader : new URLClassLoader[]{before, after}) {
                for (String type : new String[]{"dev.archetype.vfx.core.v2.collision.ContinuousCapsuleQuery",
                        "dev.vdfrunrender.runtime.VdfClothSystem"}) {
                    System.out.println(type + " source=" + loader.loadClass(type).getProtectionDomain().getCodeSource().getLocation());
                }
                System.out.println("PRIME variant=" + (loader == before ? "baseline" : "optimized"));
                run(loader);
            }
            for (int round = 0; round < rounds; round++) for (int half = 0; half < 2; half++) {
                boolean useBaseline = (round + half) % 2 == 0;
                System.out.println("COMPARISON round=" + round + " variant=" + (useBaseline ? "baseline" : "optimized"));
                run(useBaseline ? before : after);
            }
        }
    }
}
