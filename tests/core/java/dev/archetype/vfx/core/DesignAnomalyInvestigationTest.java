package dev.archetype.vfx.core;

import dev.archetype.vfx.core.expression.ExpressionCompilation;
import dev.archetype.vfx.core.v2.V2ClothInstance;
import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Năm nghi vấn thiết kế cần kiểm chứng bằng hành vi, không bằng đọc code.
 * Mỗi test khẳng định hành vi ĐÚNG; test đỏ = nghi vấn được xác nhận.
 */
class DesignAnomalyInvestigationTest {

    private static final String CUBE_PARAM_JSON = """
            {
              "vdf_version": 1,
              "id": "probe_cube_param",
              "parameters": {
                "cube_size": {"default": 2.0, "min": 0.1, "max": 1000.0, "mutability": "RUNTIME"}
              },
              "paths": [
                {"id": "origin", "kind": "LINEAR", "space": "WORLD", "start": [0,0,0], "end": [0,0,0]}
              ],
              "geometries": [
                {"id": "cube", "kind": "CUBE", "size": {"parameter": "cube_size"}}
              ],
              "materials": [
                {"id": "mat", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}
              ],
              "components": [
                {"id": "c", "role": "CORE", "geometry": "cube", "material": "mat", "path": "origin",
                 "activation_seconds": 0, "drivers": [],
                 "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 10.0}}
              ],
              "composition": {
                "initial_phase": "main",
                "phases": [{"id": "main", "components": ["c"], "completion": {"kind": "ALL_COMPONENTS"}}],
                "transitions": []
              }
            }
            """;

    private static String example(String name) throws Exception {
        for (String candidate : new String[]{"examples/" + name, "core/examples/" + name}) {
            Path path = Path.of(candidate);
            if (Files.exists(path)) return Files.readString(path);
        }
        throw new IllegalStateException("Missing example " + name);
    }

    /** Nghi vấn 1: normalize nằm trong biểu thức lồng bị bỏ qua, kết quả không còn độ dài 1. */
    @Test
    void nestedNormalizeIsRejectedInsteadOfSilentlyIgnored() {
        var nested = new VectorExpression.Add(
                new VectorExpression.Normalize(new VectorExpression.Constant(new Model.Vec3(3, 4, 0))),
                new VectorExpression.Constant(Model.Vec3.ZERO));

        var error = assertThrows(CoreException.class,
                () -> ExpressionCompilation.compileVectorAst(nested),
                "normalize lồng không thể biểu diễn bằng ScalarProgram nên phải bị từ chối rõ ràng");
        assertEquals("CORE_EXPR_NORMALIZE_NESTED", error.code());

        var root = new VectorExpression.Normalize(new VectorExpression.Constant(new Model.Vec3(3, 4, 0)));
        var value = ExpressionCompilation.compileVectorAst(root).constantValue();
        assertEquals(0.6, value.x(), 1e-9, "normalize ở gốc vẫn phải hoạt động");
        assertEquals(0.8, value.y(), 1e-9);
    }

    /** Nghi vấn 2: update parameter vượt dải geometry phải bị từ chối TRƯỚC khi commit. */
    @Test
    void invalidGeometryParameterIsRejectedBeforeCommit() throws Exception {
        var definition = VdfLoader.load(CUBE_PARAM_JSON);
        var effect = CoreEffectInstance.start(definition);
        var frame = effect.newFrameBuffer();
        effect.snapshotInto(frame);

        var error = assertThrows(CoreException.class,
                () -> effect.updateParameters(Map.of("cube_size", 200.0)),
                "cube_size=200 vượt dải (0,100] phải bị từ chối ngay, không đợi snapshot");
        System.out.println("[probe] cube_size rejection code = " + error.code());

        double timeBefore = effect.effectTimeSeconds();
        effect.snapshotInto(frame);
        assertEquals(timeBefore, effect.effectTimeSeconds(), 0.0, "state phải nguyên vẹn sau update bị từ chối");
        assertEquals("c", frame.ids[0], "component vẫn phải đọc được sau update bị từ chối");
    }

    /** Nghi vấn 3: API snapshot không được thay đổi state authoritative. */
    @Test
    void snapshotDoesNotMutateAuthoritativeState() throws Exception {
        var definition = VdfLoader.load(example("particle_simulation.vdf.json"));
        var effect = CoreEffectInstance.start(definition);
        for (int i = 0; i < 10; i++) effect.advance(0.05);

        var particles = effect.newParticleFrameBuffer();
        String before = effect.exportCheckpointJson();
        effect.snapshotParticlesInto(particles);
        effect.snapshotParticlesInto(particles);
        effect.snapshotParticlesInto(particles);
        String after = effect.exportCheckpointJson();

        assertEquals(before, after, "snapshot lặp lại không được đổi state authoritative");
    }

    /**
     * Nghi vấn 4: tear_strain được SoftBodySpec công bố là "stretch ratio" (1.01..100),
     * nhưng DynamicXpbdCloth so theo strain tương đối. Test này ghim hành vi HIỆN TẠI
     * để cuộc quyết định contract là có chủ đích, không phải vô tình.
     */
    @Test
    void tearStrainCurrentlyMeansRelativeStrainNotStretchRatio() {
        int base = verticesAfterStretch(1.0);
        int at22 = verticesAfterStretch(2.2);
        int at27 = verticesAfterStretch(2.7);
        System.out.println("[probe] tear vertices base=" + base + " 2.2x=" + at22 + " 2.7x=" + at27);
        assertEquals(base, at22,
                "với tear_strain=1.5 hiện tại, 2.2x rest (strain 1.2) KHÔNG rách");
        assertTrue(at27 > base,
                "với cùng ngưỡng, 2.7x rest (strain 1.7) phải rách (tạo vertex đôi)");
    }

