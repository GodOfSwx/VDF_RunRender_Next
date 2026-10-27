package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.v2.physics.BranchingCosseratRod;
import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G4 — Work budget fail-fast (kế hoạch CORE_RUNTIME_REPAIR §8,
 * G1-CONTRACT §6): direct synchronous API phải validate trước mutation;
 * dt lớn không được chạy hàng triệu substep; lỗi phải có mã rõ ràng.
 *
 * Lỗi production: DynamicXpbdCloth.step và BranchingCosseratRod.step
 * tính steps=ceil(dt*60) không trần — dt=70 → 4200 bước (V1 có trần
 * 4096 với CORE_CLOTH_STEP/CORE_ROD_STEP, V2 thì không, đã được
 * characterization ghim trong DesignAnomalyInvestigationTest).
 *
 * Contract chốt: trần 4096 substep cho V2 cloth/rod — khớp V1; vượt
 * ném CoreException mã CORE_MESH_STEP (cloth) / CORE_ROD_V2_STEP (rod).
 * NaN/∞/âm phải bị từ chối an toàn (không loop vô hạn).
 */
class MeshStepBudgetRegressionTest {

    private static DynamicXpbdCloth smallCloth() {
        var mesh = new HalfEdgeMesh(16, 16);
        mesh.buildGrid(4, 4, 1.0, 1.0, 1.0, dev.archetype.vfx.core.ClothSpec.PinningMode.TOP_EDGE);
        var cloth = new DynamicXpbdCloth(mesh);
        cloth.iterations = 1;
        cloth.gravY = 0;
        cloth.damping = 0;
        cloth.drag = 0;
        cloth.lift = 0;
        return cloth;
    }

    private static BranchingCosseratRod smallRod() {
        var inst = new V2RodInstance(8, 8, 6);
        inst.initChain(4, 2.0, 1.0, 0.04, true);
        var rod = inst.rod;
        rod.iterations = 1;
        rod.gravY = 0;
        rod.damping = 0;
        return rod;
    }

    // ---------- Cloth V2 ----------

    @Test
    void clothV2RejectsDtBeyondBudgetWithNamedError() {
        var cloth = smallCloth();
        var error = assertThrows(CoreException.class, () -> cloth.step(70.0),
                "dt=70 → 4201 substep vượt trần 4096: phải fail-fast có mã lỗi");
        assertEquals("CORE_MESH_STEP", error.code());
    }

    @Test
    void clothV2AcceptsDtAtBudgetBoundary() {
        var cloth = smallCloth();
        // dt cho đúng 4096 substep: 4096/60 = 68.266...
        assertDoesNotThrow(() -> cloth.step(4096.0 / 60.0),
                "dt tại đúng trần 4096 substep phải được chấp nhận");
    }

    @Test
    void clothV2NonFiniteAndNegativeDtAreRejectedOrNoop() {
        var cloth = smallCloth();
        double xBefore = cloth.mesh.posX[5];
        // NaN/âm: hiện tại return lặng lẽ (dt<=0 || !finite) — giữ hợp đồng
        // an toàn, nhưng phải KHÔNG mutat state và kết thúc hữu hạn.
        assertDoesNotThrow(() -> cloth.step(Double.NaN));
        assertDoesNotThrow(() -> cloth.step(-1.0));
        assertDoesNotThrow(() -> cloth.step(Double.POSITIVE_INFINITY));
        assertEquals(xBefore, cloth.mesh.posX[5], 1e-12, "dt không hợp lệ không được mutate state");
    }

    // ---------- Rod V2 ----------

    @Test
    void rodV2RejectsDtBeyondBudgetWithNamedError() {
        var rod = smallRod();
        var error = assertThrows(CoreException.class, () -> rod.step(70.0),
                "dt=70 → 4201 substep vượt trần 4096: phải fail-fast có mã lỗi");
        assertEquals("CORE_ROD_V2_STEP", error.code());
    }

    @Test
    void rodV2AcceptsDtAtBudgetBoundary() {
        var rod = smallRod();
        assertDoesNotThrow(() -> rod.step(4096.0 / 60.0),
                "dt tại đúng trần 4096 substep phải được chấp nhận");
    }

    @Test
    void rodV2NonFiniteAndNegativeDtAreNoop() {
        var rod = smallRod();
        double xBefore = rod.posX[1];
        assertDoesNotThrow(() -> rod.step(Double.NaN));
        assertDoesNotThrow(() -> rod.step(-1.0));
        assertDoesNotThrow(() -> rod.step(Double.POSITIVE_INFINITY));
        assertEquals(xBefore, rod.posX[1], 1e-12, "dt không hợp lệ không được mutate state");
    }

    // ---------- CoreMeshPlayback catch-up ----------

    /**
     * VdfInstance/PlaybackEngine gọi stepTo(target) — caller có vòng catch-up
     * riêng. Lỗi stepTo với target xa phải ném từ solver (fail-fast) chứ
     * không treo vô hạn. Kiểm qua V2ClothInstance.solve (đường playback
     * thực tế gọi trong CoreMeshPlayback.stepTo).
     */
    @Test
    void playbackClothSolveFailsFastBeyondBudget() {
        var inst = new V2ClothInstance(16, 16);
        inst.initGrid(4, 4, 1.0, 1.0, 1.0, false);
        inst.solver.iterations = 1;
        inst.solver.gravY = 0;
        inst.solver.damping = 0;
        inst.solver.drag = 0;
        inst.solver.lift = 0;
        var error = assertThrows(CoreException.class, () -> inst.solve(70.0),
                "V2ClothInstance.solve (đường stepTo) phải fail-fast vượt trần");
        assertEquals("CORE_MESH_STEP", error.code());
    }
}
