package dev.vdfrunrender.render.distortion;

import dev.vdfrunrender.render.distortion.DistortionLogicPrototype.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-G B4.1: CPU Prototype Focused Tests:
 * 1. Oracle 7: Occluded foreground halo elimination & active refraction control.
 * 2. Oracle 8: Narrow wave footprint with UV sampling outside footprint + Negative Control.
 * 3. Tilted mesh depth mismatch counterexample + Negative Control.
 * 4. Two waves at different depths with independent alpha reset.
 * 5. Destination depth testing: Wave behind foreground with UV displacement away from foreground preserves foreground.
 * 6. Discard semantics: Discarded fragment leaves previous wave / background strictly untouched (no overwrite).
 * 7. Discard threshold: Shader effective alpha (sampleAlpha * waveAlpha < 0.1) and output alpha blend equation.
 * 8. End-to-end pipeline: Non-degenerate 3D triangle -> Sutherland-Hodgman clipping (with attribute interpolation)
 *    -> toNdc (with non-zero Z displacement quotient term) -> computeZMask -> simulateMaskPass -> simulateDrawPass.
 * 9. Projection differential FOV and aspect ratio scaling parity.
 */
class DistortionLogicPrototypeTest {

    private static final float EPSILON = 1e-4f;

    @Test
    void testOracle7OccludedAndActiveRefraction() {
        int width = 1000;
        int height = 1000;

        // 1. Build Scene Color: Left [0, 500] Red (1, 0, 0), Right [500, 1000] White (1, 1, 1)
        ImageFixture mainColor = new ImageFixture(width, height);
        mainColor.fillRect(0, 0, 500, height, 1.0f, 0.0f, 0.0f, 1.0f);
        mainColor.fillRect(500, 0, 1000, height, 1.0f, 1.0f, 1.0f, 1.0f);

        // Add Checkerboard in [700, 900] x [400, 600], tileSize = 20
        // (785, 485) -> i = 4, j = 4 -> (4+4)=8 (even) -> White (1, 1, 1)
        // (735, 485) -> i = 1, j = 4 -> (1+4)=5 (odd) -> Black (0, 0, 0)
        mainColor.fillCheckerboard(700, 400, 900, 600, 20,
            1.0f, 1.0f, 1.0f, // even = white
            0.0f, 0.0f, 0.0f  // odd = black
        );

        // 2. Build Scene Depth: Red column Z=10 (z_win=0.3), Wall Z=30 (z_win=0.8)
        DepthFixture mainDepth = new DepthFixture(width, height);
        mainDepth.fillRect(0, 0, 500, height, 0.3f);
        mainDepth.fillRect(500, 0, 1000, height, 0.8f);

        // 3. Setup SnapshotTarget
        SnapshotTargetFixture snapshot = new SnapshotTargetFixture(width, height);
        snapshot.copyFrom(mainColor, mainDepth);
        snapshot.resetAlpha();

        // 4. Wave parameters: depth Z=20 (z_win = 0.60)
        float zMask = 0.60f;
        float deltaU = -0.05f; // Shift left 50 px
        float deltaV = 0.0f;

        // Execute Mask Pass with FULL_VIEWPORT (Approved B3)
        DistortionLogicPrototype.simulateMaskPass(
            snapshot, zMask, 500, 400, 900, 600, MaskMode.FULL_VIEWPORT, null
        );

        // Verify mask at source point (460, 500):
        // Scene depth at 460 is 0.30 < zMask (0.60) -> alpha must be 0.0F
        assertEquals(0.0f, snapshot.alpha[500][460], EPSILON, "Source point in red column must have alpha 0.0");

        // Verify mask at unoccluded checkerboard source point (735, 485):
        // Scene depth at 735 is 0.80 > zMask (0.60) -> alpha must remain 1.0F
        assertEquals(1.0f, snapshot.alpha[485][735], EPSILON, "Unoccluded checkerboard source point must have alpha 1.0");

        // Execute Draw Pass
        ImageFixture outputTarget = mainColor.copy();
        WaveRegion wave = new WaveRegion(500, 400, 900, 600, deltaU, deltaV, 0.60f, 1.0f);
        DistortionLogicPrototype.simulateDrawPass(mainColor, mainDepth, snapshot, outputTarget, wave, null);

        // --- Assert Oracle 7 Criteria ---
        // Criterion A: Occluded point (510, 500) outside red column must NOT have red halo
        // Output must retain white background: G >= 0.99 and B >= 0.99
        float[] occludedPixel = outputTarget.getPixel(510, 500);
        assertTrue(occludedPixel[1] >= 0.99f && occludedPixel[2] >= 0.99f,
            "Occluded point (510, 500) must stay white (G,B >= 0.99), but was: R=" + occludedPixel[0]
                + ", G=" + occludedPixel[1] + ", B=" + occludedPixel[2]);

        // Criterion B: Unoccluded point (785, 485) must successfully refract black from (735, 485)
        // Original color was white; after distortion it must be black: R,G,B <= 0.01
        float[] unoccludedPixel = outputTarget.getPixel(785, 485);
        assertTrue(unoccludedPixel[0] <= 0.01f && unoccludedPixel[1] <= 0.01f && unoccludedPixel[2] <= 0.01f,
            "Unoccluded point (785, 485) must refract to black (R,G,B <= 0.01), but was: R=" + unoccludedPixel[0]
                + ", G=" + unoccludedPixel[1] + ", B=" + unoccludedPixel[2]);
    }

