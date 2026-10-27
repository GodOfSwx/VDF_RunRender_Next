package dev.vdfrunrender.render.compute;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.compute.*;
import dev.vdfrunrender.runtime.EffectPose;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression test suite verifying fixes for SPH review integration defects (P1 & P2):
 * 1. Opposed acceleration emitters do not share motion parameters upon fallback.
 * 2. Ordinary components are not packed into SPH fluid solvers.
 * 3. Newborn particles do not receive full-tick simulation forward leap; death events retain accurate coordinates.
 * 4. Checkpoint restore retains fluid simulation state.
 * 5. Max step seconds is respected for fluid substep count.
 */
class FluidRegressionReviewTest {

    private static final Path ROOT = System.getProperty("runrender.next.project") != null
            ? Path.of(System.getProperty("runrender.next.project"))
            : Path.of("").toAbsolutePath();

    private static String loadResourceText(String subpath) throws Exception {
        Path p = ROOT.resolve("runtime/src/test/resources/" + subpath);
        if (!Files.exists(p)) {
            p = ROOT.resolve("src/test/resources/" + subpath);
        }
        return Files.readString(p);
    }

    private static final String FLUID_SPEC = """
            {
              "smoothing_radius": 0.35,
              "particle_mass": 0.02,
              "rest_density": 1000.0,
              "stiffness": 4.0,
              "viscosity": 0.1,
              "max_step_seconds": 0.005,
              "iterations": 2
            }
            """;

    @BeforeEach
    @AfterEach
    void resetRegistry() {
        ComputeRegistry.resetToCpu();
    }

    private static JsonObject createBaseDefinition() throws Exception {
        var doc = JsonParser.parseString(loadResourceText("particle-features/parent.json")).getAsJsonObject();
        doc.addProperty("id", "vdfrunrender:test/sph_review");
        var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
        var em = comp.getAsJsonObject("emission");
        em.addProperty("element_lifetime_seconds", 1);
        em.addProperty("burst_count", 1);
        em.addProperty("rate_per_second", 0);

        var m = em.getAsJsonObject("motion");
        m.add("velocity", JsonParser.parseString("[10,0,0]"));
        m.add("acceleration", JsonParser.parseString("[0,0,0]"));
        m.addProperty("drag", 0);

        var sim = em.getAsJsonObject("particle_simulation");
        sim.addProperty("particle_lifetime_seconds", 2);
        sim.addProperty("simulation_space", "WORLD");
        sim.remove("trail");
        sim.remove("collision_response");
        sim.remove("sub_emitters");
        sim.add("force_fields", new JsonArray());
        return doc;
    }

    private static void duplicateComponent(JsonObject doc, String firstId, String secondId) {
        var first = doc.getAsJsonArray("components").get(0).getAsJsonObject();
        first.addProperty("id", firstId);
        var second = first.deepCopy();
        second.addProperty("id", secondId);
        doc.getAsJsonArray("components").add(second);
        doc.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject()
                .add("components", JsonParser.parseString("[\"" + firstId + "\",\"" + secondId + "\"]"));
    }

    private static VdfInstance createInstance(JsonObject doc) {
        return new VdfInstance(VdfLoader.load(doc.toString()), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);
    }

    private static ComputeBackend createUnavailableGpuBackend() {
        return new ComputeBackend() {
            @Override public BackendType backendType() { return BackendType.GPU; }
            @Override public String name() { return "Unavailable GPU Stub"; }
            @Override public boolean isAvailable() { return false; }
            @Override public boolean stepCloth(ClothComputeLayout l, float dt, int s, float g) { return false; }
            @Override public boolean stepFluid(FluidComputeLayout l, float dt, int s, float h, float r, float m, float v) { return false; }
            @Override public boolean stepParticles(ParticleComputeLayout l, float dt) { return false; }
        };
    }

