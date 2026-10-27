package dev.archetype.vfx.core;
import com.google.gson.JsonElement;
import static dev.archetype.vfx.core.VdfLoader.*;

/** Bounded poly6 isosurface reconstructed with conforming marching tetrahedra. */
public record FluidSurfaceSpec(int resolution,double isoLevel,int maxTriangles) {
    public FluidSurfaceSpec {require(resolution>=8&&resolution<=64&&Double.isFinite(isoLevel)&&isoLevel>=.001&&isoLevel<=20&&maxTriangles>=128&&maxTriangles<=131072,"CORE_FLUID_SURFACE","parameters","Resolution 8..64, iso .001..20, triangles 128..131072");}
    public static FluidSurfaceSpec parse(JsonElement v){var o=object(v,"fluid.surface","resolution","iso_level","max_triangles");return new FluidSurfaceSpec(o.has("resolution")?(int)integer(o,"resolution",8,64):24,o.has("iso_level")?number(o,"iso_level",.001,20):.5,o.has("max_triangles")?(int)integer(o,"max_triangles",128,131072):16384);}
}