    @Test
    void testOracle8NarrowFootprintFullViewportVsNegativeControl() {
        int width = 1000;
        int height = 1000;

        // Scene: Red column in [0, 500] (Z=10, z_win=0.3), White wall in [500, 1000] (Z=30, z_win=0.8)
        ImageFixture mainColor = new ImageFixture(width, height);
        mainColor.fillRect(0, 0, 500, height, 1.0f, 0.0f, 0.0f, 1.0f);
        mainColor.fillRect(500, 0, 1000, height, 1.0f, 1.0f, 1.0f, 1.0f);

        DepthFixture mainDepth = new DepthFixture(width, height);
        mainDepth.fillRect(0, 0, 500, height, 0.3f);
        mainDepth.fillRect(500, 0, 1000, height, 0.8f);

        // Narrow wave: footprint strictly [500, 700] x [400, 600] at depth Z=20 (z_win=0.6)
        float zMask = 0.60f;
        float deltaU = -0.05f; // -50 px shift: dest 510 -> source 460 (OUTSIDE footprint [500, 700])
        float deltaV = 0.0f;
        WaveRegion narrowWave = new WaveRegion(500, 400, 700, 600, deltaU, deltaV, 0.60f, 1.0f);

        // Case 1: FULL_VIEWPORT (Approved B3)
        SnapshotTargetFixture snapshotApproved = new SnapshotTargetFixture(width, height);
        snapshotApproved.copyFrom(mainColor, mainDepth);
        DistortionLogicPrototype.simulateMaskPass(
            snapshotApproved, zMask, 500, 400, 700, 600, MaskMode.FULL_VIEWPORT, null
        );

        ImageFixture outputApproved = mainColor.copy();
        DistortionLogicPrototype.simulateDrawPass(mainColor, mainDepth, snapshotApproved, outputApproved, narrowWave, null);

        float[] pixelApproved = outputApproved.getPixel(510, 500);
        assertTrue(pixelApproved[1] >= 0.99f && pixelApproved[2] >= 0.99f,
            "Full-viewport mask must protect (510, 500) from halo outside footprint, G,B >= 0.99");

        // Case 2: WAVE_FOOTPRINT_OLD (Negative Control)
        // Only masks within [500, 700] -> source point 460 is outside footprint -> remains alpha 1.0!
        SnapshotTargetFixture snapshotNegative = new SnapshotTargetFixture(width, height);
        snapshotNegative.copyFrom(mainColor, mainDepth);
        DistortionLogicPrototype.simulateMaskPass(
            snapshotNegative, zMask, 500, 400, 700, 600, MaskMode.WAVE_FOOTPRINT_OLD, null
        );

        // Source 460 was NOT checked by footprint-only mask -> alpha remains 1.0F
        assertEquals(1.0f, snapshotNegative.alpha[500][460], EPSILON,
            "Negative control: source point 460 outside footprint must incorrectly retain alpha 1.0");

        ImageFixture outputNegative = mainColor.copy();
        DistortionLogicPrototype.simulateDrawPass(mainColor, mainDepth, snapshotNegative, outputNegative, narrowWave, null);

        float[] pixelNegative = outputNegative.getPixel(510, 500);
        // Negative control MUST fail: pixel (510, 500) is tainted red (G < 0.90 or B < 0.90)
        assertTrue(pixelNegative[1] < 0.90f || pixelNegative[2] < 0.90f,
            "Negative control must leak red halo at (510, 500)");
        assertEquals(1.0f, pixelNegative[0], EPSILON, "Red channel must be 1.0 from red column");
    }

