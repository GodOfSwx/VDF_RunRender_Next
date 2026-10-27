package dev.vdfrunrender.runtime;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.util.profiling.InactiveProfiler;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Characterization for the resource paths shared by reload and composed flight documents. */
class VdfResourceMappingTest {

    @Test
    void effectIdsMapToTheVdfTreeWithoutTrimmingAuthoredPathSuffixes() {
        assertEquals(id("alpha", "vdf/nested/impact.vdf.json"),
                FlightDocuments.effectFile(id("alpha", "nested/impact")));
        assertEquals(id("beta", "vdf/repeated.vdf.json.vdf.json"),
                FlightDocuments.effectFile(id("beta", "repeated.vdf.json")));

        var templateFile = id("alpha", "vfx_templates/base/unused.json");
        var impactFile = id("beta", "vdf/effects/deep/bomb.vdf.json.vdf.json");
        var requested = new ArrayList<ResourceLocation>();
        var reference = """
                {"vdf_version":1,"id":"caller:projectile",
                 "runrender":{"template":"alpha:base/unused","impact":"beta:effects/deep/bomb.vdf.json"}}
                """;
        assertThrows(IllegalStateException.class, () -> FlightDocuments.resolve(reference, file -> {
            requested.add(file);
            if (file.equals(templateFile)) return "{\"quick\":{}}";
            if (file.equals(impactFile)) throw new IllegalStateException("stop after observing impact mapping");
            throw new IllegalArgumentException("Unexpected resource request: " + file);
        }));
        assertEquals(List.of(templateFile, impactFile), requested,
                "Template lookup and namespaced nested impact lookup use their respective resource trees");
    }

    @Test
    void reloadMapsNamespacesNestedPathsAndRepeatedSuffixesAndIgnoresOtherExtensions() {
        var first = id("alpha", "nested/deep/impact");
        var repeated = id("beta", "nested/repeated.vdf.json");
        var resources = new MemoryResources();
        resources.put(id("alpha", "vdf/nested/deep/impact.vdf.json"), document(first));
        resources.put(id("beta", "vdf/nested/repeated.vdf.json.vdf.json"), document(repeated));
        resources.put(id("alpha", "vdf/nested/deep/ignored.json"), document(id("alpha", "nested/deep/ignored")));
        resources.put(id("alpha", "vdf/nested/deep/ignored.vdf.json.backup"),
                document(id("alpha", "nested/deep/ignored.vdf.json.backup")));
        resources.put(id("alpha", "vdf-sibling/not-in-vdf.vdf.json"),
                document(id("alpha", "not-in-vdf")));

        var registry = new VdfDefinitionRegistry();
        reload(registry, resources);

        assertEquals(Set.of(first, repeated), registry.snapshot().definitions().keySet());
        assertTrue(registry.snapshot().errors().isEmpty(), registry.snapshot().errors().toString());
    }

    @Test
    void reloadReportsMissingCorruptUnreadableAndMismatchedDefinitions() {
        var unreadable = id("testmod", "unreadable");
        var corrupt = id("testmod", "corrupt");
        var mismatch = id("testmod", "mismatch");
        var missingTexture = id("testmod", "missing_texture");
        var resources = new MemoryResources();
        resources.putUnreadable(id("testmod", "vdf/unreadable.vdf.json"));
        resources.put(id("testmod", "vdf/corrupt.vdf.json"), "{");
        resources.put(id("testmod", "vdf/mismatch.vdf.json"), document(id("other", "mismatch")));
        resources.put(id("testmod", "vdf/missing_texture.vdf.json"), document(missingTexture, true));

        var registry = new VdfDefinitionRegistry();
        reload(registry, resources);

        assertTrue(registry.snapshot().definitions().isEmpty());
        assertEquals(Set.of(unreadable, corrupt, mismatch, missingTexture), registry.snapshot().errors().keySet());
        assertTrue(registry.snapshot().errors().get(mismatch).contains("VDF id must match"));
        assertTrue(registry.snapshot().errors().get(missingTexture).contains("Missing PNG texture"));
    }

