package dev.vdfrunrender.render;

import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.*;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LightningContinuityTest {
    private static String scene()throws Exception {
        return Files.readString(Path.of(System.getProperty("runrender.next.project"))
            .resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/lightning_strike.vdf.json"));
    }
    private static final List<Vec3> DIRECTIONS=List.of(new Vec3(0,0,1),new Vec3(1,0,0),new Vec3(0,0,-1),new Vec3(-1,0,0),new Vec3(1,2,3));
    @Test void allJointsAndBranchRootsMeetThroughEveryPhaseAndPlacementDirection()throws Exception {
        for(var direction:DIRECTIONS) {
            var e=new VdfInstance(VdfLoader.load(scene()),new Vec3(1e9,80,-1e9),direction,Map.of(),499);e.tick(.1);
            for(int phase=1;phase<=4;phase++) {
                String prefix="s"+phase+"_";
                for(String layer:List.of("core","glow")) {
                    for(int segment=0;segment<13;segment++)
                        near(endpoints(e,prefix+String.format("%02d_",segment)+layer)[1],endpoints(e,prefix+String.format("%02d_",segment+1)+layer)[0]);
                    for(int branch=0;branch<3;branch++) {
                        int first=14+branch*4,root=3+branch*3;
                        near(endpoints(e,prefix+String.format("%02d_",root)+layer)[0],endpoints(e,prefix+String.format("%02d_",first)+layer)[0]);
                        for(int segment=first;segment<first+3;segment++)
                            near(endpoints(e,prefix+String.format("%02d_",segment)+layer)[1],endpoints(e,prefix+String.format("%02d_",segment+1)+layer)[0]);
                    }
                }
                if(phase<4)e.tick(1.8);
            }
        }
    }
    @Test void wholeBoltKeepsItsWorldEndpointsAndMatchingCoreAndGlow()throws Exception {
        var origin=new Vec3(1e9,80,-1e9);
        for(var direction:DIRECTIONS) {
            var e=new VdfInstance(VdfLoader.load(scene()),origin,direction,Map.of(),499);e.tick(.1);
            for(int phase=1;phase<=4;phase++) {
                String prefix="s"+phase+"_";
                Vec3 up=new Vec3(e.pose.basis[3],e.pose.basis[4],e.pose.basis[5]);
                near(origin.add(up.scale(5.6)),endpoints(e,prefix+"00_core")[0]);
                near(origin.add(up.scale(-1.55)),endpoints(e,prefix+"13_core")[1]);
                for(int segment=0;segment<26;segment++) {
                    var core=endpoints(e,prefix+String.format("%02d_core",segment));var glow=endpoints(e,prefix+String.format("%02d_glow",segment));
                    near(core[0],glow[0]);near(core[1],glow[1]);
                }
                if(phase<4)e.tick(1.8);
            }
        }
    }
    private static Vec3[] endpoints(VdfInstance e,String id) {
        int row=-1;for(int i=0;i<e.current.count;i++)if(id.equals(e.current.ids[i]))row=i;
        assertTrue(row>=0,"Missing "+id);e.interpolator.sampleInto(row,1,e.sample);
        var s=e.sample;double[] matrix=new double[9];var c=e.definition().components().get(id);
        TransformAssembler.into(s,e.pose.basis,e.core().orientationSpace(c)!=dev.archetype.vfx.core.Model.Space.WORLD,matrix);
        var start=new Vec3(s.x,s.y,s.z);var delta=new Vec3(matrix[6],matrix[7],matrix[8]).scale(s.geomParam1*s.scaleZ);
        // Recover authored centerline endpoints from the 7% overlap used by the soft beam strips.
        return new Vec3[]{start.add(delta.scale(.07/1.14)),start.add(delta.scale(1.07/1.14))};
    }
    private static void near(Vec3 expected,Vec3 actual) {
        assertEquals(expected.x,actual.x,2e-6,"Joint X");assertEquals(expected.y,actual.y,2e-6,"Joint Y");assertEquals(expected.z,actual.z,2e-6,"Joint Z");
    }
}
