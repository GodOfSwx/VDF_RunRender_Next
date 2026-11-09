package dev.vdfrunrender.runtime;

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
import java.util.List;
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
 * and the reference validated by its own contract ({@code VisualTemplates.reference}).
 *
 * <p>This asserts decodability, not appearance: a definition that loads may still look wrong. It
 * is the cheapest check that catches the failure mode that actually shipped before — an asset
 * authored against an older schema that the loader now rejects.
 */
class AllShippedAssetsDecodeTest {

    private static final String ASSET_ROOT = "/assets/vdfrunrender/vdf";

    private static List<Path> assetFiles() throws URISyntaxException, IOException {
        URL root = AllShippedAssetsDecodeTest.class.getResource(ASSET_ROOT);
        assertNotNull(root, "asset root not on the test classpath: " + ASSET_ROOT);
        try (Stream<Path> walk = Files.walk(Path.of(root.toURI()))) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
    }

    private static boolean isTemplateReference(com.google.gson.JsonObject json) {
        return json.has("runrender") && !json.has("geometries");
    }

    @Test
    void everyShippedAssetDecodes() throws Exception {
        List<Path> files = assetFiles();
        assertFalse(files.isEmpty(), "no assets found under " + ASSET_ROOT);

        List<String> failures = new ArrayList<>();
        int definitions = 0, references = 0;
        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            try {
                com.google.gson.JsonElement parsed =
                        com.google.gson.JsonParser.parseString(text);
                assertTrue(parsed.isJsonObject(), file.getFileName() + " is not a JSON object");
                var json = parsed.getAsJsonObject();
                if (isTemplateReference(json)) {
                    // Validated against the reference contract, which is what the loader will do
                    // once the template has been resolved. Resolving needs the Minecraft resource
                    // manager, which a headless unit test does not have.
                    dev.vdfrunrender.runtime.VisualTemplates.reference(json);
                    references++;
                } else {
                    Model.Definition definition = VdfLoader.load(text);
                    assertNotNull(definition.id(), file.getFileName() + " decoded without an id");
                    definitions++;
                }
            } catch (RuntimeException e) {
                // CoreException extends IllegalArgumentException, which is a RuntimeException, so
                // a multi-catch naming both would not compile.
                failures.add(file.getFileName() + " -> " + e.getMessage());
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
    void everyDefinitionIdIsUniqueAcrossTheShippedCorpus() throws Exception {
        // Two definitions sharing an id would make a lookup ambiguous at runtime, and nothing else
        // checks that because each asset test loads only its own file.
        List<Path> files = assetFiles();
        java.util.Map<String, Path> seen = new java.util.HashMap<>();
        List<String> collisions = new ArrayList<>();
        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            var json = com.google.gson.JsonParser.parseString(text).getAsJsonObject();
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
