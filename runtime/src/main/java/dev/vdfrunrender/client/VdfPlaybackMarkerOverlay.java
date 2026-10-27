package dev.vdfrunrender.client;

import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** World-anchored XYZ gizmo drawn in the HUD; no GL or RenderSystem matrix state is changed. */
public final class VdfPlaybackMarkerOverlay {
    private static final Matrix4f VIEW = new Matrix4f(), PROJECTION = new Matrix4f();
    private static final String[] AXIS_NAMES={"X","Y","Z"};
    private static final VdfPlaybackGizmoProjection.Segment[] SEGMENTS=new VdfPlaybackGizmoProjection.Segment[3];
    private static final int[] COLORS = {0xFFE89E99, 0xFFA0D4AA, 0xFF9BBFEC};
    private static Vec3 camera;
    private static Object world;
    private static float partialTick;
    private static boolean valid;
    private VdfPlaybackMarkerOverlay() {}
    public static void capture(Vec3 cameraPosition, Matrix4f view, Matrix4f projection, float partial, Object level) {
        valid = cameraPosition != null && view != null && projection != null && level != null;
        if (!valid) { clear(); return; }
        camera = cameraPosition; world = level; partialTick = partial;
        VIEW.set(view); PROJECTION.set(projection);
    }
    public static void clear() { valid = false; camera = null; world = null; }
    /** Placement anchor, fixed or attached; independent of animated CORE components. */
    public static Vec3 samplePosition(VdfInstance instance, float partial) {
        return instance == null ? null : instance.placementPosition(partial);
    }
    public static void renderHud(GuiGraphics graphics) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.screen == null && !mc.options.hideGui)
            graphics.drawManaged(()->render(graphics, false, false, mc.getWindow().getGuiScaledWidth()));
    }
    public static void render(GuiGraphics graphics, boolean panelOpen, boolean adjusting, int visibleRight) {
        Minecraft mc = Minecraft.getInstance();
        var controller = VdfPlaybackBrowserController.INSTANCE;
        if (!valid || mc == null || mc.player == null || mc.level == null || world != mc.level
                || !controller.isMarkerEnabled() || controller.getMode() != VdfPlaybackBrowserController.ContextMode.PLAYER_MODEL) return;
        var preview = adjusting ? null : controller.selectedPreview();
        if(preview!=null)preview.prepareRender(partialTick);
        Vec3 active = samplePosition(preview, partialTick);
        if (!panelOpen && active == null) return;
        float viewYaw = preview != null ? preview.placementYaw() : mc.player.getViewYRot(partialTick);
        Vec3 point = active != null ? active : controller.previewPoint(mc.player,partialTick);
        String name = "XYZ";
        int width = mc.getWindow().getGuiScaledWidth(), height = mc.getWindow().getGuiScaledHeight();
        var projected = VdfPlaybackGizmoProjection.project(point, camera, VIEW, PROJECTION, width, height, visibleRight);
        if (projected == null) return;
        if (!projected.visible()) {
            String direction = projected.x() <= 14 ? "←" : projected.x() >= visibleRight-14 ? "→" : projected.y() > height/2.0 ? "↓" : "↑";
            label(graphics, name + (projected.behind() ? " · phía sau " : " · ngoài khung ") + direction,
                    projected.x(), projected.y(), width, height, visibleRight, 0xFFE1EAF6);
            return;
        }
        int centerX = (int)Math.round(projected.x()), centerY = (int)Math.round(projected.y());
        for (int axis = 0; axis < 3; axis++) {
            var offset = VdfPlaybackPlacement.modelOffset(axis == 0 ? 0.65 : 0, axis == 1 ? 0.65 : 0, axis == 2 ? 0.65 : 0);
            Vec3 end = preview!=null?preview.placementAxisPoint(axis,.65,partialTick):VdfPlaybackPlacement.offsetFromPlayerAxes(point, viewYaw, offset);
            var segment = VdfPlaybackGizmoProjection.segment(point, end, camera, VIEW, PROJECTION, width, height, visibleRight);
            SEGMENTS[axis]=segment;
            if (segment != null) line(graphics, segment, COLORS[axis]);
        }
        graphics.fill(centerX-1, centerY-1, centerX+2, centerY+2, 0xFFF0F5FF);
        for(int axis=0;axis<3;axis++){var segment=SEGMENTS[axis];if(segment!=null)label(graphics,AXIS_NAMES[axis],segment.x2(),segment.y2(),width,height,visibleRight,COLORS[axis]);}
        label(graphics, name, centerX, centerY+12, width, height, visibleRight, 0xFFE1EAF6);
    }
    private static void line(GuiGraphics graphics, VdfPlaybackGizmoProjection.Segment line, int color) {
        double dx = line.x2()-line.x1(), dy = line.y2()-line.y1();
        double length = Math.hypot(dx, dy);
        if (length < 1e-6) {
            int x = (int)Math.round(line.x1()), y = (int)Math.round(line.y1());
            graphics.fill(x-1, y-1, x+1, y+1, color);
            return;
        }
        // One two-pixel-wide quad per axis. GuiGraphics.fill flushes immediately
        // outside managed rendering; rasterizing every pixel caused hundreds of submissions.
        float nx = (float)(-dy/length), ny = (float)(dx/length);
        float x1 = (float)line.x1(), y1 = (float)line.y1();
        float x2 = (float)line.x2(), y2 = (float)line.y2();
        var matrix = graphics.pose().last().pose();
        var vertices = graphics.bufferSource().getBuffer(net.minecraft.client.renderer.RenderType.gui());
        // Match GuiGraphics.fill winding; the opposite order culls the colored axes.
        vertices.addVertex(matrix, x1-nx, y1-ny, 0).setColor(color);
        vertices.addVertex(matrix, x1+nx, y1+ny, 0).setColor(color);
        vertices.addVertex(matrix, x2+nx, y2+ny, 0).setColor(color);
        vertices.addVertex(matrix, x2-nx, y2-ny, 0).setColor(color);
    }
    private static void label(GuiGraphics graphics, String text, double pointX, double pointY, int width, int height, int right, int color) {
        var font = Minecraft.getInstance().font;
        int x=(int)Math.clamp(pointX+5, 3, Math.max(3, Math.min(width,right)-font.width(text)-3));
        int y=(int)Math.clamp(pointY+3, 3, Math.max(3,height-12));
        graphics.drawString(font, text, x, y, color, true);
    }
}
