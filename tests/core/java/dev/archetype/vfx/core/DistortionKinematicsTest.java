package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

final class DistortionKinematicsTest {
    private static final String JSON="""
        {"vdf_version":1,"id":"test:physical","parameters":{"life":{"default":1,"min":0.1,"max":4}},
         "paths":[{"id":"p","kind":"LINEAR","space":"LOCAL","start":[0,2,0],"end":[0,2,40]}],
         "geometries":[{"id":"g","kind":"CUBE","size":1}],
         "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
         "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","path":"p","orientation":"PATH_TANGENT",
         "activation_seconds":0,"drivers":[],"emission":{"burst_count":1,"rate_per_second":0,
         "element_lifetime_seconds":{"parameter":"life"},"motion":{"spawn_shape":"POINT","dimensions":[0,0,0],
         "velocity":[1,2,3],"acceleration":[2,0,-1]}}}],
         "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
        """;
    @Test void velocityUsesEvaluatedLifetimeAndResolvedPathWithoutMapCopy() {
        var core=CoreEffectInstance.start(VdfLoader.load(JSON),Model.Vec3.ZERO,(space,point,anchor,time)->anchor.add(point),Map.of("life",.5));core.advance(.125);
        assertSame(core.resolvedComponentPath("c"),core.resolvedPath("p"));assertNull(core.resolvedPath("missing"));
        assertEquals(.5,core.componentLifetimeSeconds("c"));assertEquals(.375,core.secondsUntilNextBoundary(),1e-12);
        assertThrows(IllegalArgumentException.class,()->core.componentLifetimeSeconds("missing"));
        double[] out=new double[3];
        DistortionKinematics.velocityInto(core.definition().components().get("c"),core.resolvedPath("p"),.25,.125,
                1,0,0,core.componentLifetimeSeconds("c"),new double[]{1,0,0,0,1,0,0,0,1},new double[3],out);
        assertArrayEquals(new double[]{80,0,0},out,1e-12);
    }
    @Test void motionVelocityAndAccelerationUseTheSameWorldBasis() {
        var component=VdfLoader.load(JSON).components().get("c");double[] out=new double[3];
        DistortionKinematics.velocityInto(component,null,0,.5,0,0,1,1,
                new double[]{0,0,-1,0,1,0,1,0,0},new double[3],out);
        assertArrayEquals(new double[]{2.5,2,-2},out,1e-12);
    }
    @Test void collapsedCenterlineInvalidatesPriorSolverPoseAndCanRecover() {
        var spec=new DistortionSolverSpec.Rift("p",8,new Model.Vec3(0,1,0),.7,.2,.8,1.2,6,40,2,60);
        var mesh=new ProceduralDistortionMesh(spec);double[] basis={1,0,0,0,1,0,0,0,1};
        var path=VdfLoader.load(JSON).paths().get("p");mesh.update(path,.4,0,0,0,basis,0,0,0);
        assertTrue(mesh.solverPoseValid());assertTrue(mesh.indexCount()>0);
        var collapsed=VdfLoader.load(JSON.replace("\"end\":[0,2,40]","\"end\":[0,2,0]")).paths().get("p");
        mesh.update(collapsed,.4,0,0,0,basis,0,0,0);assertFalse(mesh.solverPoseValid());assertEquals(0,mesh.indexCount());
        mesh.update(path,.4,0,0,0,basis,0,0,0);assertTrue(mesh.solverPoseValid());assertTrue(mesh.indexCount()>0);
    }
}