    @Test
    @DisplayName("P1.1: Opposed acceleration emitters do not share motion parameters on fallback")
    void testOpposedAccelerationDoesNotShareParameters() throws Exception {
        var doc = createBaseDefinition();
        duplicateComponent(doc, "positive", "negative");
        var comps = doc.getAsJsonArray("components");
        for (int i = 0; i < 2; i++) {
            var m = comps.get(i).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("motion");
            m.add("velocity", JsonParser.parseString("[0,0,0]"));
            m.add("acceleration", JsonParser.parseString(i == 0 ? "[10,0,0]" : "[-10,0,0]"));
        }

        // 1. CPU singleton baseline
        ComputeRegistry.resetToCpu();
        var plain = createInstance(doc);
        plain.tick(0.1);
        assertEquals(2, plain.currentParticles.count);
        assertEquals(0.05, plain.currentParticles.x[0], 1e-4, "Positive emitter must move +X");
        assertEquals(-0.05, plain.currentParticles.x[1], 1e-4, "Negative emitter must move -X");

        // 2. Unavailable GPU backend (must fall back to identical independent motion)
        ComputeRegistry.register(createUnavailableGpuBackend());
        var fallback = createInstance(doc);
        fallback.tick(0.1);
        assertEquals(2, fallback.currentParticles.count);
        assertEquals(0.05, fallback.currentParticles.x[0], 1e-4, "Positive emitter must still move +X on fallback");
        assertEquals(-0.05, fallback.currentParticles.x[1], 1e-4, "Negative emitter must still move -X on fallback");
    }

    @Test
    @DisplayName("P1.2: Ordinary components are not packed into SPH fluid solver")
    void testMixedFluidAndOrdinaryComponents() throws Exception {
        var doc = createBaseDefinition();
        duplicateComponent(doc, "fluid", "ordinary");
        var fluidComp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
        fluidComp.getAsJsonObject("emission").getAsJsonObject("particle_simulation")
                .add("fluid", JsonParser.parseString(FLUID_SPEC));

        ComputeRegistry.resetToCpu();
        var instance = createInstance(doc);
        instance.tick(0.1);

        assertNotNull(instance.fluidLayout(), "Fluid layout must exist");
        assertEquals(1, instance.fluidLayout().particleCount, "ONLY fluid component particles must be packed");

        // Fluid particle should experience gravity (-9.81)
        var p = instance.currentParticles;
        assertEquals(2, p.count);

        int fluidIdx = "fluid".equals(p.componentIds[0]) ? 0 : 1;
        int ordinaryIdx = fluidIdx == 0 ? 1 : 0;

        assertTrue(p.y[fluidIdx] < -0.05, "Fluid particle must be accelerated downwards by gravity");
        assertEquals(1.0, p.x[ordinaryIdx], 1e-4, "Ordinary velocity must advance X while fluid runs");
        assertEquals(0.0, p.y[ordinaryIdx], 1e-4, "Ordinary particle must not experience fluid gravity");
        assertEquals(0.0, p.velocityY[ordinaryIdx], 1e-4, "Ordinary particle Vy must remain 0");
    }

    @Test
    @DisplayName("P1.3: Newborn particles do not leap forward; death events report accurate coordinates")
    void testNewbornAndDeathTiming() throws Exception {
        // A. Continuous emission: newborn particle at tick end must have age 0 and position 0
        var newbornDoc = createBaseDefinition();
        var em = newbornDoc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        em.addProperty("burst_count", 0);
        em.addProperty("rate_per_second", 40);
        em.getAsJsonObject("particle_simulation").add("fluid", JsonParser.parseString(FLUID_SPEC));

        ComputeRegistry.resetToCpu();
        var birthInstance = createInstance(newbornDoc);
        birthInstance.tick(0.05);

        var bp = birthInstance.currentParticles;
        assertTrue(bp.count >= 2, "Must spawn at least 2 particles across 0.05s");

        // Find particle with age ~0
        int age0Index = -1;
        for (int i = 0; i < bp.count; i++) {
            if (bp.age[i] < 1e-4) {
                age0Index = i;
                break;
            }
        }
        assertTrue(age0Index >= 0, "Must have a particle with age 0 at tick boundary");
        assertEquals(0.0, bp.x[age0Index], 1e-3, "Age 0 particle must remain at spawn position (x=0)");
        assertEquals(0.0, bp.y[age0Index], 1e-3, "Age 0 particle must not fall before it exists (y=0)");

        // B. Death event coordinate accuracy across fallbacks
        var deathDoc = createBaseDefinition();
        deathDoc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("particle_simulation").addProperty("particle_lifetime_seconds", 0.025);

        // CPU death baseline
        ComputeRegistry.resetToCpu();
        var deadCpu = createInstance(deathDoc);
        var bufCpu = deadCpu.core().newParticleEventBuffer();
        deadCpu.tick(0.05);
        deadCpu.core().drainParticleEventsInto(bufCpu);

        double deathXCpu = -1;
        for (int i = 0; i < bufCpu.count; i++) {
            if (bufCpu.types[i] == CoreEffectInstance.ParticleEventType.DEATH) {
                deathXCpu = bufCpu.x[i];
            }
        }
        assertEquals(0.25, deathXCpu, 1e-3, "CPU death event must be at x=0.25 (vx=10 * 0.025s)");

        // Fallback death event
        ComputeRegistry.register(createUnavailableGpuBackend());
        var deadGpu = createInstance(deathDoc);
        var bufGpu = deadGpu.core().newParticleEventBuffer();
        deadGpu.tick(0.05);
        deadGpu.core().drainParticleEventsInto(bufGpu);

        double deathXGpu = -1;
        for (int i = 0; i < bufGpu.count; i++) {
            if (bufGpu.types[i] == CoreEffectInstance.ParticleEventType.DEATH) {
                deathXGpu = bufGpu.x[i];
            }
        }
        assertEquals(0.25, deathXGpu, 1e-3, "Fallback death event must also be at x=0.25, not x=0");
    }

