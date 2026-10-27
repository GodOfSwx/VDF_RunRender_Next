package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model.*;

/** Explicit opt-in to the three-layer orb presentation; Core owns particle motion and lifetime. */
public final class OrbEnergy {
    public static final String PARAMETER="rr_orb_energy",INFLOW="energy_inflow";
    private OrbEnergy(){}
    public static boolean enabled(Definition d){Double value=d.defaultParameters().get(PARAMETER);return value!=null&&value.doubleValue()==1;}
    public static boolean inflow(Definition d,String id){return enabled(d)&&INFLOW.equals(id);}
    public static int surface(String id){return switch(id){case "head"->1;case "halo"->2;case "shell"->3;default->0;};}
    public static void validate(Definition d){
        if(!enabled(d))return;
        if(d.phases().size()!=1||!d.components().containsKey("head"))throw new IllegalArgumentException("Energy orb requires one phase and head");
        for(String id:new String[]{"head","halo","shell"}){
            var c=d.components().get(id);
            if(c==null||!(d.geometries().get(c.geometry()).spec() instanceof SphereGeometry)||c.emission().particleSimulation()!=null)
                throw new IllegalArgumentException("Energy orb requires sphere surfaces head/halo/shell");
            boolean texture=d.materials().get(c.material()).spec().texture()!=null;
            if(texture!=id.equals("head"))throw new IllegalArgumentException("Energy orb uses a texture only on head");
        }
        var c=d.components().get(INFLOW);if(c==null)throw new IllegalArgumentException("Energy orb needs energy_inflow");
        var sim=c.emission().particleSimulation();var geometry=d.geometries().get(c.geometry()).spec();var path=d.paths().get(c.path());
        if(!(geometry instanceof SphereGeometry sphere)||sphere.facets()>8||sphere.radiusProgram().hasTimeReference()||sim==null||sim.capacity()>64
                ||sim.simulationSpace()!=ParticleSimulationSpace.LOCAL||sim.inheritEmitterVelocity()||!sim.forceFields().isEmpty()
                ||d.materials().get(c.material()).spec().texture()!=null||c.parentComponent()!=null
                ||!c.staticOffset().equals(Vec3.ZERO)||!c.staticScale().equals(new Vec3(1,1,1))||!c.staticRotation().equals(Vec3.ZERO)||!c.drivers().isEmpty()
                ||!"LINEAR".equals(path.kind())||path.space()!=Space.LOCAL||path.hasDynamicControlPoints()||path.evaluate(0).length()>1e-9||path.evaluate(1).length()>1e-9)
            throw new IllegalArgumentException("Energy inflow needs untextured low-poly spheres, local stationary emitter, <=64 particles and native drift");
    }
}
