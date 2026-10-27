package dev.vdfrunrender.runtime;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.BufferedInputStream;
import java.util.Arrays;
import java.util.Optional;

/** CPU-only resource validation; Minecraft owns texture upload, caching and reload. */
public final class TextureResources {
    private static final byte[] PNG={(byte)137,80,78,71,13,10,26,10};
    private TextureResources(){}
    public static ResourceLocation location(String reference) {
        if(reference==null)return null;
        var id=ResourceLocation.parse(reference);
        if(!id.getPath().startsWith("textures/")||!id.getPath().endsWith(".png"))
            throw new IllegalArgumentException("Texture must reference <namespace>:textures/<path>.png: "+reference);
        return id;
    }
    public record ImageInfo(int width,int height,Optional<String> problem) {
        static ImageInfo error(String message){return new ImageInfo(0,0,Optional.of(message));}
    }
    /** Cold material fallback for old instances whose texture is no longer referenced by current JSON. */
    public static ImageInfo cachedInfo(java.util.Map<ResourceLocation,ImageInfo> checked,ResourceManager resources,ResourceLocation id) {
        return checked.computeIfAbsent(id,key->inspect(resources,key));
    }
    public static Optional<String> problem(ResourceManager resources,ResourceLocation id) {return inspect(resources,id).problem();}
    public static ImageInfo inspect(ResourceManager resources,ResourceLocation id) {
        var resource=resources.getResource(id);
        if(resource.isEmpty())return ImageInfo.error("Missing PNG texture: "+id);
        try(var input=new BufferedInputStream(resource.get().open())) {
            input.mark(8);byte[] signature=input.readNBytes(8);input.reset();
            if(!Arrays.equals(signature,PNG))return ImageInfo.error("Invalid PNG texture: "+id);
            try(var imageInput=new MemoryCacheImageInputStream(input)) {
                var reader=ImageIO.getImageReadersByFormatName("png").next();
                try {
                    reader.setInput(imageInput,true,true);var image=reader.read(0);
                    int width=image.getWidth(),height=image.getHeight();image.flush();
                    if(width<1||height<1)return ImageInfo.error("Unreadable PNG texture: "+id);
                    return new ImageInfo(width,height,Optional.empty());
                } finally {reader.dispose();}
            }
        } catch(Exception failure){return ImageInfo.error("Cannot read PNG texture "+id+": "+failure.getMessage());}
    }
}
