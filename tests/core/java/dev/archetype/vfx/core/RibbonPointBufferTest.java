package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RibbonPointBufferTest {
    private static Model.RibbonGeometry spec(int maxPoints, double spacing, double lifetime) {
        return new Model.RibbonGeometry(maxPoints, spacing, lifetime, Model.RibbonFacing.CAMERA,
                Model.ScalarCurve.constant(1.0), Model.ColorGradient.constant(1.0, 1.0, 1.0, 1.0), false);
    }

    @Test void keepsNewestToOldestRingOrderAfterOverflowAndSpacingUpdates() {
        var history = new RibbonPointBuffer(spec(4, 0.5, 5.0));
        history.appendPoint(0.0f, 0.0f, 0.0f);
        history.appendPoint(1.0f, 0.0f, 0.0f);
        history.appendPoint(2.0f, 0.0f, 0.0f);
        history.appendPoint(3.0f, 0.0f, 0.0f);
        history.appendPoint(4.0f, 0.0f, 0.0f);

        assertEquals(4, history.pointCount());
        assertEquals(0, history.headIndex());
        assertEquals(4.0f, history.px[history.ringIndex(0)]);
        assertEquals(3.5f, history.px[history.ringIndex(1)]);
        assertEquals(3.0f, history.px[history.ringIndex(2)]);
        assertEquals(2.5f, history.px[history.ringIndex(3)]);

        float distanceBeforeCloseUpdate = history.lengthAcc[history.headIndex()];
        history.appendPoint(4.1f, 0.0f, 0.0f);
        assertEquals(4.0f, history.px[history.headIndex()], 1.0e-6f,
                "Sub-spacing movement must not move the last emitted sample");
        assertEquals(distanceBeforeCloseUpdate, history.lengthAcc[history.headIndex()]);
        assertEquals(4, history.pointCount());
        history.appendPoint(4.5f, 0.0f, 0.0f);
        assertEquals(4.5f, history.px[history.ringIndex(0)], 1.0e-6f);
        assertEquals(4.0f, history.px[history.ringIndex(1)], 1.0e-6f);
        assertEquals(0.5f, history.lengthAcc[history.ringIndex(0)]
                - history.lengthAcc[history.ringIndex(1)], 1.0e-6f);
    }

    @Test void expiresOldPointsByAgeAndCanBeReusedAfterClear() {
        var history = new RibbonPointBuffer(spec(8, 0.5, 0.15));
        history.appendPoint(0.0f, 0.0f, 0.0f);
        history.step(0.10f);
        history.appendPoint(0.5f, 0.0f, 0.0f);
        history.step(0.06f);

        assertEquals(1, history.pointCount());
        assertEquals(0.5f, history.px[history.ringIndex(0)]);
        assertEquals(0.06f, history.age[history.ringIndex(0)], 1.0e-6f);

        history.clear();
        assertEquals(0, history.pointCount());
        history.appendPoint(7.0f, 0.0f, 0.0f);
        assertEquals(1, history.pointCount());
        assertEquals(7.0f, history.px[history.headIndex()]);
    }

    @Test void accumulatesSubSpacingMotionUntilItCanAppendAPathSample() {
        var history = new RibbonPointBuffer(spec(32, 0.1, 10.0));
        for (int i = 0; i <= 100; i++) {
            history.appendPoint(i * 0.01f, 0.0f, 0.0f);
            history.step(0.05f);
        }

        assertTrue(history.pointCount() >= 9,
                "Repeated movement smaller than pointSpacing must eventually append points");
        assertTrue(history.lengthAcc[history.headIndex()] >= 0.9f,
                "Accumulated ribbon length must include movement between emitted points");
        for (int k = 0; k < history.pointCount() - 1; k++) {
            int newest = history.ringIndex(k);
            int older = history.ringIndex(k + 1);
            float dx = history.px[newest] - history.px[older];
            assertTrue(dx >= 0.099f && dx <= 0.12f,
                    "Adjacent stored points must retain authored spacing; got " + dx);
        }
        float newestX = history.px[history.ringIndex(0)];
        float oldestX = history.px[history.ringIndex(history.pointCount() - 1)];
        float storedLength = history.lengthAcc[history.ringIndex(0)]
                - history.lengthAcc[history.ringIndex(history.pointCount() - 1)];
        assertEquals(newestX - oldestX, storedLength, 1.0e-5f,
                "Stored length must match straight-line mesh distances");

        var resetHistory = new RibbonPointBuffer(spec(8, 0.1, 10.0));
        resetHistory.appendPoint(0.0f, 0.0f, 0.0f);
        resetHistory.appendPoint(0.09f, 0.0f, 0.0f);
        resetHistory.clear();
        resetHistory.appendPoint(0.0f, 0.0f, 0.0f);
        resetHistory.appendPoint(0.06f, 0.0f, 0.0f);
        assertEquals(1, resetHistory.pointCount(), "Clear must reset residual spacing");
        resetHistory.appendPoint(0.12f, 0.0f, 0.0f);
        assertEquals(2, resetHistory.pointCount());
    }

    @Test void interpolatesEverySpacingCrossingAndCarriesResidualAcrossTurns() {
        var history = new RibbonPointBuffer(spec(8, 1.0, 10.0));
        history.appendPoint(0.0f, 0.0f, 0.0f);
        history.appendPoint(0.6f, 0.0f, 0.0f);
        history.appendPoint(0.0f, 0.0f, 0.0f);

        assertEquals(2, history.pointCount());
        assertEquals(0.2f, history.px[history.ringIndex(0)], 1.0e-6f,
                "A turn must emit the interpolated point at the spacing crossing");
        assertEquals(0.0f, history.py[history.ringIndex(0)], 1.0e-6f);
        assertEquals(1.0f, history.lengthAcc[history.ringIndex(0)], 1.0e-6f);

        history.appendPoint(-0.6f, 0.0f, 0.0f);
        assertEquals(2, history.pointCount(), "Residual movement below spacing must remain pending");
        history.appendPoint(-1.0f, 0.0f, 0.0f);
        assertEquals(3, history.pointCount());
        assertEquals(-0.8f, history.px[history.ringIndex(0)], 1.0e-6f);
        assertEquals(2.0f, history.lengthAcc[history.ringIndex(0)], 1.0e-6f);
    }

    @Test void emitsAllSpacingCrossingsForALargeMovementSegment() {
        var history = new RibbonPointBuffer(spec(4, 0.5, 10.0));
        history.appendPoint(0.0f, 0.0f, 0.0f);
        history.appendPoint(1.3f, 0.0f, 0.0f);

        assertEquals(3, history.pointCount());
        assertEquals(1.0f, history.px[history.ringIndex(0)], 1.0e-6f);
        assertEquals(0.5f, history.px[history.ringIndex(1)], 1.0e-6f);
        assertEquals(0.0f, history.px[history.ringIndex(2)], 1.0e-6f);
        assertEquals(1.0f, history.lengthAcc[history.ringIndex(0)], 1.0e-6f);

        history.appendPoint(1.4f, 0.0f, 0.0f);
        assertEquals(3, history.pointCount());
        history.appendPoint(1.6f, 0.0f, 0.0f);
        assertEquals(4, history.pointCount());
        assertEquals(1.5f, history.px[history.ringIndex(0)], 1.0e-6f,
                "The unconsumed 0.3-unit remainder must affect the next crossing");
        assertEquals(1.5f, history.lengthAcc[history.ringIndex(0)], 1.0e-6f);
    }

    @Test void honorsAuthoredMaximumEvenWhenRendererCouldSmoothMorePoints() {
        var history = new RibbonPointBuffer(spec(2, 0.1, 10.0));
        for (int i = 0; i < 4; i++) history.appendPoint(i, 0.0f, 0.0f);
        assertEquals(2, history.maxPoints);
        assertEquals(2, history.pointCount());
    }
}
