package dev.archetype.vfx.core;

import dev.archetype.vfx.core.authoring.AuthoringPipeline;

import com.google.gson.JsonParser;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static dev.archetype.vfx.core.VdfLoader.require;

/** Load-time checks for adapter-owned visual tracking; never queries a world. */
final class QuickGameplayContract {
    private QuickGameplayContract(){}
    static void validate(Definition definition){
        var inputs=new ArrayList<GameplayInputSpec>();var flows=new ArrayList<GameplayFlowSpec>();
        AuthoringPipeline.collectGameplay(JsonParser.parseString(definition.toVdfJson()).getAsJsonObject(),inputs,flows);
        for(var input:inputs){
            var c=definition.components().get(input.component());
            require(c!=null&&fixedPose(c)&&c.orientation()==OrientationMode.FIXED,"CORE_GAMEPLAY_INPUT",input.component(),"Tracking owns a constant unparented transform");
            require(c.staticScale().x()>0&&c.staticScale().y()>0&&c.staticScale().z()>0,
                    "CORE_GAMEPLAY_INPUT",c.id(),"Tracking requires invertible scale");
            if(input.kind()==GameplayInputSpec.Kind.GRAPH){
                requireRuntime(definition,input.visibilityParameter(),input.component());
                var visibility=definition.parameterSpecs().get(input.visibilityParameter());
                require(visibility.min()<=0&&visibility.max()>=1,"CORE_GAMEPLAY_INPUT",input.visibilityParameter(),
                        "Graph visibility range must include both 0 and 1");
            }
        }
        for(var flow:flows){
            var c=definition.components().get(flow.emitter());
            require(c!=null,"CORE_GAMEPLAY_FLOW",flow.emitter(),"Flow emitter component does not exist");
            var m=c.emission().motion();var s=c.emission().particleSimulation();var p=definition.paths().get(c.path());
            require(s!=null&&m!=null&&s.simulationSpace()==ParticleSimulationSpace.WORLD&&m.spawnShape()==SpawnShape.POINT
                    &&zero(m.dimensionsProgram())&&zero(m.velocityProgram())&&zero(m.accelerationProgram())
                    &&Vec3.ZERO.equals(m.velocityVariation())&&m.radialSpeed()==0
                    &&m.dragProgram().isConstant()&&m.dragProgram().constantValue()==0
                    &&!s.inheritEmitterVelocity()&&s.forceFields().isEmpty()&&!s.collisionResponse().enabled()
                    &&s.subEmitters().equals(ParticleSubEmitters.NONE)&&s.trail()==null&&fixedPose(c)
                    &&p!=null&&p.space()==Space.WORLD&&p.kind().equals("LINEAR")&&!p.hasDynamicControlPoints()&&p.start().equals(p.end())
                    &&definition.geometries().get(c.geometry()).spec() instanceof BillboardGeometry,
                    "CORE_GAMEPLAY_FLOW",c.id(),"Flow needs a stationary WORLD billboard lifecycle emitter without physical motion");
            for(String parameter:flow.controlNames())requireRuntime(definition,parameter,flow.emitter());
            var totals=new HashMap<String,Double>();int subdivisions=-1;
            for(var input:inputs)if(flow.graph().equals(input.graph())){
                var edge=definition.components().get(input.component());
                var geometrySpec=definition.geometries().get(edge.geometry()).spec();
                require(geometrySpec instanceof SplineMeshGeometry,"CORE_GAMEPLAY_FLOW",input.component(),"Flow graph edge must use SPLINE_MESH geometry");
                var geometry=(SplineMeshGeometry)geometrySpec;
                require(geometry.adaptiveSampling()==null&&geometry.subdivisions()<=64&&(subdivisions<0||subdivisions==geometry.subdivisions()),
                        "CORE_GAMEPLAY_FLOW",flow.emitter(),"Flow edges require matching fixed subdivisions");
                subdivisions=geometry.subdivisions();
                totals.merge(input.source(),flow.weights().getOrDefault(input.edge(),1.0),Double::sum);
            }
            require(subdivisions>=0,"CORE_GAMEPLAY_FLOW",flow.emitter(),"Flow graph must contain at least one tracked edge");
            require(totals.values().stream().allMatch(v->v>0),"CORE_GAMEPLAY_FLOW",flow.emitter(),"Each junction requires positive outgoing weight");
        }
    }
    private static void requireRuntime(Definition definition,String parameter,String owner){
        var spec=definition.parameterSpecs().get(parameter);
        require(spec!=null&&spec.mutability()==ParameterMutability.RUNTIME,"CORE_GAMEPLAY_INPUT",owner,
                "Gameplay control must reference a declared RUNTIME parameter: "+parameter);
    }
    private static boolean zero(VectorProgram v){return v.isConstant()&&Vec3.ZERO.equals(v.constantValue());}
    private static boolean fixedPose(Component c){return c!=null&&c.parentComponent()==null&&c.offsetProgram().isConstant()&&c.scaleProgram().isConstant()
            &&c.rotationProgram().isConstant()&&c.drivers().stream().noneMatch(d->d.property().startsWith("transform."));}
}
