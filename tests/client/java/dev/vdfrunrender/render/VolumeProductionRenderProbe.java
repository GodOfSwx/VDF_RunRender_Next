package dev.vdfrunrender.render;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11C;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Real-client acceptance probe for VOLUME_FIELD.
 *
 * <p>VOLUME_FIELD is admitted by default since the capability manifest change, and no probe covered
 * it: the only checks were an admission unit test and five assets nobody had rendered. This probe
 * closes that gap the same way the distortion probe does - it draws a controlled scene, renders the
 * real pipeline through the real manager, and compares screenshots.
 *
 * <p>The oracle is deliberately different from distortion's. Distortion must not touch the
 * foreground at all, because the wave sits behind it. A volume field is an emitting body: it is
 * expected to change pixels, and the useful questions are whether it changed <b>enough</b> pixels to
 * be visible, whether it stayed inside its own footprint, and whether it survived several depths
 * without the transparent slice stack collapsing into a flat blob.
 *
 * <p>No payload injection, no custom shader, no global capability flip, no performance claim.
 */
@EventBusSubscriber(modid="vdfrunrender", value=Dist.CLIENT)
public final class VolumeProductionRenderProbe {
    private static Path OUT;
    private static final Map<String,Object> REPORT=new LinkedHashMap<>(), CASE_REPORTS=new LinkedHashMap<>();
    private static BasicRenderBackend backend;
    private static int frame, nextCase, originalWidth, originalHeight;
    private static boolean finished;
    private static boolean originalPause;
    private VolumeProductionRenderProbe() {}

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void render(RenderLevelStageEvent event) {
        if (!Boolean.getBoolean("vdfrunrender.volumeProbe") || finished
                || event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null || mc.getOverlay()!=null || frame++<40) return;
        try {
            if (backend==null) initialize(mc);
            String name=VolumeProbeFixtures.CASES.get(nextCase);
            CASE_REPORTS.put(name, captureCase(event,name));
            if (++nextCase==VolumeProbeFixtures.CASES.size()) finish();
        } catch (Throwable failure) { fail(failure); }
    }

    private static void initialize(Minecraft mc) throws Exception {
        OUT=outputDirectory(Path.of("../runtime/build/reports/volume-probe"),
                System.getProperty("vdfrunrender.volumeProbe.output"));
        originalPause=mc.options.pauseOnLostFocus; mc.options.pauseOnLostFocus=false;
        originalWidth=mc.getWindow().getWidth(); originalHeight=mc.getWindow().getHeight();
        backend=new BasicRenderBackend();
        backend.quality().setEnabled(true); backend.quality().budgets(131072,131072);
        backend.profiler().setEnabled(true);
        REPORT.put("schemaVersion",1); REPORT.put("runId",UUID.randomUUID().toString());
        REPORT.put("renderPipeline","vanilla"); REPORT.put("stage","AFTER_LEVEL");
        REPORT.put("gpuRenderer",GL11C.glGetString(GL11C.GL_RENDERER));
        REPORT.put("volumeAdmitted",VdfDefinitionRegistry.capabilities().geometryKinds().contains("VOLUME_FIELD"));
        require(VdfDefinitionRegistry.capabilities().geometryKinds().contains("VOLUME_FIELD"),
                "VOLUME_FIELD must be admitted before this probe can mean anything");
        REPORT.put("visualAcceptance","PENDING_REVIEW"); REPORT.put("cases",CASE_REPORTS);
        System.out.println("[VolumeProductionRenderProbe] Output: "+OUT.toAbsolutePath().normalize());
        REPORT.put("limitations",List.of(
                "Controlled depth-writing backdrop; volumes behind opaque terrain are not covered",
                "A screenshot pair proves pixels changed, not that the field looks correct in motion",
                "No performance, shader-pack or volumetric-shadow claim"));
    }

    static Path outputDirectory(Path parent,String configured) throws Exception {
        if(configured!=null) { var path=Path.of(configured); Files.createDirectories(path); return path; }
        Files.createDirectories(parent);
        return Files.createTempDirectory(parent,"manual-");
    }

