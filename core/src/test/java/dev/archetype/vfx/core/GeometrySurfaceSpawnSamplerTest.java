package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import com.google.gson.JsonParser;

import static org.junit.jupiter.api.Assertions.*;

class GeometrySurfaceSpawnSamplerTest {
    private final double[] point = new double[3];
    private static volatile double allocationSink;

    @Test void annulusSamplesUniformAreaAndRespectsItsPlane() {
        var annulus = new Model.AnnulusGeometry(1.0, 3.0, Model.GeometryPlane.XZ);
        double radiusSquared = 0;
        int count = 20_000;
        for (int i = 0; i < count; i++) {
            GeometrySurfaceSpawnSampler.sampleInto(annulus, 1.0, 3.0, 0x1234L, i, point);
            assertEquals(0.0, point[1], 0.0);
            double r2 = point[0] * point[0] + point[2] * point[2];
            assertTrue(r2 >= 1.0 && r2 <= 9.0);
            radiusSquared += r2;
        }
        assertEquals(5.0, radiusSquared / count, 0.06,
                "area-uniform annulus samples have E[r^2] = (inner^2 + outer^2)/2");
    }

    @Test void arcBladeSamplesStayInsideTaperedSweepAndPreserveThicknessOffset() {
        var blade = new Model.ArcBladeGeometry(2.0, 0.8, -40, 130, 48, 6,
                0.2, 0.15, 0.06, Model.GeometryPlane.XY);
        double taperSum = 0;
        for (int i = 0; i < 5_000; i++) {
            GeometrySurfaceSpawnSampler.sampleInto(blade, 2.0, 0.8, 77, i, point);
            assertTrue(point[2] >= 0 && point[2] <= 0.03 + 1e-12);
            double radius = Math.hypot(point[0], point[1]);
            assertTrue(radius >= 1.6 - 1e-12 && radius <= 2.4 + 1e-12);
            double angle = Math.toDegrees(Math.atan2(point[1], point[0]));
            double normalized = (angle + 40.0 + 360.0) % 360.0;
            assertTrue(normalized <= 130.0 + 1e-9, "sample angle must remain within the authored arc");
            double s = normalized / 130.0;
            double taper = s < 0.2 ? smooth(s / 0.2) : s > 0.85 ? smooth((1 - s) / 0.15) : 1;
            taperSum += taper;
        }
        double expectedMeanTaper = (1.0 - 0.2 - 0.15 + (13.0 / 35.0) * (0.2 + 0.15))
                / (1.0 - 0.5 * (0.2 + 0.15));
        assertEquals(expectedMeanTaper, taperSum / 5_000, 0.01,
                "arc angle density should follow the area Jacobian induced by taper");
    }

    @Test void domeAndTorusSamplesLieOnTheirAnalyticCrossSection() {
        var dome = new Model.RingShellGeometry(3.0, 1.0, 1.5,
                Model.RingShellTopology.DOME, false, 48, 16, Model.GeometryPlane.XZ);
        var torus = new Model.RingShellGeometry(3.0, 1.0, 1.5,
                Model.RingShellTopology.TORUS, false, 48, 16, Model.GeometryPlane.YZ);
        for (int i = 0; i < 5_000; i++) {
            GeometrySurfaceSpawnSampler.sampleInto(dome, 3.0, 1.0, 91, i, point);
            double radial = Math.hypot(point[0], point[2]);
            double domeProfile = (radial - 3.0) / 0.5;
            assertEquals(1.0, domeProfile * domeProfile + (point[1] / 1.5) * (point[1] / 1.5), 1e-10);

            GeometrySurfaceSpawnSampler.sampleInto(torus, 3.0, 1.0, 92, i, point);
            radial = Math.hypot(point[1], point[2]);
            double torusProfile = (radial - 3.0) / 0.5;
            assertEquals(1.0, torusProfile * torusProfile + (point[0] / 0.75) * (point[0] / 0.75), 1e-10);
        }
    }

    @Test void samplingIsStableAndRejectsUnsupportedOrInvalidGeometry() {
        var annulus = new Model.AnnulusGeometry(0.5, 2.0, Model.GeometryPlane.YZ);
        double[] first = new double[3], second = new double[3];
        GeometrySurfaceSpawnSampler.sampleInto(annulus, 0.5, 2.0, 123, 456, first);
        GeometrySurfaceSpawnSampler.sampleInto(annulus, 0.5, 2.0, 123, 456, second);
        assertArrayEquals(first, second, 0.0);
        assertThrows(IllegalArgumentException.class,
                () -> GeometrySurfaceSpawnSampler.sampleInto(new Model.BillboardGeometry(1, 1), 0, 1, 0, 0, point));
        assertThrows(CoreException.class,
                () -> GeometrySurfaceSpawnSampler.sampleInto(annulus, 2.0, 1.0, 0, 0, point));
    }

