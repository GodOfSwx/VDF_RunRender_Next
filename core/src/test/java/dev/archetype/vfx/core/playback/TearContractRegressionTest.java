package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.v2.V2ClothInstance;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G3a — Tear contract, hai tầng (kế hoạch CORE_RUNTIME_REPAIR §7.G3a).
 *
 * Tầng 1 (direct low-level API): solver V2 dùng relative strain
 * (dist-rest)/rest — ghim bằng test biên 1.49/1.50/1.51 với threshold 0.5.
 *
 * Tầng 2 (authored JSON → CoreMeshPlayback adapter): tear_strain trong
 * soft_body là stretch ratio length/rest theo SoftBodySpec (1.01..100).
 * Authored 1.5 phải convert một lần tại adapter thành relative 0.5.
 * Lỗi production test này phải bắt: adapter hiện truyền raw 1.5 vào
 * relative slot, nên cùng biến dạng ratio 1.51:
 *  - hành vi đúng (authored=ratio): topology sever, activeVertex tăng;
 *  - hành vi hiện tại (raw relative): không tear → test ĐỎ ngay.
 * Truy cập instance theo cùng pattern CoreMeshPlaybackTest hiện có
 * (engine/meshes là internal — test playback contract từ phía Core).
 */
class TearContractRegressionTest {

    // ---------- Tầng 1: direct V2 low-level — relative strain ----------

    private static int verticesAfterStretch(double ratio, double authoredRelativeThreshold) {
        var cloth = new V2ClothInstance(256, 256);
        cloth.initGrid(8, 8, 2.0, 2.0, 1.0, false);
        cloth.solver.tearStrain = authoredRelativeThreshold;
        cloth.solver.gravY = 0;
        cloth.solver.damping = 0;
        cloth.solver.drag = 0;
        cloth.solver.lift = 0;
        cloth.solve(1.0 / 60.0);
        int interior = 3 * 8 + 3;
        double rest = 2.0 / 7.0;
        double shift = (ratio - 1.0) * 0.5 * rest;
        cloth.mesh.posX[interior] -= shift;
        cloth.mesh.posX[interior + 1] += shift;
        for (int i = 0; i < 2; i++) cloth.solve(1.0 / 60.0);
        return cloth.mesh.vertexCount;
    }

    @Test
    void directV2ThresholdIsRelativeStrainBoundary() {
        int base = verticesAfterStretch(1.0, 0.5);
        int at149 = verticesAfterStretch(1.49, 0.5);
        int at150 = verticesAfterStretch(1.50, 0.5);
        int at151 = verticesAfterStretch(1.51, 0.5);
        assertEquals(base, at149, "relative 0.5: ratio 1.49 (strain .49) không tear");
        assertEquals(base, at150, "relative 0.5: ratio 1.50 (strain .50) không tear — chỉ tear khi >");
        assertTrue(at151 > base, "relative 0.5: ratio 1.51 (strain .51) phải tear");
    }

    @Test
    void directV2ZeroDisablesTearing() {
        int base = verticesAfterStretch(3.0, 0.0);
        int huge = verticesAfterStretch(50.0, 0.0);
        assertEquals(base, huge, "tearStrain=0 phải tắt tear hoàn toàn, kể cả 50×rest");
    }

    // ---------- Tầng 2: authored ratio qua JSON → CoreMeshPlayback ----------

    private static Model.Definition clothWithTear(double tearStrain) {
        return VdfLoader.load("""
            {
              "vdf_version": 1,
              "id": "test:tear_contract",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_cloth",
                  "kind": "CLOTH",
                  "cloth": {
                    "v2": true,
                    "grid_width": 8,
                    "grid_height": 8,
                    "width": 2.0,
                    "height": 2.0,
                    "mass": 1.0,
                    "iterations": 1,
                    "pin": "NONE",
                    "direction": [0, 0, 1],
                    "acceleration": [0, 0, 0],
                    "stretch_compliance": 0.0,
                    "shear_compliance": 0.0,
                    "bend_compliance": 0.0,
                    "damping": 0.0,
                    "drag": 0,
                    "lift": 0,
                    "soft_body": { "tearing": true, "tear_strain": %s }
                  }
                }
              ],
              "materials": [
                { "id": "m_opaque", "color": [1,1,1,1], "blend": "OPAQUE", "lighting": "FULLBRIGHT" }
              ],
              "components": [
                {
                  "id": "cloth_comp",
                  "role": "CORE",
                  "geometry": "g_cloth",
                  "material": "m_opaque",
                  "activation_seconds": 0.0,
                  "emission": { "burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 10.0 },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [ { "id": "active", "components": ["cloth_comp"], "completion": { "kind": "ALL_COMPONENTS" } } ],
                "transitions": []
              }
            }
            """.formatted(Double.toString(tearStrain)));
    }