    private static Map<String,Object> captureCase(RenderLevelStageEvent event,String name) throws Exception {
        var mc=Minecraft.getInstance(); var target=mc.getMainRenderTarget();
        var manager=new VdfRuntimeManager(8,8192);
        Vec3 camera=event.getCamera().getPosition();
        Vector3f right=new Vector3f(1,0,0).rotate(event.getCamera().rotation());
        Vector3f up=new Vector3f(0,1,0).rotate(event.getCamera().rotation());
        Vector3f forward=new Vector3f(0,0,-1).rotate(event.getCamera().rotation());
        var outer=DistortionGlState.saveState();
        boolean oldCull=GL11C.glIsEnabled(GL11C.GL_CULL_FACE);
        double oldClearDepth=GL11C.glGetDouble(GL11C.GL_DEPTH_CLEAR_VALUE);
        float oldFogStart=RenderSystem.getShaderFogStart(),oldFogEnd=RenderSystem.getShaderFogEnd();
        var modelView=RenderSystem.getModelViewStack(); modelView.pushMatrix();
        RenderSystem.backupProjectionMatrix();
        try {
            modelView.identity(); RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(event.getProjectionMatrix(),VertexSorting.DISTANCE_TO_ORIGIN);
            target.bindWrite(true); RenderSystem.disableCull();
            RenderSystem.setShaderFogStart(1_000_000); RenderSystem.setShaderFogEnd(2_000_000);
            drawBackdrop(event.getModelViewMatrix(),right,up,forward);
            int[] before;
            try (var image=Screenshot.takeScreenshot(target)) {
                image.writeToFile(OUT.resolve("volume_"+name+"_before.png")); before=image.getPixelsRGBA();
            }
            var assets=VolumeProbeFixtures.assets(name);
            double spacing=VolumeProbeFixtures.spacing(name);
            for (int i=0;i<assets.size();i++) {
                var definition=VolumeProbeFixtures.definition(assets.get(i));
                VdfDefinitionRegistry.validate(definition);
                double depth=10+i*spacing;
                Vec3 origin=camera.add(forward.x*depth,forward.y*depth,forward.z*depth);
                var effect=manager.playDefinition(definition,origin,new Vec3(forward.x,forward.y,forward.z),
                        Map.of(),VolumeProbeFixtures.SEED+i);
                for (int tick=0;tick<10;tick++) effect.tick(.05);
            }
            require(manager.activeCount()==assets.size(),"Manager admission count mismatch");
            // Localize the leak: depth-test state at four points around the render call.
            var probeAfterBackdrop=depthEnabled();
            var probeAfterSpawn=depthEnabled();
            var beforeState=DistortionGlState.saveState();
            var probeBeforeRender=depthEnabled();

            var beforeProjection=new Matrix4f(RenderSystem.getProjectionMatrix());
            var beforeModelView=new Matrix4f(RenderSystem.getModelViewMatrix());
            var beforeStackTop=new Matrix4f(RenderSystem.getModelViewStack());
            backend.render(manager.active(),event.getCamera(),1,mc.renderBuffers().bufferSource(),
                    event.getModelViewMatrix(),event.getFrustum(),event.getProjectionMatrix(),target.height);
            var probeAfterRender=depthEnabled();

            var afterState=DistortionGlState.saveState();
            var differences=stateDifferences(beforeState,afterState);
            if(!beforeProjection.equals(RenderSystem.getProjectionMatrix()))differences.add("projection matrix");
            if(!beforeModelView.equals(RenderSystem.getModelViewMatrix()))differences.add("applied model-view matrix");
            if(!beforeStackTop.equals(RenderSystem.getModelViewStack()))differences.add("model-view stack top");
            int error=GL11C.glGetError();
            int[] after;
            try (var image=Screenshot.takeScreenshot(target)) {
                image.writeToFile(OUT.resolve("volume_"+name+"_after.png")); after=image.getPixelsRGBA();
            }
            var pixels=VolumeProbeImages.compare(before,after);
            var pipeline=backend.volumePipelineForTest();
            String diagTrace="glPass="+pipeline.hasGlPass()+", diag="+pipeline.lastDiagnostic()
                    +", visibleRows="+pipeline.visibleRowCount()+", omit="+pipeline.omittedRowCount();
            String dominant=VolumeProbeImages.dominantChannel(after);
            String expected=VolumeProbeFixtures.expectedDominantChannel(name);
            var result=new LinkedHashMap<String,Object>();
            result.put("admitted",true);
            result.put("assets",List.copyOf(assets));
            result.put("changedPixels",pixels.changedPixels());
            result.put("backdropPixels",pixels.backdropPixels());
            result.put("backdropChangedPixels",pixels.backdropChangedPixels());
            result.put("brightPixels",pixels.brightPixels()); // recorded, not asserted - see VolumeProbeImages
            result.put("emittedPixels",pixels.emittedPixels());
            result.put("depthAfterBackdrop",probeAfterBackdrop); result.put("depthAfterSpawn",probeAfterSpawn);
            result.put("depthBeforeRender",probeBeforeRender); result.put("depthAfterRender",probeAfterRender);
            result.put("stateRestored",differences.isEmpty());
            result.put("stateDifferences",differences); result.put("glError",error);
            result.put("profilerFrameFailed",backend.profiler().snapshot().frame().failed());
            result.put("issuedVertices",pipeline.lastIssuedVertices());
            result.put("visibleRows",pipeline.visibleRowCount());
            result.put("omittedRows",pipeline.omittedRowCount());
            result.put("actualDensityEvaluations",pipeline.actualDensityEvaluations());
            result.put("plannedDensityEvaluations",pipeline.plannedDensityEvaluations());
            result.put("diagnostic",pipeline.lastDiagnostic());
            result.put("hasGlPass",pipeline.hasGlPass());
            result.put("width",target.width); result.put("height",target.height);
            result.put("camera",List.of(camera.x,camera.y,camera.z));
            result.put("seed",VolumeProbeFixtures.SEED);

            // Geometry actually reached GL, and state was restored. These are hard requirements.
            require(pipeline.lastIssuedVertices()>0,name+": volume pipeline issued no vertices");
            require(pipeline.hasGlPass(),name+": volume produced no GL pass");
            require(differences.isEmpty(),name+": GL state leaked "+differences
                    +" depthTrace[afterBackdrop="+probeAfterBackdrop+", afterSpawn="+probeAfterSpawn
                    +", beforeRender="+probeBeforeRender+", afterRender="+probeAfterRender
                    +"] "+diagTrace);
            require(error==0,name+": GL error "+error);
            // The field must be visible as a coloured body. Brightness is deliberately not required:
            // absorption:0.9 makes the composite darker than the backdrop while the hue is correct.
            require(pixels.changedPixels()>200,name+": only "+pixels.changedPixels()+" pixels changed");
            require(pixels.emittedPixels()>200,name+": only "+pixels.emittedPixels()
                    +" pixels took on the field hue; the field may not be rendering its colour");
            if (expected != null) {
                require(dominant.equals(expected),name+": emitted pixels are "+dominant
                        +"-dominant but the assets author "+expected);
            }
            return result;
        } finally {
            manager.stopAll(); modelView.popMatrix(); RenderSystem.applyModelViewMatrix();
            RenderSystem.restoreProjectionMatrix();
            GL11C.glClearDepth(oldClearDepth); RenderSystem.setShaderFogStart(oldFogStart);
            RenderSystem.setShaderFogEnd(oldFogEnd);
            DistortionGlState.restoreState(outer); if(oldCull)RenderSystem.enableCull();else RenderSystem.disableCull();
        }
    }

