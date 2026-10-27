package dev.vdfrunrender.render;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.MultiBufferSource;
import org.joml.Matrix4f;
import java.util.List;
public interface RenderBackend {
    void render(List<VdfInstance> effects,Camera camera,float partial,MultiBufferSource.BufferSource buffers,Matrix4f worldView);
    default void render(List<VdfInstance> effects,Camera camera,float partial,MultiBufferSource.BufferSource buffers,Matrix4f worldView,net.minecraft.client.renderer.culling.Frustum frustum){render(effects,camera,partial,buffers,worldView);}
    default void render(List<VdfInstance> effects,Camera camera,float partial,MultiBufferSource.BufferSource buffers,Matrix4f worldView,net.minecraft.client.renderer.culling.Frustum frustum,Matrix4f projection,int height){render(effects,camera,partial,buffers,worldView,frustum);}
}