    private static V2ClothInstance playbackClothInstance(Model.Definition def) throws Exception {
        var inst = CoreEffectInstance.start(def);
        inst.advance(1.0 / 60.0); // kích hoạt component + build mesh
        Field engineField = CoreEffectInstance.class.getDeclaredField("engine");
        engineField.setAccessible(true);
        PlaybackEngine engine = (PlaybackEngine) engineField.get(inst);
        Field meshesField = PlaybackEngine.class.getDeclaredField("meshes");
        meshesField.setAccessible(true);
        CoreMeshPlayback meshes = (CoreMeshPlayback) meshesField.get(engine);
        return meshes.clothInstances[0];
    }

    /**
     * Contract chính: authored tear_strain là ratio. Inject biến dạng
     * ratio 1.51 (vượt ngưỡng authored 1.5) phải tear khi convert đúng;
     * hành vi hiện tại (raw) cần ratio > 2.5 mới tear.
     */
    @Test
    void authoredRatioTearsAtDeformationJustAboveAuthoredThreshold() throws Exception {
        var def = clothWithTear(1.5);
        var inst = CoreEffectInstance.start(def);
        inst.advance(1.0 / 60.0);

        Field engineField = CoreEffectInstance.class.getDeclaredField("engine");
        engineField.setAccessible(true);
        PlaybackEngine engine = (PlaybackEngine) engineField.get(inst);
        Field meshesField = PlaybackEngine.class.getDeclaredField("meshes");
        meshesField.setAccessible(true);
        CoreMeshPlayback meshes = (CoreMeshPlayback) meshesField.get(engine);
        var cloth = meshes.clothInstances[0];

        // Biến dạng có kiểm soát: tách 2 đỉnh kề trong grid 8x8 để cạnh
        // chung đạt ratio 1.51 — cao hơn authored 1.5, thấp hơn 2.5.
        int interior = 3 * 8 + 3;
        double rest = 2.0 / 7.0;
        double shift = (1.51 - 1.0) * 0.5 * rest;
        cloth.mesh.posX[interior] -= shift;
        cloth.mesh.posX[interior + 1] += shift;

        int before = cloth.mesh.vertexCount;
        for (int i = 0; i < 3; i++) cloth.solve(1.0 / 60.0);
        assertTrue(cloth.mesh.vertexCount > before,
                "authored ratio 1.5 + biến dạng 1.51×rest phải tear (convert ratio→relative tại adapter)");
    }

    /**
     * Cận dưới: biến dạng ratio 2.49 với authored 2.5 KHÔNG tear
     * (nếu adapter truyền raw, relative 2.5 cần ratio 3.5; nếu đúng
     * contract, cần ratio 2.5 — cả hai đều không tear ở 2.49, kiểm
     * tra không tear-âm-thầm khi dưới ngưỡng authored).
     */
    @Test
    void authoredRatioDoesNotTearBelowAuthoredThreshold() throws Exception {
        var def = clothWithTear(2.5);
        var inst = CoreEffectInstance.start(def);
        inst.advance(1.0 / 60.0);

        Field engineField = CoreEffectInstance.class.getDeclaredField("engine");
        engineField.setAccessible(true);
        PlaybackEngine engine = (PlaybackEngine) engineField.get(inst);
        Field meshesField = PlaybackEngine.class.getDeclaredField("meshes");
        meshesField.setAccessible(true);
        CoreMeshPlayback meshes = (CoreMeshPlayback) meshesField.get(engine);
        var cloth = meshes.clothInstances[0];

        int interior = 3 * 8 + 3;
        double rest = 2.0 / 7.0;
        double shift = (2.49 - 1.0) * 0.5 * rest;
        cloth.mesh.posX[interior] -= shift;
        cloth.mesh.posX[interior + 1] += shift;

        int before = cloth.mesh.vertexCount;
        for (int i = 0; i < 3; i++) cloth.solve(1.0 / 60.0);
        assertEquals(before, cloth.mesh.vertexCount,
                "biến dạng 2.49×rest dưới authored 2.5 không được tear");
    }

