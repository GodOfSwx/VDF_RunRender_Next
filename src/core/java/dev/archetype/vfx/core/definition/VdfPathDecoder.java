package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;

/** Decodes paths and prepares their parameter-dependent control points. */
final class VdfPathDecoder {
    private VdfPathDecoder() {}
    private static final int MAX_PATHS=1024;
    private static final double[] ZERO_TIME=new double[3];
    static Map<String,Model.Path> decode(JsonObject root,JsonObject executableAuthored,ParameterLayout parameterLayout) {
        var paths = new LinkedHashMap<String,Model.Path>();
        var pathValues=array(root,"paths");
        var authoredPaths = new HashMap<String,JsonObject>();
        for(JsonElement sourcePath : array(executableAuthored,"paths")) {
            JsonObject source=obj(sourcePath); authoredPaths.put(text(source,"id"),source);
        }
        require(pathValues.size()<=MAX_PATHS,"CORE_COLLECTION_SIZE","paths","Too many paths");
        int dynamicPathCount=0,dynamicSegmentCost=0;
        for (JsonElement e : pathValues) {
            JsonObject p = obj(e); String kind = token(p,"kind","LINEAR","CUBIC_BEZIER","SPIRAL","HELIX","ORBIT");
            exact(p,"paths",switch(kind) {
                case "LINEAR" -> new String[]{"id","kind","space","start","end","parameterization","frame_mode"};
                case "CUBIC_BEZIER" -> new String[]{"id","kind","space","segments","parameterization","frame_mode","closed"};
                case "SPIRAL" -> new String[]{"id","kind","space","center","start_radius","end_radius","turns","axis","start_angle","height","parameterization"};
                case "HELIX" -> new String[]{"id","kind","space","center","radius","turns","axis","start_angle","height","parameterization"};
                default -> new String[]{"id","kind","space","center","radius","turns","axis","start_angle","parameterization"};
            });
            var space = Space.valueOf(token(p,"space","WORLD","LOCAL","PARENT_ATTACHMENT"));
            var segments = new ArrayList<Segment>();
            Vec3 start = null, end = null;
            if (kind.equals("LINEAR")) { start=pathPoint(authoredPaths.get(text(p,"id")).get("start"),parameterLayout); end=pathPoint(authoredPaths.get(text(p,"id")).get("end"),parameterLayout); }
            else if(kind.equals("CUBIC_BEZIER")) {
                require(array(p,"segments").size()<=256,"CORE_PATH_SIZE","segments","At most 256 segments");
                for (JsonElement s : array(authoredPaths.get(text(p,"id")),"segments")) {
                    var a=object(s,"segments","p0","p1","p2","p3");
                    segments.add(new Segment(pathPoint(a.get("p0"),parameterLayout),pathPoint(a.get("p1"),parameterLayout),pathPoint(a.get("p2"),parameterLayout),pathPoint(a.get("p3"),parameterLayout)));
                }
                require(!segments.isEmpty(),"CORE_PATH_EMPTY","segments","At least one segment required");
                for(int i=1;i<segments.size();i++) require(segments.get(i-1).p3().equals(segments.get(i).p0()),"CORE_PATH_JOIN","segments["+i+"]","Segments must join exactly");
            }
            String id=text(p,"id");
            boolean arc=p.has("parameterization")&&token(p,"parameterization","PARAMETRIC","ARC_LENGTH").equals("ARC_LENGTH");
            JsonObject source=authoredPaths.get(id); var controlPrograms=new ArrayList<VectorProgram>();
            if(kind.equals("LINEAR")||kind.equals("CUBIC_BEZIER")) {
                if(kind.equals("LINEAR")) {
                    controlPrograms.add(ExpressionCompiler.compileVector(source.get("start"),parameterLayout,false));
                    controlPrograms.add(ExpressionCompiler.compileVector(source.get("end"),parameterLayout,false));
                } else {
                    for(JsonElement sourceSegment:array(source,"segments")) {
                        JsonObject segment=obj(sourceSegment);
                        for(String pointName:List.of("p0","p1","p2","p3"))
                            controlPrograms.add(ExpressionCompiler.compileVector(segment.get(pointName),parameterLayout,false));
                    }
                }
                boolean dynamic=controlPrograms.stream().anyMatch(program->!program.isConstant());
                if(dynamic) {
                    int segmentCost=kind.equals("LINEAR")?1:segments.size();
                    require(kind.equals("LINEAR")||segmentCost<=32,"CORE_PATH_DYNAMIC_COST",id,"Parameterized cubic paths are limited to 32 segments per path");
                    dynamicPathCount++; dynamicSegmentCost+=segmentCost;
                    require(dynamicPathCount<=64&&dynamicSegmentCost<=128,"CORE_PATH_DYNAMIC_COST","paths","Dynamic path rebuild budget exceeded (64 paths / 128 segments)");
                }
                put(paths,id,new Model.Path(id,kind,space,start,end,segments,Vec3.ZERO,0,0,0,0,0,"Y",arc,controlPrograms).withFrames(p.has("frame_mode")&&token(p,"frame_mode","LEGACY","RMF").equals("RMF"),p.has("closed")&&bool(p,"closed")));
            } else {
                double r=nonnegative(p,kind.equals("SPIRAL")?"start_radius":"radius");
                double endR=kind.equals("SPIRAL")?nonnegative(p,"end_radius"):r;
                double turns=number(p,"turns",-1024,1024);
                double height=p.has("height")?number(p,"height",-Double.MAX_VALUE,Double.MAX_VALUE):0;
                double angle=p.has("start_angle")?number(p,"start_angle",-Math.PI*2048,Math.PI*2048):0;
                String axis=p.has("axis")?token(p,"axis","X","Y","Z"):"Y";
                put(paths,id,new Model.Path(id,kind,space,null,null,segments,vec(p.get("center")),r,endR,turns,height,angle,axis,arc));
            }
        }
        return paths;
    }

