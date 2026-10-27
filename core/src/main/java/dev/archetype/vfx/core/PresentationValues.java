package dev.archetype.vfx.core;

import java.util.Arrays;

/** Immutable presentation values attached to allocating snapshots. Buffered APIs use flat arrays. */
public final class PresentationValues {
    public static final PresentationValues DEFAULT=new PresentationValues(new double[]{1,1,0,0,0,0,0,0,2,0,1,1,0},0);
    private final double[] values;
    public PresentationValues(double[] source,int offset) {
        if(offset<0 || source.length-offset<PresentationChannels.COUNT)throw new IllegalArgumentException("Presentation values required");
        values=Arrays.copyOfRange(source,offset,offset+PresentationChannels.COUNT);
    }
    public double get(int channel) { return values[channel]; }
    @Override public boolean equals(Object other) { return other instanceof PresentationValues p && Arrays.equals(values,p.values); }
    @Override public int hashCode() { return Arrays.hashCode(values); }
}
