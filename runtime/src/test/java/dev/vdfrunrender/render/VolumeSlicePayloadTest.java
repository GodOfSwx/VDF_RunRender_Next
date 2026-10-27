package dev.vdfrunrender.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VolumeSlicePayloadTest {
    @Test
    void indexedViewExposesGlobalFixedDiagonalVerticesAndBothPassCount() {
        VolumeSlicePayload payload = new VolumeSlicePayload();
        double[] positions = {
                -1, 1, 0.2,
                 1, 1, 0.2,
                 1,-1, 0.2,
                -1,-1, 0.2
        };
        double[] optics = {
                0.9, 0.1, 0.2, 0.3,
                0.8, 0.4, 0.5, 0.6,
                0.7, 0.7, 0.8, 0.9,
                0.6, 1.0, 1.1, 1.2
        };

        payload.begin();
        assertTrue(payload.beginLayer());
        assertTrue(payload.appendCell(0, 1, 2, 3, positions, optics));
        payload.finish();

        assertTrue(payload.valid());
        assertEquals(VolumeSlicePayload.Diagnostic.NONE, payload.diagnosticCode());
        assertEquals(1, payload.layerCount());
        assertEquals(0, payload.layerStart(0));
        assertEquals(6, payload.layerVertexCount(0));
        assertEquals(6, payload.vertexCount());
        assertEquals(12, payload.actualIssuedVertices());
        assertArrayEquals(new double[]{-1, 1, 1, -1, 1, -1},
                new double[]{payload.vertexX(0), payload.vertexX(1), payload.vertexX(2),
                        payload.vertexX(3), payload.vertexX(4), payload.vertexX(5)});
        assertEquals(0.9, payload.transmittance(0));
        assertEquals(1.2, payload.emissionB(5));
        assertThrows(IndexOutOfBoundsException.class, () -> payload.vertexX(6));
        assertThrows(IndexOutOfBoundsException.class, () -> payload.layerStart(1));
    }

    @Test
    void invalidationHidesPartiallyWrittenVerticesAndResetsIssuedCount() {
        VolumeSlicePayload payload = new VolumeSlicePayload();
        payload.begin();
        assertTrue(payload.beginLayer());
        double[] positions = {0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0};
        double[] optics = {0.5, 0.2, 0.3, 0.4, 0.5, 0.2, 0.3, 0.4, 0.5, 0.2, 0.3, 0.4, 0.5, 0.2, 0.3, 0.4};
        assertTrue(payload.appendCell(0, 1, 2, 3, positions, optics));
        payload.invalidate(VolumeSlicePayload.Diagnostic.PAYLOAD_BUDGET, "forced bounded failure");

        assertFalse(payload.valid());
        assertEquals("forced bounded failure", payload.diagnostic());
        assertEquals(0, payload.layerCount());
        assertEquals(0, payload.vertexCount());
        assertEquals(0L, payload.actualIssuedVertices());
        assertThrows(IndexOutOfBoundsException.class, () -> payload.vertexX(0));
    }
}