    @Test
    void testTiltedMeshDepthMismatchVsNegativeControl() {
        int width = 1000;
        int height = 1000;

        // Scene: Red foreground object at [400, 500] with sceneDepth = 0.60
        // Background white wall everywhere else with sceneDepth = 0.90
        ImageFixture mainColor = new ImageFixture(width, height);
        mainColor.fill(1.0f, 1.0f, 1.0f, 1.0f); // White background
        mainColor.fillRect(400, 400, 500, 600, 1.0f, 0.0f, 0.0f, 1.0f); // Red object

        DepthFixture mainDepth = new DepthFixture(width, height);
        mainDepth.fill(0.90f);
        mainDepth.fillRect(400, 400, 500, 600, 0.60f); // Red object depth = 0.60

        // Tilted wave setup:
        // Destination pixel (550, 500) has wave depth = 0.80.
        // Optical shift = -100 px (deltaU = -0.10) -> source pixel is (450, 500).
        // At source (450, 500), local tilted mesh depth is 0.40.
        float waveDestDepth = 0.80f;
        float waveSrcDepth = 0.40f;
        float zMask = Math.max(waveDestDepth, waveSrcDepth); // Conservative = 0.80f

        DepthFixture localWaveDepth = new DepthFixture(width, height);
        localWaveDepth.fill(waveDestDepth);
        localWaveDepth.fillRect(400, 400, 500, 600, waveSrcDepth);

        WaveRegion wave = new WaveRegion(500, 400, 700, 600, -0.10f, 0.0f, waveDestDepth, 1.0f);

        // Case A: Conservative z_mask = 0.80 (Approved)
        // zMask (0.80) > sceneDepth(450) = 0.60 -> Alpha(450) = 0.0F -> discard -> PASS
        SnapshotTargetFixture snapshotApproved = new SnapshotTargetFixture(width, height);
        snapshotApproved.copyFrom(mainColor, mainDepth);
        DistortionLogicPrototype.simulateMaskPass(
            snapshotApproved, zMask, 500, 400, 700, 600, MaskMode.FULL_VIEWPORT, null
        );

        ImageFixture outputApproved = mainColor.copy();
        DistortionLogicPrototype.simulateDrawPass(mainColor, mainDepth, snapshotApproved, outputApproved, wave, localWaveDepth);

        float[] pixelApproved = outputApproved.getPixel(550, 500);
        assertTrue(pixelApproved[1] >= 0.99f && pixelApproved[2] >= 0.99f,
            "Conservative z_mask must block tilted mesh halo at (550, 500)");

        // Case B: LOCAL_SOURCE_DEPTH_OLD (Negative Control)
        // Local depth at 450 is 0.40. Compares 0.40 > 0.60 -> FALSE -> Alpha(450) remains 1.0F!
        SnapshotTargetFixture snapshotNegative = new SnapshotTargetFixture(width, height);
        snapshotNegative.copyFrom(mainColor, mainDepth);
        DistortionLogicPrototype.simulateMaskPass(
            snapshotNegative, zMask, 400, 400, 700, 600, MaskMode.LOCAL_SOURCE_DEPTH_OLD, localWaveDepth
        );

        assertEquals(1.0f, snapshotNegative.alpha[500][450], EPSILON,
            "Negative control: local wave depth (0.40) fails to mask scene (0.60)");

        ImageFixture outputNegative = mainColor.copy();
        DistortionLogicPrototype.simulateDrawPass(mainColor, mainDepth, snapshotNegative, outputNegative, wave, localWaveDepth);

        float[] pixelNegative = outputNegative.getPixel(550, 500);
        // Negative control leaks red halo
        assertTrue(pixelNegative[1] < 0.90f || pixelNegative[2] < 0.90f,
            "Negative control must leak red halo at (550, 500)");
        assertEquals(1.0f, pixelNegative[0], EPSILON, "Red channel must be 1.0 from red object");
    }