    /**
     * A neutral checker backdrop with no saturated colour of its own.
     *
     * <p>Volume fields emit, so the oracle needs a dark, unsaturated background to see emission
     * against. Nothing in the scene may be blue or cyan, which is what the shipped volume assets
     * use; that keeps "emitted" measurable from the screenshot alone.
     */
    private static void drawBackdrop(Matrix4f view,Vector3f right,Vector3f up,Vector3f forward) {
        RenderSystem.disableScissor(); RenderSystem.enableDepthTest(); RenderSystem.depthMask(true);
        RenderSystem.depthFunc(GL11C.GL_ALWAYS); RenderSystem.disableBlend();
        RenderSystem.colorMask(true,true,true,true);
        RenderSystem.setShaderColor(1,1,1,1); RenderSystem.setShader(GameRenderer::getPositionColorShader);
        GL11C.glClearDepth(1); GL11C.glClear(GL11C.GL_DEPTH_BUFFER_BIT);
        var buffer=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
        quad(buffer,view,right,up,forward,-100,-100,100,100,24,20,20,20);
        for(int x=-16;x<16;x++)for(int y=-12;y<12;y++) {
            int color=((x+y)&1)==0?52:28;
            quad(buffer,view,right,up,forward,x,y,x+1,y+1,24,color,color,color);
        }
        BufferUploader.drawWithShader(buffer.buildOrThrow());
        RenderSystem.depthFunc(GL11C.GL_LEQUAL);
    }

