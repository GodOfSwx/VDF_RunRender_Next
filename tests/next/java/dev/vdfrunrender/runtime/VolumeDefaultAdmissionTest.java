package dev.vdfrunrender.runtime;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VolumeDefaultAdmissionTest {
    @Test
    void shippedCapabilitiesAdmitBundledS1Volumes() throws Exception {
        var shipped = VdfDefinitionRegistry.capabilities();
        assertTrue(shipped.geometryKinds().contains("VOLUME_FIELD"));
        assertFalse(shipped.volumeFieldV2());

        var root = Path.of(System.getProperty("runrender.next.project"));
        var folder = root.resolve("src/next/resources/assets/vdfrunrender/vdf/volume_test");
        var documents = new LinkedHashMap<ResourceLocation, String>();
        try (var files = Files.list(folder)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".vdf.json")).sorted().toList()) {
                String name = file.getFileName().toString();
                String id = name.substring(0, name.length() - ".vdf.json".length());
                documents.put(ResourceLocation.fromNamespaceAndPath("vdfrunrender", "volume_test/" + id),
                        Files.readString(file));
            }
        }
        assertFalse(documents.isEmpty());
        var parsed = VdfDefinitionRegistry.parse(documents, 1);
        assertTrue(parsed.errors().isEmpty(), () -> parsed.errors().toString());
        assertEquals(documents.keySet(), parsed.definitions().keySet());
    }
}
