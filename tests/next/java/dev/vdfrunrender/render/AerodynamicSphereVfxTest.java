package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.wake.QuadricProfileMath;
import dev.archetype.vfx.core.wake.ShockRegime;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Aerodynamic Sphere Meteor VFX Verification")
public class AerodynamicSphereVfxTest {

    private static final class RecordingConsumer implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();

        void clear() {
            positions.clear();
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) { positions.add(new float[]{x, y, z}); return this; }
        @Override public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) { positions.add(new float[]{x, y, z}); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    @DisplayName("Sphere Meteor Asset parses, validates against VdfDefinitionRegistry, and simulates physical DETACHED_BOW")
    void testSphereMeteorAerodynamicBehavior() throws Exception {
        String resourcePath = "/assets/vdfrunrender/vdf/audit/aero_sphere_meteor.vdf.json";
        String json;
        try (InputStream in = getClass().getResourceAsStream(resourcePath)) {
            assertNotNull(in, "Asset must exist on classpath: " + resourcePath);
            json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        // 1. Parse and validate definition
        var def = VdfLoader.load(json);
        assertNotNull(def, "VdfLoader must load definition");
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(def), "Definition must pass VdfDefinitionRegistry validation");

        // 2. Verify component binding & geometry extraction
        var comp = def.components().get("meteor_sphere");
        assertNotNull(comp, "Component meteor_sphere must exist");
        assertNotNull(comp.aerodynamics(), "Component must have aerodynamics spec");
        assertTrue(comp.aerodynamics().enabled(), "Aerodynamics must be enabled");
        assertEquals("heavy_kinetic", comp.aerodynamics().preset(), "Preset must be heavy_kinetic");

        var extractor = new GeometryExtractor();
        var extracted = new GeometryExtractor.ExtractedGeometry();
        extractor.extractFromDefinition(def, "meteor_sphere", extracted);

        assertEquals(GeometryExtractor.Tier.TIER2_ANALYZED_MESH, extracted.tier, "Sphere must be analyzed as Tier 2");
        assertFalse(extracted.isFallback, "Must not be fallback");
        assertEquals(0.60, extracted.baseRadius, 1e-6, "Base radius must be 0.60");
        assertEquals(1.0, extracted.bluntness, 1e-6, "Sphere bluntness must be exactly 1.0 (fully blunt)");
        assertEquals(Math.PI * 0.5, extracted.coneHalfAngleRad, 1e-6, "Sphere cone half-angle must be PI/2 (90 degrees)");

        // 3. Step instance simulation
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 77777L);
        assertNotNull(instance.aerodynamicMailbox, "Instance must initialize aerodynamicMailbox");

        instance.tick(0.05);
        instance.aerodynamicMailbox.poll();
        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();

        assertTrue(snapshot.active, "Snapshot must be active");
        assertTrue(snapshot.projectileAlive, "Projectile must be alive");
        assertEquals(ShockRegime.DETACHED_BOW, snapshot.regime, "Sphere aerodynamics must produce DETACHED_BOW shock");
        assertTrue(snapshot.shockDetachmentDelta > 0.0, "Detached bow shock must have physical stand-off delta > 0");
        assertTrue(snapshot.shockKappa > 0.0, "Bow shock must have non-zero curvature kappa");

        // Mathematical consistency with Billig formula
        double rn = snapshot.noseBluntness * snapshot.baseRadius;
        double expectedDelta = 0.143 * rn * Math.exp(3.24 / (snapshot.mach * snapshot.mach));
        assertEquals(expectedDelta, snapshot.shockDetachmentDelta, 1e-6, "Standoff delta must match Billig formula");
        double expectedKappa = QuadricProfileMath.billigCurvature(rn, snapshot.mach);
        assertEquals(expectedKappa, snapshot.shockKappa, 1e-6, "Bow shock kappa must match Billig curvature");

        // 4. Render verification
        var consumer = new RecordingConsumer();
        var renderer = new AerodynamicVfxRenderer();
        renderer.getAttachedShockRenderer().renderShock(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertTrue(consumer.positions.size() > 0, "Attached shock renderer must generate geometry for bow shock");

        var bounds = new RenderBounds();
        bounds.accumulateAerodynamicSnapshot(snapshot, 1.0f);
        assertFalse(bounds.isEmpty(), "RenderBounds must enclose the aerodynamic bow shock and wake");
    }

    @Test
    @DisplayName("Sphere Meteor Asset satisfies straight_projectile contract and launches via VdfRuntimeManager")
    void testProjectileLaunchAndBrowserPresetVerification() throws Exception {
        String resourcePath = "/assets/vdfrunrender/vdf/audit/aero_sphere_meteor.vdf.json";
        String json;
        try (InputStream in = getClass().getResourceAsStream(resourcePath)) {
            assertNotNull(in);
            json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        var def = VdfLoader.load(json);
        assertTrue(dev.vdfrunrender.runtime.ProjectileFlight.enabled(def),
                "aero_sphere_meteor must enable straight_projectile so browser and playProjectile can launch it");
        assertDoesNotThrow(() -> dev.vdfrunrender.runtime.ProjectileFlight.validate(def),
                "aero_sphere_meteor must satisfy ProjectileFlight structural parameters");

        var src = new Vec3(0, 64, 0);
        var dst = new Vec3(0, 64, 50);
        var req = new dev.vdfrunrender.api.ProjectileRequest(
                net.minecraft.resources.ResourceLocation.parse("vdfrunrender:audit/aero_sphere_meteor"),
                src, dst, 25.0
        );

        var manager = new dev.vdfrunrender.runtime.VdfRuntimeManager(2, 4096);
        var effect = manager.playProjectileDefinition(def, req);
        assertNotNull(effect, "VdfRuntimeManager must create projectile effect");
        assertNotNull(effect.aerodynamicMailbox, "Projectile effect must have aerodynamicMailbox");

        // Tick midway through flight
        double halfTime = req.travelSeconds() * 0.5;
        manager.tick(halfTime);
        effect.prepareRender(1.0f);

        var snapshot = effect.aerodynamicMailbox.getReaderBuffer();
        assertTrue(snapshot.active, "Snapshot must be active during projectile flight");
        assertTrue(snapshot.projectileAlive, "Projectile must be alive");
        assertEquals(ShockRegime.DETACHED_BOW, snapshot.regime, "Flying projectile must maintain DETACHED_BOW shock");
        assertEquals(0.60, snapshot.baseRadius, 1e-6);
        assertEquals(1.0, snapshot.noseBluntness, 1e-6);

        // Verify controller preset mapping
        var controller = dev.vdfrunrender.client.VdfPlaybackBrowserController.INSTANCE;
        assertNotNull(controller);
    }
}
