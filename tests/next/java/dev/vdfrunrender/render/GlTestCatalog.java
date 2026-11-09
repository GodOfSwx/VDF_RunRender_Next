package dev.vdfrunrender.render;

import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.discovery.ClassNameFilter;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.TagFilter;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.TreeSet;

/** JUnit discovery only: select GL classes before Gradle forks a JVM per native context. */
public final class GlTestCatalog {
    private GlTestCatalog() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2) throw new IllegalArgumentException("Expected output file and test class directories");
        var roots = new LinkedHashSet<Path>();
        Arrays.stream(args).skip(1).map(Path::of).forEach(roots::add);
        var request = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectClasspathRoots(roots))
                .filters(ClassNameFilter.includeClassNamePatterns(".*"),
                        TagFilter.includeTags("gl"), TagFilter.excludeTags("benchmark"))
                .build();
        var plan = LauncherFactory.create().discover(request);
        var names = new TreeSet<String>();
        for (var root : plan.getRoots()) for (var test : plan.getDescendants(root)) {
            test.getSource().ifPresent(source -> {
                if (source instanceof ClassSource type) names.add(type.getClassName());
                else if (source instanceof MethodSource method) names.add(method.getClassName());
            });
        }
        if (names.isEmpty()) throw new IllegalStateException("JUnit did not discover any non-benchmark GL tests");
        var output = Path.of(args[0]);
        Files.createDirectories(output.toAbsolutePath().getParent());
        Files.write(output, names, StandardCharsets.UTF_8);
        System.out.println("Discovered " + names.size() + " GL test classes; no GL contexts executed during discovery.");
    }
}
