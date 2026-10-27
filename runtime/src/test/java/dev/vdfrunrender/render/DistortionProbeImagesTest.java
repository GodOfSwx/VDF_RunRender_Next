package dev.vdfrunrender.render;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DistortionProbeImagesTest {
    @Test void detectsRealChangeProtectedForegroundAndLeakedRedIndependently() {
        int red=0xff0000ff, white=0xffffffff, black=0xff000000;
        var d=DistortionProbeImages.compare(new int[]{red,white,black}, new int[]{red,black,red});
        assertEquals(2, d.changedPixels());
        assertEquals(1, d.foregroundPixels());
        assertEquals(0, d.foregroundChangedPixels());
        assertEquals(1, d.leakedForegroundPixels());
        assertEquals(1, DistortionProbeImages.compare(new int[]{red},new int[]{black}).foregroundChangedPixels());
    }
    @Test void noiseThresholdAndMismatchedImageLengthsAreExplicit() {
        assertEquals(0, DistortionProbeImages.compare(new int[]{0xff000000}, new int[]{0xff030303}).changedPixels());
        assertEquals(1, DistortionProbeImages.compare(new int[]{0xff000000}, new int[]{0xff040000}).changedPixels());
        assertThrows(IllegalArgumentException.class, () -> DistortionProbeImages.compare(new int[1],new int[2]));
    }
}
