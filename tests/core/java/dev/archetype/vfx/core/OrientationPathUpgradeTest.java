package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.JsonParser;
import java.nio.file.Files;

class OrientationPathUpgradeTest {
    static String document(String path,String frame,String emission) {
        return """
        {"vdf_version":1,"id":"orientation_probe","paths":[%s],
         "geometries":[{"id":"g","kind":"ANNULUS","plane":"XZ","inner_radius":1,"outer_radius":1.1}],
         "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
         "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","path":"p",%s
           "rotation":[0.7,1.4,2.1],"emission":%s,"drivers":[]}],
         "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
        """.formatted(path,frame,emission);
    }
    static final String EMISSION="{\"burst_count\":1,\"element_lifetime_seconds\":2}";
    static final String LOCAL="{\"id\":\"p\",\"kind\":\"LINEAR\",\"space\":\"LOCAL\",\"start\":[0,0,0],\"end\":[0,0,0]}";
    static final CoreEffectInstance.SpaceResolver AIM=(space,p,a,t)->space==Model.Space.WORLD?a.add(p):
            a.add(new Model.Vec3(p.x(),(p.y()+p.z())/Math.sqrt(2),(-p.y()+p.z())/Math.sqrt(2)));
    @Test void worldFrameLocksCoreParticleEmitterAfterEulerAndLocalPosition() {
        String emission="""
        {"burst_count":1,"element_lifetime_seconds":2,
         "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[0,3,0],"acceleration":[0,0,0]},
         "particle_simulation":{"capacity":4,"simulation_space":"WORLD"}}
        """;
        var d=VdfLoader.load(document(LOCAL,"\"orientation_frame\":{\"space\":\"WORLD\",\"plane_normal\":[0,1,0]},",emission));
        var instance=CoreEffectInstance.start(d,Model.Vec3.ZERO,AIM);
        instance.advance(.1);var particles=new CoreEffectInstance.ParticleFrameBuffer(4);instance.snapshotParticlesInto(particles);
        assertEquals(1,particles.count);assertEquals(0,particles.velocityX[0],1e-9);
        assertEquals(3,particles.velocityY[0],1e-9);assertEquals(0,particles.velocityZ[0],1e-9);
    }
    @Test void planeConstraintRetainsFullTurnsForEveryMeshNormalAxis() {
        for(String axis:new String[]{"X","Y","Z"})for(int step=0;step<=64;step++) {
            int index=switch(axis){case "X"->0;case "Y"->1;default->2;};
            var frame=new Model.OrientationFrame(Model.Space.WORLD,Model.Vec3.UP,axis);
            double[] m={1,0,0,0,1,0,0,0,1};double angle=step*Math.PI/16;
            OrientationMath.constrainPlane(m,0,frame);
            OrientationMath.rotateEuler(m,0,index==0?angle:0,index==1?angle:0,index==2?angle:0);
            OrientationMath.constrainPlane(m,0,frame);
            assertEquals(0,m[index*3],1e-9);assertEquals(1,m[index*3+1],1e-9);assertEquals(0,m[index*3+2],1e-9);
            for(int col=0;col<3;col++)assertEquals(1,m[col*3]*m[col*3]+m[col*3+1]*m[col*3+1]+m[col*3+2]*m[col*3+2],1e-9);
        }
    }
    @Test void surfaceNormalAnnulusEmitterUsesTheSameNormalMappingAsItsMesh() {
        String emission="""
        {"burst_count":1,"element_lifetime_seconds":2,
         "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[0,3,0],"acceleration":[0,0,0]},
         "particle_simulation":{"capacity":4,"simulation_space":"WORLD"}}
        """;
        var root=JsonParser.parseString(document(LOCAL,"\"orientation_frame\":{\"space\":\"WORLD\"},",emission)).getAsJsonObject();
        var c=root.getAsJsonArray("components").get(0).getAsJsonObject();
        c.addProperty("orientation","SURFACE_NORMAL");c.add("rotation",JsonParser.parseString("[0,0,0]"));
        var instance=CoreEffectInstance.start(VdfLoader.load(root.toString()),Model.Vec3.ZERO,AIM);
        instance.advance(.1);var particles=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(particles);
        assertEquals(1,particles.count);assertEquals(0,particles.velocityX[0],1e-9);
        assertEquals(3,particles.velocityY[0],1e-9);assertEquals(0,particles.velocityZ[0],1e-9);
    }
    @Test void verticalPlaneSpinRetainsQuarterHalfAndFullTurns() {
        var frame=new Model.OrientationFrame(Model.Space.WORLD,new Model.Vec3(1,0,0),"Y");
        double[] reference={1,0,0,0,1,0,0,0,1};
        OrientationMath.constrainPlane(reference,0,frame);
        for(int turn=0;turn<=8;turn++) {
            double[] m={1,0,0,0,1,0,0,0,1};double angle=turn*Math.PI/2;
            OrientationMath.constrainPlane(m,0,frame);
            OrientationMath.rotateEuler(m,0,0,angle,0);
            OrientationMath.constrainPlane(m,0,frame);
            assertEquals(1,m[3],1e-9);assertEquals(0,m[4],1e-9);assertEquals(0,m[5],1e-9);
            assertEquals(Math.cos(angle),m[6]*reference[6]+m[7]*reference[7]+m[8]*reference[8],1e-9);
            assertEquals(Math.sin(angle),m[6]*reference[0]+m[7]*reference[1]+m[8]*reference[2],1e-9);
        }
    }
    @Test void parentOffsetUsesOrientationSpaceIndependentlyOfPositionSpace() {
        var root=JsonParser.parseString(document(LOCAL.replace("LOCAL","WORLD"),"\"orientation_frame\":{\"space\":\"LOCAL\"},",EMISSION)).getAsJsonObject();
        var parent=root.getAsJsonArray("components").get(0).getAsJsonObject();
        parent.addProperty("id","parent");parent.add("rotation",JsonParser.parseString("[0,0,0]"));
        var child=parent.deepCopy();child.addProperty("id","c");child.addProperty("parent","parent");
        child.addProperty("offset_space","PARENT");child.add("offset",JsonParser.parseString("[0,0,1]"));
        root.getAsJsonArray("components").add(child);
        root.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("components",JsonParser.parseString("[\"parent\",\"c\"]"));
        var instance=CoreEffectInstance.start(VdfLoader.load(root.toString()),Model.Vec3.ZERO,AIM);
        instance.advance(.1);var f=new CoreEffectInstance.FrameBuffer(2);instance.snapshotInto(f);
        int childIndex=f.ids[0].equals("c")?0:1;
        assertEquals(0,f.x[childIndex],1e-9);
        assertEquals(1/Math.sqrt(2),f.y[childIndex],1e-9);
        assertEquals(1/Math.sqrt(2),f.z[childIndex],1e-9);
    }
    @Test void surfaceNormalHasExplicitWorldSpaceAndLegacyRemainsAvailable() {
        var root=JsonParser.parseString(document(LOCAL,"\"orientation_frame\":{\"space\":\"WORLD\"},",EMISSION)).getAsJsonObject();
        root.getAsJsonArray("components").get(0).getAsJsonObject().addProperty("orientation","SURFACE_NORMAL");
        var instance=CoreEffectInstance.start(VdfLoader.load(root.toString()),Model.Vec3.ZERO,AIM);
        instance.advance(.1);var f=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(f);
        assertEquals(0,f.forwardX[0],1e-9);assertEquals(1,f.forwardY[0],1e-9);assertEquals(0,f.forwardZ[0],1e-9);
        assertEquals(Model.Space.WORLD,instance.orientationSpace(instance.definition().components().get("c")));
        assertNull(VdfLoader.load(document(LOCAL,"",EMISSION)).components().get("c").orientationFrame());
    }
    @Test void invalidNormalAndUnknownFrameFieldsAreRejected() {
        for(String frame:new String[]{"{\"plane_normal\":[0,0,0]}","{\"normal_axis\":\"W\"}","{\"space\":\"CAMERA\"}","{\"typo\":1}"})
            assertThrows(CoreException.class,()->VdfLoader.load(document(LOCAL,"\"orientation_frame\":"+frame+",",EMISSION)));
    }
    @Test void worldOnlyFactoriesRequireResolverForLocalOrientationEvenWithWorldPosition() {
        var d=VdfLoader.load(document(LOCAL.replace("LOCAL","WORLD"),"\"orientation_frame\":{\"space\":\"LOCAL\"},",EMISSION));
        assertThrows(CoreException.class,()->CoreEffectInstance.start(d));
        assertThrows(CoreException.class,()->CoreEffectInstance.start(d,Model.Vec3.ZERO,java.util.Map.of()));
        assertThrows(CoreException.class,()->CoreEffectInstance.create(d));
        assertThrows(CoreException.class,()->CoreEffectInstance.create(d,Model.Vec3.ZERO,java.util.Map.of()));
    }
    @Test void orientationFramesRequireV15WhileRandomPathsLowerForExistingAdapters() throws Exception {
        var d=VdfLoader.load(document(LOCAL,"\"orientation_frame\":{\"space\":\"WORLD\"},",EMISSION));
        assertEquals(15,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        var capabilities=Files.readString(java.nio.file.Path.of("targets/vdf-runrender-0.5.capabilities.json"));
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(capabilities.replaceAll("\"irVersion\": \\d+","\"irVersion\": 14"))).stream().anyMatch(e->e.feature().equals("ir:v15")));
    }
    private static Model.Path random(String kind,int seed,String extra) {
        return VdfLoader.load(document("{\"id\":\"p\",\"kind\":\""+kind+"\",\"space\":\"WORLD\",\"start\":[0,2,0],\"end\":[8,2,0],\"amplitude\":[1,1,1],\"plane\":\"XZ\",\"segments\":16,\"seed\":"+seed+extra+"}","",EMISSION)).paths().get("p");
    }
    @Test void bothRandomPathsAreSeededBoundedPlanarAndHitEndpoints() {
        for(String kind:new String[]{"NOISE_PATH","RANDOM_WALK"}) {
            var a=random(kind,7,"");var b=random(kind,7,"");var c=random(kind,8,"");
            assertEquals(a.segments(),b.segments());assertNotEquals(a.segments(),c.segments());
            assertEquals(new Model.Vec3(0,2,0),a.evaluate(0));assertEquals(new Model.Vec3(8,2,0),a.evaluate(1));
            for(int i=0;i<=1024;i++) {
                double t=i/1024.0;var point=a.evaluate(t);
                assertEquals(2,point.y(),1e-9);assertTrue(Math.abs(point.x()-8*t)<=1+1e-9);assertTrue(Math.abs(point.z())<=1+1e-9);
            }
            for(int i=1;i<16;i++) {
                double[] left=new double[3],right=new double[3];a.tangentInto(i/16.0-1e-8,left);a.tangentInto(i/16.0+1e-8,right);
                assertArrayEquals(left,right,1e-5);
            }
        }
    }
    @Test void randomAuthoringRejectsInvalidBoundsPlaneAndStep() {
        assertThrows(CoreException.class,()->random("NOISE_PATH",7,",\"segments\":65"));
        assertThrows(CoreException.class,()->random("RANDOM_WALK",7,",\"step_size\":-1"));
        assertThrows(CoreException.class,()->random("NOISE_PATH",7,",\"plane\":\"YZ\""));
    }
}
