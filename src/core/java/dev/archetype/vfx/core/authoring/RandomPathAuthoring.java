package dev.archetype.vfx.core.authoring;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.util.SplittableRandom;
import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Seeded, bounded authoring lowered to ordinary cubic paths; no runtime random state. */
final class RandomPathAuthoring {
    private RandomPathAuthoring() {}
    static JsonObject lower(JsonObject authored) {
        JsonObject copy=null;var paths=array(authored,"paths");
        for(int i=0;i<paths.size();i++) {
            var p=obj(paths.get(i));var kind=p.get("kind");
            if(kind==null||!kind.isJsonPrimitive()||!kind.getAsJsonPrimitive().isString())continue;
            if(!kind.getAsString().equals("NOISE_PATH")&&!kind.getAsString().equals("RANDOM_WALK"))continue;
            if(copy==null)copy=authored.deepCopy();
            copy.getAsJsonArray("paths").set(i,lowerPath(p,"$.paths["+i+"]"));
        }
        return copy==null?authored:copy;
    }
    private static JsonObject lowerPath(JsonObject p,String location) {
        boolean walk=text(p,"kind").equals("RANDOM_WALK");
        if(walk)exact(p,location,"id","kind","space","start","end","amplitude","segments","seed","plane","step_size","parameterization");
        else exact(p,location,"id","kind","space","start","end","amplitude","segments","seed","plane","parameterization");
        var start=vec(p.get("start"));var end=vec(p.get("end"));var amplitude=vec(p.get("amplitude"));
        double[] a={start.x(),start.y(),start.z()},b={end.x(),end.y(),end.z()},bounds={amplitude.x(),amplitude.y(),amplitude.z()};
        int count=p.has("segments")?(int)integer(p,"segments",2,64):16;
        long seed=p.has("seed")?integer(p,"seed",0,0xffffffffL):0;
        int locked=-1;
        if(p.has("plane"))locked=switch(token(p,"plane","XY","XZ","YZ")){case "XY"->2;case "XZ"->1;default->0;};
        for(int j=0;j<3;j++)require(bounds[j]>=0&&bounds[j]<=100,"CORE_RANDOM_PATH",location+".amplitude","Amplitude must be within [0,100]");
        require(locked<0||a[locked]==b[locked],"CORE_RANDOM_PATH",location+".plane","Start and end must lie in the selected plane");
        if(locked>=0)bounds[locked]=0;
        double step=walk&&p.has("step_size")?number(p,"step_size",0,100):1;
        var random=new SplittableRandom(seed);double[][] offsets=new double[count+1][3];
        for(int i=1;i<count;i++)for(int j=0;j<3;j++) {
            double value=(random.nextDouble()*2-1)*(walk?step:bounds[j]);
            offsets[i][j]=Math.clamp((walk?offsets[i-1][j]:0)+value,-bounds[j],bounds[j]);
        }
        var segments=new JsonArray();
        for(int i=0;i<count;i++) {
            var segment=new JsonObject();
            for(int k=0;k<4;k++) {
                var point=new JsonArray();double t=(i+k/3.0)/count;
                for(int j=0;j<3;j++) {
                    double offset=switch(k) {
                        case 0->offsets[i][j];case 3->offsets[i+1][j];
                        case 1->offsets[i][j]+tangent(offsets,i,j,bounds[j])/3;
                        default->offsets[i+1][j]-tangent(offsets,i+1,j,bounds[j])/3;
                    };
                    double value=a[j]*(1-t)+b[j]*t+Math.clamp(offset,-bounds[j],bounds[j]);
                    require(Double.isFinite(value),"CORE_RANDOM_PATH",location,"Generated point overflow");point.add(value);
                }
                segment.add("p"+k,point);
            }
            segments.add(segment);
        }
        var result=new JsonObject();result.add("id",p.get("id").deepCopy());result.addProperty("kind","CUBIC_BEZIER");
        if(p.has("space"))result.add("space",p.get("space").deepCopy());
        if(p.has("parameterization"))result.add("parameterization",p.get("parameterization").deepCopy());
        result.add("segments",segments);return result;
    }
    private static double tangent(double[][] points,int i,int axis,double bound) {
        if(i==0||i==points.length-1)return 0;
        double value=(points[i+1][axis]-points[i-1][axis])/2;
        double limit=Math.max(0,3*(bound-Math.abs(points[i][axis])));
        return Math.clamp(value,-limit,limit);
    }
}