    @Test
    @DisplayName("P2.1: Checkpoint restore preserves fluid particle state")
    void testFluidCheckpointRestore() throws Exception {
        var doc = createBaseDefinition();
        doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("particle_simulation").add("fluid", JsonParser.parseString(FLUID_SPEC));

        ComputeRegistry.resetToCpu();
        var cp = createInstance(doc);
        cp.tick(0.1);
        double expectedY = cp.currentParticles.y[0];
        assertTrue(expectedY < -0.05, "Fluid particle Y must have fallen: " + expectedY);

        // Export checkpoint and restore into fresh Core instance
        var restored = CoreEffectInstance.create(VdfLoader.load(doc.toString()),
                new Model.Vec3(0, 0, 0), new EffectPose(Vec3.ZERO, new Vec3(0, 0, 1)), Map.of());
        restored.restoreCheckpointJson(cp.core().exportCheckpointJson());

        var frame = restored.newParticleRenderBuffer();
        restored.snapshotParticleRenderInto(frame);

        assertEquals(expectedY, frame.y[0], 1e-4, "Restored checkpoint must retain fluid simulated Y position");
        for(int tick=0;tick<4;tick++) {
            cp.tick(.025);
            restored.advance(.025);
            restored.snapshotParticleRenderInto(frame);
            assertEquals(cp.currentParticles.x[0], frame.x[0], 1e-4);
            assertEquals(cp.currentParticles.y[0], frame.y[0], 1e-4);
            assertEquals(cp.currentParticles.velocityY[0], frame.velocityY[0], 1e-4);
        }
    }

    /** Available stub is deliberately CPU numerics, not evidence of a physical GPU test. */
    static final class RecordingBackend implements ComputeBackend {
        int ordinaryCalls;
        final List<float[]> fluidCalls = new ArrayList<>();
        boolean available = true;
        @Override public BackendType backendType(){return BackendType.GPU;}
        @Override public String name(){return "Recording CPU-delegating available backend";}
        @Override public boolean isAvailable(){return available;}
        @Override public boolean stepCloth(ClothComputeLayout l,float dt,int s,float g){return false;}
        @Override public boolean stepParticles(ParticleComputeLayout l,float dt){ordinaryCalls++;return false;}
        @Override public boolean stepFluid(FluidComputeLayout l,float dt,int s,float h,float rho,float m,float v){
            fluidCalls.add(new float[]{dt,s,h,rho,m,v,l.particleCount});
            return CpuFallbackComputeBackend.INSTANCE.stepFluid(l,dt,s,h,rho,m,v);
        }
        @Override public boolean stepFluid(FluidComputeLayout l,float dt,int s,dev.archetype.vfx.core.SphFluidSpec spec){
            fluidCalls.add(new float[]{dt,s,(float)spec.smoothingRadius(),(float)spec.restDensity(),(float)spec.particleMass(),(float)spec.viscosity(),l.particleCount});
            return CpuFallbackComputeBackend.INSTANCE.stepFluid(l,dt,s,spec);
        }
    }

