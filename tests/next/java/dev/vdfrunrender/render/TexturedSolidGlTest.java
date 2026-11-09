package dev.vdfrunrender.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.*;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Actual solid-mesh vertex packing and vanilla PNG shader; independent of a Minecraft world. */
@Tag("gl")
class TexturedSolidGlTest {
    private enum Solid { CONE, PYRAMID }
    private static long window;
    private static Object previousRenderThread;
    private static boolean renderThreadInstalled;
    private static final double[] IDENTITY = {1,0,0, 0,1,0, 0,0,1};

    @BeforeAll static void context() throws Exception {
        Assumptions.assumeTrue(GLFW.glfwInit(), "GLFW must be available");
        GLFW.glfwDefaultWindowHints();
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 4);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 3);
        GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
        window = GLFW.glfwCreateWindow(512, 512, "Textured solid GL regression", 0, 0);
        Assumptions.assumeTrue(window != 0, "OpenGL 4.3 context must be available");
        GLFW.glfwMakeContextCurrent(window);
        GL.createCapabilities();
        var field = RenderSystem.class.getDeclaredField("renderThread");
        field.setAccessible(true);
        previousRenderThread = field.get(null);
        field.set(null, Thread.currentThread());
        renderThreadInstalled = true;
        System.out.println("[TexturedSolidGlTest] GL_RENDERER=" + GL11C.glGetString(GL11C.GL_RENDERER)
                + " GL_VERSION=" + GL11C.glGetString(GL11C.GL_VERSION));
    }

    @AfterAll static void closeContext() throws Exception {
        try {
            if (renderThreadInstalled) resetState();
        } finally {
            try {
                if (renderThreadInstalled) {
                    var field = RenderSystem.class.getDeclaredField("renderThread");
                    field.setAccessible(true);
                    field.set(null, previousRenderThread);
                }
            } finally {
                if (window != 0) GLFW.glfwDestroyWindow(window);
                window = 0;
                renderThreadInstalled = false;
                GLFW.glfwTerminate();
            }
        }
    }

    @AfterEach void resetAfterTest() { if (renderThreadInstalled) resetState(); }

    @Test void gradientTextureMatchesPlanarOracleAcrossTheFormerMantleSeam() throws Exception {
        var gradient = new BufferedImage(8, 4, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 8; x++)
            gradient.setRGB(x, y, 0xff000040 | Math.round(255f*x/7)<<16 | Math.round(255f*y/3)<<8);
        int texture = texture(gradient);
        TextureTarget target = null;
        try (var shader = shader()) {
            target = new TextureTarget(256, 256, true, false);
            draw(Solid.CONE, target, shader, texture, 8, 4, 4, 1, 2, new Vec3(0,0,4), new Matrix4f(),
                    new Matrix4f().ortho(-1.5f,1.5f,-1.5f,1.5f,.1f,10));
            ByteBuffer pixels = pixels(target);
            double worldY = 3.0*(127.5/256)-1.5;
            int previousRed = -1;
            for (int x = 125; x <= 130; x++) {
                double worldX = 3.0*((x+.5)/256)-1.5;
                double frontZ = (1-worldY)/2-Math.abs(worldX);
                int at = (127*256+x)*4;
                int red = Byte.toUnsignedInt(pixels.get(at));
                int green = Byte.toUnsignedInt(pixels.get(at+1));
                assertEquals((.5+.5*worldX)*255, red, 3, "projected red oracle at x="+x);
                assertEquals((.5-.5*frontZ)*255, green, 3, "projected green oracle at x="+x);
                assertEquals(64, Byte.toUnsignedInt(pixels.get(at+2)), 2, "must sample the gradient, not background");
                assertEquals(255, Byte.toUnsignedInt(pixels.get(at+3)));
                if (previousRed >= 0) assertTrue(Math.abs(red-previousRed) < 11, "no discontinuous red jump across the shared edge");
                previousRed = red;
            }
            save(Solid.CONE, pixels, 256, "gradient-front.png");
            assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
        } finally { release(target, texture); }
    }

    @Test void pyramidGradientIsContinuousAcrossTwoVisibleSideFaces() throws Exception {
        var gradient = new BufferedImage(8, 4, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 8; x++)
            gradient.setRGB(x, y, 0xff000040 | Math.round(255f*x/7)<<16 | Math.round(255f*y/3)<<8);
        int texture = texture(gradient);
        TextureTarget target = null;
        try (var shader = shader()) {
            target = new TextureTarget(256, 256, true, false);
            draw(Solid.PYRAMID, target, shader, texture, 8, 4, 0, 2, 2,
                    new Vec3(4,0,4), new Matrix4f().rotationY((float)-Math.PI/4),
                    new Matrix4f().ortho(-1.5f,1.5f,-1.5f,1.5f,.1f,20));
            ByteBuffer pixels = pixels(target);
            // At this Y, the two visible faces satisfy max(worldX, worldZ) = halfWidth.
            // The view's horizontal coordinate is (worldX-worldZ)/sqrt(2).
            double worldY = 3.0*(127.5/256)-1.5;
            double halfWidth = (1-worldY)/2;
            for (int x = 125; x <= 130; x++) {
                double difference = Math.sqrt(2)*(3.0*((x+.5)/256)-1.5);
                double worldX = halfWidth+Math.min(difference,0);
                double worldZ = halfWidth-Math.max(difference,0);
                int at = (127*256+x)*4;
                assertEquals((.5+.5*worldX)*255, Byte.toUnsignedInt(pixels.get(at)), 3,
                        "pyramid projected red oracle at x="+x);
                assertEquals((.5-.5*worldZ)*255, Byte.toUnsignedInt(pixels.get(at+1)), 3,
                        "pyramid projected green oracle at x="+x);
                assertEquals(64, Byte.toUnsignedInt(pixels.get(at+2)), 2);
                assertEquals(255, Byte.toUnsignedInt(pixels.get(at+3)));
            }
            save(Solid.PYRAMID, pixels, 256, "gradient-diagonal.png");
            assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
        } finally { release(target, texture); }
    }

    @ParameterizedTest @EnumSource(Solid.class)
    void actualBundledPngRendersBodyAndBaseAtSeveralViews(Solid solid) throws Exception {
        String shape = solid == Solid.CONE ? "cone" : "pyramid";
        Model.Definition definition;
        try (var stream = getClass().getClassLoader().getResourceAsStream("assets/vdfrunrender/vdf/test/"+shape+"_texture.vdf.json")) {
            assertNotNull(stream);
            definition = VdfLoader.load(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
        var geometry = definition.geometries().get(shape).spec();
        int facets;
        double radialSize, height;
        if (geometry instanceof Model.ConeGeometry cone) {
            facets=cone.facets(); radialSize=cone.radius(); height=cone.height();
        } else {
            var pyramid=(Model.PyramidGeometry)geometry;
            facets=0; radialSize=pyramid.baseSize(); height=pyramid.height();
        }
        var location = ResourceLocation.parse(definition.materials().get("surface").spec().texture());
        BufferedImage image;
        try (var stream = getClass().getClassLoader().getResourceAsStream("assets/"+location.getNamespace()+"/"+location.getPath())) {
            assertNotNull(stream);
            image = ImageIO.read(stream);
        }
        assertNotNull(image);
        int texture = texture(image);
        TextureTarget target = null;
        try (var shader = shader()) {
            target = new TextureTarget(512, 512, true, false);
            Vec3[] cameras = {new Vec3(0,0,4), new Vec3(0,-2,4), new Vec3(0,-4,0)};
            Matrix4f[] views = {new Matrix4f(), new Matrix4f().rotationX((float)-Math.atan(.5)), new Matrix4f().rotationX((float)-Math.PI/2)};
            String[] names = {"front.png", "angled-below.png", "base.png"};
            for (int view = 0; view < cameras.length; view++) {
                draw(solid, target, shader, texture, image.getWidth(), image.getHeight(), facets, radialSize, height, cameras[view], views[view],
                        new Matrix4f().perspective((float)Math.toRadians(45),1,.1f,100));
                ByteBuffer pixels = pixels(target);
                int covered = 0;
                for (int at = 0; at < pixels.capacity(); at += 4) {
                    if (Byte.toUnsignedInt(pixels.get(at)) != 8 || Byte.toUnsignedInt(pixels.get(at+1)) != 12
                            || Byte.toUnsignedInt(pixels.get(at+2)) != 16) covered++;
                }
                assertTrue(covered > 512*512*.03, names[view]+" must contain a substantial rendered surface");
                save(solid, pixels, 512, names[view]);
                assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
            }
        } finally { release(target, texture); }
    }

    @Test void annulusGradientLoopSamplesPlanarUvsWithAnOpenHoleAndNoCull() throws Exception {
        var gradient = new BufferedImage(8, 4, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 8; x++)
            gradient.setRGB(x, y, 0xff000040 | Math.round(255f*x/7)<<16 | Math.round(255f*y/3)<<8);
        int texture = texture(gradient);
        TextureTarget target = null;
        try (var shader = shader()) {
            target = new TextureTarget(256, 256, true, false);
            var shape = new Model.AnnulusGeometry(.3, 1, Model.GeometryPlane.XY);
            var projection = new Matrix4f().ortho(-1.5f,1.5f,-1.5f,1.5f,.1f,10);
            // Flat XY annulus: front along +Z, back along -Z with the view rotated a half turn.
            Vec3[] cameras = {new Vec3(0,0,4), new Vec3(0,0,-4)};
            Matrix4f[] views = {new Matrix4f(), new Matrix4f().rotationY((float)Math.PI)};
            String[] names = {"front.png", "back.png"};
            for (int view = 0; view < cameras.length; view++) {
                drawAnnulus(target, shader, texture, 8, 4, shape, 32,
                        cameras[view], views[view], projection);
                ByteBuffer pixels = pixels(target);
                double screenX = 3.0*((190+.5)/256)-1.5, screenY = 3.0*((127+.5)/256)-1.5;
                int at = (127*256+190)*4;
                double expectedRed = view == 0 ? 255*(.5+screenX/2) : 255*(.5-screenX/2);
                double expectedGreen = 255*(.5-screenY/2);
                assertEquals(expectedRed, Byte.toUnsignedInt(pixels.get(at)), 3, names[view]+" red oracle at 190,127");
                assertEquals(expectedGreen, Byte.toUnsignedInt(pixels.get(at+1)), 3, names[view]+" green oracle at 190,127");
                assertEquals(64, Byte.toUnsignedInt(pixels.get(at+2)), 3);
                assertEquals(255, Byte.toUnsignedInt(pixels.get(at+3)));
                assertBackground(pixels, 256, 127, 127, names[view]+" center hole");
                assertBackground(pixels, 256, 128, 128, names[view]+" center hole");
                assertBackground(pixels, 256, 250, 127, names[view]+" outside the disk");
                savePng("annulus-gl", pixels, 256, "gradient-"+names[view]);
                assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
            }
        } finally { release(target, texture); }
    }

    @Test void bundledAnnulusPngRendersBothFacesWithAnOpenHole() throws Exception {
        Model.Definition definition;
        try (var stream = getClass().getClassLoader().getResourceAsStream("assets/vdfrunrender/vdf/test/annulus_texture.vdf.json")) {
            assertNotNull(stream);
            definition = VdfLoader.load(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
        var shape = (Model.AnnulusGeometry) definition.geometries().get("ring").spec();
        var location = ResourceLocation.parse(definition.materials().get("surface").spec().texture());
        BufferedImage image;
        try (var stream = getClass().getClassLoader().getResourceAsStream("assets/"+location.getNamespace()+"/"+location.getPath())) {
            assertNotNull(stream);
            image = ImageIO.read(stream);
        }
        assertNotNull(image);
        int texture = texture(image);
        TextureTarget target = null;
        try (var shader = shader()) {
            target = new TextureTarget(512, 512, true, false);
            Vec3[] cameras = {new Vec3(0,0,4), new Vec3(0,0,-4)};
            Matrix4f[] views = {new Matrix4f(), new Matrix4f().rotationY((float)Math.PI)};
            String[] names = {"front.png", "back.png"};
            var projection = new Matrix4f().perspective((float)Math.toRadians(45),1,.1f,100);
            for (int view = 0; view < cameras.length; view++) {
                drawAnnulus(target, shader, texture, image.getWidth(), image.getHeight(), shape, 32,
                        cameras[view], views[view], projection);
                ByteBuffer pixels = pixels(target);
                int covered = 0;
                for (int at = 0; at < pixels.capacity(); at += 4) {
                    if (!isBackground(pixels, at)) covered++;
                }
                assertTrue(covered > 512*512*.10, names[view]+" must contain the actual ring, not a sprite");
                assertBackground(pixels, 512, 256, 256, names[view]+" center hole");
                savePng("annulus-gl", pixels, 512, names[view]);
                assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
            }
        } finally { release(target, texture); }
    }

    private static void drawAnnulus(TextureTarget target, ShaderInstance shader, int texture, int width, int height,
                                    Model.AnnulusGeometry shape, int segments, Vec3 camera, Matrix4f view,
                                    Matrix4f projection) {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, target.frameBufferId);
        GlStateManager._viewport(0,0,target.width,target.height);
        GlStateManager._disableBlend(); GL11C.glDisable(GL11C.GL_BLEND);
        GlStateManager._disableScissorTest(); GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        GlStateManager._enableDepthTest(); GL11C.glEnable(GL11C.GL_DEPTH_TEST);
        GlStateManager._depthMask(true); GL11C.glDepthMask(true);
        GlStateManager._depthFunc(GL11C.GL_LEQUAL); GL11C.glDepthFunc(GL11C.GL_LEQUAL);
        // PlaybackRenderTypes.material(...) is NO_CULL: the flat ring is two-sided.
        GlStateManager._disableCull(); GL11C.glDisable(GL11C.GL_CULL_FACE);
        GL11C.glDisable(GL30C.GL_FRAMEBUFFER_SRGB);
        GlStateManager._colorMask(true,true,true,true); GL11C.glColorMask(true,true,true,true);
        GlStateManager._clearColor(8f/255,12f/255,16f/255,1);
        GlStateManager._clearDepth(1);
        GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT|GL11C.GL_DEPTH_BUFFER_BIT, false);
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = shape.innerRadius();
        sample.geomParam1 = shape.outerRadius();
        sample.scaleX = sample.scaleY = sample.scaleZ = 1;
        sample.colorR = sample.colorG = sample.colorB = sample.opacity = 1;
        try (var storage = new ByteBufferBuilder(16384); var indices = new ByteBufferBuilder(4096);
             var buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC)) {
            var builder = new BufferBuilder(storage, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
            new BasicGeometryRenderer().submitTextured(builder, shape, segments, sample, IDENTITY, camera, view, width, height, false);
            var mesh = builder.buildOrThrow();
            assertEquals(segments*4, mesh.drawState().vertexCount(), "4*selectedSegments from the actual mesh");
            mesh.sortQuads(indices, VertexSorting.ORTHOGRAPHIC_Z);
            assertNotNull(mesh.indexBuffer(), "sorted indices belong to this MeshData");
            buffer.bind(); buffer.upload(mesh);
            shader.MODEL_VIEW_MATRIX.set(new Matrix4f());
            shader.PROJECTION_MATRIX.set(projection);
            shader.COLOR_MODULATOR.set(1f,1f,1f,1f);
            shader.getUniform("FogStart").set(1000f);
            shader.getUniform("FogEnd").set(2000f);
            shader.getUniform("FogColor").set(0f,0f,0f,0f);
            shader.setSampler("Sampler0", texture);
            RenderSystem.setShaderTexture(0, texture);
            try { shader.apply(); buffer.draw(); } finally { shader.clear(); VertexBuffer.unbind(); }
        }
    }

    private static boolean isBackground(ByteBuffer pixels, int at) {
        return Byte.toUnsignedInt(pixels.get(at)) == 8 && Byte.toUnsignedInt(pixels.get(at+1)) == 12
                && Byte.toUnsignedInt(pixels.get(at+2)) == 16;
    }

    private static void checkEnvelopeOutside(ByteBuffer pixels, int size, int x, int y, String message) {
        assertBackground(pixels, size, x, y, message);
    }

    /** Inside the authored envelope the blade must actually be drawn (not the clear color). */
    private static void checkEnvelopeInside(ByteBuffer pixels, int size, int x, int y, String message) {
        int at = (y*size+x)*4;
        assertFalse(isBackground(pixels, at), message+" must not be background");
        assertEquals(255, Byte.toUnsignedInt(pixels.get(at+3)));
    }

    private static void assertBackground(ByteBuffer pixels, int size, int x, int y, String message) {
        int at = (y*size+x)*4;
        assertEquals(8, Byte.toUnsignedInt(pixels.get(at)), message+" actual RGB");
        assertEquals(12, Byte.toUnsignedInt(pixels.get(at+1)), message+" actual RGB");
        assertEquals(16, Byte.toUnsignedInt(pixels.get(at+2)), message+" actual RGB");
        assertEquals(255, Byte.toUnsignedInt(pixels.get(at+3)));
    }

    @Test void arcBladeGradientSamplesPartialPlanarUvsForFlatAndThickOnBothFaces() throws Exception {
        var gradient = new BufferedImage(8, 4, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 8; x++)
            gradient.setRGB(x, y, 0xff000040 | Math.round(255f*x/7)<<16 | Math.round(255f*y/3)<<8);
        int texture = texture(gradient);
        TextureTarget target = null;
        try (var shader = shader()) {
            target = new TextureTarget(256, 256, true, false);
            var projection = new Matrix4f().ortho(-2,2,-2,2,.1f,10);
            // r=1, w=1 => envelope R=1.5, so U=.5+x/3, V=.5-y/3; start -90, sweep 180.
            var flat = new Model.ArcBladeGeometry(1, 1, -90, 180, 32, 1, 0, 0, 0, Model.GeometryPlane.XY);
            var thick = new Model.ArcBladeGeometry(1, 1, -90, 180, 32, 1, 0, 0, .2, Model.GeometryPlane.XY);
            // Multi-band solid arcs: a single band makes the body and the caps coincide for some
            // wrong formulas, so the count is only pinned properly above one band.
            var thickTwoBands = new Model.ArcBladeGeometry(1, 1, -90, 180, 32, 2, 0, 0, .2, Model.GeometryPlane.XY);
            var thickFourBands = new Model.ArcBladeGeometry(1, 1, -90, 180, 32, 4, 0, 0, .2, Model.GeometryPlane.XY);
            // A tapered arc has no caps at all, so the cap term must drop out entirely.
            var thickTapered = new Model.ArcBladeGeometry(1, 1, -90, 180, 32, 2, 0.2, 0.2, .2, Model.GeometryPlane.XY);
            double screenX = 4.0*((200+.5)/256)-2, screenY = 4.0*((127+.5)/256)-2;
            double expectedRed = 255*(.5+screenX/3), expectedGreen = 255*(.5-screenY/3);
            for (var shape : new Model.ArcBladeGeometry[]{flat, thick, thickTwoBands, thickFourBands, thickTapered}) {
                String variant = (shape.thickness() > 0 ? "thick" : "flat")
                        + "-b" + shape.widthSegments()
                        + (shape.taperStart() == 0.0 && shape.taperEnd() == 0.0 ? "" : "-tapered");
                int expectedVertices = arcBladeVertexCount(shape);
                Vec3[] cameras = {new Vec3(0,0,4), new Vec3(0,0,-4)};
                Matrix4f[] views = {new Matrix4f(), new Matrix4f().rotationY((float)Math.PI)};
                for (int view = 0; view < cameras.length; view++) {
                    String label = variant + (view == 0 ? "-front" : "-back");
                    drawArc(target, shader, texture, 8, 4, shape, cameras[view], views[view], projection, expectedVertices);
                    ByteBuffer pixels = pixels(target);
                    // The back view mirrors world X, so use mirrored pixel 55 with the same oracle.
                    int sampledX = view == 0 ? 200 : 55;
                    int at = (127*256+sampledX)*4;
                    assertEquals(expectedRed, Byte.toUnsignedInt(pixels.get(at)), 3, label+" red oracle at "+sampledX+",127");
                    assertEquals(expectedGreen, Byte.toUnsignedInt(pixels.get(at+1)), 3, label+" green oracle at "+sampledX+",127");
                    assertEquals(64, Byte.toUnsignedInt(pixels.get(at+2)), 3);
                    assertEquals(255, Byte.toUnsignedInt(pixels.get(at+3)));
                    assertBackground(pixels, 256, 127, 127, label+" center hole");
                    assertBackground(pixels, 256, 128, 128, label+" center hole");
                    assertBackground(pixels, 256, 250, 127, label+" outside the envelope");
                    // The missing angular half separates a real partial arc from a full annulus/disk/billboard.
                    assertBackground(pixels, 256, view == 0 ? 55 : 200, 127, label+" missing angular half");
                    savePng("arc-blade-gl", pixels, 256, "gradient-"+label+".png");
                    assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
                }
            }
        } finally { release(target, texture); }
    }

    @Test void bundledArcBladePngRendersFrontBackAndAngledWithAnOpenCutout() throws Exception {
        Model.Definition definition;
        try (var stream = getClass().getClassLoader().getResourceAsStream("assets/vdfrunrender/vdf/test/arc_blade_texture.vdf.json")) {
            assertNotNull(stream);
            definition = VdfLoader.load(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
        var shape = (Model.ArcBladeGeometry) definition.geometries().get("blade").spec();
        // Declared sample semantics must survive decoding unchanged.
        assertEquals(1.0, shape.centerlineRadius(), 1e-12);
        assertEquals(.6, shape.width(), 1e-12);
        assertEquals(32, shape.arcSegments());
        assertEquals(1, shape.widthSegments());
        assertEquals(.15, shape.taperStart(), 1e-12);
        assertEquals(.15, shape.taperEnd(), 1e-12);
        assertEquals(.12, shape.thickness(), 1e-12);
        var location = ResourceLocation.parse(definition.materials().get("surface").spec().texture());
        BufferedImage image;
        try (var stream = getClass().getClassLoader().getResourceAsStream("assets/"+location.getNamespace()+"/"+location.getPath())) {
            assertNotNull(stream);
            image = ImageIO.read(stream);
        }
        assertNotNull(image);
        int texture = texture(image);
        TextureTarget target = null;
        try (var shader = shader()) {
            target = new TextureTarget(256, 256, true, false);
            Vec3[] cameras = {new Vec3(0,0,4), new Vec3(0,0,-4), new Vec3(3,0,4)};
            Matrix4f[] views = {new Matrix4f(), new Matrix4f().rotationY((float)Math.PI),
                    new Matrix4f().rotationY((float)-Math.atan(.75))};
            String[] names = {"front.png", "back.png", "angled.png"};
            var projection = new Matrix4f().perspective((float)Math.toRadians(45),1,.1f,100);
            for (int view = 0; view < cameras.length; view++) {
                // Non-zero tapers omit end caps: 2*S*B + 2*S = 128 quads = 512 vertices.
                drawArc(target, shader, texture, image.getWidth(), image.getHeight(), shape,
                        cameras[view], views[view], projection, 512);
                ByteBuffer pixels = pixels(target);
                int covered = 0;
                for (int at = 0; at < pixels.capacity(); at += 4) if (!isBackground(pixels, at)) covered++;
                assertTrue(covered > 256*256*.03, names[view]+" must contain the actual textured blade");
                assertBackground(pixels, 256, 127, 127, names[view]+" center hole");
                assertBackground(pixels, 256, 128, 128, names[view]+" center hole");
                if (view < 2) {
                    // Hand-derived envelope at the mid-arc (full taper, front axial +.06):
                    // depth=3.94, perspective45 half-height=tan(22.5)*3.94=1.632;
                    // authored outer=r+w/2=1.3 => NDC 0.7966 => right pixel 230; pixel 237
                    // (NDC .8555 => world 1.396) is outside. The old hardcoded width 1
                    // (outer 1.5 => right pixel 245.6) would wrongly cover it.
                    checkEnvelopeOutside(pixels, 256, view == 0 ? 237 : 18, 127, names[view]+" outside authored r+w/2 envelope");
                    checkEnvelopeInside(pixels, 256, view == 0 ? 225 : 30, 127, names[view]+" inside authored envelope");
                }
                savePng("arc-blade-gl", pixels, 256, names[view]);
                assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
            }
        } finally { release(target, texture); }
    }

    @Test void shippedSweepArcDrawsActualColorThroughVanillaPositionColor() throws Exception {
        Model.Definition definition;
        try (var stream = getClass().getClassLoader().getResourceAsStream(
                "assets/vdfrunrender/vdf/gameplay/sweep_arc.vdf.json")) {
            assertNotNull(stream, "shipped sweep asset must exist");
            definition = VdfLoader.load(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
        var shape = assertInstanceOf(Model.ArcBladeGeometry.class,
                definition.geometries().get("blade").spec());
        var material = definition.materials().get("arc");
        assertNull(material.spec().texture(), "the shipped sweep must reach the untextured POSITION_COLOR path");
        var color = material.spec().color();
        TextureTarget target = null;
        try (var shader = new ShaderInstance(VanillaShaderTestResources.provider(), "position_color",
                DefaultVertexFormat.POSITION_COLOR)) {
            target = new TextureTarget(256, 256, true, false);
            // Camera at (0,8,0) with a 90-degree X rotation: the helper subtracts the camera first,
            // so world (0,0,+3.725) becomes view (0,-3.725,-8). Ortho(-5,5,-5,5) maps view Y
            // straight to the bottom-origin row.
            // Derived from the shipped shape rather than hardcoded: the asset authors no
            // "thickness", so the arc is a single flat band and the count is
            // arcSegments * widthSegments quads. A literal here silently encodes one asset's
            // numbers and fails the moment the asset legitimately changes.
            int expectedArcVertices = arcBladeVertexCount(shape);
            drawColoredArc(target, shader, shape, color, new Vec3(0,8,0),
                    new Matrix4f().rotationX((float)(Math.PI/2)), new Matrix4f().ortho(-5,5,-5,5,.1f,30),
                    expectedArcVertices);
            ByteBuffer pixels = pixels(target);
            int covered = 0;
            for (int at = 0; at < pixels.capacity(); at += 4) if (!isBackground(pixels, at)) covered++;
            assertTrue(covered > 256*256*.02, "the untextured sweep must cover real blade pixels, got "+covered);
            savePng("sweep-arc-gl", pixels, 256, "shipped-untextured.png");
            // World (0,0,+3.725) is view Y=-3.725 => bottom-origin row 32 at x=128.
            int at = (32*256+128)*4;
            assertEquals(Math.round(255f*(float)color.red()), Byte.toUnsignedInt(pixels.get(at)), 2, "authored red at row 32");
            assertEquals(Math.round(255f*(float)color.green()), Byte.toUnsignedInt(pixels.get(at+1)), 2, "authored green at row 32");
            assertEquals(Math.round(255f*(float)color.blue()), Byte.toUnsignedInt(pixels.get(at+2)), 2, "authored blue at row 32");
            assertEquals(255, Byte.toUnsignedInt(pixels.get(at+3)), "untextured additive color stays opaque before blending");
            assertBackground(pixels, 256, 128, 128, "arc center hole");
            assertBackground(pixels, 256, 128, 223, "the missing angular half");
            assertBackground(pixels, 256, 128, 15, "outside the arc envelope");
            savePng("sweep-arc-gl", pixels, 256, "shipped-untextured.png");
            assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
        } finally {
            if (target != null) target.destroyBuffers();
        }
    }

    /**
     * Quad count the parametric mesh produces for an arc blade, in vertices.
     *
     * <p>Mirrors {@code ParametricBasicMesh.arcCoordinate} exactly:
     * a flat band is {@code segments * bands} quads; a solid band is
     * {@code segments * (2 * bands + 2)} — a front face, a mirrored back face, and two axial side
     * walls per band — plus {@code bands * capEnds} cap quads in total, where a cap exists only for
     * a zero taper and is suppressed when the arc closes a full turn.
     *
     * <p>The side walls are part of the per-segment body, not of the caps. Writing the body as
     * {@code segments * 4 * bands} happens to match for a single band and diverges for every other
     * width: at segments=32, bands=2 the renderer emits 784 vertices and that formula asks for
     * 1040.
     */
    private static int arcBladeVertexCount(Model.ArcBladeGeometry shape) {
        int segments = shape.arcSegments();
        int bands = shape.widthSegments();
        boolean solid = shape.thickness() > 0.0;
        if (!solid) return segments * bands * 4;
        int startCaps = shape.taperStart() == 0.0 ? 1 : 0;
        int endCaps = shape.taperEnd() == 0.0 ? 1 : 0;
        if (shape.arcAngleDegrees() >= 360.0 && startCaps + endCaps == 2) {
            startCaps = 0;
            endCaps = 0;
        }
        int capEnds = startCaps + endCaps;
        int segmentStride = 2 * bands + 2;
        return (segments * segmentStride + bands * capEnds) * 4;
    }

    private static void drawColoredArc(TextureTarget target, ShaderInstance shader, Model.ArcBladeGeometry shape,
                                       Model.Color color, Vec3 camera, Matrix4f view, Matrix4f projection,
                                       int expectedVertices) {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, target.frameBufferId);
        GlStateManager._viewport(0,0,target.width,target.height);
        GlStateManager._disableBlend(); GL11C.glDisable(GL11C.GL_BLEND);
        GlStateManager._disableScissorTest(); GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        GlStateManager._enableDepthTest(); GL11C.glEnable(GL11C.GL_DEPTH_TEST);
        GlStateManager._depthMask(true); GL11C.glDepthMask(true);
        GlStateManager._depthFunc(GL11C.GL_LEQUAL); GL11C.glDepthFunc(GL11C.GL_LEQUAL);
        GlStateManager._disableCull(); GL11C.glDisable(GL11C.GL_CULL_FACE);
        GL11C.glDisable(GL30C.GL_FRAMEBUFFER_SRGB);
        GlStateManager._colorMask(true,true,true,true); GL11C.glColorMask(true,true,true,true);
        GlStateManager._clearColor(8f/255,12f/255,16f/255,1);
        GlStateManager._clearDepth(1);
        GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT|GL11C.GL_DEPTH_BUFFER_BIT, false);
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = shape.centerlineRadius();
        sample.geomParam1 = shape.width();
        sample.scaleX = sample.scaleY = sample.scaleZ = 1;
        sample.colorR = color.red(); sample.colorG = color.green(); sample.colorB = color.blue();
        sample.opacity = 1;
        try (var storage = new ByteBufferBuilder(65536); var indices = new ByteBufferBuilder(16384);
             var buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC)) {
            var builder = new BufferBuilder(storage, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            new BasicGeometryRenderer().submit(builder, shape, 0, sample, IDENTITY, camera, view, false);
            var mesh = builder.buildOrThrow();
            assertEquals(expectedVertices, mesh.drawState().vertexCount(), "authored solid arc vertex count");
            mesh.sortQuads(indices, VertexSorting.ORTHOGRAPHIC_Z);
            assertNotNull(mesh.indexBuffer(), "sorted indices belong to this MeshData");
            buffer.bind(); buffer.upload(mesh);
            shader.MODEL_VIEW_MATRIX.set(new Matrix4f());
            shader.PROJECTION_MATRIX.set(projection);
            shader.COLOR_MODULATOR.set(1f,1f,1f,1f);
            try { shader.apply(); buffer.draw(); } finally { shader.clear(); VertexBuffer.unbind(); }
        }
    }

    private static void drawArc(TextureTarget target, ShaderInstance shader, int texture, int width, int height,
                                Model.ArcBladeGeometry shape, Vec3 camera, Matrix4f view,
                                Matrix4f projection, int expectedVertices) {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, target.frameBufferId);
        GlStateManager._viewport(0,0,target.width,target.height);
        GlStateManager._disableBlend(); GL11C.glDisable(GL11C.GL_BLEND);
        GlStateManager._disableScissorTest(); GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        GlStateManager._enableDepthTest(); GL11C.glEnable(GL11C.GL_DEPTH_TEST);
        GlStateManager._depthMask(true); GL11C.glDepthMask(true);
        GlStateManager._depthFunc(GL11C.GL_LEQUAL); GL11C.glDepthFunc(GL11C.GL_LEQUAL);
        // PlaybackRenderTypes.material(...) is NO_CULL for flat AND thick arc blades.
        GlStateManager._disableCull(); GL11C.glDisable(GL11C.GL_CULL_FACE);
        GL11C.glDisable(GL30C.GL_FRAMEBUFFER_SRGB);
        GlStateManager._colorMask(true,true,true,true); GL11C.glColorMask(true,true,true,true);
        GlStateManager._clearColor(8f/255,12f/255,16f/255,1);
        GlStateManager._clearDepth(1);
        GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT|GL11C.GL_DEPTH_BUFFER_BIT, false);
        var sample = new CoreFrameInterpolator.ComponentSample();
        // Seed the sampled geometry parameters from the actual authored shape (r, w), not constants.
        sample.geomParam0 = shape.centerlineRadius();
        sample.geomParam1 = shape.width();
        sample.scaleX = sample.scaleY = sample.scaleZ = 1;
        sample.colorR = sample.colorG = sample.colorB = sample.opacity = 1;
        try (var storage = new ByteBufferBuilder(65536); var indices = new ByteBufferBuilder(16384);
             var buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC)) {
            var builder = new BufferBuilder(storage, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
            new BasicGeometryRenderer().submitTextured(builder, shape, 0, sample, IDENTITY, camera, view, width, height, false);
            var mesh = builder.buildOrThrow();
            assertEquals(expectedVertices, mesh.drawState().vertexCount(), "independent authored arc count");
            mesh.sortQuads(indices, VertexSorting.ORTHOGRAPHIC_Z);
            assertNotNull(mesh.indexBuffer(), "sorted indices belong to this MeshData");
            buffer.bind(); buffer.upload(mesh);
            shader.MODEL_VIEW_MATRIX.set(new Matrix4f());
            shader.PROJECTION_MATRIX.set(projection);
            shader.COLOR_MODULATOR.set(1f,1f,1f,1f);
            shader.getUniform("FogStart").set(1000f);
            shader.getUniform("FogEnd").set(2000f);
            shader.getUniform("FogColor").set(0f,0f,0f,0f);
            shader.setSampler("Sampler0", texture);
            RenderSystem.setShaderTexture(0, texture);
            try { shader.apply(); buffer.draw(); } finally { shader.clear(); VertexBuffer.unbind(); }
        }
    }

    @Test void ringShellGradientLoopsDomeAndTorusOnBothFacesWithoutCulling() throws Exception {
        var gradient = new BufferedImage(8, 4, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 8; x++)
            gradient.setRGB(x, y, 0xff000040 | Math.round(255f*x/7)<<16 | Math.round(255f*y/3)<<8);
        int texture = texture(gradient);
        TextureTarget target = null;
        try (var shader = shader()) {
            target = new TextureTarget(256, 256, true, false);
            var projection = new Matrix4f().ortho(-2,2,-2,2,.1f,10);
            // r=1, w=1 => envelope R=1.5: U=.5+x/3, V=.5-y/3, then the 8x4 half-texel inset.
            var open = new Model.RingShellGeometry(1, 1, 1, Model.RingShellTopology.DOME, false,
                    64, 8, Model.GeometryPlane.XY);
            var closed = new Model.RingShellGeometry(1, 1, 1, Model.RingShellTopology.DOME, true,
                    64, 8, Model.GeometryPlane.XY);
            var torus = new Model.RingShellGeometry(1, 1, 1, Model.RingShellTopology.TORUS, false,
                    64, 8, Model.GeometryPlane.XY);
            // DOME open 64*8=512 quads; closed adds 64 cap quads; TORUS 64*8=512 quads.
            assertVertices(open, 2048, "DOME open");
            assertVertices(closed, 2304, "DOME closed");
            assertVertices(torus, 2048, "TORUS");
            // Hand-derived literal colours at pixel 200,127 (front): U=.8304036458 -> red 223.7890625,
            // V=.501953125 -> green 128.1640625. Pixel 55 mirrors to red 31.2109375 on the same face.
            final double highRed = 223.7890625, lowRed = 31.2109375, green = 128.1640625;
            double screenX = 4.0*((200+.5)/256)-2;
            assertEquals(highRed, 255*(.5+screenX/3), 1e-6, "hand-derived literal high red");
            var shapes = new Model.RingShellGeometry[]{open, closed, torus};
            String[] labels = {"dome-open", "dome-closed", "torus"};
            for (int index = 0; index < shapes.length; index++) {
                for (int view = 0; view < 2; view++) {
                    String label = labels[index] + (view == 0 ? "-front" : "-back");
                    var camera = view == 0 ? new Vec3(0,0,4) : new Vec3(0,0,-4);
                    var viewMatrix = view == 0 ? new Matrix4f() : new Matrix4f().rotationY((float)Math.PI);
                    drawShell(target, shader, texture, 8, 4, shapes[index], camera, viewMatrix, projection,
                            index == 1 ? 2304 : 2048);
                    ByteBuffer pixels = pixels(target);
                    int sampledX = view == 0 ? 200 : 55;
                    int at = (127*256+sampledX)*4;
                    assertEquals(highRed, Byte.toUnsignedInt(pixels.get(at)), 3, label+" red oracle at "+sampledX+",127");
                    assertEquals(green, Byte.toUnsignedInt(pixels.get(at+1)), 3, label+" green oracle");
                    assertEquals(64, Byte.toUnsignedInt(pixels.get(at+2)), 3);
                    assertEquals(255, Byte.toUnsignedInt(pixels.get(at+3)));
                    assertBackground(pixels, 256, 127, 127, label+" center hole");
                    assertBackground(pixels, 256, 128, 128, label+" center hole");
                    assertBackground(pixels, 256, 250, 127, label+" outside the envelope");
                    // The OPPOSITE half must also be drawn: the shell is a full 360 ring, not an arc.
                    int oppositeX = view == 0 ? 55 : 200;
                    int opposite = (127*256+oppositeX)*4;
                    assertEquals(lowRed, Byte.toUnsignedInt(pixels.get(opposite)), 3,
                            label+" opposite half red oracle at "+oppositeX+",127");
                    assertEquals(green, Byte.toUnsignedInt(pixels.get(opposite+1)), 3, label+" opposite green");
                    assertEquals(64, Byte.toUnsignedInt(pixels.get(opposite+2)), 3);
                    assertEquals(255, Byte.toUnsignedInt(pixels.get(opposite+3)));
                    savePng("ring-shell-gl", pixels, 256, index == 0
                            ? "gradient-topology-"+(view == 0 ? "front" : "back")+".png"
                            : "gradient-topology-"+label+".png");
                    assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
                }
            }
        } finally { release(target, texture); }
    }

    @Test void bundledRingShellPngsRenderDomeAndTorusFromActualSamples() throws Exception {
        for (String sample : new String[]{"dome", "torus"}) {
            Model.Definition definition;
            try (var stream = getClass().getClassLoader().getResourceAsStream(
                    "assets/vdfrunrender/vdf/test/ring_shell_"+sample+"_texture.vdf.json")) {
                assertNotNull(stream, sample+" bundled asset must exist");
                definition = VdfLoader.load(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
            var shape = (Model.RingShellGeometry) definition.geometries().get("shell").spec();
            // Authored fields survive decoding unchanged; the helper below seeds r/w from them.
            assertEquals(1.0, shape.centerlineRadius(), 1e-12);
            assertEquals(.6, shape.width(), 1e-12);
            assertEquals(.6, shape.height(), 1e-12);
            assertEquals(32, shape.ringSegments());
            assertEquals(8, shape.profileSegments());
            assertEquals(Model.GeometryPlane.XY, shape.plane());
            assertEquals(sample.equals("dome") ? Model.RingShellTopology.DOME : Model.RingShellTopology.TORUS,
                    shape.topology());
            assertEquals(sample.equals("dome"), shape.closedBottom());
            var location = ResourceLocation.parse(definition.materials().get("surface").spec().texture());
            BufferedImage image;
            try (var stream = getClass().getClassLoader().getResourceAsStream(
                    "assets/"+location.getNamespace()+"/"+location.getPath())) {
                assertNotNull(stream, sample+" PNG must exist");
                image = ImageIO.read(stream);
            }
            assertNotNull(image);
            int texture = texture(image);
            TextureTarget target = null;
            try (var shader = shader()) {
                target = new TextureTarget(256, 256, true, false);
                Vec3[] cameras = {new Vec3(0,0,4), new Vec3(0,0,-4), new Vec3(3,0,4)};
                Matrix4f[] views = {new Matrix4f(), new Matrix4f().rotationY((float)Math.PI),
                        new Matrix4f().rotationY((float)-Math.atan(.75))};
                String[] names = {"front.png", "back.png", "angled.png"};
                var projection = new Matrix4f().perspective((float)Math.toRadians(45),1,.1f,100);
                int expectedVertices = sample.equals("dome") ? 1152 : 1024;
                for (int view = 0; view < cameras.length; view++) {
                    drawShell(target, shader, texture, image.getWidth(), image.getHeight(), shape,
                            cameras[view], views[view], projection, expectedVertices);
                    ByteBuffer pixels = pixels(target);
                    int covered = 0;
                    for (int at = 0; at < pixels.capacity(); at += 4) if (!isBackground(pixels, at)) covered++;
                    assertTrue(covered > 256*256*.03, names[view]+" must contain the actual textured shell");
                    assertBackground(pixels, 256, 127, 127, sample+" "+names[view]+" center hole");
                    savePng("ring-shell-gl", pixels, 256, sample+"-"+names[view]);
                    assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
                }
            } finally { release(target, texture); }
        }
    }

    @Test void splineGradientMatchesLiteralBodyAndCapOraclesAtFourViews() throws Exception {
        var gradient = new BufferedImage(8, 4, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 8; x++)
            gradient.setRGB(x, y, 0xff000040 | Math.round(255f*x/7)<<16 | Math.round(255f*y/3)<<8);
        int texture = texture(gradient);
        var manager = new dev.vdfrunrender.runtime.VdfRuntimeManager(4, 8192);
        TextureTarget target = null;
        try (var shader = shader()) {
            var definition = VdfLoader.load("""
                    {"vdf_version":1,"id":"test:spline_gl_gradient","parameters":{},"paths":[],
                     "geometries":[{"id":"g","kind":"SPLINE_MESH","control_points":[[0,0,0],[0,2,0]],
                       "section":"CIRCLE","section_sides":4,"width":1.0,"depth":1.0,
                       "subdivisions":2,"capped":true}],
                     "materials":[{"id":"surface","texture":"vdfrunrender:textures/vfx/orb_surface.png",
                       "color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                     "components":[{"id":"body","role":"CORE","geometry":"g","material":"surface",
                       "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":20},"drivers":[]}],
                     "composition":{"initial_phase":"p","phases":[{"id":"p","components":["body"],
                       "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                    """);
            dev.vdfrunrender.runtime.VdfDefinitionRegistry.validate(definition);
            var effect = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0,0,1), java.util.Map.of(), 499);
            manager.tick(.05);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            var renderer = new SplineMeshRenderer();
            renderer.prepare(effect, 0, effect.sample);
            // Same prepared state across views: only the camera/view changes.
            var projection = new Matrix4f().ortho(-2,2,-2,2,.1f,10);
            record View(String name, Vec3 camera, Matrix4f view) {}
            var views = new View[]{
                    new View("body-positive-x", new Vec3(4,1,0), new Matrix4f().rotationY((float)-Math.PI/2)),
                    new View("body-negative-x", new Vec3(-4,1,0), new Matrix4f().rotationY((float)Math.PI/2)),
                    new View("end-cap", new Vec3(0,4,0), new Matrix4f().rotationX((float)Math.PI/2)),
                    new View("start-cap", new Vec3(0,-2,0), new Matrix4f().rotationX((float)-Math.PI/2))};
            target = new TextureTarget(256, 256, true, false);
            for (var v : views) {
                drawSplineGl(target, shader, texture, 8, 4, renderer, effect, 0, v.camera(), v.view(), projection, 64);
                ByteBuffer pixels = pixels(target);
                if (v.name().startsWith("body")) {
                    int po = (128*256+160)*4, ne = (128*256+96)*4;
                    if (v.name().endsWith("positive-x")) {
                        assertColor(pixels, po, 96.123046875, 128.49609375, 64, v.name()+" 160,128");
                        assertColor(pixels, ne, 32.373046875, 128.49609375, 64, v.name()+" 96,128");
                    } else {
                        assertColor(pixels, po, 223.623046875, 128.49609375, 64, v.name()+" 160,128");
                        assertColor(pixels, ne, 159.873046875, 128.49609375, 64, v.name()+" 96,128");
                    }
                    assertBackground(pixels, 256, 250, 128, v.name()+" outside body");
                    assertBackground(pixels, 256, 128, 250, v.name()+" outside body");
                } else if (v.name().equals("end-cap")) {
                    int at = (144*256+144)*4;
                    assertColor(pixels, at, 160.37109375, 94.62890625, 64, v.name()+" 144,144");
                    assertBackground(pixels, 256, 200, 200, v.name()+" outside cap diamond");
                } else {
                    int at = (144*256+144)*4;
                    assertColor(pixels, at, 160.37109375, 160.37109375, 64, v.name()+" 144,144");
                    assertBackground(pixels, 256, 200, 200, v.name()+" outside cap diamond");
                }
                savePng("spline-gl", pixels, 256, "gradient-"+v.name()+".png");
                assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
            }
        } finally { release(target, texture); manager.stopAll(); }
    }

    @Test void bundledSplinePngRendersAuthoredSampleWidthBodyAndCap() throws Exception {
        Model.Definition definition;
        try (var stream = getClass().getClassLoader().getResourceAsStream(
                "assets/vdfrunrender/vdf/test/spline_texture.vdf.json")) {
            assertNotNull(stream, "bundled spline_texture asset must exist");
            definition = VdfLoader.load(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
        var shape = assertInstanceOf(Model.SplineMeshGeometry.class,
                definition.geometries().get("g").spec());
        assertEquals(3, shape.controlPoints().size());
        assertEquals(4, shape.subdivisions());
        assertEquals(8, shape.sectionSides());
        assertEquals(.5, shape.width(), 1e-12);
        assertEquals(.5, shape.depth(), 1e-12);
        assertTrue(shape.capped());
        var location = ResourceLocation.parse(definition.materials().get("surface").spec().texture());
        BufferedImage image;
        try (var stream = getClass().getClassLoader().getResourceAsStream(
                "assets/"+location.getNamespace()+"/"+location.getPath())) {
            assertNotNull(stream, "actual orb PNG must exist");
            image = ImageIO.read(stream);
        }
        assertNotNull(image);
        int texture = texture(image);
        var manager = new dev.vdfrunrender.runtime.VdfRuntimeManager(4, 8192);
        TextureTarget target = null;
        try (var shader = shader()) {
            dev.vdfrunrender.runtime.VdfDefinitionRegistry.validate(definition);
            var effect = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0,0,1), java.util.Map.of(), 499);
            manager.tick(.05);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            // Real Core-authored presentation, never helper constants.
            assertEquals(.5, effect.sample.presentation[dev.archetype.vfx.core.PresentationChannels.SPLINE_WIDTH], 1e-9);
            assertEquals(.5, effect.sample.presentation[dev.archetype.vfx.core.PresentationChannels.SPLINE_DEPTH], 1e-9);
            var renderer = new SplineMeshRenderer();
            renderer.prepare(effect, 0, effect.sample);
            var projection = new Matrix4f().perspective((float)Math.toRadians(45),1,.1f,100);
            record View(String name, Vec3 camera, Matrix4f view) {}
            var views = new View[]{
                    new View("side", new Vec3(4,1,0), new Matrix4f().rotationY((float)-Math.PI/2)),
                    new View("angled", new Vec3(3,1,4), new Matrix4f().rotationY((float)-Math.atan(.75))),
                    new View("end-cap", new Vec3(0,4,0), new Matrix4f().rotationX((float)Math.PI/2))};
            target = new TextureTarget(256, 256, true, false);
            for (var v : views) {
                drawSplineGl(target, shader, texture, image.getWidth(), image.getHeight(),
                        renderer, effect, 0, v.camera(), v.view(), projection, 320);
                ByteBuffer pixels = pixels(target);
                int covered = 0;
                for (int at = 0; at < pixels.capacity(); at += 4) if (!isBackground(pixels, at)) covered++;
                assertTrue(covered > 256*256*.03, v.name()+" must contain the actual textured spline");
                // Closed tube/cap: the center must be drawn, not a ring hole.
                assertFalse(isBackground(pixels, (128*256+128)*4), v.name()+" center must be drawn");
                savePng("spline-gl", pixels, 256, v.name()+".png");
                assertEquals(GL11C.GL_NO_ERROR, GL11C.glGetError());
            }
        } finally { release(target, texture); manager.stopAll(); }
    }

    private static void assertColor(ByteBuffer pixels, int at, double r, double g, double b, String label) {
        assertEquals(r, Byte.toUnsignedInt(pixels.get(at)), 3, label+" red oracle");
        assertEquals(g, Byte.toUnsignedInt(pixels.get(at+1)), 3, label+" green oracle");
        assertEquals(b, Byte.toUnsignedInt(pixels.get(at+2)), 3, label+" blue oracle");
        assertEquals(255, Byte.toUnsignedInt(pixels.get(at+3)), label+" alpha");
    }

    private static void drawSplineGl(TextureTarget target, ShaderInstance shader, int texture, int width, int height,
                                     SplineMeshRenderer renderer, dev.vdfrunrender.runtime.VdfInstance effect, int row,
                                     Vec3 camera, Matrix4f view, Matrix4f projection, int expectedVertices) {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, target.frameBufferId);
        GlStateManager._viewport(0,0,target.width,target.height);
        GlStateManager._disableBlend(); GL11C.glDisable(GL11C.GL_BLEND);
        GlStateManager._disableScissorTest(); GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        GlStateManager._enableDepthTest(); GL11C.glEnable(GL11C.GL_DEPTH_TEST);
        GlStateManager._depthMask(true); GL11C.glDepthMask(true);
        GlStateManager._depthFunc(GL11C.GL_LEQUAL); GL11C.glDepthFunc(GL11C.GL_LEQUAL);
        // The production spline PNG branch draws with PlaybackRenderTypes.material (NO_CULL).
        GlStateManager._disableCull(); GL11C.glDisable(GL11C.GL_CULL_FACE);
        GL11C.glDisable(GL30C.GL_FRAMEBUFFER_SRGB);
        GlStateManager._colorMask(true,true,true,true); GL11C.glColorMask(true,true,true,true);
        GlStateManager._clearColor(8f/255,12f/255,16f/255,1);
        GlStateManager._clearDepth(1);
        GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT|GL11C.GL_DEPTH_BUFFER_BIT, false);
        try (var storage = new ByteBufferBuilder(65536); var indices = new ByteBufferBuilder(65536);
             var buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC)) {
            var builder = new BufferBuilder(storage, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
            // Camera is subtracted inside submitTextured; the view is applied exactly once here.
            renderer.submitTextured(builder, effect, row, effect.sample, IDENTITY, camera, view, width, height, false);
            var mesh = builder.buildOrThrow();
            assertEquals(expectedVertices, mesh.drawState().vertexCount(), "literal spline fill count");
            mesh.sortQuads(indices, VertexSorting.ORTHOGRAPHIC_Z);
            assertNotNull(mesh.indexBuffer(), "sorted indices belong to this MeshData");
            buffer.bind(); buffer.upload(mesh);
            shader.MODEL_VIEW_MATRIX.set(new Matrix4f());
            shader.PROJECTION_MATRIX.set(projection);
            shader.COLOR_MODULATOR.set(1f,1f,1f,1f);
            assertNotNull(shader.getUniform("FogStart"));
            shader.getUniform("FogStart").set(1000f);
            shader.getUniform("FogEnd").set(2000f);
            shader.getUniform("FogColor").set(0f,0f,0f,0f);
            shader.setSampler("Sampler0", texture);
            RenderSystem.setShaderTexture(0, texture);
            try { shader.apply(); buffer.draw(); } finally { shader.clear(); VertexBuffer.unbind(); }
        }
    }

    private static void assertVertices(Model.RingShellGeometry shape, int expected, String label) {
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = shape.centerlineRadius();
        sample.geomParam1 = shape.width();
        sample.scaleX = sample.scaleY = sample.scaleZ = sample.opacity = 1;
        sample.colorR = sample.colorG = sample.colorB = 1;
        try (var storage = new ByteBufferBuilder(65536)) {
            var builder = new BufferBuilder(storage, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
            new BasicGeometryRenderer().submitTextured(builder, shape, 0, sample, IDENTITY, Vec3.ZERO,
                    new Matrix4f(), 8, 4, false);
            assertEquals(expected, builder.buildOrThrow().drawState().vertexCount(), label+" literal authored count");
        }
    }

    private static void drawShell(TextureTarget target, ShaderInstance shader, int texture, int width, int height,
                                  Model.RingShellGeometry shape, Vec3 camera, Matrix4f view,
                                  Matrix4f projection, int expectedVertices) {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, target.frameBufferId);
        GlStateManager._viewport(0,0,target.width,target.height);
        GlStateManager._disableBlend(); GL11C.glDisable(GL11C.GL_BLEND);
        GlStateManager._disableScissorTest(); GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        GlStateManager._enableDepthTest(); GL11C.glEnable(GL11C.GL_DEPTH_TEST);
        GlStateManager._depthMask(true); GL11C.glDepthMask(true);
        GlStateManager._depthFunc(GL11C.GL_LEQUAL); GL11C.glDepthFunc(GL11C.GL_LEQUAL);
        // PlaybackRenderTypes.material(...) is NO_CULL for DOME/TORUS; never duplicate backfaces.
        GlStateManager._disableCull(); GL11C.glDisable(GL11C.GL_CULL_FACE);
        GL11C.glDisable(GL30C.GL_FRAMEBUFFER_SRGB);
        GlStateManager._colorMask(true,true,true,true); GL11C.glColorMask(true,true,true,true);
        GlStateManager._clearColor(8f/255,12f/255,16f/255,1);
        GlStateManager._clearDepth(1);
        GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT|GL11C.GL_DEPTH_BUFFER_BIT, false);
        var sample = new CoreFrameInterpolator.ComponentSample();
        // Seed the sampled r/w from the actual shape (Arc defect fix); height is baked in the mesh.
        sample.geomParam0 = shape.centerlineRadius();
        sample.geomParam1 = shape.width();
        sample.scaleX = sample.scaleY = sample.scaleZ = 1;
        sample.colorR = sample.colorG = sample.colorB = sample.opacity = 1;
        try (var storage = new ByteBufferBuilder(65536); var indices = new ByteBufferBuilder(16384);
             var buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC)) {
            var builder = new BufferBuilder(storage, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
            new BasicGeometryRenderer().submitTextured(builder, shape, 0, sample, IDENTITY, camera, view, width, height, false);
            var mesh = builder.buildOrThrow();
            assertEquals(expectedVertices, mesh.drawState().vertexCount(), "independent authored shell count");
            mesh.sortQuads(indices, VertexSorting.ORTHOGRAPHIC_Z);
            assertNotNull(mesh.indexBuffer(), "sorted indices belong to this MeshData");
            buffer.bind(); buffer.upload(mesh);
            shader.MODEL_VIEW_MATRIX.set(new Matrix4f());
            shader.PROJECTION_MATRIX.set(projection);
            shader.COLOR_MODULATOR.set(1f,1f,1f,1f);
            shader.getUniform("FogStart").set(1000f);
            shader.getUniform("FogEnd").set(2000f);
            shader.getUniform("FogColor").set(0f,0f,0f,0f);
            shader.setSampler("Sampler0", texture);
            RenderSystem.setShaderTexture(0, texture);
            try { shader.apply(); buffer.draw(); } finally { shader.clear(); VertexBuffer.unbind(); }
        }
    }

    private static void savePng(String directoryName, ByteBuffer pixels, int size, String name) throws IOException {
        var image = new BufferedImage(size,size,BufferedImage.TYPE_INT_ARGB);
        for (int y=0; y<size; y++) for (int x=0; x<size; x++) {
            int at=(y*size+x)*4;
            int rgba=Byte.toUnsignedInt(pixels.get(at+3))<<24 | Byte.toUnsignedInt(pixels.get(at))<<16
                    | Byte.toUnsignedInt(pixels.get(at+1))<<8 | Byte.toUnsignedInt(pixels.get(at+2));
            image.setRGB(x,size-1-y,rgba);
        }
        String root = System.getProperty("runrender.next.project");
        if (root == null || root.isBlank()) throw new IllegalStateException("runrender.next.project is required for GL image output");
        Path directory=Path.of(root).resolve("runtime/build/reports/"+directoryName);
        Files.createDirectories(directory);
        assertTrue(ImageIO.write(image,"png",directory.resolve(name).toFile()));
    }

    private static ShaderInstance shader() throws IOException {
        return new ShaderInstance(VanillaShaderTestResources.provider(), "rendertype_beacon_beam",
                DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
    }

    private static int texture(BufferedImage image) {
        int texture = GlStateManager._genTexture();
        GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
        GlStateManager._bindTexture(texture);
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
        ByteBuffer bytes = ByteBuffer.allocateDirect(image.getWidth()*image.getHeight()*4);
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            int argb = image.getRGB(x,y);
            bytes.put((byte)(argb>>16)).put((byte)(argb>>8)).put((byte)argb).put((byte)(argb>>>24));
        }
        bytes.flip();
        GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, image.getWidth(), image.getHeight(),
                0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, bytes);
        return texture;
    }

    private static void draw(Solid solid, TextureTarget target, ShaderInstance shader, int texture, int width, int height,
                             int facets, double radius, double coneHeight, Vec3 camera, Matrix4f view, Matrix4f projection) {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, target.frameBufferId);
        GlStateManager._viewport(0,0,target.width,target.height);
        GlStateManager._disableBlend(); GL11C.glDisable(GL11C.GL_BLEND);
        GlStateManager._disableScissorTest(); GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        GlStateManager._enableDepthTest(); GL11C.glEnable(GL11C.GL_DEPTH_TEST);
        GlStateManager._depthMask(true); GL11C.glDepthMask(true);
        GlStateManager._depthFunc(GL11C.GL_LEQUAL); GL11C.glDepthFunc(GL11C.GL_LEQUAL);
        GlStateManager._enableCull(); GL11C.glEnable(GL11C.GL_CULL_FACE);
        GL11C.glFrontFace(GL11C.GL_CCW); GL11C.glCullFace(GL11C.GL_BACK);
        GL11C.glDisable(GL30C.GL_FRAMEBUFFER_SRGB);
        GlStateManager._colorMask(true,true,true,true); GL11C.glColorMask(true,true,true,true);
        GlStateManager._clearColor(8f/255,12f/255,16f/255,1);
        GlStateManager._clearDepth(1);
        GlStateManager._clear(GL11C.GL_COLOR_BUFFER_BIT|GL11C.GL_DEPTH_BUFFER_BIT, false);
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0=radius; sample.geomParam1=coneHeight;
        sample.scaleX=sample.scaleY=sample.scaleZ=1;
        sample.colorR=sample.colorG=sample.colorB=sample.opacity=1;
        try (var storage = new ByteBufferBuilder(16384); var indices = new ByteBufferBuilder(4096);
             var buffer = new VertexBuffer(VertexBuffer.Usage.DYNAMIC)) {
            var builder = new BufferBuilder(storage, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);
            if (solid == Solid.CONE) TexturedConeMesh.submit(builder, facets, sample, IDENTITY, camera, view, width, height, false);
            else TexturedPyramidMesh.submit(builder, sample, IDENTITY, camera, view, width, height, false);
            var mesh = builder.buildOrThrow();
            assertEquals(solid == Solid.CONE ? facets*8 : 20, mesh.drawState().vertexCount());
            // Own the sorted index buffer too, avoiding cached index handles from another GL context.
            mesh.sortQuads(indices, VertexSorting.ORTHOGRAPHIC_Z);
            assertNotNull(mesh.indexBuffer(), "sorted indices belong to this MeshData, not a shared GL cache");
            buffer.bind(); buffer.upload(mesh);
            shader.MODEL_VIEW_MATRIX.set(new Matrix4f());
            shader.PROJECTION_MATRIX.set(projection);
            shader.COLOR_MODULATOR.set(1f,1f,1f,1f);
            assertNotNull(shader.getUniform("FogStart"));
            shader.getUniform("FogStart").set(1000f);
            shader.getUniform("FogEnd").set(2000f);
            shader.getUniform("FogColor").set(0f,0f,0f,0f);
            shader.setSampler("Sampler0", texture);
            RenderSystem.setShaderTexture(0, texture);
            try { shader.apply(); buffer.draw(); } finally { shader.clear(); VertexBuffer.unbind(); }
        }
    }

    private static ByteBuffer pixels(TextureTarget target) {
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, target.frameBufferId);
        var pixels = ByteBuffer.allocateDirect(target.width*target.height*4);
        GL11C.glReadPixels(0,0,target.width,target.height,GL11C.GL_RGBA,GL11C.GL_UNSIGNED_BYTE,pixels);
        return pixels;
    }

    private static void save(Solid solid, ByteBuffer pixels, int size, String name) throws IOException {
        var image = new BufferedImage(size,size,BufferedImage.TYPE_INT_ARGB);
        for (int y=0; y<size; y++) for (int x=0; x<size; x++) {
            int at=(y*size+x)*4;
            int rgba=Byte.toUnsignedInt(pixels.get(at+3))<<24 | Byte.toUnsignedInt(pixels.get(at))<<16
                    | Byte.toUnsignedInt(pixels.get(at+1))<<8 | Byte.toUnsignedInt(pixels.get(at+2));
            image.setRGB(x,size-1-y,rgba);
        }
        String root = System.getProperty("runrender.next.project");
        if (root == null || root.isBlank()) throw new IllegalStateException("runrender.next.project is required for GL image output");
        Path directory=Path.of(root).resolve("runtime/build/reports/"+(solid == Solid.CONE ? "cone" : "pyramid")+"-gl");
        Files.createDirectories(directory);
        assertTrue(ImageIO.write(image,"png",directory.resolve(name).toFile()));
    }

    private static void release(TextureTarget target, int texture) {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, 0);
        try { if (target != null) target.destroyBuffers(); }
        finally { GlStateManager._deleteTexture(texture); }
    }

    private static void resetState() {
        // Reset both real state and Blaze3D caches before another test creates a fresh context.
        RenderSystem.setShaderTexture(0, 0);
        GlStateManager._activeTexture(GL13C.GL_TEXTURE0); GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
        GlStateManager._bindTexture(0); GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, 0);
        GlStateManager._disableBlend(); GL11C.glDisable(GL11C.GL_BLEND);
        GlStateManager._disableCull(); GL11C.glDisable(GL11C.GL_CULL_FACE);
        GlStateManager._disableDepthTest(); GL11C.glDisable(GL11C.GL_DEPTH_TEST);
        GlStateManager._disableScissorTest(); GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        GlStateManager._depthFunc(GL11C.GL_LESS); GL11C.glDepthFunc(GL11C.GL_LESS);
        GlStateManager._depthMask(true); GL11C.glDepthMask(true);
        GlStateManager._colorMask(true,true,true,true); GL11C.glColorMask(true,true,true,true);
        GlStateManager._clearColor(0,0,0,0); GL11C.glClearColor(0,0,0,0);
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, 0);
    }
}
