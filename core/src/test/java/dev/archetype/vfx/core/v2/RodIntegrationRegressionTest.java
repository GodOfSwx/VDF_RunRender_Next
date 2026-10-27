package dev.archetype.vfx.core.v2;

import com.google.gson.JsonParser;
import dev.archetype.vfx.core.RodSpec;
import dev.archetype.vfx.core.XpbdRodSolver;
import dev.archetype.vfx.core.v2.render.DynamicTubeRenderBuffer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RodIntegrationRegressionTest {
    private static RodSpec spec(String extra) {
        return RodSpec.parse(JsonParser.parseString("{\"v2\":true,\"nodes\":4,\"length\":4,\"acceleration\":[0,0,0],\"damping\":0"+extra+"}"));
    }
    private static V2RodInstance create(RodSpec spec) {
        var r=new V2RodInstance(16,16,spec.radialSegments());r.initFromSpec(spec);return r;
    }
    @Test void restDirectionMatchesNativeCenterlineInEveryOctant() {
        for(String direction:new String[]{"[0,-1,0]","[0,1,0]","[1,0,0]","[-1,0,0]","[0,0,1]","[0,0,-1]","[1,2,3]","[-1,-2,-3]"}) {
            var spec=spec(",\"direction\":"+direction);var r=create(spec).rod;
            assertEquals(spec.direction().x()*4,r.posX[3],1e-12);
            assertEquals(spec.direction().y()*4,r.posY[3],1e-12);
            assertEquals(spec.direction().z()*4,r.posZ[3],1e-12);
        }
    }
    @Test void branchingBudgetsRejectBeforeMutatingExistingTopology() {
        assertThrows(RuntimeException.class,()->spec(",\"branch_depth\":8,\"branch_factor\":8"));
        assertThrows(RuntimeException.class,()->spec(",\"branch_depth\":8,\"branch_factor\":2"));
        var max=create(spec(",\"branch_depth\":7,\"branch_factor\":2,\"radial_segments\":32"));
        assertEquals(256,max.rod.nodeCount);assertEquals(255,max.rod.segmentCount);
        assertThrows(RuntimeException.class,()->max.initTree(8,8,1,1,.05,true));
        assertEquals(256,max.rod.nodeCount);
        assertThrows(IllegalArgumentException.class,()->new DynamicTubeRenderBuffer(Integer.MAX_VALUE,32));
        assertThrows(IllegalArgumentException.class,()->new DynamicTubeRenderBuffer(2,Integer.MAX_VALUE));
    }
    @Test void unsupportedV2TorsionIsRejectedButLegacyTorsionStillRuns() {
        for(String option:new String[]{"\"twist_compliance\":0.01","\"rest_twist\":0","\"angular_inertia\":1","\"torque\":1","\"cosserat\":{}"})
            assertThrows(RuntimeException.class,()->spec(","+option));
        var legacy=RodSpec.parse(JsonParser.parseString("{\"nodes\":4,\"acceleration\":[0,0,0],\"torque\":10,\"twist_compliance\":1000}"));
        var solver=new XpbdRodSolver(legacy);solver.setAnchor(0,0,0);solver.step(.1);
        assertTrue(solver.twist[2]>0,"Legacy torsion must remain functional");
        assertThrows(IllegalArgumentException.class,()->create(legacy));
    }
    @Test void forceFieldsMoveRodAndTemporalNoiseReplaysAfterRestore() {
        var windy=create(spec(",\"pin\":false,\"force_fields\":[{\"type\":\"WIND\",\"axis\":[1,0,0],\"strength\":100,\"radius\":64}]"));
        var calm=create(spec(",\"pin\":false"));
        for(int tick=0;tick<20;tick++){windy.step(.05);calm.step(.05);}
        assertTrue(windy.rod.posX[0]-calm.rod.posX[0]>1,"Wind must move the unpinned centerline");
        var noisy=create(spec(",\"pin\":false,\"force_fields\":[{\"type\":\"TURBULENCE\",\"strength\":2,\"radius\":64,\"temporal_speed\":1}]"));
        noisy.rod.setForceFieldOrigin(1,2,3);noisy.step(.05);var cp=noisy.saveSnapshot();
        for(int t=0;t<8;t++)noisy.step(.05);var expected=noisy.saveSnapshot();
        noisy.rod.setForceFieldOrigin(4,5,6);noisy.restoreSnapshot(cp);
        for(int t=0;t<8;t++)noisy.step(.05);var actual=noisy.saveSnapshot();
        assertArrayEquals(expected.posX,actual.posX,0);assertArrayEquals(expected.posY,actual.posY,0);assertArrayEquals(expected.posZ,actual.posZ,0);
        assertArrayEquals(expected.velX,actual.velX,0);assertEquals(expected.simulationTime,actual.simulationTime,0);
    }
}
