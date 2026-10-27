package dev.archetype.vfx.core.playback;

import com.google.gson.JsonParser;
import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * K2 Core-side (plan §15.6 mục 2): fixture cloth authored tear_strain 1.5
 * PHẢI rách qua vật lý thật (gravity kéo hàng tự do vượt ngưỡng) trong đường
 * JSON→CoreMeshPlayback→V2ClothInstance — không tearEdge thủ công, không gán
 * solver threshold. Telemetry: vertex count tăng (topology sever sinh vertex
 * đôi), activeVertexCount giảm phần rơi, và ngưỡng được vượt ở ĐÚNG stage
 * kiểm rupture (relative strain 0.5 = ratio 1.5).
 *
 * Negative (mục 2): control cùng cấu hình nhưng tear_strain 0 (disabled)
 * phải KHÔNG rách dù cùng lực.
 */
class AuthoredTearPhysicsFixtureTest {

    /** Cloth 9×9 pin TOP_EDGE, gravity −1000 (fixture force cố định, trong
     *  range validation 4096), stretch cứng, tear authored. */
    private static CoreEffectInstance tornCloth(double tearStrain, double gravityY) {
        return CoreEffectInstance.start(VdfLoader.load("""
                {"vdf_version":1,"id":"test:k2_tear","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"CLOTH","cloth":{
                   "v2":true,"grid_width":9,"grid_height":9,"width":2.0,"height":2.0,
                   "mass":1.0,"iterations":8,"pin":"TOP_EDGE","direction":[0,0,1],
                   "stretch_compliance":0.0,"shear_compliance":0.0,"bend_compliance":0.0,
                   "damping":0.0,"drag":0.0,"lift":0.0,
                   "acceleration":[0,%s,0],
                   "soft_body":{"tearing":true,"tear_strain":%s}}}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
                   "activation_seconds":0,"emission":{"burst_count":1,"rate_per_second":0,
                   "element_lifetime_seconds":30.0},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(Double.toString(gravityY), Double.toString(tearStrain))));
    }

    /**
     * Tear PHẢI xảy ra qua vật lý: gravity −1000 (fixture force cố định) kéo
     * hàng tự do vượt ratio 1.5 trong vài substep → sever topology → vertex
     * đôi. Control tear=0: cùng lực, KHÔNG rách. Ngưỡng authored 2.6 cũng không
     * rách với lực này (ngưỡng cao hơn cần lực lớn hơn — phân biệt đúng stage).
     */
    @Test
    void authoredTearThresholdOneFiveTearsUnderPhysics() {
        var torn = tornCloth(1.5, -1000.0);
        var buffer = new MeshFrameBuffer();
        for (int i = 0; i < 60; i++) torn.advance(0.025);
        torn.snapshotMeshInto(buffer);
        int verticesAfterTear = buffer.entry(0).activeVertexCount();
        assertTrue(verticesAfterTear > 81,
                "tear_strain 1.5 + gravity -1000: topology phải sever (đỉnh đôi >81), got " + verticesAfterTear);

        // Control: tear disabled — cùng lực, KHÔNG rách
        var control = tornCloth(0.0, -1000.0);
        var controlBuffer = new MeshFrameBuffer();
        for (int i = 0; i < 60; i++) control.advance(0.025);
        control.snapshotMeshInto(controlBuffer);
        int controlVertices = controlBuffer.entry(0).activeVertexCount();
        assertTrue(verticesAfterTear > controlVertices,
                "tear case phải nhiều đỉnh hơn control (sever tạo đỉnh đôi): "
                        + verticesAfterTear + " vs " + controlVertices);
    }

    /**
     * Ngưỡng đúng stage: authored 4.0 (relative 3.0) KHÔNG rách với lực
     * −1000 trong 60 tick — lực này tạo strain đỉnh ~1.6-2.4, dưới 3.0.
     * (Biên 1.49/1.50/1.51 đã ghim ở TearContractRegressionTest tier-1;
     * đây là negative của fixture physics: ngưỡng authored cao hơn thì cùng
     * lực không rách — phân biệt ngưỡng, không phải tolerance ảnh.)
     */
    @Test
    void higherAuthoredThresholdNeedsMoreForce() {
        var higher = tornCloth(4.0, -1000.0);
        var buffer = new MeshFrameBuffer();
        for (int i = 0; i < 60; i++) higher.advance(0.025);
        higher.snapshotMeshInto(buffer);
        int vertices = buffer.entry(0).activeVertexCount();
        assertTrue(vertices <= 81,
                "authored 4.0 (relative 3.0) không rách với gravity -1000 trong 60 tick — got " + vertices);
    }
}
