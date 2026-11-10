package dev.vdfrunrender.render;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DistortionProbeImagesTest {
    @Test void detectsRealChangeProtectedForegroundAndLeakedRedIndependently() {
        int red=0xff0000ff, white=0xffffffff, black=0xff000000;
        var d=DistortionProbeImages.compare(new int[]{red,white,black}, new int[]{red,black,red}, 3);
        assertEquals(2, d.changedPixels());
        assertEquals(1, d.foregroundPixels());
        assertEquals(0, d.foregroundChangedPixels());
        assertEquals(1, d.leakedForegroundPixels());
        // A single foreground pixel in a 1-wide image is on the border, so it counts as boundary.
        var single=DistortionProbeImages.compare(new int[]{red},new int[]{black},1);
        assertEquals(1, single.foregroundChangedPixels());
        assertEquals(1, single.boundaryChangedPixels());
        assertEquals(0, single.interiorChangedPixels());
    }

    @Test void noiseThresholdAndMismatchedImageLengthsAreExplicit() {
        assertEquals(0, DistortionProbeImages.compare(new int[]{0xff000000}, new int[]{0xff030303}, 1).changedPixels());
        assertEquals(1, DistortionProbeImages.compare(new int[]{0xff000000}, new int[]{0xff040000}, 1).changedPixels());
        assertThrows(IllegalArgumentException.class, () -> DistortionProbeImages.compare(new int[1],new int[2],1));
    }

    /**
     * Interior and boundary are classified separately, because a screen-space displacement may move a
     * silhouette pixel without the wave painting over solid geometry.
     *
     * <p>Layout is a 5x5 image with a 3x3 red block in the middle: the centre pixel is interior (all
     * four neighbours are foreground) and the eight ring pixels touch the background. Changing the
     * centre must report interior; changing a ring pixel must report boundary. This is the distinction
     * the mach case depends on - it changed 2 boundary pixels and 0 interior ones.
     */
    @Test void separatesInteriorForegroundFromSilhouettePixels() {
        int red=0xff0000ff, black=0xff000000, brighter=0xffa0a0ff;
        int[] before=new int[25];
        java.util.Arrays.fill(before, black);
        for (int y=1;y<4;y++) for (int x=1;x<4;x++) before[y*5+x]=red;

        int[] centreOnly=before.clone();
        centreOnly[2*5+2]=brighter;
        var centre=DistortionProbeImages.compare(before,centreOnly,5);
        assertEquals(1, centre.interiorChangedPixels(), "the centre has four foreground neighbours");
        assertEquals(0, centre.boundaryChangedPixels());

        int[] edgeOnly=before.clone();
        edgeOnly[1*5+1]=brighter;
        var edge=DistortionProbeImages.compare(before,edgeOnly,5);
        assertEquals(0, edge.interiorChangedPixels());
        assertEquals(1, edge.boundaryChangedPixels(), "the corner of the block touches background");
    }
}
