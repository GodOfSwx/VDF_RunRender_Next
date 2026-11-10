package dev.vdfrunrender.render;

import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class DistortionProductionProbeFixturesTest {
    @Test void manualIdeRunsPreservePreviousCaptures(@TempDir Path root) throws Exception {
        var first=DistortionProductionRenderProbe.outputDirectory(root,null);
        Files.writeString(first.resolve("evidence.txt"),"keep");
        var second=DistortionProductionRenderProbe.outputDirectory(root,null);
        assertNotEquals(first,second);
        assertEquals("keep",Files.readString(first.resolve("evidence.txt")));
        var explicit=root.resolve("launcher-run");
        assertEquals(explicit,DistortionProductionRenderProbe.outputDirectory(root,explicit.toString()));
    }

    @Test void everySolverUsesNormalAdmissionAndProducesClippedPayloadWithNonUniformScale() {
        var manager = new VdfRuntimeManager(8, 8192);
        var pipeline = new DistortionRenderPipeline();
        var view = new Matrix4f();
        var projection = new Matrix4f().perspective((float)Math.toRadians(70), 1.6f, .05f, 1000);
        try {
            for (String kind : DistortionProbeFixtures.kinds("multi")) {
                var definition = DistortionProbeFixtures.definition(kind);
                VdfDefinitionRegistry.validate(definition);
                double depth = kind.equals("mach") ? 15 : 12;
                var effect = manager.playDefinition(definition, new Vec3(0, 0, -depth), new Vec3(0, 0, -1), Map.of(), DistortionProbeFixtures.SEED);
                for (int tick=0; tick<10; tick++) effect.tick(.05);
                effect.sampleComponent(0, 1);
                assertEquals(1.1, effect.sample.scaleX, 1e-9);
                assertEquals(.9, effect.sample.scaleY, 1e-9);
                pipeline.beginFrame();
                pipeline.prepare(effect, 0, effect.sample, view, projection, Vec3.ZERO);
                int count = pipeline.preparedSubmittedVertices(effect, 0);
                assertTrue(count > 0, kind + " must produce real clipped geometry");
                if (kind.equals("mach")) {
                    var vertices = pipeline.submittedVertices(effect, 0);
                    double maxAxisShift = 0;
                    for (int i = 0; i < count; i++) {
                        var v = vertices[i];
                        maxAxisShift = Math.max(maxAxisShift,
                                Math.max(Math.abs(v.uDisplaced - v.uBase) * 1280,
                                         Math.abs(v.vDisplaced - v.vBase) * 800));
                    }
                    assertTrue(maxAxisShift > 0.5, "Mach probe must be able to sample a neighboring texel");
                }
            }
        } finally { manager.stopAll(); }
    }

    @Test void lifecycleCasesKeepTheExpectedSolverSetAndRejectTypos() {
        assertEquals(java.util.List.of("ring", "rift", "mach", "multi", "resize", "reset"), DistortionProbeFixtures.CASES);
        assertEquals(3, DistortionProbeFixtures.kinds("resize").size());
        assertEquals(java.util.List.of("ring"), DistortionProbeFixtures.kinds("reset"));
        assertThrows(IllegalArgumentException.class, () -> DistortionProbeFixtures.kinds("typo"));
        assertThrows(IllegalArgumentException.class, () -> DistortionProbeFixtures.definition("typo"));
    }
}