    @Test
    void malformedReloadKeepsLastValidDefinitionAndTextureInfoButDeletionRemovesBoth() throws Exception {
        var effect = id("testmod", "nested/retained");
        var texture = id("testmod", "textures/retained.png");
        var docFile = id("testmod", "vdf/nested/retained.vdf.json");
        var resources = new MemoryResources();
        resources.put(docFile, document(effect, true));
        resources.put(texture, onePixelPng());

        var registry = new VdfDefinitionRegistry();
        reload(registry, resources);
        var previous = registry.snapshot();
        assertNotNull(registry.get(effect));
        assertEquals(1, previous.revision());
        assertTrue(previous.errors().isEmpty(), previous.errors().toString());
        assertNotNull(previous.textures().get(texture));
        var previousTexture = previous.textures().get(texture);
        assertTrue(previousTexture.problem().isEmpty());

        resources.put(docFile, "{");
        resources.remove(texture);
        reload(registry, resources);

        assertNotNull(registry.get(effect), "A malformed reload must retain the last valid definition");
        assertSame(previous.definitions().get(effect), registry.get(effect),
                "The retained entry is the same last-valid definition instance");
        assertEquals(2, registry.snapshot().revision());
        assertTrue(registry.snapshot().errors().containsKey(effect));
        assertEquals(previousTexture, registry.snapshot().textures().get(texture),
                "An invalid current texture must not discard dimensions used by the retained definition");

        resources.clear();
        reload(registry, resources);
        assertNull(registry.get(effect), "A deleted resource has no reload error and must be removed");
        assertEquals(3, registry.snapshot().revision());
        assertTrue(registry.snapshot().errors().isEmpty());
        assertFalse(registry.snapshot().textures().containsKey(texture));
    }

    private static void reload(VdfDefinitionRegistry registry, MemoryResources resources) {
        PreparableReloadListener.PreparationBarrier immediate = new PreparableReloadListener.PreparationBarrier() {
            @Override public <T> CompletableFuture<T> wait(T value) {
                return CompletableFuture.completedFuture(value);
            }
        };
        registry.reload(immediate, resources, InactiveProfiler.INSTANCE, InactiveProfiler.INSTANCE,
                Runnable::run, Runnable::run).join();
    }

    private static ResourceLocation id(String namespace, String path) {
        return ResourceLocation.fromNamespaceAndPath(namespace, path);
    }

    private static String document(ResourceLocation id) {
        return document(id, false);
    }

    private static String document(ResourceLocation id, boolean textured) {
        String material = textured
                ? "\"color\":[1,1,1,1],\"texture\":\"testmod:textures/retained.png\",\"blend\":\"ALPHA\",\"lighting\":\"FULLBRIGHT\""
                : "\"color\":[1,1,1,1],\"blend\":\"OPAQUE\",\"lighting\":\"FULLBRIGHT\"";
        return """
                {"vdf_version":1,"id":"%s","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m",%s}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
                   "activation_seconds":0,"emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(id, material);
    }

    private static byte[] onePixelPng() throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB), "png", output);
        return output.toByteArray();
    }

    private static final class MemoryResources implements ResourceManager {
        private final Map<ResourceLocation, Resource> resources = new LinkedHashMap<>();

        void put(ResourceLocation id, String contents) {
            put(id, contents.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        void put(ResourceLocation id, byte[] contents) {
            byte[] copy = contents.clone();
            resources.put(id, new Resource(null, () -> new ByteArrayInputStream(copy)));
        }

        void putUnreadable(ResourceLocation id) {
            resources.put(id, new Resource(null, () -> { throw new IOException("fixture read failure"); }));
        }

        void remove(ResourceLocation id) { resources.remove(id); }

        void clear() { resources.clear(); }

        @Override public Optional<Resource> getResource(ResourceLocation id) {
            return Optional.ofNullable(resources.get(id));
        }

        @Override public Set<String> getNamespaces() {
            var namespaces = new HashSet<String>();
            resources.keySet().forEach(id -> namespaces.add(id.getNamespace()));
            return Set.copyOf(namespaces);
        }

        @Override public List<Resource> getResourceStack(ResourceLocation id) {
            return getResource(id).map(List::of).orElseGet(List::of);
        }

        @Override public Map<ResourceLocation, Resource> listResources(String path, Predicate<ResourceLocation> filter) {
            var matches = new LinkedHashMap<ResourceLocation, Resource>();
            resources.forEach((id, resource) -> {
                if (id.getPath().startsWith(path + "/") && filter.test(id)) matches.put(id, resource);
            });
            return matches;
        }

        @Override public Map<ResourceLocation, List<Resource>> listResourceStacks(String path, Predicate<ResourceLocation> filter) {
            var matches = new LinkedHashMap<ResourceLocation, List<Resource>>();
            listResources(path, filter).forEach((id, resource) -> matches.put(id, List.of(resource)));
            return matches;
        }

        @Override public Stream<PackResources> listPacks() { return Stream.empty(); }
    }
}
