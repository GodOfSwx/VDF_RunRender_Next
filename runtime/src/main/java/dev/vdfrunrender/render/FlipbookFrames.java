package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model.*;

/** CPU frame selection and half-texel-inset atlas UVs; no render-driven simulation state. */
public final class FlipbookFrames {
    public static final class Frame { public int current,next; public float blend; }
    public final FlipbookSpec spec;
    private final float[] uv;
    public FlipbookFrames(FlipbookSpec spec,int imageWidth,int imageHeight) {
        if(imageWidth<spec.columns()*2||imageHeight<spec.rows()*2)
            throw new IllegalArgumentException("Atlas cells must contain at least 2 x 2 pixels");
        this.spec=spec;uv=new float[spec.frameCount()*4];
        for(int frame=0;frame<spec.frameCount();frame++) {
            int column=frame%spec.columns(),row=frame/spec.columns(),offset=frame*4;
            uv[offset]=(float)column/spec.columns()+.5F/imageWidth;
            uv[offset+1]=(float)row/spec.rows()+.5F/imageHeight;
            uv[offset+2]=(float)(column+1)/spec.columns()-.5F/imageWidth;
            uv[offset+3]=(float)(row+1)/spec.rows()-.5F/imageHeight;
        }
    }
    public float u0(int frame){return uv[frame*4];}
    public float v0(int frame){return uv[frame*4+1];}
    public float u1(int frame){return uv[frame*4+2];}
    public float v1(int frame){return uv[frame*4+3];}

    /** Age comes from Core's birth time and the interpolated effect clock, including newborns. */
    public static void sample(FlipbookSpec atlas,ParticleFlipbookSpec playback,double age,
                              long authoredSeed,long instanceSeed,long spawnIndex,Frame out) {
        int count=atlas.frameCount();
        double position=Math.max(0,age)*atlas.fps();
        if(playback.randomStart())position+=randomOffset(authoredSeed,instanceSeed,spawnIndex,count);
        if(playback.mode()==ParticleFlipbookMode.LOOP)position-=Math.floor(position/count)*count;
        else position=Math.min(position,count-1.0);
        out.current=Math.clamp((int)Math.floor(position),0,count-1);
        out.next=atlas.interpolateFrames()?(playback.mode()==ParticleFlipbookMode.LOOP?(out.current+1)%count:Math.min(out.current+1,count-1)):out.current;
        out.blend=atlas.interpolateFrames()&&out.next!=out.current?(float)(position-out.current):0;
    }

    /* Core's seeded channel-9 contract. Verify against Core snapshots: a saturated HOLD_LAST
       snapshot loses the birth offset, so deriving it from current/next frame is insufficient. */
    private static int randomOffset(long authored,long instance,long spawn,int count) {
        if(instance!=0)authored^=mix(instance+0x9E3779B97F4A7C15L);
        long value=mix(authored+0x9E3779B97F4A7C15L*(spawn+1)+0xD1B54A32D192ED03L*10);
        return (int)((value>>>11)*0x1.0p-53*count);
    }
    private static long mix(long value) {
        value=(value^(value>>>30))*0xBF58476D1CE4E5B9L;
        value=(value^(value>>>27))*0x94D049BB133111EBL;
        return value^(value>>>31);
    }
}
