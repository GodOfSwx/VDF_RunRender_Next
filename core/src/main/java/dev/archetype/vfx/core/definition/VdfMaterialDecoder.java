package dev.archetype.vfx.core.definition;

import dev.archetype.vfx.core.validation.JsonValidation;

import dev.archetype.vfx.core.*;

import com.google.gson.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.validation.JsonValidation.*;
import static dev.archetype.vfx.core.definition.VdfCurveDecoder.*;
import static dev.archetype.vfx.core.definition.VdfPresentationDecoder.*;

/** Decodes materials and their compiled presentation controls. */
final class VdfMaterialDecoder {
    private VdfMaterialDecoder() {}
    private static final int MAX_MATERIALS=1024;
    private static final double[] ZERO_TIME=new double[3];
    static Map<String,Material> decode(JsonObject root,ParameterLayout parameterLayout) {
        var materials = new LinkedHashMap<String,Material>();
        var materialValues=array(root,"materials");
        require(materialValues.size()<=MAX_MATERIALS,"CORE_COLLECTION_SIZE","materials","Too many materials");
        double[] materialStack = new double[64];
        for (JsonElement e : materialValues) {
            var m=object(e,"materials","id","color","blend","lighting","texture","uv_scroll","smoke","surface");
            var color=array(m,"color"); require(color.size()==4,"CORE_COLOR","color","Four channels required");
            ScalarProgram rProg = compileColorChannel(color.get(0), "color.r", parameterLayout, materialStack);
            ScalarProgram gProg = compileColorChannel(color.get(1), "color.g", parameterLayout, materialStack);
            ScalarProgram bProg = compileColorChannel(color.get(2), "color.b", parameterLayout, materialStack);
            ScalarProgram opacityProgram = compileColorChannel(color.get(3), "color.a", parameterLayout, materialStack);
            VectorProgram colorProgram = new VectorProgram(rProg, gProg, bProg, false);
            double rVal = ExpressionEvaluator.evaluate(rProg, parameterLayout.defaultValues(), ZERO_TIME, materialStack);
            double gVal = ExpressionEvaluator.evaluate(gProg, parameterLayout.defaultValues(), ZERO_TIME, materialStack);
            double bVal = ExpressionEvaluator.evaluate(bProg, parameterLayout.defaultValues(), ZERO_TIME, materialStack);
            double aVal = ExpressionEvaluator.evaluate(opacityProgram, parameterLayout.defaultValues(), ZERO_TIME, materialStack);
            Blend blend=Blend.valueOf(token(m,"blend","ALPHA","ADDITIVE","OPAQUE"));
            Lighting lighting=Lighting.valueOf(token(m,"lighting","WORLD_LIT","FULLBRIGHT"));
            String texture=m.has("texture")?text(m,"texture"):null;
            double dissolve=0; SurfaceMaterial surfaceSpec=null;
            ScalarProgram dissolveProgram = null;
            ScalarProgram emissionProgram = null;
            if(m.has("surface")) {
                var s=object(m.get("surface"),"surface","textures","uv","flow","flipbook","roughness","normal_strength","emission","alpha_cutoff","depth_fade","fresnel","noise","dissolve","cull_mode");
                TextureSet textures=null;
                if(s.has("textures")) {
                    var t=object(s.get("textures"),"surface.textures","color","normal","mask","flow","distortion");
                    textures=new TextureSet(t.has("color")?text(t,"color"):null,t.has("normal")?text(t,"normal"):null,t.has("mask")?text(t,"mask"):null,t.has("flow")?text(t,"flow"):null,t.has("distortion")?text(t,"distortion"):null);
                } else if(texture!=null) {
                    textures=new TextureSet(texture,null,null,null,null);
                }
                UvTransform uv=UvTransform.IDENTITY;
                if(s.has("uv")) {
                    var uvo=object(s.get("uv"),"surface.uv","scale","offset","rotation","velocity","projection");
                    JsonArray scales=uvo.has("scale") ? array(uvo,"scale") : null;
                    JsonArray offsets=uvo.has("offset") ? array(uvo,"offset") : null;
                    require((scales==null || scales.size()==2) && (offsets==null || offsets.size()==2),"CORE_VEC2","surface.uv","Two coordinates required");
                    ScalarProgram sx=presentationProgram(scales==null?null:scales.get(0),parameterLayout,1);
                    ScalarProgram sy=presentationProgram(scales==null?null:scales.get(1),parameterLayout,1);
                    ScalarProgram ox=presentationProgram(offsets==null?null:offsets.get(0),parameterLayout,0);
                    ScalarProgram oy=presentationProgram(offsets==null?null:offsets.get(1),parameterLayout,0);
                    ScalarProgram rot=presentationProgram(uvo.get("rotation"),parameterLayout,0);
                    Vec2 scale=new Vec2(presentationDefault(scales==null?null:scales.get(0),sx,parameterLayout,1,-1e6,1e6,"uv.scale.x"),
                                       presentationDefault(scales==null?null:scales.get(1),sy,parameterLayout,1,-1e6,1e6,"uv.scale.y"));
                    Vec2 offset=new Vec2(presentationDefault(offsets==null?null:offsets.get(0),ox,parameterLayout,0,-1e6,1e6,"uv.offset.x"),
                                        presentationDefault(offsets==null?null:offsets.get(1),oy,parameterLayout,0,-1e6,1e6,"uv.offset.y"));
                    double rotation=presentationDefault(uvo.get("rotation"),rot,parameterLayout,0,-360,360,"uv.rotation");
                    Vec2 velocity=uvo.has("velocity")?vec2(uvo.get("velocity")):Vec2.ZERO;
                    UvProjection projection=uvo.has("projection")
                            ? UvProjection.valueOf(token(uvo,"projection","UV","TRIPLANAR")) : UvProjection.UV;
                    uv=new UvTransform(scale,offset,rotation,velocity,projection,sx,sy,ox,oy,rot);
                }
                FlowSpec flow=null;
                if(s.has("flow")) {
                    var fo=object(s.get("flow"),"surface.flow","strength","direction","speed","phase");
                    require(fo.has("strength"),"CORE_REQUIRED","surface.flow.strength","Strength required");
                    ScalarProgram strengthProgram=presentationProgram(fo.get("strength"),parameterLayout,0);
                    ScalarProgram phaseProgram=fo.has("phase") ? ExpressionCompiler.compileScalarProperty(fo.get("phase"),parameterLayout,0,true) : null;
                    double strength=presentationDefault(fo.get("strength"),strengthProgram,parameterLayout,0,0,4,"flow.strength");
                    presentationDefault(fo.get("phase"),phaseProgram,parameterLayout,0,-1e6,1e6,"flow.phase");
                    Vec2 direction=fo.has("direction")?vec2(fo.get("direction")).normalize():Vec2.ZERO;
                    double speed=number(fo,"speed",-8.0,8.0);
                    flow=new FlowSpec(strength,direction,speed,strengthProgram,phaseProgram);
                }
                FlipbookSpec flipbook=null;
                if(s.has("flipbook")) {
                    var fbo=object(s.get("flipbook"),"surface.flipbook","columns","rows","fps","interpolate","interpolate_frames");
                    int cols=(int)integer(fbo,"columns",1,32);
                    int rows=(int)integer(fbo,"rows",1,32);
                    double fps=number(fbo,"fps",0.001,120.0);
                    boolean interpolate=(fbo.has("interpolate")&&bool(fbo,"interpolate"))
                            ||(fbo.has("interpolate_frames")&&bool(fbo,"interpolate_frames"));
                    flipbook=new FlipbookSpec(cols,rows,fps,interpolate);
                }
                ScalarProgram roughnessProgram = ExpressionCompiler.compileScalarProperty(s.get("roughness"), parameterLayout, 0.5, true);
                ScalarProgram normalStrengthProgram = ExpressionCompiler.compileScalarProperty(s.get("normal_strength"), parameterLayout, 1.0, true);
                ScalarProgram alphaCutoffProgram = ExpressionCompiler.compileScalarProperty(s.get("alpha_cutoff"), parameterLayout, 0.0, true);
                double roughness = ExpressionEvaluator.evaluate(roughnessProgram, parameterLayout.defaultValues(), ZERO_TIME, materialStack);
                double normalStrength = ExpressionEvaluator.evaluate(normalStrengthProgram, parameterLayout.defaultValues(), ZERO_TIME, materialStack);
                double alphaCutoff = ExpressionEvaluator.evaluate(alphaCutoffProgram, parameterLayout.defaultValues(), ZERO_TIME, materialStack);
                require(roughness >= 0.0 && roughness <= 1.0 && Double.isFinite(roughness), "CORE_SURFACE_MATERIAL", "roughness", "Roughness must be within [0, 1]");
                require(normalStrength >= 0.0 && normalStrength <= 4.0 && Double.isFinite(normalStrength), "CORE_SURFACE_MATERIAL", "normal_strength", "Normal strength must be within [0, 4]");
                require(alphaCutoff >= 0.0 && alphaCutoff <= 1.0 && Double.isFinite(alphaCutoff), "CORE_SURFACE_MATERIAL", "alpha_cutoff", "Alpha cutoff must be within [0, 1]");
                DepthFadeSpec depthFade=DepthFadeSpec.DISABLED;
                if(s.has("depth_fade")) {
                    var dfo=object(s.get("depth_fade"),"surface.depth_fade","enabled","distance");
                    depthFade=new DepthFadeSpec(bool(dfo,"enabled"),number(dfo,"distance",0.0,10.0));
                }
                JsonElement emElem = s.get("emission");
                double emIntensity;
                if (emElem != null && emElem.isJsonObject()) {
                    emissionProgram = ExpressionCompiler.compileScalarProperty(emElem, parameterLayout, 1.0, true);
                    emIntensity = ExpressionEvaluator.evaluate(emissionProgram, parameterLayout.defaultValues(), ZERO_TIME, materialStack);
                    require(emIntensity >= 0.0 && emIntensity <= 32.0, "CORE_RANGE", "surface.emission", "Emission must be in [0, 32]");
                } else {
                    emIntensity = s.has("emission") ? number(s, "emission", 0.0, 32.0) : 0.0;
                    emissionProgram = ExpressionCompiler.compileScalarProperty(emElem, parameterLayout, emIntensity, true);
                }
                MaterialFresnel fresnelSpec=null;
                if(s.has("fresnel")) {
                    var fresnel=object(s.get("fresnel"),"surface.fresnel","enabled","power","intensity","opacity_mask");
                    fresnelSpec=new MaterialFresnel(bool(fresnel,"enabled"),nonnegative(fresnel,"power"),nonnegative(fresnel,"intensity"),
                            fresnel.has("opacity_mask") && bool(fresnel,"opacity_mask"));
                }
                MaterialNoise noiseSpec=null;
                if(s.has("noise")) {
                    var noise=object(s.get("noise"),"surface.noise","enabled","scale","strength","speed","seed");
                    noiseSpec=new MaterialNoise(bool(noise,"enabled"),nonnegative(noise,"scale"),nonnegative(noise,"strength"),number(noise,"speed",-Double.MAX_VALUE,Double.MAX_VALUE),integer(noise,"seed",0,0xffffffffL));
                }
                MaterialDissolve dissolveSpec=null;
                if(s.has("dissolve")) {
                    var d=object(s.get("dissolve"),"surface.dissolve","amount","softness","edge_width","edge_intensity");
                    JsonElement dissolveElem = d.get("amount");
                    if (dissolveElem != null && dissolveElem.isJsonObject()) {
                        dissolveProgram = ExpressionCompiler.compileScalarProperty(dissolveElem, parameterLayout, 0.0, true);
                        dissolve = ExpressionEvaluator.evaluate(dissolveProgram, parameterLayout.defaultValues(), ZERO_TIME, materialStack);
                        require(dissolve >= 0.0 && dissolve <= 1.0, "CORE_RANGE", "surface.dissolve.amount", "Dissolve amount must be in [0, 1]");
                    } else {
                        dissolve = number(d, "amount", 0.0, 1.0);
                        dissolveProgram = ExpressionCompiler.compileScalarProperty(dissolveElem, parameterLayout, dissolve, true);
                    }
                    dissolveSpec=new MaterialDissolve(dissolve,number(d,"softness",0.0,1.0),number(d,"edge_width",0.0,1.0),nonnegative(d,"edge_intensity"));
                }
                CullMode cullMode = s.has("cull_mode") ? CullMode.valueOf(token(s,"cull_mode","NONE","BACK")) : CullMode.NONE;
                surfaceSpec=new SurfaceMaterial(textures,uv,flow,flipbook,roughness,normalStrength,emIntensity,alphaCutoff,depthFade,fresnelSpec,noiseSpec,dissolveSpec,roughnessProgram,normalStrengthProgram,alphaCutoffProgram,cullMode);
            }
            if (dissolveProgram == null) dissolveProgram = ScalarProgram.constant(dissolve);
            double defaultEmission = surfaceSpec != null ? surfaceSpec.emission() : 0.0;
            if (emissionProgram == null) emissionProgram = ScalarProgram.constant(defaultEmission);
            SmokeMaterial smokeSpec = null;
            if (m.has("smoke")) {
                var sm = object(m.get("smoke"), "smoke", "mapping", "scale", "stretch", "flow", "density", "threshold", "softness", "warp", "evolution", "swirl", "octaves", "seed", "edge_fade");
                SmokeMaterial.Mapping mapping = SmokeMaterial.Mapping.valueOf(token(sm, "mapping", "UV", "CYLINDRICAL"));
                double scale = number(sm, "scale", 0.01, 64);
                Vec3 stretch = sm.has("stretch") ? vec(sm.get("stretch")) : new Vec3(1, 1, 1);
                Vec3 flow = sm.has("flow") ? vec(sm.get("flow")) : Vec3.ZERO;
                double density = number(sm, "density", 0, 4);
                double threshold = number(sm, "threshold", 0, 1);
                double softness = number(sm, "softness", 0.001, 1);
                double warp = number(sm, "warp", 0, 4);
                double evolution = number(sm, "evolution", 0, 16);
                double swirl = number(sm, "swirl", -16, 16);
                int octaves = (int) integer(sm, "octaves", 1, 5);
                long seed = integer(sm, "seed", 0, 0xffffffffL);
                double edgeFade = number(sm, "edge_fade", 0, 0.5);
                smokeSpec = new SmokeMaterial(mapping, scale, stretch, flow, density, threshold, softness, warp, evolution, swirl, octaves, seed, edgeFade);
            }
            var colorSpec=new Color(rVal,gVal,bVal,aVal);
            Vec3 uvScroll = Vec3.ZERO;
            if (m.has("uv_scroll")) {
                var uv = array(m, "uv_scroll");
                require(uv.size() >= 2 && uv.size() <= 3, "CORE_ARRAY_SIZE", "uv_scroll", "Expected 2 or 3 elements");
                double u = numeric(uv.get(0), "uv_scroll.u", -1000.0, 1000.0);
                double v = numeric(uv.get(1), "uv_scroll.v", -1000.0, 1000.0);
                uvScroll = new Vec3(u, v, 0.0);
                if (surfaceSpec != null && (u != 0.0 || v != 0.0) && surfaceSpec.uv() == UvTransform.IDENTITY) {
                    surfaceSpec = new SurfaceMaterial(
                            surfaceSpec.textures(),
                            new UvTransform(Vec2.ONE, Vec2.ZERO, 0.0, new Vec2(u, v)),
                            surfaceSpec.flow(),
                            surfaceSpec.flipbook(),
                            surfaceSpec.roughness(),
                            surfaceSpec.normalStrength(),
                            surfaceSpec.emission(),
                            surfaceSpec.alphaCutoff(),
                            surfaceSpec.depthFade(),
                            surfaceSpec.fresnel(),
                            surfaceSpec.noise(),
                            surfaceSpec.dissolve(),
                            surfaceSpec.roughnessProgram(),
                            surfaceSpec.normalStrengthProgram(),
                            surfaceSpec.alphaCutoffProgram(),
                            surfaceSpec.cullMode()
                    );
                }
            }
            String id=text(m,"id"); put(materials,id,new Material(id,colorSpec.alpha(),dissolve,m.has("surface"),m.toString(),new MaterialSpec(colorSpec,blend,lighting,texture,surfaceSpec,uvScroll,smokeSpec),opacityProgram,dissolveProgram,colorProgram,emissionProgram));
        }
        return materials;
    }
}
