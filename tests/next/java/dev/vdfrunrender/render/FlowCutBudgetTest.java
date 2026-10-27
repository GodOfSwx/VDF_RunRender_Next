package dev.vdfrunrender.render;

import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.wake.ShockRegime;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.ShockwaveDome;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FlowCutBudgetTest {
    private static VdfInstance effect() {
        var definition = VdfLoader.load("""
            {"vdf_version":1,"id":"test:flow_budget",
             "metadata":{"procedural_profile":"runrender:aerodynamics"},
             "paths":[],
             "geometries":[{"id":"g","kind":"SPHERE","radius":0.5,"facets":8}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"head","role":"CORE","geometry":"g","material":"m","drivers":[],
               "emission":{"burst_count":1,"element_lifetime_seconds":2}}],
             "composition":{"initial_phase":"f","phases":[{"id":"f","components":["head"],
               "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """);
        var e = new VdfInstance(definition, Vec3.ZERO, new Vec3(0,0,1), Map.of(), 499);
        e.tick(.05);
        e.prepareRender(1);
        var s = e.aerodynamicMailbox.getReaderBuffer();
        s.active = true;
        s.stylePresetOrdinal = 4;
        s.activePulseCount = 0;
        s.sheathPolyline.clear();
        s.projectileAlive = true;
        s.mach = 2.5;
        s.regime = ShockRegime.ATTACHED_CONICAL;
        return e;
    }

    @Test void conicalFlowCutReservesAllCapRingsInsteadOfASingleConeFan() {
        var e = effect();
        var q = new RenderQuality();
        q.prepare(List.of(e), new Vec3(0,0,-4), 1, null, 0, 1);
        long body = 8L * 4 * 4;
        assertEquals(body + ShockwaveDome.domeVertices(8,16,false), q.stats().reservedVertices());
        assertEquals(ShockwaveDome.domeVertices(8,16,false), q.stats().reservedTransparent());
    }

    @Test void suppressedContinuousSheathConsumesNoVertexBudget() {
        var e = effect();
        var s = e.aerodynamicMailbox.getReaderBuffer();
        s.projectileAlive = false;
        s.sheathPolyline.addPoint(0,0,0,1,0,0,1,0);
        s.sheathPolyline.addPoint(0,0,-3,1,0,0,1,3);
        s.sheathPolyline.finalizePolyline();
        var q = new RenderQuality();
        q.prepare(List.of(e), new Vec3(0,0,-4), 1, null, 0, 1);
        assertEquals(8L * 4 * 4, q.stats().reservedVertices());
        assertEquals(0, q.stats().reservedTransparent());
    }
}