    @Test
    void testTwoWavesDifferentDepthsAndAlphaReset() {
        int width = 1000;
        int height = 1000;

        // Scene:
        // Background wall at Z=30 (z_win = 0.85), Color = Green (0, 1, 0)
        // Intermediate pillar at [400, 500] at Z=20 (z_win = 0.60), Color = Blue (0, 0, 1)
        ImageFixture mainColor = new ImageFixture(width, height);
        mainColor.fill(0.0f, 1.0f, 0.0f, 1.0f); // Green background
        mainColor.fillRect(400, 400, 500, 600, 0.0f, 0.0f, 1.0f, 1.0f); // Blue pillar

        DepthFixture mainDepth = new DepthFixture(width, height);
        mainDepth.fill(0.85f);
        mainDepth.fillRect(400, 400, 500, 600, 0.60f);

        SnapshotTargetFixture snapshot = new SnapshotTargetFixture(width, height);
        snapshot.copyFrom(mainColor, mainDepth);

        // --- Wave 1: Far wave at Z=25 (z_win = 0.75) ---
        // For Wave 1, the Blue pillar (z_win = 0.60) is in FOREGROUND (0.60 < 0.75) -> must be masked!
        float zMask1 = 0.75f;
        DistortionLogicPrototype.simulateMaskPass(
            snapshot, zMask1, 0, 0, width, height, MaskMode.FULL_VIEWPORT, null
        );

        // Pillar pixel (450, 500) has alpha = 0.0F for Wave 1
        assertEquals(0.0f, snapshot.alpha[500][450], EPSILON, "Wave 1 must mask foreground blue pillar");

        // Wave 1 at (520, 500) shifting -50 px to (470, 500) discards blue pillar
        WaveRegion wave1 = new WaveRegion(510, 400, 700, 600, -0.05f, 0.0f, 0.75f, 1.0f);
        ImageFixture output = mainColor.copy();
        DistortionLogicPrototype.simulateDrawPass(mainColor, mainDepth, snapshot, output, wave1, null);

        float[] p1 = output.getPixel(520, 500);
        assertEquals(0.0f, p1[0], EPSILON);
        assertEquals(1.0f, p1[1], EPSILON, "Wave 1 must discard and retain green background");
        assertEquals(0.0f, p1[2], EPSILON, "Wave 1 must not leak blue pillar");

        // --- CONTRACT: Alpha reset between waves ---
        snapshot.resetAlpha();
        assertEquals(1.0f, snapshot.alpha[500][450], EPSILON, "Alpha must be reset to 1.0 before Wave 2");

        // --- Wave 2: Near wave at Z=15 (z_win = 0.45) ---
        // For Wave 2, the Blue pillar (z_win = 0.60) is in BACKGROUND (0.60 > 0.45) -> MUST NOT be masked!
        float zMask2 = 0.45f;
        DistortionLogicPrototype.simulateMaskPass(
            snapshot, zMask2, 0, 0, width, height, MaskMode.FULL_VIEWPORT, null
        );

        // Pillar pixel (450, 500) must keep alpha = 1.0F
        assertEquals(1.0f, snapshot.alpha[500][450], EPSILON,
            "Wave 2 must NOT mask blue pillar because pillar is in background of Wave 2");

        // Wave 2 at (430, 500) shifting +20 px to (450, 500) distorts the blue pillar normally
        WaveRegion wave2 = new WaveRegion(420, 400, 440, 600, +0.02f, 0.0f, 0.45f, 1.0f);
        DistortionLogicPrototype.simulateDrawPass(mainColor, mainDepth, snapshot, output, wave2, null);

        float[] p2 = output.getPixel(430, 500);
        assertEquals(1.0f, p2[2], EPSILON, "Wave 2 must sample blue pillar normally");
    }

    @Test
    void testDestinationDepthTestPreservesForeground() {
        int width = 1000;
        int height = 1000;

        // Scene: Foreground red object at [400, 500] with sceneDepth = 0.30
        // Background white wall at [500, 1000] with sceneDepth = 0.80
        ImageFixture mainColor = new ImageFixture(width, height);
        mainColor.fillRect(0, 0, 500, height, 1.0f, 0.0f, 0.0f, 1.0f);   // Red
        mainColor.fillRect(500, 0, 1000, height, 1.0f, 1.0f, 1.0f, 1.0f); // White

        DepthFixture mainDepth = new DepthFixture(width, height);
        mainDepth.fillRect(0, 0, 500, height, 0.30f);
        mainDepth.fillRect(500, 0, 1000, height, 0.80f);

        SnapshotTargetFixture snapshot = new SnapshotTargetFixture(width, height);
        snapshot.copyFrom(mainColor, mainDepth);

        // Wave at depth 0.60 covers [420, 600] (straddling foreground and background)
        // Optical shift points AWAY from foreground: deltaU = +0.05 (+50 px to the right)
        // Source for pixel 450 is 500 (in white background at depth 0.80)
        // zMask = 0.60. At source 500, sceneDepth is 0.80 > zMask (0.60) -> NOT masked (alpha = 1.0)
        float zMask = 0.60f;
        DistortionLogicPrototype.simulateMaskPass(
            snapshot, zMask, 420, 400, 600, 600, MaskMode.FULL_VIEWPORT, null
        );

        ImageFixture output = mainColor.copy();
        WaveRegion wave = new WaveRegion(420, 400, 600, 600, +0.05f, 0.0f, 0.60f, 1.0f);
        DistortionLogicPrototype.simulateDrawPass(mainColor, mainDepth, snapshot, output, wave, null);

        // Destination pixel (450, 500) has waveDepth (0.60) > sceneDepth (0.30):
        // Destination depth test MUST reject the fragment, preserving red foreground!
        float[] occludedDestPixel = output.getPixel(450, 500);
        assertEquals(1.0f, occludedDestPixel[0], EPSILON, "Red channel must remain 1.0");
        assertEquals(0.0f, occludedDestPixel[1], EPSILON, "Green channel must remain 0.0");
        assertEquals(0.0f, occludedDestPixel[2], EPSILON, "Blue channel must remain 0.0");

        // Destination pixel (550, 500) has waveDepth (0.60) <= sceneDepth (0.80):
        // Destination depth test PASSES, drawing distorted background normally
        float[] unoccludedDestPixel = output.getPixel(550, 500);
        assertEquals(1.0f, unoccludedDestPixel[0], EPSILON);
        assertEquals(1.0f, unoccludedDestPixel[1], EPSILON);
        assertEquals(1.0f, unoccludedDestPixel[2], EPSILON);

        // Boundary case without epsilon tolerance:
        // sceneDepth = 0.6000000F, waveDepth = 0.6000005F
        // GL_LEQUAL strictly requires waveDepth <= sceneDepth. Because 0.6000005 > 0.6000000,
        // fragment must be rejected, preserving the red foreground!
        ImageFixture reproColor = new ImageFixture(100, 100);
        reproColor.fill(1.0f, 0.0f, 0.0f, 1.0f); // Foreground Red
        DepthFixture reproDepth = new DepthFixture(100, 100);
        reproDepth.fill(0.6000000f); // Scene depth exactly 0.6000000

        SnapshotTargetFixture reproSnapshot = new SnapshotTargetFixture(100, 100);
        ImageFixture whiteBg = new ImageFixture(100, 100);
        whiteBg.fill(1.0f, 1.0f, 1.0f, 1.0f);
        DepthFixture deepZ = new DepthFixture(100, 100);
        deepZ.fill(0.90f);
        reproSnapshot.copyFrom(whiteBg, deepZ);

        ImageFixture reproOutput = reproColor.copy();
        WaveRegion reproWave = new WaveRegion(0, 0, 100, 100, 0.0f, 0.0f, 0.6000005f, 1.0f);
        DistortionLogicPrototype.simulateDrawPass(reproColor, reproDepth, reproSnapshot, reproOutput, reproWave, null);

        float[] reproPixel = reproOutput.getPixel(50, 50);
        assertEquals(1.0f, reproPixel[0], EPSILON, "Red must remain 1.0 (wave at 0.6000005 occluded by scene at 0.6000000)");
        assertEquals(0.0f, reproPixel[1], EPSILON, "Green must remain 0.0 (must not be overwritten with white)");
        assertEquals(0.0f, reproPixel[2], EPSILON, "Blue must remain 0.0 (must not be overwritten with white)");
    }

