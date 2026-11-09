package dev.vdfrunrender.runtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Loads every shipped VDF asset so a broken one cannot reach a release unnoticed.
 *
 * <p>Individual tests cover individual assets, which means a new or edited asset is only validated
 * if someone remembers to write a test for it. This walks the asset directories on the test
 * classpath instead, so the whole shipped corpus is decoded on every run. The five directories
 * ({@code audit}, {@code gameplay}, {@code distortion_test}, {@code test}, {@code volume_test})
 * are everything under {@code assets/vdfrunrender/vdf}.
 *
 * <p>Two document shapes live in that corpus and they are validated by different rules:
 * <ul>
 *   <li>a <b>definition</b> has {@code paths}, {@code geometries}, {@code materials} and
 *       {@code composition} and is what {@link VdfLoader#load} accepts;</li>
 *   <li>a <b>template reference</b> has only {@code vdf_version}, {@code id} and {@code runrender},
 *       and {@code VisualTemplates} resolves it against {@code assets/vdfrunrender/vfx_templates}
 *       before Core ever sees it.</li>
 * </ul>
 * Treating the second kind as a definition reports 13 phantom failures, so the shape is detected
 * and the reference validated by its own contract.
 *
 * <p>A reference is not validated by shape alone: its {@code runrender.template} must resolve to a
 * file that exists. Checking only the shape would pass a document pointing at a template somebody
 * deleted, which fails at load time in the game with a message about a missing resource rather than
 * about a broken asset.
 *
 * <p>This asserts decodability, not appearance: a definition that loads may still look wrong. It
 * is the cheapest check that catches the failure mode that actually shipped before — an asset
 * authored against an older schema that the loader now rejects.
 */
class AllShippedAssetsDecodeTest {

    private static final String ASSET_ROOT = "/assets/vdfrunrender/vdf";
    private static final String TEMPLATE_ROOT = "/assets/vdfrunrender/vfx_templates";

    private static List<Path> filesUnder(String resourceRoot)
            throws URISyntaxException, IOException {
        URL root = AllShippedAssetsDecodeTest.class.getResource(resourceRoot);
        assertNotNull(root, "resource root not on the test classpath: " + resourceRoot);
        try (Stream<Path> walk = Files.walk(Path.of(root.toURI()))) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
    }

    private static List<Path> assetFiles() throws URISyntaxException, IOException {
        return filesUnder(ASSET_ROOT);
    }

    private static boolean isTemplateReference(JsonObject json) {
        return json.has("runrender") && !json.has("geometries");
    }

    /**
     * Template ids that have a backing file, derived from the directory contents.
     *
     * <p>{@code VisualTemplates.TEMPLATE_FILES} maps an id through a Minecraft
     * {@code FileToIdConverter} with a {@code vfx_templates/} prefix and a {@code .json} suffix, so
     * the file name IS the id. Reading the directory reproduces that mapping without needing the
     * resource manager.
     */
    private static Set<String> availableTemplateIds() throws URISyntaxException, IOException {
        Set<String> ids = new TreeSet<>();
        for (Path file : filesUnder(TEMPLATE_ROOT)) {
            String name = file.getFileName().toString();
            ids.add(name.substring(0, name.length() - ".json".length()));
        }
        return ids;
    }

    private static String jsonString(JsonObject object, String field) {
        var value = object.get(field);
        assertNotNull(value, "missing field " + field);
        assertTrue(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString(),
                "field " + field + " must be a string");
        return value.getAsString();
    }

    /**
     * Decodes every shipped asset through the same path the game uses.
     *
     * <p>A template reference must go through {@link FlightDocuments#load}, not only
     * {@code VisualTemplates.reference}. Validating the reference shape and its template target
     * leaves the patch body unchecked: changing {@code runrender.motion.kind} to an invalid token
     * kept all five asset tests green while {@code FlightDocuments.load} rejected the file with
     * "Unknown flight motion", because that is the code that validates the patch fields.
     * {@code FlightDocuments.bundled} reads through the class loader, so this works headless.
     */
    @Test
    void everyShippedAssetDecodes() throws Exception {
        List<Path> files = assetFiles();
        assertFalse(files.isEmpty(), "no assets found under " + ASSET_ROOT);

        List<String> failures = new ArrayList<>();
        int definitions = 0, references = 0;
        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            try {
                var parsed = JsonParser.parseString(text);
                assertTrue(parsed.isJsonObject(), file.getFileName() + " is not a JSON object");
                var json = parsed.getAsJsonObject();
                if (isTemplateReference(json)) {
                    // Full resolution: reference shape, template target existence, patch field
                    // validation and the resulting Core document.
                    Model.Definition definition = FlightDocuments.load(text);
                    assertNotNull(definition.id(), file.getFileName() + " resolved without an id");
                    String declared = jsonString(json, "id");
                    assertEquals(declared, definition.id(),
                            file.getFileName() + " declares id " + declared
                                    + " but resolves to " + definition.id());
                    references++;
                } else {
                    Model.Definition definition = VdfLoader.load(text);
                    assertNotNull(definition.id(), file.getFileName() + " decoded without an id");
                    definitions++;
                }
            } catch (RuntimeException e) {
                // CoreException extends IllegalArgumentException, which is a RuntimeException, so
                // a multi-catch naming both would not compile.
                int newline = e.getMessage() == null ? -1 : e.getMessage().indexOf('\n');
                String message = e.getMessage() == null ? e.toString()
                        : newline < 0 ? e.getMessage() : e.getMessage().substring(0, newline);
                failures.add(file.getFileName() + " -> " + message);
            }
        }
        assertTrue(failures.isEmpty(),
                files.size() + " assets (" + definitions + " definitions, " + references
                        + " template references), " + failures.size() + " failed:\n  "
                        + String.join("\n  ", failures));
        assertTrue(definitions > 0, "the corpus must contain decoded definitions, not only references");
        assertTrue(references > 0, "the corpus is expected to contain template references");
    }

    @Test
    void everyTemplateTargetResolves() throws Exception {
        // Separate from the corpus walk so a deletion of a referenced template names the template
        // rather than surfacing as one line in a long failure list. Resolution itself is exercised
        // by everyShippedAssetDecodes; this test exists to name the culprit clearly.
        Set<String> templates = availableTemplateIds();
        assertFalse(templates.isEmpty(), "no templates found under " + TEMPLATE_ROOT);

        Set<String> referenced = new LinkedHashSet<>();
        List<String> missing = new ArrayList<>();
        for (Path file : assetFiles()) {
            var json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            if (!isTemplateReference(json)) continue;
            JsonObject call = json.getAsJsonObject("runrender");
            if (!call.has("template")) continue;
            String template = jsonString(call, "template");
            referenced.add(template);
            String bare = template.contains(":")
                    ? template.substring(template.indexOf(':') + 1) : template;
            if (!templates.contains(bare)) {
                missing.add(file.getFileName() + " -> " + template);
            }
        }
        assertTrue(missing.isEmpty(), "assets reference templates that do not exist: " + missing);
        assertFalse(referenced.isEmpty(), "no template references were found to resolve");
    }

    /**
     * Declared id must match the resource path, which is what the registry enforces.
     *
     * <p>{@code VdfDefinitionRegistry.parseDocuments} loads each document and rejects it with
     * "VDF id must match resource path" when {@code definition.id()} differs from the resource
     * location ({@code VdfDefinitionRegistry.java:281}). Nothing in the test suite checked that, so
     * an asset whose id disagreed with its path would load in isolation and be dropped by the
     * registry with an error entry the player never sees.
     *
     * <p>The expectation is derived from the file's own path under {@code assets/vdfrunrender/vdf/},
     * because that is the id the registry will look it up by.
     */
    @Test
    void everyAssetIdMatchesItsResourcePath() throws Exception {
        List<String> mismatches = new ArrayList<>();
        for (Path file : assetFiles()) {
            var json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            String declared = jsonString(json, "id");
            String expected = expectedResourceId(file);
            if (!expected.equals(declared)) {
                mismatches.add(file.getFileName() + " declares " + declared + " but path implies " + expected);
            }
        }
        assertTrue(mismatches.isEmpty(), "asset ids do not match their resource paths: " + mismatches);
    }

    /**
     * The id a file under {@code assets/vdfrunrender/vdf/} must declare.
     *
     * <p>Mirrors {@code FileToIdConverter("vdf", ".vdf.json")}: the {@code vdf/} directory is the
     * converter's prefix and is <b>not</b> part of the id, and the suffix stripped is the full
     * {@code .vdf.json} rather than {@code .json}. So
     * {@code assets/vdfrunrender/vdf/audit/motion_helix.vdf.json} must declare
     * {@code vdfrunrender:audit/motion_helix}.
     */
    private static String expectedResourceId(Path file) throws URISyntaxException {
        Path root = Path.of(Objects.requireNonNull(
                AllShippedAssetsDecodeTest.class.getResource(ASSET_ROOT)).toURI());
        String relative = root.relativize(file).toString().replace('\\', '/');
        String suffix = ".vdf.json";
        String path = relative.endsWith(suffix)
                ? relative.substring(0, relative.length() - suffix.length())
                : relative;
        return "vdfrunrender:" + path;
    }

    @Test
    void everyTemplateFileIsAQuickVdfDocument() throws Exception {
        // VisualTemplates requires the resolved target to carry "quick"; a template without it
        // fails only once a referencing asset is loaded in the game.
        for (Path file : filesUnder(TEMPLATE_ROOT)) {
            var json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            boolean isPatch = json.has("runrender");
            assertTrue(isPatch || json.has("quick"),
                    file.getFileName() + " is neither a patch (runrender) nor a Quick VDF document (quick)");
            if (isPatch) {
                // A patch must itself name a template, otherwise resolution has nothing to read.
                JsonObject call = json.getAsJsonObject("runrender");
                assertTrue(call.has("template"),
                        file.getFileName() + " is a patch without a template field");
            }
        }
    }

    @Test
    void everyDefinitionIdIsUniqueAcrossTheShippedCorpus() throws Exception {
        // Two definitions sharing an id would make a lookup ambiguous at runtime, and nothing else
        // checks that because each asset test loads only its own file.
        java.util.Map<String, Path> seen = new java.util.HashMap<>();
        List<String> collisions = new ArrayList<>();
        for (Path file : assetFiles()) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            var json = JsonParser.parseString(text).getAsJsonObject();
            if (isTemplateReference(json)) continue;
            String id = VdfLoader.load(text).id();
            Path previous = seen.putIfAbsent(id, file);
            if (previous != null) {
                collisions.add(id + " in both " + previous.getFileName() + " and " + file.getFileName());
            }
        }
        assertTrue(collisions.isEmpty(), "duplicate definition ids: " + collisions);
    }

    @Test
    void theAssetCorpusIsLargeEnoughForThisTestToMeanSomething() throws Exception {
        // Guards the walk itself: a path or resource-packaging change that silently returns zero
        // files would make the two tests above pass vacuously.
        int count = assetFiles().size();
        assertTrue(count >= 80, "expected at least 80 shipped assets, found " + count);
    }
}
