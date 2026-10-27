package dev.vdfrunrender.render;
import dev.archetype.vfx.core.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class ParticleFeatureRenderTest {
    private static VdfInstance effect()throws Exception{var path=Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/test/resources/particle-features/parent.json");var e=new VdfInstance(VdfLoader.load(Files.readString(path)),new Vec3(0,1,-4),new Vec3(0,0,1),Map.of(),499);for(int i=0;i<9;i++)e.tick(.05);e.prepareRender(1);return e;}
    @Test void cullingBoundsIncludeDetachedParticleTailAfterNoHeadsRemain()throws Exception{
        var e=effect();assertEquals(0,e.currentParticles.count);assertTrue(e.trails.pointCount>0);var b=new RenderBounds();b.sample(e,1);assertFalse(b.empty);var trail=e.particleFeatures.trail(0,1);
        for(int i=0;i<trail.count;i++){assertTrue(trail.x[i]>=b.minX&&trail.x[i]<=b.maxX);assertTrue(trail.y[i]>=b.minY&&trail.y[i]<=b.maxY);assertTrue(trail.z[i]>=b.minZ&&trail.z[i]<=b.maxZ);}
    }
    @Test void trailReservationUsesActualStripTopologyAndWireMultiplier()throws Exception{
        var e=effect();var q=new RenderQuality();q.prepare(List.of(e),Vec3.ZERO,1,null,0,1);var trail=e.particleFeatures.trail(0,1);assertTrue(q.particleTrail(e,0));assertEquals((trail.count-1)*4,q.stats().reservedVertices());
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.WIREFRAME);try{q.prepare(List.of(e),Vec3.ZERO,1,null,0,1);assertEquals((trail.count-1)*8,q.stats().reservedVertices());}finally{VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);}
    }
}
