package dev.archetype.vfx.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Set;

/** Bounded weakly compressible SPH settings in world-space units. */
public record SphFluidSpec(double smoothingRadius, double particleMass, double restDensity,
                           double stiffness, double viscosity, double maxStepSeconds,
                           double surfaceTension,Solver solver,int iterations,double relaxation,double artificialPressure,
                           FluidCouplingSpec coupling,FluidSurfaceSpec surface,FluidImpactSplashSpec impactSplash) {
    public SphFluidSpec(double smoothingRadius,double particleMass,double restDensity,double stiffness,double viscosity,double maxStepSeconds,
            double surfaceTension,Solver solver,int iterations,double relaxation,double artificialPressure,
            FluidCouplingSpec coupling,FluidSurfaceSpec surface) {
        this(smoothingRadius,particleMass,restDensity,stiffness,viscosity,maxStepSeconds,surfaceTension,solver,iterations,
                relaxation,artificialPressure,coupling,surface,null);
    }
    public SphFluidSpec(double smoothingRadius,double particleMass,double restDensity,double stiffness,double viscosity,double maxStepSeconds,
            double surfaceTension,Solver solver,int iterations,double relaxation,double artificialPressure) {
        this(smoothingRadius,particleMass,restDensity,stiffness,viscosity,maxStepSeconds,surfaceTension,solver,iterations,relaxation,artificialPressure,null,null,null);
    }
    public enum Solver { WCSPH, PBF }
    public static final int MAX_CAPACITY = 4096;
    public SphFluidSpec {
        range(smoothingRadius, .05, 8, "smoothing_radius");
        range(particleMass, .000001, 100, "particle_mass");
        range(restDensity, .001, 10000, "rest_density");
        range(stiffness, 0, 100, "stiffness");
        range(viscosity, 0, 100, "viscosity");
        if(solver==null)solver=Solver.WCSPH;
        range(maxStepSeconds, .001, solver==Solver.PBF?1.0/30:.01, "max_step_seconds");
        range(surfaceTension,0,100,"surface_tension");range(relaxation,1e-9,1,"relaxation");range(artificialPressure,0,1,"artificial_pressure");
        if(iterations<1||iterations>16)throw error("iterations","Expected 1..16");
    }
    public SphFluidSpec(double smoothingRadius,double particleMass,double restDensity,double stiffness,double viscosity,double maxStepSeconds) {
        this(smoothingRadius,particleMass,restDensity,stiffness,viscosity,maxStepSeconds,0,Solver.WCSPH,4,1e-5,.001);
    }
    public static SphFluidSpec parse(JsonElement value) {
        if (!value.isJsonObject()) throw error("fluid", "Expected an object");
        var o=value.getAsJsonObject();
        var fields=Set.of("smoothing_radius", "particle_mass", "rest_density", "stiffness", "viscosity", "max_step_seconds","surface_tension","solver","iterations","relaxation","artificial_pressure","coupling","surface","impact_splash");
        for (var key:o.keySet()) if (!fields.contains(key)) throw error(key, "Unknown fluid setting");
        Solver solver=Solver.WCSPH;
        if(o.has("solver")) {
            var v=o.get("solver");if(!v.isJsonPrimitive()||!v.getAsJsonPrimitive().isString())throw error("solver","Expected WCSPH or PBF");
            try{solver=Solver.valueOf(v.getAsString());}catch(IllegalArgumentException invalid){throw error("solver","Expected WCSPH or PBF");}
        }
        double iterations=number(o,"iterations",4);if(iterations!=Math.rint(iterations))throw error("iterations","Expected an integer");
        return new SphFluidSpec(number(o,"smoothing_radius",.45), number(o,"particle_mass",.02),
                number(o,"rest_density",2), number(o,"stiffness",4), number(o,"viscosity",.1),
                number(o,"max_step_seconds",solver==Solver.PBF?1.0/60:.005),number(o,"surface_tension",0),solver,
                (int)iterations,number(o,"relaxation",1e-5),number(o,"artificial_pressure",.001),
                o.has("coupling")?FluidCouplingSpec.parse(o.get("coupling")):null,
                o.has("surface")?FluidSurfaceSpec.parse(o.get("surface")):null,
                o.has("impact_splash")?FluidImpactSplashSpec.parse(o.get("impact_splash")):null);
    }
    private static double number(JsonObject o, String key, double fallback) {
        if (!o.has(key)) return fallback;
        var v=o.get(key);
        if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber()) throw error(key,"Expected a number");
        return v.getAsDouble();
    }
    private static void range(double v, double min, double max, String key) {
        if (!Double.isFinite(v) || v<min || v>max) throw error(key,"Must be finite within ["+min+", "+max+"]");
    }
    private static CoreException error(String key, String message) {
        return new CoreException("CORE_FLUID", "geometries.fluid."+key, message);
    }
}
