package dev.archetype.vfx.core;

import java.util.ArrayList;
import java.util.List;
import static dev.archetype.vfx.core.Model.*;

/** Stateless presentation controls. Phases are unwrapped offsets, not integrated rates. */
public final class PresentationChannels {
    private PresentationChannels() {}
    public static final int UV_SCALE_X=0, UV_SCALE_Y=1, UV_OFFSET_X=2, UV_OFFSET_Y=3,
            UV_ROTATION=4, FLOW_STRENGTH=5, FLOW_PHASE=6, WAVE_AMPLITUDE=7,
            WAVE_FREQUENCY=8, WAVE_PHASE=9, SPLINE_WIDTH=10, SPLINE_DEPTH=11, SPLINE_TWIST=12, COUNT=13;

    public static void evaluate(GeometrySpec geometry, SurfaceMaterial surface, double[] parameters,
                                double[] time, double[] stack, double[] out, int offset) {
        UvTransform uv=surface == null ? UvTransform.IDENTITY : surface.uv();
        FlowSpec flow=surface == null ? null : surface.flow();
        SplineMeshGeometry spline=geometry instanceof SplineMeshGeometry s ? s : null;
        out[offset+UV_SCALE_X]=value(uv.scaleXProgram(),uv.scale().x(),parameters,time,stack,-1e6,1e6,"uv.scale.x");
        out[offset+UV_SCALE_Y]=value(uv.scaleYProgram(),uv.scale().y(),parameters,time,stack,-1e6,1e6,"uv.scale.y");
        out[offset+UV_OFFSET_X]=value(uv.offsetXProgram(),uv.offset().x(),parameters,time,stack,-1e6,1e6,"uv.offset.x");
        out[offset+UV_OFFSET_Y]=value(uv.offsetYProgram(),uv.offset().y(),parameters,time,stack,-1e6,1e6,"uv.offset.y");
        out[offset+UV_ROTATION]=value(uv.rotationProgram(),uv.rotation(),parameters,time,stack,-360,360,"uv.rotation");
        out[offset+FLOW_STRENGTH]=flow==null ? 0 : value(flow.strengthProgram(),flow.strength(),parameters,time,stack,0,4,"flow.strength");
        out[offset+FLOW_PHASE]=flow==null ? 0 : value(flow.phaseProgram(),0,parameters,time,stack,-1e6,1e6,"flow.phase");
        out[offset+WAVE_AMPLITUDE]=spline==null ? 0 : value(spline.waveAmplitudeProgram(),spline.waveAmplitude(),parameters,time,stack,0,.25,"wave_amplitude");
        out[offset+WAVE_FREQUENCY]=spline==null ? 2 : value(spline.waveFrequencyProgram(),spline.waveFrequency(),parameters,time,stack,0,32,"wave_frequency");
        out[offset+WAVE_PHASE]=spline==null ? 0 : value(spline.wavePhaseProgram(),0,parameters,time,stack,-1e6,1e6,"wave_phase");
        out[offset+SPLINE_WIDTH]=spline==null?1:value(spline.widthProgram(),spline.width(),parameters,time,stack,1e-6,100,"width");
        out[offset+SPLINE_DEPTH]=spline==null?1:value(spline.depthProgram(),spline.depth(),parameters,time,stack,1e-6,100,"depth");
        out[offset+SPLINE_TWIST]=spline==null?0:value(spline.twistProgram(),spline.twistDegrees(),parameters,time,stack,-720,720,"twist_degrees");
    }

    private static double value(ScalarProgram program, double fallback, double[] parameters,
                                double[] time, double[] stack, double min, double max, String field) {
        double result=program==null ? fallback : ExpressionEvaluator.evaluate(program,parameters,time,stack);
        // Preserve the pre-existing numeric UV contract. New expressions have bounded GPU values.
        VdfLoader.require(Double.isFinite(result) && (program==null || result>=min && result<=max),
                "CORE_PRESENTATION_RANGE",field,"Presentation expression outside its finite range");
        return result;
    }

    /** Compile-time inspection only; render sampling does not allocate this list. */
    static List<ScalarProgram> programs(GeometrySpec geometry, SurfaceMaterial surface) {
        var out=new ArrayList<ScalarProgram>();
        if (geometry instanceof SplineMeshGeometry s) {
            add(out,s.waveAmplitudeProgram()); add(out,s.waveFrequencyProgram()); add(out,s.wavePhaseProgram());
            add(out,s.widthProgram());add(out,s.depthProgram());add(out,s.twistProgram());
            for(var p:s.controlPointPrograms()){add(out,p.x());add(out,p.y());add(out,p.z());}
        }
        if(surface!=null) {
            var u=surface.uv();
            add(out,u.scaleXProgram()); add(out,u.scaleYProgram()); add(out,u.offsetXProgram());
            add(out,u.offsetYProgram()); add(out,u.rotationProgram());
            if(surface.flow()!=null) { add(out,surface.flow().strengthProgram()); add(out,surface.flow().phaseProgram()); }
        }
        return out;
    }
    private static void add(List<ScalarProgram> out, ScalarProgram program) { if(program!=null)out.add(program); }
}