    @Test void analyticPrimitiveSamplersStayOnTheRenderedSurface() {
        var sphere=new Model.SphereGeometry(2,24);
        var cube=new Model.CubeGeometry(2);
        var pyramid=new Model.PyramidGeometry(2,3);
        var cone=new Model.ConeGeometry(2,3,32);
        int baseFaces=0,basePyramid=0;
        for(int i=0;i<20_000;i++) {
            GeometrySurfaceSpawnSampler.sampleInto(sphere,2,0,41,i,point);
            assertEquals(4,point[0]*point[0]+point[1]*point[1]+point[2]*point[2],1e-12);

            GeometrySurfaceSpawnSampler.sampleInto(cube,2,0,42,i,point);
            int fixedAxes=0;
            for(double coordinate:point) {
                assertTrue(Math.abs(coordinate)<=1+1e-12);
                if(Math.abs(Math.abs(coordinate)-1)<1e-12)fixedAxes++;
            }
            assertEquals(1,fixedAxes,"cube samples are on exactly one face");

            GeometrySurfaceSpawnSampler.sampleInto(pyramid,2,3,43,i,point);
            if(Math.abs(point[1]+1.5)<1e-12) {
                basePyramid++;
                assertTrue(Math.abs(point[0])<=1&&Math.abs(point[2])<=1);
            } else {
                double fraction=(1.5-point[1])/3.0;
                assertEquals(fraction,Math.max(Math.abs(point[0]),Math.abs(point[2])),1e-12);
            }

            GeometrySurfaceSpawnSampler.sampleInto(cone,2,3,44,i,point);
            double radial=Math.hypot(point[0],point[2]);
            if(Math.abs(point[1]+1.5)<1e-12) {
                baseFaces++;
                assertTrue(radial<=2+1e-12);
            } else assertEquals((1.5-point[1])/3.0*2.0,radial,1e-12);
        }
        assertEquals(2.0/(2.0+2.0*Math.hypot(1,3)),(double)basePyramid/20_000,0.015);
        assertEquals(2.0/(2.0+Math.hypot(2,3)),(double)baseFaces/20_000,0.015);
    }

    @Test void steadyStateSamplingAllocatesNoHeapBytes() {
        var annulus = new Model.AnnulusGeometry(0.2, 1.0, Model.GeometryPlane.XZ);
        var blade = new Model.ArcBladeGeometry(1.4, 0.3, -60, 120, 32, 2, 0.2, 0.2, 0.02, Model.GeometryPlane.XY);
        var shell = new Model.RingShellGeometry(2.0, 0.5, 0.6,
                Model.RingShellTopology.TORUS, false, 32, 12, Model.GeometryPlane.XZ);
        var sphere=new Model.SphereGeometry(1,16);var cube=new Model.CubeGeometry(1);
        var pyramid=new Model.PyramidGeometry(1,2);var cone=new Model.ConeGeometry(1,2,16);
        for (int i = 0; i < 10_000; i++) sampleAll(annulus, blade, shell, sphere,cube,pyramid,cone,i);
        var bean = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId();
        long before = bean.getThreadAllocatedBytes(thread);
        for (int i = 0; i < 10_000; i++) sampleAll(annulus, blade, shell,sphere,cube,pyramid,cone,i);
        long allocated = bean.getThreadAllocatedBytes(thread) - before;
        assertEquals(0, allocated);
        assertTrue(Double.isFinite(allocationSink));
    }

    private void sampleAll(Model.GeometrySpec annulus, Model.GeometrySpec blade, Model.GeometrySpec shell,
                           Model.GeometrySpec sphere,Model.GeometrySpec cube,Model.GeometrySpec pyramid,
                           Model.GeometrySpec cone,int index) {
        GeometrySurfaceSpawnSampler.sampleInto(annulus, 0.2, 1.0, 31, index, point);
        allocationSink += point[0];
        GeometrySurfaceSpawnSampler.sampleInto(blade, 1.4, 0.3, 32, index, point);
        allocationSink += point[1];
        GeometrySurfaceSpawnSampler.sampleInto(shell, 2.0, 0.5, 33, index, point);
        allocationSink += point[2];
        GeometrySurfaceSpawnSampler.sampleInto(sphere,1,0,34,index,point);allocationSink+=point[0];
        GeometrySurfaceSpawnSampler.sampleInto(cube,1,0,35,index,point);allocationSink+=point[1];
        GeometrySurfaceSpawnSampler.sampleInto(pyramid,1,2,36,index,point);allocationSink+=point[2];
        GeometrySurfaceSpawnSampler.sampleInto(cone,1,2,37,index,point);allocationSink+=point[0];
    }

    private static double smooth(double value) { return value * value * (3 - 2 * value); }