    @Test
    void testDiscardDoesNotOverwritePreviousOverlappingWave() {
        int width = 1000;
        int height = 1000;

        // Base background is White (1, 1, 1, 1)
        ImageFixture mainColor = new ImageFixture(width, height);
        mainColor.fill(1.0f, 1.0f, 1.0f, 1.0f);

        DepthFixture mainDepth = new DepthFixture(width, height);
        mainDepth.fill(0.90f);
        mainDepth.fillRect(400, 400, 500, 600, 0.30f); // Foreground red pillar at depth 0.30
        mainColor.fillRect(400, 400, 500, 600, 1.0f, 0.0f, 0.0f, 1.0f);

        ImageFixture output = mainColor.copy();

        // 1. Wave 1 renders Green (0, 1, 0, 1) at pixel (520, 500)
        output.pixels[500][520][0] = 0.0f;
        output.pixels[500][520][1] = 1.0f;
        output.pixels[500][520][2] = 0.0f;
        output.pixels[500][520][3] = 1.0f;

        // 2. Wave 2 also covers pixel (520, 500) at depth 0.60
        // Wave 2 has optical shift deltaU = -0.06 (-60 px) -> source is (460, 500) (red pillar)
        SnapshotTargetFixture snapshot = new SnapshotTargetFixture(width, height);
        snapshot.copyFrom(mainColor, mainDepth);
        DistortionLogicPrototype.simulateMaskPass(
            snapshot, 0.60f, 500, 400, 700, 600, MaskMode.FULL_VIEWPORT, null
        );

        // Confirm source 460 is masked to alpha 0.0
        assertEquals(0.0f, snapshot.alpha[500][460], EPSILON);

        // Execute Wave 2 draw pass
        WaveRegion wave2 = new WaveRegion(500, 400, 700, 600, -0.06f, 0.0f, 0.60f, 1.0f);
        DistortionLogicPrototype.simulateDrawPass(mainColor, mainDepth, snapshot, output, wave2, null);

        // In real hardware, discard does NOT write anything.
        // Therefore, pixel (520, 500) MUST preserve Wave 1's Green color!
        float[] p = output.getPixel(520, 500);
        assertEquals(0.0f, p[0], EPSILON, "Red must be 0.0");
        assertEquals(1.0f, p[1], EPSILON, "Green must remain 1.0 from Wave 1 (must not be wiped out by discard)");
        assertEquals(0.0f, p[2], EPSILON, "Blue must be 0.0");
    }