    static double[] distanceTable(Model.Path path) {
        int samples=switch(path.kind()) {
            case "LINEAR" -> 1;
            case "CUBIC_BEZIER" -> Math.max(1024,path.segments().size()*256);
            default -> Math.max(1024,(int)Math.ceil(Math.abs(path.turns())*64));
        };
        var lengths=new double[samples+1];
        double[] point=new double[3],previous=new double[3];
        path.evaluateInto(0,previous);
        for(int i=1;i<=samples;i++) {
            path.evaluateInto((double)i/samples,point);
            double dx=point[0]-previous[0],dy=point[1]-previous[1],dz=point[2]-previous[2];
            lengths[i]=lengths[i-1]+Math.hypot(Math.hypot(dx,dy),dz);
            System.arraycopy(point,0,previous,0,3);
        }
        require(Double.isFinite(lengths[samples]),"CORE_PATH_LENGTH",path.id(),"Path length overflow");
        return lengths;
    }

    static Vec3 atDistance(Model.Path path,double[] lengths,double distance) {
        if(distance<=0)return path.evaluate(0);
        double total=lengths[lengths.length-1];
        if(distance>=total)return path.evaluate(1);
        int index=Arrays.binarySearch(lengths,distance);
        if(index>=0)return path.evaluate((double)index/(lengths.length-1));
        int hi=-index-1,lo=hi-1;
        double span=lengths[hi]-lengths[lo];
        double t=(lo+(span==0?0:(distance-lengths[lo])/span))/(lengths.length-1);
        return path.evaluate(t);
    }

    static Vec3 pathPoint(JsonElement element,ParameterLayout layout) {
        VectorProgram program=ExpressionCompiler.compileVector(element,layout,false);
        double[] out=new double[3],stack=new double[Math.max(1,program.maxStack())];
        ExpressionEvaluator.evaluateVector(program,layout.defaultValues(),ZERO_TIME,stack,out);
        return new Vec3(out[0],out[1],out[2]);
    }
}
