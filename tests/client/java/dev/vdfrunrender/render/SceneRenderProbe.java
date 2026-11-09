package dev.vdfrunrender.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.client.*;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Private GPU capture utility shared by opt-in probes; not packaged in the runtime. */
final class SceneRenderProbe {
    private static final BasicRenderBackend BACKEND=new BasicRenderBackend();
    static RenderQuality quality(){return BACKEND.quality();}
    static GpuFrameTimer gpuTimer(){return BACKEND.gpuTimer();}
    private static List<VdfInstance> many;
    static int renderMany(List<VdfInstance> effects,String filename,Vec3 position,Vec3 target,float fraction,Path output)throws Exception{
        many=effects;try{return renderVisible(effects.getFirst(),filename,position,target,fraction,output,true);}finally{many=null;}
    }
    static dev.vdfrunrender.diagnostics.VfxProfiler profiler(){return BACKEND.profiler();}
    private static boolean selectVisibility;
    static RenderVisibility visibility(){return BACKEND.visibility();}
    static int renderVisible(VdfInstance effect,String filename,Vec3 position,Vec3 target,float fraction,Path output,boolean enabled)throws Exception{
        BACKEND.visibility().setEnabled(enabled);selectVisibility=true;
        try{return render(effect,filename,position,target,fraction,output);}finally{selectVisibility=false;}
    }
    static int render(String json,String filename,Vec3 position,Vec3 targetPoint,double age,Path output)throws Exception {
        return render(json,filename,position,targetPoint,age,output,new Vec3(0,0,1));
    }
    static int render(String json,String filename,Vec3 position,Vec3 targetPoint,double age,Path output,Vec3 direction)throws Exception {
        var effect=new VdfInstance(dev.vdfrunrender.runtime.FlightDocuments.load(json),Vec3.ZERO,direction,Map.of(),499);
        int wholeTicks=(int)Math.floor(age/.05+1e-9);
        for(int tick=0;tick<wholeTicks;tick++)effect.tick(.05);
        double remainder=age-wholeTicks*.05;float fraction=1;
        if(remainder>1e-9){effect.tick(.05);fraction=(float)(remainder/.05);}
        return render(effect,filename,position,targetPoint,fraction,output);
    }
    static int render(VdfInstance effect,String filename,Vec3 position,Vec3 targetPoint,float fraction,Path output)throws Exception {
        return render(effect,filename,position,targetPoint,fraction,output,new Vec3(.04,.06,.09));
    }
    static int render(VdfInstance effect,String filename,Vec3 position,Vec3 targetPoint,float fraction,Path output,Vec3 clearColor)throws Exception {
        int draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int[] viewport=new int[4];GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport);
        var mc=Minecraft.getInstance();var modelView=RenderSystem.getModelViewStack();modelView.pushMatrix();modelView.identity();RenderSystem.applyModelViewMatrix();
        RenderSystem.backupProjectionMatrix();RenderSystem.setProjectionMatrix(new Matrix4f().setPerspective((float)Math.toRadians(60),1.5F,.05F,100),VertexSorting.DISTANCE_TO_ORIGIN);
        var target=new TextureTarget(768,512,true,false);
        try {
            for(int i=0;i<16&&GL11.glGetError()!=GL11.GL_NO_ERROR;i++){}
            RenderSystem.depthMask(true);target.setClearColor((float)clearColor.x,(float)clearColor.y,(float)clearColor.z,1);target.clear(false);target.bindWrite(true);RenderSystem.setShaderColor(1,1,1,1);
            var camera=new ProbeCamera(position,targetPoint);
            var view=new Matrix4f().rotation(camera.rotation().conjugate(new Quaternionf()));
            if(selectVisibility){
                var frustum=new net.minecraft.client.renderer.culling.Frustum(view,new Matrix4f().setPerspective((float)Math.toRadians(60),1.5F,.05F,100));
                frustum.prepare(position.x,position.y,position.z);
                BACKEND.render(many==null?List.of(effect):many,camera,fraction,mc.renderBuffers().bufferSource(),view,frustum,new Matrix4f().setPerspective((float)Math.toRadians(60),1.5F,.05F,100),512);
            }else BACKEND.render(List.of(effect),camera,fraction,mc.renderBuffers().bufferSource(),view);
            GL11.glFinish();int error=GL11.glGetError();if(error!=GL11.GL_NO_ERROR)throw new IllegalStateException("OpenGL error "+error);
            try(var image=Screenshot.takeScreenshot(target)) {
                image.writeToFile(output.resolve(filename));int[] pixels=image.getPixelsRGBA();int background=pixels[0],count=0;
                for(int pixel:pixels)if(Math.abs((pixel&255)-(background&255))+Math.abs(((pixel>>>8)&255)-((background>>>8)&255))+Math.abs(((pixel>>>16)&255)-((background>>>16)&255))>12)count++;
                return count;
            }
        } finally {
            target.destroyBuffers();modelView.popMatrix();RenderSystem.applyModelViewMatrix();RenderSystem.restoreProjectionMatrix();
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);RenderSystem.viewport(viewport[0],viewport[1],viewport[2],viewport[3]);
        }
    }
    /**
     * Reusable offscreen render session for allocation measurement: FBO/target, camera, view,
     * projection, frustum, effect list, the backend-OWNED private source (the same ownership
     * production passes from {@code VdfRunRenderClient}) and a session-owned backend with its
     * warmed material/texture caches are all created in {@link #open} OUTSIDE the measured
     * window. {@link #renderFrame} only runs the production backend call (including its normal
     * flush/endBatch); it never flushes Minecraft's global source. {@link #capture} does
     * clear/readback/PNG outside that window.
     * Prior GL bindings are captured BEFORE the target exists; the target, backend and owned GPU
     * resources are released on the render thread by {@link #close}, including on setup failure.
     * {@link #close} does not close the source itself: {@link BasicRenderBackend#close()} owns it.
     */
    static final class AllocationSession implements AutoCloseable {
        static final int WIDTH = 768, HEIGHT = 512;
        static final float FOV = 60F;
        /** One literal control quad; recorded as the fixture's actual queued vertex count. */
        static final int VERTICES_PER_CONTROL_QUAD = 4;
        private TextureTarget target;
        private final BasicRenderBackend backend = new BasicRenderBackend();
        private final MultiBufferSource.BufferSource buffers;
        private final List<VdfInstance> effects;
        private final Camera camera;
        private final Matrix4f view, projection;
        private final net.minecraft.client.renderer.culling.Frustum frustum;
        private final int[] viewport = new int[4];
        private final int previousDraw, previousRead;
        private boolean modelViewPushed, projectionSaved, closed;

        private AllocationSession(List<VdfInstance> effects, Vec3 eye, Vec3 targetPoint) {
            // Capture the pre-session GL state before constructing anything that can rebind it.
            this.previousDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            this.previousRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            this.effects = List.copyOf(effects);
            this.camera = new ProbeCamera(eye, targetPoint);
            this.view = new Matrix4f().rotation(camera.rotation().conjugate(new Quaternionf()));
            this.projection = new Matrix4f().setPerspective((float) Math.toRadians(FOV),
                    (float) WIDTH / HEIGHT, .05F, 100F);
            this.frustum = new net.minecraft.client.renderer.culling.Frustum(view, new Matrix4f(projection));
            this.frustum.prepare(eye.x, eye.y, eye.z);
            // The PRODUCTION ownership shape: the backend's own private source. The session does
            // not close it; BasicRenderBackend.close()/resetWorld() remain its only owners.
            this.buffers = backend.ownedBuffers();
            try {
                this.target = new TextureTarget(WIDTH, HEIGHT, true, false);
                for (int i = 0; i < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; i++) { /* drain stale errors */ }
                var modelView = RenderSystem.getModelViewStack();
                modelView.pushMatrix();
                this.modelViewPushed = true;
                modelView.identity();
                RenderSystem.applyModelViewMatrix();
                RenderSystem.backupProjectionMatrix();
                this.projectionSaved = true;
                RenderSystem.setProjectionMatrix(projection, VertexSorting.DISTANCE_TO_ORIGIN);
                target.setClearColor(.04F, .06F, .09F, 1);
            } catch (Throwable failure) {
                // Setup failed after the target may exist and after GL stacks/bindings were touched.
                close();
                throw failure;
            }
        }

        /**
         * Creates the session, binds the target, then warms an enabled backend/material/texture
         * cache with unmeasured frames. Must run on the render thread. Setup failures release the
         * owned target/backend and restore the captured GL state before propagating.
         */
        static AllocationSession open(List<VdfInstance> effects, Vec3 eye, Vec3 targetPoint, int warmupFrames) {
            var session = new AllocationSession(effects, eye, targetPoint);
            try {
                session.backend.profiler().setEnabled(true);
                session.backend.visibility().setEnabled(true);
                session.backend.quality().setEnabled(true);
                session.prepareTarget();
                for (int i = 0; i < warmupFrames; i++) {
                    session.prepareTarget(); // same clear/bind as the measured frames, outside the counter
                    session.renderFrame(0.5F);
                }
                return session;
            } catch (Throwable failure) {
                session.close();
                throw failure;
            }
        }

        /** The production backend call: visibility/quality/profiler stay enabled and it flushes. */
        void renderFrame(float fraction) {
            backend.render(effects, camera, fraction, buffers, view, frustum, projection, HEIGHT);
        }

        /** Clears/binds only; kept out of the allocation window. */
        void prepareTarget() {
            RenderSystem.depthMask(true);
            target.clear(false);
            target.bindWrite(true);
            RenderSystem.setShaderColor(1, 1, 1, 1);
        }

        /** Screenshot/PNG readback plus GL-error check; explicitly outside the measured window. */
        int capture(String filename, Path output, float fraction) throws Exception {
            prepareTarget();
            renderFrame(fraction);
            return finishCapture(filename, output);
        }

        /**
         * Renders through a CALLER-CHOSEN backend on this session's single target/camera/view/
         * projection/buffers, so two concurrently live backends can be compared without nesting
         * sessions (nesting would corrupt the global projection/modelview/FBO stacks). The chosen
         * backend's full public render overload is invoked exactly as production does; the caller
         * owns the chosen backend and must not expect this session to close it.
         */
        int captureUsing(BasicRenderBackend chosen, List<VdfInstance> chosenEffects,
                         String filename, Path output, float fraction) throws Exception {
            return captureUsing(chosen, chosenEffects, buffers, filename, output, fraction);
        }

        /**
         * Same capture, but the caller supplies the {@link MultiBufferSource.BufferSource}. Used by
         * the C2 fault probe so ONE source instance spans the healthy baseline, the injected
         * failure and the recovery render — the fixture never flushes or recreates it in between.
         */
        int captureUsing(BasicRenderBackend chosen, List<VdfInstance> chosenEffects,
                         MultiBufferSource.BufferSource source,
                         String filename, Path output, float fraction) throws Exception {
            prepareTarget();
            chosen.render(chosenEffects, camera, fraction, source, view, frustum, projection, HEIGHT);
            return finishCapture(filename, output);
        }

        /** Renders without producing an image (used for the deliberately failing frame). */
        void renderUsing(BasicRenderBackend chosen, List<VdfInstance> chosenEffects,
                         MultiBufferSource.BufferSource source, float fraction) {
            prepareTarget();
            chosen.render(chosenEffects, camera, fraction, source, view, frustum, projection, HEIGHT);
        }

        /**
         * Queues ONE complete literal quad of POSITION_COLOR vertices into the CALLER's source and
         * returns the real consumer that accepted them. The existing diagnostic counter records the
         * ACTUAL accepted count, so callers report a measured value instead of a literal. Nothing is
         * drawn here: a source only draws on {@code endBatch}. A buffer canary, not a VFX renderer.
         */
        static com.mojang.blaze3d.vertex.VertexConsumer queueControlQuad(
                MultiBufferSource.BufferSource source, net.minecraft.client.renderer.RenderType type,
                CountingVertexConsumer counter) {
            var consumer = source.getBuffer(type);
            counter.reset();
            counter.bind(consumer);
            // View space: in front of the camera and inside the 60-degree frustum.
            counter.addVertex(-0.8F, 0.8F, -3F).setColor(255, 0, 255, 255);
            counter.addVertex(0.8F, 0.8F, -3F).setColor(255, 0, 255, 255);
            counter.addVertex(0.8F, -0.8F, -3F).setColor(255, 0, 255, 255);
            counter.addVertex(-0.8F, -0.8F, -3F).setColor(255, 0, 255, 255);
            // Detach the counter; the real builder keeps the queued bytes.
            counter.release();
            return consumer;
        }

        /**
         * Flushes ONLY the caller's canary type into the bound session target and captures it.
         * It never touches the session's own source, so another owner's pending quad is observed
         * exactly where it was queued.
         */
        int captureQueuedControlQuad(MultiBufferSource.BufferSource source,
                                     net.minecraft.client.renderer.RenderType type,
                                     String filename, Path output) throws Exception {
            prepareTarget();
            source.endBatch(type);
            return finishCapture(filename, output);
        }

        /** glFinish + GL-error check + PNG write + visible-pixel count for the bound target. */
        private int finishCapture(String filename, Path output) throws Exception {
            GL11.glFinish();
            int error = GL11.glGetError();
            if (error != GL11.GL_NO_ERROR) throw new IllegalStateException("OpenGL error " + error + " in " + filename);
            Files.createDirectories(output);
            try (var image = Screenshot.takeScreenshot(target)) {
                image.writeToFile(output.resolve(filename));
                int[] pixels = image.getPixelsRGBA();
                int background = pixels[0], count = 0;
                for (int pixel : pixels) {
                    if (Math.abs((pixel & 255) - (background & 255))
                            + Math.abs(((pixel >>> 8) & 255) - ((background >>> 8) & 255))
                            + Math.abs(((pixel >>> 16) & 255) - ((background >>> 16) & 255)) > 12) count++;
                }
                return count;
            }
        }

        int drawFramebufferBinding() { return GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING); }

        int readFramebufferBinding() { return GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING); }

        int initialDrawBinding() { return previousDraw; }

        int initialReadBinding() { return previousRead; }

        /**
         * Compares the CURRENT GL viewport against the one captured when this session opened.
         * Call after {@link #close()} to prove the fixture, not the backend, restored it.
         */
        boolean viewportRestored() {
            int[] current = new int[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, current);
            return current[0] == viewport[0] && current[1] == viewport[1]
                    && current[2] == viewport[2] && current[3] == viewport[3];
        }

        BasicRenderBackend backend() { return backend; }

        /**
         * This session's default source: the backend's private owner, not Minecraft's global
         * source. Callers that need another owner pass it to {@code captureUsing(source)}.
         */
        MultiBufferSource.BufferSource buffersForCapture() { return buffers; }

        /** The backend's private owner, by identity: the session never created a second one. */
        VfxBufferSource ownedBuffers() { return backend.ownedBuffers(); }

        List<VdfInstance> effects() { return effects; }

        /** Actual settings read from the live session objects, not report literals. */
        Map<String, Object> settings() {
            var map = new LinkedHashMap<String, Object>();
            map.put("backendOwnedBySession", true);
            map.put("sourceOwnedByBackend", buffers == backend.ownedBuffers());
            map.put("sourceClass", buffers.getClass().getName());
            map.put("profilerEnabled", backend.profiler().enabled());
            map.put("visibilityEnabled", backend.visibility().enabled());
            map.put("qualityEnabled", backend.quality().enabled());
            map.put("wireframeMode", dev.vdfrunrender.runtime.VdfMeshDebugOverlay.getGlobalMode());
            map.put("bufferSource", buffers.getClass().getName());
            map.put("width", WIDTH);
            map.put("height", HEIGHT);
            return map;
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            try {
                backend.close();
            } finally {
                try {
                    if (target != null) target.destroyBuffers();
                } finally {
                    if (modelViewPushed) {
                        RenderSystem.getModelViewStack().popMatrix();
                        RenderSystem.applyModelViewMatrix();
                    }
                    if (projectionSaved) RenderSystem.restoreProjectionMatrix();
                    GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
                    GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
                    RenderSystem.viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
                }
            }
        }
    }

    private static final class ProbeCamera extends Camera {
        ProbeCamera(Vec3 position,Vec3 target){
            setPosition(position.x,position.y,position.z);var d=target.subtract(position);
            setRotation((float)Math.toDegrees(Math.atan2(-d.x,d.z)),(float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));
        }
    }
}