    private static void quad(BufferBuilder buffer,Matrix4f view,Vector3f r,Vector3f u,Vector3f f,
                             double x0,double y0,double x1,double y1,double z,int red,int green,int blue) {
        vertex(buffer,view,r,u,f,x0,y0,z,red,green,blue); vertex(buffer,view,r,u,f,x1,y0,z,red,green,blue);
        vertex(buffer,view,r,u,f,x1,y1,z,red,green,blue); vertex(buffer,view,r,u,f,x0,y1,z,red,green,blue);
    }
    private static void vertex(BufferBuilder b,Matrix4f view,Vector3f r,Vector3f u,Vector3f f,
                               double x,double y,double z,int red,int green,int blue) {
        b.addVertex(view,(float)(r.x*x+u.x*y+f.x*z),(float)(r.y*x+u.y*y+f.y*z),(float)(r.z*x+u.z*y+f.z*z))
                .setColor(red,green,blue,255);
    }

    private static List<String> stateDifferences(DistortionGlState.SavedRenderState a,DistortionGlState.SavedRenderState b) {
        var diff=new ArrayList<String>();
        if(a.activeTexture!=b.activeTexture || a.activeUnitTextureBinding!=b.activeUnitTextureBinding || a.glTexture0Binding!=b.glTexture0Binding
                || a.logicalShaderTexture0!=b.logicalShaderTexture0)diff.add("textures");
        if(a.glProgram!=b.glProgram || a.logicalShader!=b.logicalShader)diff.add("shader");
        if(a.vao!=b.vao || a.arrayBuffer!=b.arrayBuffer)diff.add("vertex bindings");
        if(a.drawFbo!=b.drawFbo || a.readFbo!=b.readFbo || !Arrays.equals(a.viewport,b.viewport))diff.add("framebuffer/viewport");
        if(!Arrays.equals(a.colorMask,b.colorMask) || !Arrays.equals(a.clearColor,b.clearColor) || !Arrays.equals(a.shaderColor,b.shaderColor))diff.add("colors");
        if(a.depthTest!=b.depthTest || a.depthMask!=b.depthMask || a.depthFunc!=b.depthFunc)
            diff.add("depth[test " + a.depthTest + "->" + b.depthTest + ", mask " + a.depthMask + "->"
                    + b.depthMask + ", func " + a.depthFunc + "->" + b.depthFunc + "]");
        if(a.blend!=b.blend || a.srcRgb!=b.srcRgb || a.dstRgb!=b.dstRgb || a.srcAlpha!=b.srcAlpha || a.dstAlpha!=b.dstAlpha)diff.add("blend");
        if(a.scissorTest!=b.scissorTest || !Arrays.equals(a.scissorBox,b.scissorBox))diff.add("scissor");
        return diff;
    }

    /** Raw GL query, bypassing any Blaze3D state cache. */
    private static boolean depthEnabled() { return GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST); }

    private static void require(boolean condition,String message) { if(!condition)throw new IllegalStateException(message); }
    private static void fail(Throwable failure) {
        failure.printStackTrace(); REPORT.put("success",false); REPORT.put("failure",failure.toString());
        if(backend!=null) { try{backend.close();}catch(Throwable cleanup){failure.addSuppressed(cleanup);} }
        finish();
    }
    private static void finish() {
        finished=true;
        REPORT.put("success",!REPORT.containsKey("failure"));
        try { Files.createDirectories(OUT); Files.writeString(OUT.resolve("result.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(REPORT)); }
        catch(Exception failure) { failure.printStackTrace(); }
        var mc=Minecraft.getInstance(); mc.options.pauseOnLostFocus=originalPause;
        mc.execute(mc::stop);
    }
}
