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
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11C;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Opt-in Phase 4 preparation. Executes the real manager/backend at AFTER_LEVEL, with the
 * event's camera, projection and main framebuffer. A controlled opaque checker plane and
 * foreground column make pixel differences meaningful, rather than sampling arbitrary terrain.
 * No payload injection, custom shader, global capability flip, benchmark or UI interaction claim.
 */
@EventBusSubscriber(modid="vdfrunrender", value=Dist.CLIENT)
public final class DistortionProductionRenderProbe {
    private static Path OUT;
    private static final Map<String,Object> REPORT=new LinkedHashMap<>(), CASE_REPORTS=new LinkedHashMap<>();
    private static BasicRenderBackend backend;
    private static int frame, nextCase, resizeWait, originalWidth, originalHeight, originalTargetWidth, originalTargetHeight;
    private static boolean finished, awaitingGui, resizeRequested, resizeObserved, resetReleased;
    private static boolean originalPause;
    private DistortionProductionRenderProbe() {}

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void render(RenderLevelStageEvent event) {
        if (!Boolean.getBoolean("vdfrunrender.distortionProbe") || finished || awaitingGui
                || event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null || mc.getOverlay()!=null || frame++<40) return;
        try {
            if (backend==null) initialize(mc);
            String name=DistortionProbeFixtures.CASES.get(nextCase);
            if (name.equals("resize")) {
                if (!resizeRequested) {
                    resizeRequested=true;
                    GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), originalWidth==960?1120:960, originalHeight==640?720:640);
                    return;
                }
                if (mc.getMainRenderTarget().width==originalTargetWidth && mc.getMainRenderTarget().height==originalTargetHeight) {
                    require(++resizeWait<180, "Window framebuffer did not resize within 180 rendered frames");
                    return;
                }
                resizeObserved=true;
            }
            if (name.equals("reset")) {
                require(backend.distortionPipeline().snapshotTarget()!=null,"Reset requires a live snapshot from previous cases");
                backend.resetWorld();
                resetReleased=backend.distortionPipeline().snapshotTarget()==null;
                require(resetReleased,"World reset retained snapshot target");
            }
            CASE_REPORTS.put(name, captureCase(event,name));
            if (++nextCase==DistortionProbeFixtures.CASES.size()) awaitingGui=true;
        } catch (Throwable failure) { fail(failure); }
    }

    private static void initialize(Minecraft mc) throws Exception {
        OUT=outputDirectory(Path.of("../runtime/build/reports/distortion-probe"),
                System.getProperty("vdfrunrender.distortionProbe.output"));
        originalPause=mc.options.pauseOnLostFocus; mc.options.pauseOnLostFocus=false;
        originalWidth=mc.getWindow().getWidth(); originalHeight=mc.getWindow().getHeight();
        originalTargetWidth=mc.getMainRenderTarget().width; originalTargetHeight=mc.getMainRenderTarget().height;
        backend=new BasicRenderBackend();
        backend.quality().setEnabled(true); backend.quality().budgets(131072,131072);
        backend.profiler().setEnabled(true);
        REPORT.put("schemaVersion",1); REPORT.put("runId",UUID.randomUUID().toString());
        REPORT.put("renderPipeline","vanilla"); REPORT.put("stage","AFTER_LEVEL");
        REPORT.put("gpuRenderer",GL11C.glGetString(GL11C.GL_RENDERER));
        REPORT.put("productionCapabilityEnabled",VdfDefinitionRegistry.capabilities().distortionVectorBuffer());
        require(VdfDefinitionRegistry.capabilities().distortionVectorBuffer(),"Production distortion capability must be enabled");
        REPORT.put("visualAcceptance","PENDING_REVIEW"); REPORT.put("cases",CASE_REPORTS);
        System.out.println("[DistortionProductionRenderProbe] Output: "+OUT.toAbsolutePath().normalize());
        REPORT.put("limitations",java.util.List.of("Controlled depth-writing scene; translucent objects without depth writes are not covered",
                "GUI sentinel checks draw continuity, not browser controls or gizmo interactions", "No performance or shader-pack compatibility claim"));
    }

    /** Manual IDE runs get their own directory too; never replace previous captures. */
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
            // Projection/model-view ownership is explicit; vertices get the event view exactly once.
            modelView.identity(); RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(event.getProjectionMatrix(),VertexSorting.DISTANCE_TO_ORIGIN);
            target.bindWrite(true); RenderSystem.disableCull();
            RenderSystem.setShaderFogStart(1_000_000); RenderSystem.setShaderFogEnd(2_000_000);
            drawScene(event.getModelViewMatrix(),right,up,forward);
            int[] before;
            try (var image=Screenshot.takeScreenshot(target)) {
                image.writeToFile(OUT.resolve("distortion_"+name+"_before.png")); before=image.getPixelsRGBA();
            }
            var kinds=DistortionProbeFixtures.kinds(name);
            for (int i=0;i<kinds.size();i++) {
                String kind=kinds.get(i);
                var definition=DistortionProbeFixtures.definition(kind);
                VdfDefinitionRegistry.validate(definition);
                double depth=12+i*1.5;
                // Keep the 4-unit Mach shell strictly behind the foreground at depth 8.
                if (kind.equals("mach")) depth=Math.max(depth,12.5);
                Vec3 origin=camera.add(forward.x*depth,forward.y*depth,forward.z*depth);
                var effect=manager.playDefinition(definition,origin,new Vec3(forward.x,forward.y,forward.z),Map.of(),DistortionProbeFixtures.SEED+i);
                for (int tick=0;tick<10;tick++) effect.tick(.05);
            }
            require(manager.activeCount()==kinds.size(),"Manager admission count mismatch");
            var beforeState=DistortionGlState.saveState();
            var beforeProjection=new Matrix4f(RenderSystem.getProjectionMatrix());
            var beforeModelView=new Matrix4f(RenderSystem.getModelViewMatrix());
            var beforeStackTop=new Matrix4f(RenderSystem.getModelViewStack());
            backend.render(manager.active(),event.getCamera(),1,mc.renderBuffers().bufferSource(),event.getModelViewMatrix(),
                    event.getFrustum(),event.getProjectionMatrix(),target.height);
            var afterState=DistortionGlState.saveState();
            var differences=stateDifferences(beforeState,afterState);
            if(!beforeProjection.equals(RenderSystem.getProjectionMatrix()))differences.add("projection matrix");
            if(!beforeModelView.equals(RenderSystem.getModelViewMatrix()))differences.add("applied model-view matrix");
            if(!beforeStackTop.equals(RenderSystem.getModelViewStack()))differences.add("model-view stack top");
            int error=GL11C.glGetError();
            int[] after;
            try (var image=Screenshot.takeScreenshot(target)) {
                image.writeToFile(OUT.resolve("distortion_"+name+"_after.png")); after=image.getPixelsRGBA();
            }
            var pixels=DistortionProbeImages.compare(before,after,target.width);
            var pass=backend.distortionPipeline(); var quality=backend.quality().stats();
            var snapshot=pass.snapshotTarget();
            require(snapshot!=null && snapshot.width==target.width && snapshot.height==target.height,
                    name+": owned snapshot did not follow main framebuffer dimensions");
            var result=new LinkedHashMap<String,Object>();
            result.put("admitted",true); result.put("wavesDrawn",pass.lastPassWaves()); result.put("captureCount",pass.lastPassCaptures());
            result.put("preparedVertices",pass.totalFrameVertices()); result.put("reservedVertices",quality.reservedVertices());
            result.put("submittedVertices",pass.lastPassSubmittedVertices()); result.put("changedPixels",pixels.changedPixels());
            result.put("foregroundPixels",pixels.foregroundPixels()); result.put("foregroundChangedPixels",pixels.foregroundChangedPixels());
            result.put("leakedForegroundPixels",pixels.leakedForegroundPixels());
            result.put("interiorChangedPixels",pixels.interiorChangedPixels());
            result.put("boundaryChangedPixels",pixels.boundaryChangedPixels()); result.put("stateRestored",differences.isEmpty());
            result.put("stateDifferences",differences); result.put("glError",error);
            result.put("profilerFrameFailed",backend.profiler().snapshot().frame().failed());
            result.put("width",target.width); result.put("height",target.height);
            result.put("snapshotWidth",snapshot.width); result.put("snapshotHeight",snapshot.height);
            result.put("camera",java.util.List.of(camera.x,camera.y,camera.z)); result.put("seed",DistortionProbeFixtures.SEED);
            result.put("ageSeconds",.5); result.put("fraction",1);
            // Do not certify appearance from report fields: Python independently compares PNG pairs.
            require(pass.lastPassWaves()==kinds.size(),name+": not every fixture reached GL draw");
            require(pass.lastPassSubmittedVertices()>0 && pass.lastPassSubmittedVertices()==quality.reservedVertices(),name+": reserved/submitted mismatch");
            require(pass.lastPassCaptures()==1 && differences.isEmpty() && error==0,name+": GL pass/state failure "+differences);
            // The wave sits behind the foreground, so solid interior must not move at all. The
            // silhouette may shift by a pixel because distortion displaces the rendered image; that
            // is bounded rather than free, so a wave smearing across the edge still fails.
            require(pixels.changedPixels()>0 && pixels.foregroundPixels()>0
                    && pixels.leakedForegroundPixels()==0,name+": pixel oracle failed: "+pixels);
            require(pixels.interiorChangedPixels()==0,
                    name+": the wave changed "+pixels.interiorChangedPixels()+" interior foreground pixels: "+pixels);
            require(pixels.boundaryChangedPixels()<=16,
                    name+": the wave moved "+pixels.boundaryChangedPixels()+" silhouette pixels, beyond a shift: "+pixels);
            return result;
        } finally {
            manager.stopAll(); modelView.popMatrix(); RenderSystem.applyModelViewMatrix(); RenderSystem.restoreProjectionMatrix();
            GL11C.glClearDepth(oldClearDepth); RenderSystem.setShaderFogStart(oldFogStart); RenderSystem.setShaderFogEnd(oldFogEnd);
            DistortionGlState.restoreState(outer); if(oldCull)RenderSystem.enableCull();else RenderSystem.disableCull();
        }
    }

    private static void drawScene(Matrix4f view,Vector3f right,Vector3f up,Vector3f forward) {
        RenderSystem.disableScissor(); RenderSystem.enableDepthTest(); RenderSystem.depthMask(true);
        RenderSystem.depthFunc(GL11C.GL_ALWAYS); RenderSystem.disableBlend(); RenderSystem.colorMask(true,true,true,true);
        RenderSystem.setShaderColor(1,1,1,1); RenderSystem.setShader(GameRenderer::getPositionColorShader);
        GL11C.glClearDepth(1); GL11C.glClear(GL11C.GL_DEPTH_BUFFER_BIT);
        var buffer=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
        quad(buffer,view,right,up,forward,-100,-100,100,100,24,45,45,45);
        for(int x=-16;x<16;x++)for(int y=-12;y<12;y++) {
            int color=((x+y)&1)==0?235:45;
            quad(buffer,view,right,up,forward,x,y,x+1,y+1,24,color,color,color);
        }
        // Foreground crosses the wave footprint and is the only saturated red in the scene.
        quad(buffer,view,right,up,forward,.6,-5,1.2,5,8,255,0,0);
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
        b.addVertex(view,(float)(r.x*x+u.x*y+f.x*z),(float)(r.y*x+u.y*y+f.y*z),(float)(r.z*x+u.z*y+f.z*z)).setColor(red,green,blue,255);
    }

    private static java.util.List<String> stateDifferences(DistortionGlState.SavedRenderState a,DistortionGlState.SavedRenderState b) {
        var diff=new ArrayList<String>();
        if(a.activeTexture!=b.activeTexture || a.activeUnitTextureBinding!=b.activeUnitTextureBinding || a.glTexture0Binding!=b.glTexture0Binding
                || a.logicalShaderTexture0!=b.logicalShaderTexture0)diff.add("textures");
        if(a.glProgram!=b.glProgram || a.logicalShader!=b.logicalShader)diff.add("shader");
        if(a.vao!=b.vao || a.arrayBuffer!=b.arrayBuffer)diff.add("vertex bindings");
        if(a.drawFbo!=b.drawFbo || a.readFbo!=b.readFbo || !Arrays.equals(a.viewport,b.viewport))diff.add("framebuffer/viewport");
        if(!Arrays.equals(a.colorMask,b.colorMask) || !Arrays.equals(a.clearColor,b.clearColor) || !Arrays.equals(a.shaderColor,b.shaderColor))diff.add("colors");
        if(a.depthTest!=b.depthTest || a.depthMask!=b.depthMask || a.depthFunc!=b.depthFunc)diff.add("depth");
        if(a.blend!=b.blend || a.srcRgb!=b.srcRgb || a.dstRgb!=b.dstRgb || a.srcAlpha!=b.srcAlpha || a.dstAlpha!=b.dstAlpha)diff.add("blend");
        if(a.scissorTest!=b.scissorTest || !Arrays.equals(a.scissorBox,b.scissorBox))diff.add("scissor");
        return diff;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void gui(RenderGuiEvent.Post event) {
        if(!Boolean.getBoolean("vdfrunrender.distortionProbe") || !awaitingGui || finished)return;
        var mc=Minecraft.getInstance();
        try {
            var graphics=event.getGuiGraphics(); graphics.pose().pushPose();
            try {
                float scale=(float)(1/mc.getWindow().getGuiScale()); graphics.pose().scale(scale,scale,1);
                graphics.fill(8,8,22,22,0xff0000ff); graphics.fill(13,13,19,19,0xffffffff); graphics.flush();
            } finally { graphics.pose().popPose(); }
            boolean sentinel;
            try(var image=Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                image.writeToFile(OUT.resolve("distortion_gui_after.png"));
                int blue=image.getPixelRGBA(10,10),white=image.getPixelRGBA(15,15);
                sentinel=DistortionProbeImages.blue(blue)>=220 && DistortionProbeImages.red(blue)<=30 && DistortionProbeImages.green(blue)<=30
                        && DistortionProbeImages.red(white)>=220 && DistortionProbeImages.green(white)>=220 && DistortionProbeImages.blue(white)>=220;
            }
            require(sentinel,"GUI draw sentinel failed after production distortion pass");
            backend.close();
            var lifecycle=new LinkedHashMap<String,Object>();
            lifecycle.put("resizeObserved",resizeObserved); lifecycle.put("resetReleasedSnapshot",resetReleased);
            lifecycle.put("guiSentinelDrawn",sentinel); lifecycle.put("shutdownCleanup",backend.distortionPipeline().snapshotTarget()==null);
            REPORT.put("lifecycle",lifecycle); REPORT.put("success",true); finish();
        } catch(Throwable failure) { fail(failure); }
    }

    private static void require(boolean condition,String message) { if(!condition)throw new IllegalStateException(message); }
    private static void fail(Throwable failure) {
        failure.printStackTrace(); REPORT.put("success",false); REPORT.put("failure",failure.toString());
        if(backend!=null) { try{backend.close();}catch(Throwable cleanup){failure.addSuppressed(cleanup);} }
        finish();
    }
    private static void finish() {
        finished=true;
        try { Files.createDirectories(OUT); Files.writeString(OUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(REPORT)); }
        catch(Exception failure) { failure.printStackTrace(); }
        var mc=Minecraft.getInstance(); mc.options.pauseOnLostFocus=originalPause;
        mc.execute(mc::stop);
    }
}
