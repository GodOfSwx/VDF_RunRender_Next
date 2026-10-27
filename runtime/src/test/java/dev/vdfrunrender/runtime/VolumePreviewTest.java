package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.CoreCompiler;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VolumePreviewTest {
    @Test
    void volumePreviewIsOptInAndAddsOnlyTheS1GeometryKind() {
        CoreCompiler.Capabilities shipped = VdfDefinitionRegistry.capabilities();
        assertFalse(shipped.geometryKinds().contains("VOLUME_FIELD"));
        assertFalse(shipped.volumeFieldV2());
        assertFalse(shipped.distortionVectorBuffer());

        assertSame(shipped, VdfDefinitionRegistry.launchCapabilities(shipped, false, false));
        CoreCompiler.Capabilities volumeOnly = VdfDefinitionRegistry.launchCapabilities(shipped, false, true);
        assertTrue(volumeOnly.geometryKinds().contains("VOLUME_FIELD"));
        assertFalse(volumeOnly.volumeFieldV2());
        assertFalse(volumeOnly.distortionVectorBuffer());

        CoreCompiler.Capabilities bothPreviews = VdfDefinitionRegistry.launchCapabilities(shipped, true, true);
        assertTrue(bothPreviews.geometryKinds().contains("VOLUME_FIELD"));
        assertTrue(bothPreviews.geometryKinds().contains("DISTORTION_WAVE"));
        assertTrue(bothPreviews.distortionVectorBuffer());
        assertFalse(bothPreviews.volumeFieldV2());
    }
}
