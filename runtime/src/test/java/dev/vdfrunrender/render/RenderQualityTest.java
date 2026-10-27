package dev.vdfrunrender.render;

import dev.vdfrunrender.runtime.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RenderQualityTest {
    private static VdfInstance effect(String name,Vec3 at)throws Exception{
        var path=Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json");
        var e=new VdfInstance(FlightDocuments.load(Files.readString(path)),at,new Vec3(0,0,1),Map.of(),499);for(int i=0;i<25;i++)e.tick(.05);e.prepareRender(.5F);if(e.pointBeam!=null)PointBeam.sample(e,.5F,e.pointBeam);return e;
    }
    private static Set<Long> kept(RenderQuality q,VdfInstance e){var set=new HashSet<Long>();for(int i=0;i<e.currentParticles.count;i++)if(q.particle(e,i))set.add(e.currentParticles.spawnIndices[i]);return set;}
    @Test void hysteresisKeepsNearShapesFullAndStopsBoundaryThrashing(){
        assertEquals(0,RenderQuality.tier(3,1,100));assertEquals(1,RenderQuality.tier(-1,120,1000));
        assertEquals(0,RenderQuality.tier(0,175,1000));assertEquals(1,RenderQuality.tier(0,150,1000));assertEquals(1,RenderQuality.tier(1,190,1000));assertEquals(0,RenderQuality.tier(1,210,1000));
        assertEquals(40,RenderQuality.facets(40,0));assertEquals(20,RenderQuality.facets(40,2));assertEquals(3,RenderQuality.facets(3,3));
    }
    @Test void budgetIsHardAndFailedReservationsDoNotConsumeIt(){
        var q=new RenderQuality();q.budgets(5000,4096);assertTrue(q.reserve(4000,true));assertFalse(q.reserve(100,true));assertTrue(q.reserve(1000,false));assertFalse(q.reserve(1,false));assertEquals(5000,q.stats().reservedVertices());assertEquals(4000,q.stats().reservedTransparent());
        assertThrows(IllegalArgumentException.class,()->q.budgets(4096,5000));
    }
    @Test void farLodReducesMeshesAndParticlesWithoutChangingCore()throws Exception{
        var e=effect("orb_energy",Vec3.ZERO);var q=new RenderQuality();String checkpoint=e.core().exportCheckpointJson();
        q.prepare(List.of(e),new Vec3(0,0,8),.5F,null,0,1);long near=q.stats().reservedVertices();int close=q.facets(e,0,40);
        q.reset();q.prepare(List.of(e),new Vec3(0,0,110),.5F,null,0,1);assertTrue(q.stats().reservedVertices()<near);assertTrue(q.facets(e,0,40)<close);assertEquals(checkpoint,e.core().exportCheckpointJson());
        assertTrue(q.stats().reservedVertices()<=q.stats().maxVertices());assertTrue(q.stats().reservedTransparent()<=q.stats().maxTransparent());
    }
    @Test void stableIdentitySelectionDoesNotDependOnFrameRateOrBufferRowOrder()throws Exception{
        var e=effect("force_499",Vec3.ZERO);var q=new RenderQuality();q.prepare(List.of(e),new Vec3(0,0,110),.5F,null,0,1);var selected=kept(q,e);assertFalse(selected.isEmpty());assertTrue(selected.size()<e.currentParticles.count);
        for(int i=0;i<60;i++){q.prepare(List.of(e),new Vec3(0,0,110),.5F,null,0,1);assertEquals(selected,kept(q,e));}
        for(var field:e.currentParticles.getClass().getFields())if(field.getType().isArray()){
            Object array=field.get(e.currentParticles);for(int i=0,j=e.currentParticles.count-1;i<j;i++,j--){Object swap=java.lang.reflect.Array.get(array,i);java.lang.reflect.Array.set(array,i,java.lang.reflect.Array.get(array,j));java.lang.reflect.Array.set(array,j,swap);}
        }
        q.prepare(List.of(e),new Vec3(0,0,110),.5F,null,0,1);assertEquals(selected,kept(q,e));
        assertNotEquals(RenderQuality.identityHash("p",1,1,499),RenderQuality.identityHash("p",1,2,499));
    }
    @Test void primaryGeometryReservesBeforeDecorativeParticlesUnderPressure()throws Exception{
        var e=effect("orb_energy",Vec3.ZERO);var q=new RenderQuality();q.budgets(4096,4096);q.prepare(List.of(e),new Vec3(0,0,4),.5F,null,0,1);
        boolean shape=false;for(int i=0;i<e.current.count;i++)if(q.component(e,i))shape=true;assertTrue(shape);assertTrue(q.stats().reducedMeshes()>0);assertTrue(q.stats().reservedVertices()<=4096);assertTrue(q.stats().reservedTransparent()<=4096);
    }
    @Test void fullModeRetainsOriginalGeometryAndAllParticles()throws Exception{
        var e=effect("force_499",Vec3.ZERO);var q=new RenderQuality();q.setEnabled(false);q.prepare(List.of(e),new Vec3(0,0,110),.5F,null,0,.5F);
        for(int i=0;i<e.currentParticles.count;i++)assertTrue(q.particle(e,i));assertEquals(40,q.facets(e,0,40));assertEquals(0,q.stats().reservedVertices());
    }
    @Test void screenSizeCanProtectALargeDistantObjectAndViewsStayIndependent()throws Exception{
        var e=effect("orb_core",Vec3.ZERO);var a=new RenderQuality();var b=new RenderQuality();var camera=new Vec3(0,0,40);
        a.prepare(List.of(e),camera,.5F,new Matrix4f().setPerspective((float)Math.toRadians(5),1,.05F,1000),2160,1);
        b.prepare(List.of(e),camera,.5F,new Matrix4f().setPerspective((float)Math.toRadians(110),1,.05F,1000),240,1);
        assertTrue(a.facets(e,0,40)>b.facets(e,0,40));
    }
    @Test void lateParticleBirthIsNotReservedAndEmptyScenesReleaseFrameStats()throws Exception{
        var e=effect("texture_smoke",Vec3.ZERO);var q=new RenderQuality();q.prepare(List.of(e),new Vec3(0,0,4),0,null,0,1);var c=e.currentParticles;
        for(int row=0;row<c.count;row++)if(c.effectTime-c.age[row]>e.previousParticles.effectTime+1e-12)assertFalse(q.particle(e,row));
        q.prepare(List.of(),Vec3.ZERO,1,null,0,1);assertEquals(0,q.stats().reservedVertices());assertEquals(0,q.stats().lodScenes());
    }
    @Test void budgetPressureKeepsTheSameParticleIdentitiesAfterRowReordering()throws Exception{
        var first=effect("force_499",Vec3.ZERO);var e=effect("force_499",Vec3.ZERO);var q=new RenderQuality();q.budgets(4096,4096);
        q.prepare(List.of(first,e),new Vec3(0,0,8),.5F,null,0,1);var selected=kept(q,e);assertTrue(q.stats().droppedParticles()>0);assertFalse(selected.isEmpty());
        for(var field:e.currentParticles.getClass().getFields())if(field.getType().isArray()){
            Object array=field.get(e.currentParticles);for(int i=0,j=e.currentParticles.count-1;i<j;i++,j--){Object swap=java.lang.reflect.Array.get(array,i);java.lang.reflect.Array.set(array,i,java.lang.reflect.Array.get(array,j));java.lang.reflect.Array.set(array,j,swap);}
        }
        q.prepare(List.of(first,e),new Vec3(0,0,8),.5F,null,0,1);assertEquals(selected,kept(q,e));assertTrue(q.stats().reservedVertices()<=4096);
    }
    @Test void hullLodCacheKeepsProfileAndPivotExtents(){
        var hull=new dev.archetype.vfx.core.Model.DirectionalHullGeometry(5,2,24,List.of(new dev.archetype.vfx.core.Model.ScalarKey(0,.2),new dev.archetype.vfx.core.Model.ScalarKey(.5,1),new dev.archetype.vfx.core.Model.ScalarKey(1,.4)),dev.archetype.vfx.core.Model.GeometryPivot.CENTER);
        var low=BasicMeshes.directionalHull(hull,8);assertSame(low,BasicMeshes.directionalHull(hull,8));assertTrue(low.length<BasicMeshes.directionalHull(hull).length);
        float min=1,max=-1;for(int i=2;i<low.length;i+=3){min=Math.min(min,low[i]);max=Math.max(max,low[i]);}assertEquals(-.5F,min);assertEquals(.5F,max);
    }
    @Test void testAerodynamicIndependentLayerBudgeting()throws Exception{
        var baseJson=FlightDocuments.resolve("{\"vdf_version\":1,\"id\":\"test:aero_quality\",\"runrender\":{\"template\":\"vdfrunrender:projectile_blue\",\"motion\":{\"kind\":\"LINEAR\",\"range\":100,\"speed\":200}}}");
        var doc=com.google.gson.JsonParser.parseString(baseJson).getAsJsonObject();
        doc.getAsJsonObject("metadata").addProperty("procedural_profile","runrender:aerodynamics");
        var def=dev.archetype.vfx.core.VdfLoader.load(doc.toString());
        var e=new VdfInstance(def,Vec3.ZERO,new Vec3(0,0,1),Map.of(),42L);
        e.tick(0.05);

        assertNotNull(e.aerodynamicMailbox);
        var q=new RenderQuality();
        q.budgets(4096,4096);
        q.prepare(List.of(e),new Vec3(0,0,-5),1.0f,null,0,1.0f);

        assertTrue(q.aerodynamicShock(e),"Shock layer fits within 4096 budget");
        assertTrue(q.aerodynamicSheath(e),"Sheath layer fits within 4096 budget");
        assertTrue(q.wake(e),"Aerodynamic effect admitted under 4096 budget");
    }
}