    @Test void loaderBindsGeometrySurfaceSpawnToSupportedEmitterGeometry() {
        String valid = """
            {"vdf_version":1,"id":"test:surface_spawn",
             "paths":[],
             "geometries":[{"id":"ring","kind":"ANNULUS","inner_radius":0.5,"outer_radius":1,"plane":"XZ"}],
             "materials":[{"id":"glow","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"ring","geometry":"ring","material":"glow","role":"CORE","drivers":[],
               "emission":{"burst_count":8,"rate_per_second":0,"element_lifetime_seconds":1,
                 "motion":{"spawn_shape":"GEOMETRY_SURFACE","velocity":[0,0,0],"acceleration":[0,0,0]},
                 "particle_simulation":{"capacity":16,"particle_lifetime_seconds":1,"simulation_space":"WORLD"}}}],
             "composition":{"initial_phase":"active","phases":[{"id":"active","components":["ring"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;
        var definition = VdfLoader.load(valid);
        assertEquals(Model.SpawnShape.GEOMETRY_SURFACE,
                definition.components().get("ring").emission().motion().spawnShape());
        assertEquals(44, JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
        var oldTarget = CoreCompiler.loadCapabilities("""
            {"target":"old","nativePathKinds":["LINEAR"],"spaces":["LOCAL"],"geometryKinds":["ANNULUS"],
             "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":43,"particleMotion":true}
            """);
        assertTrue(CoreCompiler.analyze(definition, oldTarget).stream().anyMatch(issue -> issue.feature().equals("ir:v44")));

        var instance = CoreEffectInstance.start(definition);
        var particles = instance.newParticleFrameBuffer();
        instance.snapshotParticlesInto(particles);
        assertEquals(8, particles.count);
        for (int i = 0; i < particles.count; i++) {
            double r2 = particles.x[i] * particles.x[i] + particles.z[i] * particles.z[i];
            assertTrue(r2 >= 0.25 - 1e-12 && r2 <= 1.0 + 1e-12);
            assertEquals(0, particles.y[i], 0);
        }

        String unsupported = valid.replace("ANNULUS", "BILLBOARD").replace(",\"inner_radius\":0.5,\"outer_radius\":1,\"plane\":\"XZ\"", ",\"width\":1,\"height\":1");
        CoreException error = assertThrows(CoreException.class, () -> VdfLoader.load(unsupported));
        assertEquals("CORE_GEOMETRY_SPAWN", error.code());
    }

    @Test void loaderAcceptsAllAnalyticPrimitiveSurfacesAndBindsAnimatedDimensions() {
        String prefix="""
            {"vdf_version":1,"id":"test:primitive_surface_spawn",
             "parameters":{"radius":{"default":1,"min":0.1,"max":4},"height":{"default":2,"min":0.1,"max":8}},
             "paths":[],"geometries":[
        """;
        String[] geometryJson={
                "{\"id\":\"g\",\"kind\":\"SPHERE\",\"radius\":{\"parameter\":\"radius\"},\"facets\":16}",
                "{\"id\":\"g\",\"kind\":\"CUBE\",\"size\":{\"parameter\":\"radius\"}}",
                "{\"id\":\"g\",\"kind\":\"PYRAMID\",\"base_size\":{\"parameter\":\"radius\"},\"height\":{\"parameter\":\"height\"}}",
                "{\"id\":\"g\",\"kind\":\"CONE\",\"radius\":{\"parameter\":\"radius\"},\"height\":{\"parameter\":\"height\"},\"facets\":16}"
        };
        for(String geometry:geometryJson) {
            String source=prefix+geometry+"],\"materials\":[{\"id\":\"m\",\"color\":[1,1,1,1],\"blend\":\"ADDITIVE\",\"lighting\":\"FULLBRIGHT\"}],"+
                    "\"components\":[{\"id\":\"c\",\"geometry\":\"g\",\"material\":\"m\",\"role\":\"CORE\",\"drivers\":[],"+
                    "\"emission\":{\"burst_count\":1,\"rate_per_second\":0,\"element_lifetime_seconds\":1,\"motion\":{\"spawn_shape\":\"GEOMETRY_SURFACE\"},"+
                    "\"particle_simulation\":{\"capacity\":2,\"particle_lifetime_seconds\":1}}}],"+
                    "\"composition\":{\"initial_phase\":\"p\",\"phases\":[{\"id\":\"p\",\"components\":[\"c\"],\"completion\":{\"kind\":\"ALL_COMPONENTS\"}}],\"transitions\":[]}}";
            var definition=VdfLoader.load(source);
            var instance=CoreEffectInstance.start(definition,java.util.Map.of("radius",2.0,"height",4.0));
            var particles=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(particles);
            assertEquals(1,particles.count,geometry);
            double x=particles.x[0],y=particles.y[0],z=particles.z[0];
            if(geometry.contains("SPHERE"))assertEquals(4,x*x+y*y+z*z,1e-10);
            else if(geometry.contains("CUBE"))assertEquals(1,Math.max(Math.abs(x),Math.max(Math.abs(y),Math.abs(z))),1e-10);
            else if(Math.abs(y+2)<1e-10)assertTrue(Math.abs(x)<=1&&Math.abs(z)<=1,geometry);
            else {
                double fraction=(2-y)/4;
                if(geometry.contains("PYRAMID"))assertEquals(fraction,Math.max(Math.abs(x),Math.abs(z)),1e-10);
                else assertEquals(2*fraction,Math.hypot(x,z),1e-10);
            }
        }
    }
}