    @Test
    void testAvailableBackendKeepsOpposedOrdinaryEmittersIndependent() throws Exception {
        var doc=createBaseDefinition(); duplicateComponent(doc,"positive","negative");
        for(int i=0;i<2;i++) {
            var motion=doc.getAsJsonArray("components").get(i).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("motion");
            motion.add("velocity",JsonParser.parseString("[0,0,0]"));
            motion.add("acceleration",JsonParser.parseString(i==0?"[10,0,0]":"[-10,0,0]"));
        }
        var backend=new RecordingBackend(); ComputeRegistry.register(backend);
        var instance=createInstance(doc); instance.tick(.1);
        assertEquals(.05,instance.currentParticles.x[0],1e-6);
        assertEquals(-.05,instance.currentParticles.x[1],1e-6);
        assertEquals(0,backend.ordinaryCalls);
        assertTrue(backend.fluidCalls.isEmpty());
        assertFalse(instance.core().isComputeForceIntegrationActive());
    }

    @Test
    void testEmitterFieldsAndDragRemainIndependentWithAvailableOrUnavailableBackend() throws Exception {
        var doc=createBaseDefinition(); duplicateComponent(doc,"positive","negative");
        for(int i=0;i<2;i++) {
            var em=doc.getAsJsonArray("components").get(i).getAsJsonObject().getAsJsonObject("emission");
            em.getAsJsonObject("motion").addProperty("drag",i==0?.25:.75);
            em.getAsJsonObject("particle_simulation").add("force_fields",JsonParser.parseString(
                "[{\"type\":\"WIND\",\"axis\":["+(i==0?1:-1)+",0,0],\"position\":[0,0,0],\"radius\":10,\"strength\":5}]"));
        }
        var reference=createInstance(doc); reference.tick(.1);
        for(boolean available:new boolean[]{true,false}) {
            var backend=new RecordingBackend(); backend.available=available; ComputeRegistry.register(backend);
            var instance=createInstance(doc); instance.tick(.1);
            for(int row=0;row<2;row++) {
                assertEquals(reference.currentParticles.x[row],instance.currentParticles.x[row],1e-9);
                assertEquals(reference.currentParticles.velocityX[row],instance.currentParticles.velocityX[row],1e-9);
            }
            assertEquals(0,backend.ordinaryCalls);
        }
        assertNotEquals(reference.currentParticles.velocityX[0],reference.currentParticles.velocityX[1]);
    }

    @Test
    void testFluidBornMidTickMatchesSimulationOfItsActualAge() throws Exception {
        var doc=createBaseDefinition();
        var em=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        em.addProperty("burst_count",0); em.addProperty("rate_per_second",40);
        em.getAsJsonObject("particle_simulation").add("fluid",JsonParser.parseString(FLUID_SPEC));
        var backend=new RecordingBackend(); ComputeRegistry.register(backend);
        var emitted=createInstance(doc); emitted.tick(.05);
        var referenceDoc=doc.deepCopy();
        var re=referenceDoc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        re.addProperty("burst_count",1); re.addProperty("rate_per_second",0);
        var reference=createInstance(referenceDoc); reference.tick(.025);
        int middle=-1;
        for(int i=0;i<emitted.currentParticles.count;i++)if(Math.abs(emitted.currentParticles.age[i]-.025)<1e-7)middle=i;
        assertTrue(middle>=0);
        assertEquals(reference.currentParticles.x[0],emitted.currentParticles.x[middle],1e-6);
        assertEquals(reference.currentParticles.y[0],emitted.currentParticles.y[middle],1e-6);
        assertEquals(reference.currentParticles.velocityY[0],emitted.currentParticles.velocityY[middle],1e-6);
    }

    @Test
    void testFluidAndOrdinaryDeathEventsUseStateAtDeathWithAvailableBackend() throws Exception {
        for(boolean fluid:new boolean[]{false,true}) {
            var doc=createBaseDefinition();
            var sim=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("particle_simulation");
            if(fluid)sim.add("fluid",JsonParser.parseString(FLUID_SPEC));
            var reference=createInstance(doc); reference.tick(.025);
            double x=reference.currentParticles.x[0],y=reference.currentParticles.y[0];
            sim.addProperty("particle_lifetime_seconds",.025);
            var backend=new RecordingBackend(); ComputeRegistry.register(backend);
            var instance=createInstance(doc);var events=instance.core().newParticleEventBuffer();instance.tick(.05);instance.core().drainParticleEventsInto(events);
            int deaths=0;
            for(int i=0;i<events.count;i++)if(events.types[i]==CoreEffectInstance.ParticleEventType.DEATH){
                deaths++;assertEquals(x,events.x[i],1e-5);assertEquals(y,events.y[i],1e-5);
            }
            assertEquals(1,deaths);assertEquals(0,backend.ordinaryCalls);
        }
    }

