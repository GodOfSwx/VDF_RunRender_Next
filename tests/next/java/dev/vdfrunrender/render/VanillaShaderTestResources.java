package dev.vdfrunrender.render;

import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.Optional;
import java.util.zip.ZipFile;

/** Pinned vanilla shader resources for isolated GL tests without a Minecraft world. */
final class VanillaShaderTestResources {
    private static final PackResources PACK = (PackResources) Proxy.newProxyInstance(
            PackResources.class.getClassLoader(), new Class<?>[]{PackResources.class},
            (proxy, method, args) -> "packId".equals(method.getName()) ? "minecraft" : null);

    private VanillaShaderTestResources() {}

    static ResourceProvider provider() {
        return location -> {
            String path = "assets/" + location.getNamespace() + "/" + location.getPath();
            try (InputStream stream = VanillaShaderTestResources.class.getClassLoader().getResourceAsStream(path)) {
                if (stream != null) return resource(stream.readAllBytes());
            } catch (IOException unavailable) { /* Try the pinned resource jar below. */ }
            String root = System.getProperty("runrender.next.project");
            if (root == null || root.isBlank()) throw new IllegalStateException("runrender.next.project is required");
            var jar = Path.of(root).resolve("runtime/build/moddev/artifacts/neoforge-21.1.244-client-extra-aka-minecraft-resources.jar").toFile();
            if (!jar.isFile()) return Optional.empty();
            try (ZipFile zip = new ZipFile(jar)) {
                var entry = zip.getEntry(path);
                if (entry == null) return Optional.empty();
                try (InputStream stream = zip.getInputStream(entry)) { return resource(stream.readAllBytes()); }
            } catch (IOException unavailable) { return Optional.empty(); }
        };
    }

    private static Optional<Resource> resource(byte[] bytes) {
        return Optional.of(new Resource(PACK, () -> new ByteArrayInputStream(bytes)));
    }
}
