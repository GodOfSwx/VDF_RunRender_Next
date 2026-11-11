package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;

import java.util.List;

/**
 * Fixed content for the volume client probe.
 *
 * <p>Cases use the assets that actually ship under {@code vdf/volume_test/}, loaded from the
 * resource tree rather than re-authored here. A probe that tested hand-written documents would
 * verify the renderer against content no player can reach.
 *
 * <p>Case names describe what is being checked rather than which asset is used:
 * <ul>
 *   <li>{@code single} - one sphere; the baseline that emission is visible at all</li>
 *   <li>{@code shapes} - sphere and cylinder side by side; the field follows the authored shape</li>
 *   <li>{@code stack} - two overlapping spheres at different depths; the slice stack survives
 *       compositing instead of collapsing to one flat disc</li>
 * </ul>
 */
public final class VolumeProbeFixtures {
    public static final long SEED = 499L;
    public static final List<String> CASES = List.of("single", "shapes", "stack");

    /**
     * Assets are read through the class loader, not the filesystem.
     *
     * <p>The probe client runs with {@code run-world-probe} as its working directory, so a relative
     * path to {@code src/} resolves nowhere. The asset is also on the runtime classpath as a
     * resource, which is where the real registry reads it from - using the same route keeps the
     * probe honest about what actually ships.
     */
    private static final String ROOT = "/assets/vdfrunrender/vdf/volume_test/";

    private VolumeProbeFixtures() {}

    /** Asset file stems, in draw order, for a case. */
    public static List<String> assets(String name) {
        return switch (name) {
            case "single" -> List.of("sphere");
            case "shapes" -> List.of("sphere", "cylinder");
            case "stack" -> List.of("overlap", "occlusion_cube");
            default -> throw new IllegalArgumentException("Unknown volume probe case: " + name);
        };
    }

    /**
     * Depth spacing between assets in a case, in blocks.
     *
     * <p>Wide enough that the volumes do not occupy the same pixels by accident in {@code shapes},
     * and deliberately narrow in {@code stack} so the two assets' slice stacks have to composite.
     *
     * <p>Note what {@code stack} actually contains: {@code overlap} is already two concentric volume
     * fields (red 0.95, cyan 0.75) authored in a single asset, so this case renders three translucent
     * fields plus the cube occluder inside {@code occlusion_cube}. The overlap itself is not new and is
     * covered at the GL layer by VolumeSliceGlPassTest's O11 optical oracle; what this case adds is the
     * same content going through the real client's flush path at 1280x800.
     */
    public static double spacing(String name) {
        return switch (name) {
            case "shapes" -> 6.0;
            case "stack" -> 0.8;
            default -> 0.0;
        };
    }

    /**
     * Dominant colour channel the case must show, or {@code null} when it mixes hues.
     *
     * <p>Derived from the authored material colours, not chosen to match what was measured:
     * {@code sphere} authors (0.12, 0.72, 1.0) so blue must dominate, {@code cylinder} authors
     * (1.0, 0.32, 0.06) so red must. Cases that draw two differently-coloured assets on purpose
     * cannot have a single dominant channel, and claiming one would make the check meaningless.
     */
    public static String expectedDominantChannel(String name) {
        return switch (name) {
            case "single" -> "blue";   // sphere:  (0.12, 0.72, 1.00)
            case "shapes" -> null;     // sphere + cylinder: blue and red both intended
            case "stack" -> null;      // three fields (red + cyan from overlap, blue from occlusion_cube) plus a cube occluder
            default -> throw new IllegalArgumentException("Unknown volume probe case: " + name);
        };
    }

    public static Model.Definition definition(String asset) {
        String path = ROOT + asset + ".vdf.json";
        try (var stream = VolumeProbeFixtures.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("No such volume asset: " + path);
            return VdfLoader.load(new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("Cannot read volume asset " + asset, failure);
        }
    }
}