    @Test
    void testEffectiveAlphaDiscardThresholdAndBlendEquation() {
        int width = 100;
        int height = 100;

        ImageFixture mainColor = new ImageFixture(width, height);
        mainColor.fill(1.0f, 1.0f, 1.0f, 1.0f); // White

        DepthFixture mainDepth = new DepthFixture(width, height);
        mainDepth.fill(0.80f);

        SnapshotTargetFixture snapshot = new SnapshotTargetFixture(width, height);
        snapshot.copyFrom(mainColor, mainDepth);

        // Set snapshot color at source to Yellow (1, 1, 0)
        snapshot.color.fill(1.0f, 1.0f, 0.0f, 1.0f);

        // Case A: maskAlpha = 1.0, but waveAlpha = 0.05
        // Shader checks effectiveAlpha = 1.0 * 0.05 = 0.05 < 0.1 -> MUST DISCARD!
        ImageFixture outputA = mainColor.copy();
        WaveRegion waveLowAlpha = new WaveRegion(10, 10, 90, 90, 0.0f, 0.0f, 0.50f, 0.05f);
        DistortionLogicPrototype.simulateDrawPass(mainColor, mainDepth, snapshot, outputA, waveLowAlpha, null);

        float[] pA = outputA.getPixel(50, 50);
        assertEquals(1.0f, pA[0], EPSILON);
        assertEquals(1.0f, pA[1], EPSILON);
        assertEquals(1.0f, pA[2], EPSILON, "Blue channel must remain 1.0 (white); must not blend to 0.95!");

        // Case B: Output alpha blend equation
        // OutputTarget initialized with alpha = 0.50
        // waveAlpha = 0.40 -> effectiveAlpha = 0.40 >= 0.1 -> blends
        // A_out = effectiveAlpha * 1.0 + dstA * (1.0 - effectiveAlpha)
        //       = 0.40 + 0.50 * 0.60 = 0.40 + 0.30 = 0.70
        ImageFixture outputB = mainColor.copy();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                outputB.pixels[y][x][3] = 0.50f;
            }
        }

        WaveRegion waveBlend = new WaveRegion(10, 10, 90, 90, 0.0f, 0.0f, 0.50f, 0.40f);
        DistortionLogicPrototype.simulateDrawPass(mainColor, mainDepth, snapshot, outputB, waveBlend, null);

        float[] pB = outputB.getPixel(50, 50);
        assertEquals(0.70f, pB[3], EPSILON, "Output alpha must follow blend equation: 0.70, not hardcoded 1.0");
    }

    @Test
    void testEndToEndClippingNdcZMaskPipelineWithNonDegenerateTriangle() {
        // Non-degenerate 3D triangle fixture with non-zero area in clip space:
        // V0: Xc = -2.0, Yc = -2.0, Zc = 4.0, Wc = -2.0 (Wc < 0, behind camera)
        // V1: Xc = 4.0,  Yc = 4.0,  Zc = 8.0, Wc = 8.0  (in front)
        // V2: Xc = -4.0, Yc = 6.0,  Zc = 10.0, Wc = 10.0 (in front)
        // Optical displacement vectors:
        // V0: (1.0, 0.0, 2.0)
        // V1: (3.0, 2.0, 4.0)
        // V2: (0.0, 1.0, 1.0)
        List<ClipVertex> triangle = List.of(
            new ClipVertex(-2.0f, -2.0f, -0.6f, -2.0f, 1.0f, 0.0f, 2.0f, 0.1f, 0.1f, 1.0f, 0.0f, 0.0f, 0.5f, 2.0f),
            new ClipVertex(4.0f, 4.0f, 2.0f, 8.0f, 3.0f, 2.0f, 4.0f, 0.9f, 0.8f, 0.0f, 1.0f, 0.0f, 0.8f, -8.0f),
            new ClipVertex(-4.0f, 6.0f, 3.0f, 10.0f, 0.0f, 1.0f, 1.0f, 0.2f, 0.9f, 0.0f, 0.0f, 1.0f, 0.9f, -10.0f)
        );

        // 1. Sutherland-Hodgman clipping against Plane 0 (Wc >= epsilon) to verify attribute interpolation
        List<ClipVertex> clippedPlane0 = DistortionLogicPrototype.clipPolygonAgainstPlane(triangle, 0, EPSILON);
        assertFalse(clippedPlane0.isEmpty(), "Clipped polygon on Plane 0 must not be empty");

        // 2. Verify attribute interpolation at plane intersections (Wc = epsilon):
        // Edge V0 -> V1 has W0 = -2.0, W1 = 8.0 -> t = (-2 - eps) / (-10) ~= 0.20
        // Expected optical vector at I01: 0.8*(1,0,2) + 0.2*(3,2,4) = (1.4, 0.4, 2.4)
        // Edge V2 -> V0 has W2 = 10.0, W0 = -2.0 -> t = (10 - eps) / (12) ~= 5/6 (0.8333)
        // Expected optical vector at I20: (1/6)*(0,1,1) + (5/6)*(1,0,2) = (0.8333, 0.1667, 1.8333)
        assertEquals(4, clippedPlane0.size(), "Clipped polygon on Plane 0 must have exactly 4 vertices");
        ClipVertex i01 = clippedPlane0.get(0);
        assertEquals(EPSILON, i01.wc, 1e-4f, "I01 Wc must equal epsilon");
        assertEquals(1.4f, i01.dx, 1e-2f, "I01 interpolated Dx must be 1.4");
        assertEquals(0.4f, i01.dy, 1e-2f, "I01 interpolated Dy must be 0.4");
        assertEquals(2.4f, i01.dz, 1e-2f, "I01 interpolated Dz must be 2.4");

        ClipVertex i20 = clippedPlane0.get(3);
        assertEquals(EPSILON, i20.wc, 1e-4f, "I20 Wc must equal epsilon");
        assertEquals(5.0f / 6.0f, i20.dx, 1e-2f, "I20 interpolated Dx must be 5/6");
        assertEquals(1.0f / 6.0f, i20.dy, 1e-2f, "I20 interpolated Dy must be 1/6");
        assertEquals(11.0f / 6.0f, i20.dz, 1e-2f, "I20 interpolated Dz must be 11/6");

        // 3. Sequential Sutherland-Hodgman clipping against all 7 bounding planes (Wc >= epsilon + 6 frustum planes)
        List<ClipVertex> clipped = DistortionLogicPrototype.clipPolygon(triangle, EPSILON);
        assertFalse(clipped.isEmpty(), "Polygon clipped against all 7 planes must not be empty");
        assertTrue(clipped.size() >= 3 && clipped.size() <= 10, "Polygon must have between 3 and 10 vertices");

        // 4. Convert all clipped vertices to NDC with projection differential
        float m00 = 1.5f;
        float m11 = 1.5f;
        float sOpt = 1.0f;
        float deltaMax = 0.2f;
        float edgeMargin = 0.05f;

        List<NdcVertex> ndcVertices = new ArrayList<>();
        for (ClipVertex cv : clipped) {
            NdcVertex ndc = DistortionLogicPrototype.toNdc(cv, m00, m11, sOpt, deltaMax, edgeMargin);
            assertEquals(1.0f, ndc.wShader, EPSILON, "W_shader must be strictly 1.0F");
            assertFalse(Float.isNaN(ndc.xNdc) || Float.isNaN(ndc.yNdc) || Float.isNaN(ndc.zNdc));
            ndcVertices.add(ndc);

            // Verify non-zero Z displacement quotient term contribution:
            // deltaU = 0.5 * (m00 * dxV + xNdc * dzV) / Wc
            // If xNdc != 0 and dzV != 0, xNdc * dzV must contribute to deltaU
            if (Math.abs(ndc.xNdc) > 0.1f && Math.abs(cv.dz) > 0.5f) {
                float expectedDeltaU = 0.5f * (m00 * cv.dx + ndc.xNdc * cv.dz) / cv.wc;
                assertEquals(expectedDeltaU, ndc.deltaU, 1e-4f, "DeltaU must match quotient rule differential with Z contribution");
            }
        }

        // 4. Compute conservative z_mask using computeZMask()
        float zMask = DistortionLogicPrototype.computeZMask(ndcVertices);
        // Independent analytical expected value: max(Zwin(V1)=0.625, Zwin(V2)=0.650) = 0.65
        assertEquals(0.65f, zMask, 1e-4f, "computeZMask() must match independent analytical expected value 0.65");

        // 5. Evaluate an interior point inside the triangle against hand-calculated analytical values:
        // Convex combination P = 0.10*V0 + 0.40*V1 + 0.50*V2
        ClipVertex pInterior = new ClipVertex(
            -0.6f, 4.4f, 2.24f, 8.0f,   // Xc = -0.6, Yc = 4.4, Zc = 2.24, Wc = 8.0
            1.30f, 1.30f, 2.30f,        // Dx = 1.30, Dy = 1.30, Dz = 2.30
            0.47f, 0.78f,
            0.10f, 0.40f, 0.50f, 0.82f,
            -8.0f
        );
        NdcVertex pNdc = DistortionLogicPrototype.toNdc(pInterior, m00, m11, sOpt, deltaMax, edgeMargin);
        // Hand-calculated expected values:
        // Xndc = -0.6 / 8.0 = -0.075, Yndc = 4.4 / 8.0 = 0.55, Zndc = 2.24 / 8.0 = 0.28
        // zWin = 0.5 * 0.28 + 0.5 = 0.640F
        // deltaU = 0.5 * (1.5 * 1.30 + (-0.075) * 2.30) / 8.0 = 0.5 * (1.95 - 0.1725) / 8.0 = 1.7775 / 16.0 = 0.11109375F
        assertEquals(-0.075f, pNdc.xNdc, 1e-4f);
        assertEquals(0.55f, pNdc.yNdc, 1e-4f);
        assertEquals(0.640f, pNdc.zWin, 1e-4f, "Interior point zWin must be 0.640");
        assertEquals(0.11109375f, pNdc.deltaU, 1e-4f, "Interior point deltaU must match hand-calculated differential 0.11109375");

        // 6. Execute End-to-End Mask & Draw Pass with FIXED Scene Depths
        int w = 500;
        int h = 500;
        ImageFixture mainColor = new ImageFixture(w, h);
        mainColor.fill(1.0f, 1.0f, 1.0f, 1.0f); // White background

        DepthFixture mainDepth = new DepthFixture(w, h);
        mainDepth.fill(0.95f); // Deep background fixed at 0.95

        // Red foreground pillar at FIXED depth 0.55 (independent constant, not derived from zMask)
        // Pillar placed at x in [220, 270], y in [50, 250]
        mainColor.fillRect(220, 50, 270, 250, 1.0f, 0.0f, 0.0f, 1.0f);
        mainDepth.fillRect(220, 50, 270, 250, 0.55f);

        SnapshotTargetFixture snapshot = new SnapshotTargetFixture(w, h);
        snapshot.copyFrom(mainColor, mainDepth);

        // Run mask pass with computed zMask (0.65)
        DistortionLogicPrototype.simulateMaskPass(
            snapshot, zMask, 0, 0, w, h, MaskMode.FULL_VIEWPORT, null
        );

        // Verify foreground pillar at fixed depth 0.55 <= 0.65 is properly masked to alpha 0.0
        assertEquals(0.0f, snapshot.alpha[100][240], EPSILON, "Pillar at fixed depth 0.55 <= zMask must be masked to alpha 0.0");
        // Verify background at fixed depth 0.95 > 0.65 is NOT masked
        assertEquals(1.0f, snapshot.alpha[100][300], EPSILON, "Background at fixed depth 0.95 > zMask must retain alpha 1.0");

        // Construct wave using deltaU and waveDepth generated directly from NDC!
        // Wave covers x in [150, 210], y in [50, 250]
        ImageFixture output = mainColor.copy();
        WaveRegion wave = new WaveRegion(150, 50, 210, 250, pNdc.deltaU, 0.0f, pNdc.zWin, 1.0f);
        DistortionLogicPrototype.simulateDrawPass(mainColor, mainDepth, snapshot, output, wave, null);

        // Destination pixel (180, 100):
        // Base UV: uBase = (180 + 0.5) / 500 = 0.361
        // Displaced UV: 0.361 + 0.11109375 = 0.47209375 -> sx = floor(0.47209375 * 500) = 236
        // Sampled pixel (236, 100) is inside red pillar [220, 270], which was masked to alpha 0.0
        // Effective alpha = 0.0 < 0.1 -> DISCARD
        // Output at (180, 100) remains untouched white background -> halo prevented!
        float[] p = output.getPixel(180, 100);
        assertEquals(1.0f, p[0], EPSILON, "Red channel must remain 1.0 (white background, halo prevented)");
        assertEquals(1.0f, p[1], EPSILON, "Green channel must remain 1.0 (white background)");
        assertEquals(1.0f, p[2], EPSILON, "Blue channel must remain 1.0 (white background)");
    }

    @Test
    void testProjectionDifferentialAndFovAspectParity() {
        ClipVertex v = new ClipVertex(
            0.0f, 0.0f, -10.0f, 10.0f,
            1.0f, 0.0f, 0.0f, // Optical displacement dx = 1.0
            0.5f, 0.5f,
            1.0f, 1.0f, 1.0f, 1.0f,
            -10.0f
        );

        // FOV scaling: M00 = 1.0 vs M00 = 2.0
        NdcVertex ndc1 = DistortionLogicPrototype.toNdc(v, 1.0f, 1.0f, 1.0f, 0.5f, 0.0f);
        assertEquals(0.0500f, ndc1.uDisplaced - ndc1.uBase, EPSILON, "M00=1.0 must yield deltaU = 0.0500");

        NdcVertex ndc2 = DistortionLogicPrototype.toNdc(v, 2.0f, 1.0f, 1.0f, 0.5f, 0.0f);
        assertEquals(0.1000f, ndc2.uDisplaced - ndc2.uBase, EPSILON, "M00=2.0 must yield deltaU = 0.1000");

        // Zero optical strength: S_opt = 0.0
        NdcVertex ndcZero = DistortionLogicPrototype.toNdc(v, 1.0f, 1.0f, 0.0f, 0.5f, 0.0f);
        assertEquals(0.0f, ndcZero.uDisplaced - ndcZero.uBase, EPSILON, "S_opt=0 must yield deltaU = 0");
        assertEquals(0.0f, ndcZero.vDisplaced - ndcZero.vBase, EPSILON, "S_opt=0 must yield deltaV = 0");
        assertEquals(1.0f, ndcZero.wShader, EPSILON, "W_shader must be strictly 1.0");
    }
}