    private static int verticesAfterStretch(double ratio) {
        var cloth = new V2ClothInstance(256, 256);
        cloth.initGrid(8, 8, 2.0, 2.0, 1.0, false);
        cloth.solver.tearStrain = 1.5;
        cloth.solve(1.0 / 60.0); // flush pending constraint rebuild so rest lengths are the authored ones
        int interior = 3 * 8 + 3;
        double rest = 2.0 / 7.0;
        double shift = (ratio - 1.0) * 0.5 * rest; // hai đỉnh kề tách đối xứng: cạnh chung đạt ratio
        cloth.mesh.posX[interior] -= shift;
        cloth.mesh.posX[interior + 1] += shift;
        for (int i = 0; i < 2; i++) cloth.solve(1.0 / 60.0);
        return cloth.mesh.vertexCount;
    }

    /** Nghi vấn 5: quy ước khối lượng node của rod (tổng khối lượng / số node). */
    @Test
    void rodInverseMassUsesTotalMassPerNodeConvention() {
        var spec = new RodSpec(4, 2.0, 2.0, 8, 0.0, 0.001, 0.0, 0.0, 1.0, 0.0, 1.0,
                new Model.Vec3(0, -1, 0), new Model.Vec3(0, -9.81, 0),
                List.of(), List.of(), SoftBodySpec.DEFAULT, null,
                false, 8, 0.04, 1, 2, true);
        var rod = new XpbdRodSolver(spec);

        assertEquals(0.0, rod.inverseMass(0), 0.0, "node gốc bị ghim");
        assertEquals(4.0 / 2.0, rod.inverseMass(1), 1e-12, "node mass = totalMass / nodes");
    }

    /** Nghi vấn 6: đường checkpoint công khai phải từ chối checkpoint của definition khác. */
    @Test
    void publicRestoreRejectsForeignCheckpoint() throws Exception {
        var particles = VdfLoader.load(example("particle_simulation.vdf.json"));
        var effect = CoreEffectInstance.start(particles);
        effect.advance(0.2);
        String ownCheckpoint = effect.exportCheckpointJson();

        effect.advance(0.1);
        effect.restoreCheckpointJson(ownCheckpoint);
        assertEquals(0.2, effect.effectTimeSeconds(), 1e-9, "round-trip cùng definition phải khôi phục");

        var other = CoreEffectInstance.start(VdfLoader.load(CUBE_PARAM_JSON));
        String foreignCheckpoint = other.exportCheckpointJson();
        assertThrows(CoreException.class, () -> effect.restoreCheckpointJson(foreignCheckpoint),
                "checkpoint của definition khác phải bị từ chối bằng CoreException");
    }

    /**
     * Nghi vấn 7 (đã giải quyết bởi G4): v1 chặn ngân sách substep CORE_CLOTH_STEP,
     * v2 trước đây không chặn. G4 đã thêm trần 4096 cho V2 — cả hai họ solver
     * giờ fail-fast cùng hợp đồng; test ghim hành vi mới.
     */
    @Test
    void v2ClothNowFailsFastBeyondSubstepBudgetLikeV1() {
        var spec = new ClothSpec(2, 2, 1.0, 1.0, 1.0, 4, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                ClothSpec.PinningMode.NONE, new Model.Vec3(0, 0, 1), new Model.Vec3(0, 0, 0),
                List.of(), List.of(), SoftBodySpec.DEFAULT, false);
        var v1 = new XpbdClothSolver(spec);
        v1.setAnchor(0, 0, 0);
        var error = assertThrows(CoreException.class, () -> v1.step(70.0),
                "v1 phải fail-fast khi vượt 4096 substep");
        assertEquals("CORE_CLOTH_STEP", error.code());

        var mesh = new HalfEdgeMesh(16, 16);
        mesh.buildGrid(4, 4, 1.0, 1.0, 1.0, true);
        var v2 = new DynamicXpbdCloth(mesh);
        v2.iterations = 1;
        v2.gravY = 0.0;
        v2.damping = 0.0;
        var v2Error = assertThrows(CoreException.class, () -> v2.step(70.0),
                "v2 giờ cũng phải fail-fast (CORE_MESH_STEP) khi vượt 4096 substep");
        assertEquals("CORE_MESH_STEP", v2Error.code());
    }

    /**
     * Nghi vấn 8: setAnchor tự reset vận tốc khi dịch chuyển > 4× kích thước.
     * Characterization: hành vi có thể là chủ đích (teleport), nên test ghim ngưỡng.
     */
    @Test
    void clothSetAnchorResetsVelocityOnlyBeyondTeleportThreshold() {
        var spec = new ClothSpec(2, 2, 1.0, 1.0, 1.0, 4, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                ClothSpec.PinningMode.NONE, new Model.Vec3(0, 0, 1), new Model.Vec3(0, 0, 0),
                List.of(), List.of(), SoftBodySpec.DEFAULT, false);
        var solver = new XpbdClothSolver(spec);
        solver.setAnchor(0, 0, 0);

        solver.velocities[0] = 5.0;
        solver.setAnchor(2.0, 0, 0); // 2 < 4× maxDim
        assertEquals(5.0, solver.velocities[0], 1e-12, "dịch chuyển trong ngưỡng giữ nguyên vận tốc");

        solver.setAnchor(12.0, 0, 0); // 12 > 4× maxDim
        assertEquals(0.0, solver.velocities[0], 1e-12, "dịch chuyển vượt ngưỡng reset vận tốc");
    }
}
