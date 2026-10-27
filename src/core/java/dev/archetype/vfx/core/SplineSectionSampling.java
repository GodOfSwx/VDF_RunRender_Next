package dev.archetype.vfx.core;

import java.util.List;
import static dev.archetype.vfx.core.Model.*;

/** Load-time section topology planning, shared with adapters. No camera or runtime remeshing. */
public final class SplineSectionSampling {
    private SplineSectionSampling() {}
    /** Bound both the normalized circle parameter and exported float U increments. */
    public static int circleSides(int authoredSides,double maxStepDegrees) {
        if(authoredSides<3 || authoredSides>64 || !Double.isFinite(maxStepDegrees)
                || maxStepDegrees!=0 && (maxStepDegrees<5 || maxStepDegrees>90))
            throw new IllegalArgumentException("Invalid circle sampling controls");
        if(maxStepDegrees==0)return authoredSides;
        int count=Math.max(authoredSides,(int)Math.ceil(360/maxStepDegrees));
        while(count<=73){
            boolean fits=true;float previous=0;
            for(int i=1;i<=count;i++){
                float u=(float)(i/(double)count);
                if(360*(double)(u-previous)>maxStepDegrees){fits=false;break;}
                previous=u;
            }
            if(fits)return count;
            count++;
        }
        throw new IllegalArgumentException("Circle sampling exceeds 73-side budget");
    }
    public static int vertexCount(SplineMeshGeometry geometry,SplineSection shape){
        return vertexCount(shape,geometry.sectionSides(),geometry.sectionPoints(),geometry.adaptiveSampling());
    }
    private static int vertexCount(SplineSection shape,int sides,List<Vec2> points,AdaptiveSplineSampling sampling){
        return switch(shape){
            case CIRCLE -> circleSides(sides,sampling==null?0:sampling.maxSectionStepDegrees());
            case STAR -> sides*2;
            case DIAMOND,RIBBON -> 4;
            case CUSTOM -> points.size();
        };
    }
    /** Existing morph resampling has a 24-vertex floor, also at intermediate weights. */
    public static int maximumVertexCount(SplineSection shape,int sides,List<Vec2> points,
                                         List<SplineSectionKey> morph,AdaptiveSplineSampling sampling){
        int count=vertexCount(shape,sides,points,sampling);
        if(!morph.isEmpty()){
            count=Math.max(24,count);
            for(var key:morph)count=Math.max(count,vertexCount(key.section(),sides,points,sampling));
            count=Math.min(64,count); // Adapter's existing morph resampling cap.
        }
        return count;
    }
}