    /**
     * Topology sau tear phải publish qua MeshFrameBuffer với vertex/revision
     * tăng — quan sát qua public path, không dùng private field làm bằng chứng.
     */
    @Test
    void tearIsObservableThroughPublicSnapshotPath() throws Exception {
        var def = clothWithTear(1.5);
        var inst = CoreEffectInstance.start(def);
        inst.advance(1.0 / 60.0);

        MeshFrameBuffer before = new MeshFrameBuffer();
        inst.snapshotMeshInto(before);
        int verticesBefore = before.entry(0).activeVertexCount();

        Field engineField = CoreEffectInstance.class.getDeclaredField("engine");
        engineField.setAccessible(true);
        PlaybackEngine engine = (PlaybackEngine) engineField.get(inst);
        Field meshesField = PlaybackEngine.class.getDeclaredField("meshes");
        meshesField.setAccessible(true);
        CoreMeshPlayback meshes = (CoreMeshPlayback) meshesField.get(engine);
        var cloth = meshes.clothInstances[0];

        int interior = 3 * 8 + 3;
        double rest = 2.0 / 7.0;
        double shift = (1.51 - 1.0) * 0.5 * rest;
        cloth.mesh.posX[interior] -= shift;
        cloth.mesh.posX[interior + 1] += shift;
        for (int i = 0; i < 3; i++) cloth.solve(1.0 / 60.0);

        MeshFrameBuffer after = new MeshFrameBuffer();
        inst.snapshotMeshInto(after);
        assertTrue(after.entry(0).activeVertexCount() > verticesBefore,
                "tear phải sinh topology mới quan sát được qua snapshot public");
    }

    /**
     * Authored 0 phải tắt tear trong playback (giữ 0, không cộng/trừ).
     */
    @Test
    void authoredZeroDisablesTearInPlayback() throws Exception {
        var def = clothWithTear(0.0);
        var inst = CoreEffectInstance.start(def);
        inst.advance(1.0 / 60.0);

        Field engineField = CoreEffectInstance.class.getDeclaredField("engine");
        engineField.setAccessible(true);
        PlaybackEngine engine = (PlaybackEngine) engineField.get(inst);
        Field meshesField = PlaybackEngine.class.getDeclaredField("meshes");
        meshesField.setAccessible(true);
        CoreMeshPlayback meshes = (CoreMeshPlayback) meshesField.get(engine);
        var cloth = meshes.clothInstances[0];

        int interior = 3 * 8 + 3;
        double rest = 2.0 / 7.0;
        double shift = (5.0 - 1.0) * 0.5 * rest; // 5×rest — rất lớn
        cloth.mesh.posX[interior] -= shift;
        cloth.mesh.posX[interior + 1] += shift;

        int before = cloth.mesh.vertexCount;
        for (int i = 0; i < 3; i++) cloth.solve(1.0 / 60.0);
        assertEquals(before, cloth.mesh.vertexCount, "authored 0 phải tắt tear kể cả 5×rest");
    }

    /**
     * SoftBodySpec contract: tear_strain là ratio 1.01..100 hoặc 0;
     * ngoài range reject tại parse, không clamp hay default.
     */
    @Test
    void softBodyTearStrainRangeIsEnforced() {
        assertThrows(RuntimeException.class, () -> clothWithTear(1.005),
                "tear_strain 1.005 ngoài range ratio 1.01..100 phải bị reject");
        assertThrows(RuntimeException.class, () -> clothWithTear(100.5),
                "tear_strain 100.5 ngoài range phải bị reject");
    }
}