    @Test
    void testFluidMaxStepAndEmitterSpecsAreIndependent() throws Exception {
        var doc=createBaseDefinition();duplicateComponent(doc,"first","second");
        for(int i=0;i<2;i++) {
            var spec=JsonParser.parseString(FLUID_SPEC).getAsJsonObject();
            spec.addProperty("smoothing_radius",i==0?.35:.7);
            spec.addProperty("particle_mass",i==0?.02:.04);
            spec.addProperty("rest_density",i==0?1000:800);
            spec.addProperty("viscosity",i==0?.1:.3);
            spec.addProperty("max_step_seconds",i==0?.005:.002);
            doc.getAsJsonArray("components").get(i).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("particle_simulation").add("fluid",spec);
        }
        var backend=new RecordingBackend();ComputeRegistry.register(backend);
        var instance=createInstance(doc);instance.tick(.05);
        boolean first=false,second=false;
        for(var call:backend.fluidCalls) {
            boolean a=Math.abs(call[2]-.35)<1e-5;first|=a;second|=!a;
            assertTrue(call[0]/call[1]<=(a?.005:.002)+1e-8,"Every actual substep must respect its emitter maxStep");
            assertEquals(a?1000:800,call[3],1e-6);
            assertEquals(a?.02:.04,call[4],1e-6);
            assertEquals(a?.1:.3,call[5],1e-6);
            assertEquals(1,call[6],"Fluid emitters must not share a neighbor pool");
        }
        assertTrue(first&&second,"Backend must receive both component specs");
        assertNotSame(instance.core().fluidComputeLayout("first"),instance.core().fluidComputeLayout("second"));
        assertEquals(1,instance.core().fluidComputeLayout("first").particleCount);
        assertEquals(1,instance.core().fluidComputeLayout("second").particleCount);
    }

    @Test
    void testFluidTrailAndDistanceEventsObserveSolvedPositions() throws Exception {
        var doc=createBaseDefinition();
        var sim=doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        sim.add("fluid",JsonParser.parseString(FLUID_SPEC));
        var original=JsonParser.parseString(loadResourceText("particle-features/parent.json")).getAsJsonObject();
        var trail=original.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation").getAsJsonObject("trail").deepCopy();
        trail.addProperty("sample_spacing_seconds",.01);
        trail.addProperty("max_points",32);
        sim.add("trail",trail);
        sim.add("sub_emitters",JsonParser.parseString(
                "{\"on_distance_step\":{\"id\":\"distance_probe\",\"distance\":0.1}}"));

        var backend=new RecordingBackend();ComputeRegistry.register(backend);
        var instance=createInstance(doc);instance.tick(.05);
        assertTrue(instance.trails.pointCount>=5,"Fluid trail must sample the solved interval");
        boolean advanced=false;
        for(int i=0;i<instance.trails.pointCount;i++) {
            assertEquals(instance.trails.pointTimes[i]*10,instance.trails.x[i],1e-5,
                    "A trail point must use fluid position at its own sample time");
            advanced|=instance.trails.x[i]>.1;
        }
        assertTrue(advanced,"Trail history must contain motion, not repeated spawn positions");

        // Runtime consumes events to route children; an identical Core exposes
        // those scheduled events before adapter consumption.
        var core=createInstance(doc).core();var events=core.newParticleEventBuffer();
        core.advance(.05);core.drainParticleEventsInto(events);
        int distances=0;
        for(int i=0;i<events.count;i++)if(events.types[i]==CoreEffectInstance.ParticleEventType.DISTANCE_STEP){
            distances++;
            assertTrue(events.x[i]>0,"Distance events must observe solved displacement");
            assertEquals(events.effectTimes[i]*10,events.x[i],1e-5);
        }
        assertTrue(distances>=4,"The particle travels at least 0.4 blocks during this interval");
    }

}
