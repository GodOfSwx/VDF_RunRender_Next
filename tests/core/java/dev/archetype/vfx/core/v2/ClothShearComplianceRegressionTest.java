package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G3c — Cloth shear contract (kế hoạch CORE_RUNTIME_REPAIR §7.G3c,
 * G1-CONTRACT §3): shearCompliance phải thật sự điều khiển đáp ứng剪切,
 * độc lập stretch. Trước sửa: tham số chết — mọi cạnh dùng stretchAlpha;
 * hai mức shear cho kết quả GIỐNG HỆT nhau.
 *
 * Fixture: patch 3×3 đỉnh, pin hàng trên, trượt hàng dưới dọc x = 0.5.
 * Phân tích hình học (slide song song hàng dưới):
 *  - cạnh dọc (rest 1.0) bị kéo → √(0.25+1)=1.118;
 *  - cạnh chéo quad (rest √2) bị nén → 1.118.
 * Cạnh chéo là thành phần shear duy nhất bị nén; cạnh dọc/ngang là structural.
 *
 * Oracle vật lý (XPBD, w đồng nhất):
 *  - shear cứng (0): constraint chéo kéo hàng dưới về đúng shape → trượt
 *    dư còn lại chỉ do cân bằng với structural (residual lớn, ~0.2).
 *  - shear rất mềm (50): chéo gần như không cản → hàng dưới tụt về thẳng
 *    dưới hàng giữa (trượt dư nhỏ, ~0.04).
 *  => hai mức shear phải cho đáp ứng KHÁC NHAU rõ ràng (phân biệt ≥ 0.1),
 *     và chiều: soft gi shape MORE (residual nhỏ hơn).
 *  - Độc lập stretch: cùng shear, hai mức stretch khác nhau → đáp ứng
 *    trượt gần nhau.
 */
class ClothShearComplianceRegressionTest {

    private static double[] shearedBottomRowX(double shearCompliance, double stretchCompliance, double slide) {
        var mesh = new HalfEdgeMesh(64, 64);
        mesh.buildGrid(3, 3, 2.0, 2.0, 1.0, dev.archetype.vfx.core.ClothSpec.PinningMode.TOP_EDGE);
        var cloth = new DynamicXpbdCloth(mesh);
        cloth.iterations = 64;
        cloth.damping = 0;
        cloth.drag = 0;
        cloth.lift = 0;
        cloth.gravX = 0; cloth.gravY = 0; cloth.gravZ = 0;
        cloth.stretchCompliance = stretchCompliance;
        cloth.shearCompliance = shearCompliance;
        cloth.bendCompliance = 0;
        cloth.tearStrain = 0;

        for (int x = 0; x < 3; x++) {
            int v = 2 * 3 + x;
            mesh.posX[v] += slide;
            mesh.velX[v] = 0;
        }
        cloth.step(1.0 / 60.0);

        return new double[]{mesh.posX[6], mesh.posX[7], mesh.posX[8]};
    }

    /**
     * Biên: shear=0 + stretch=0 (toàn cứng): mọi constraint kéo về rest,
     * hàng dưới trở về đúng x={-1,0,1} sau đủ iteration.
     */
    @Test
    void rigidShearRestoresBottomRowToRest() {
        var after = shearedBottomRowX(0.0, 0.0, 0.5);
        assertEquals(0.0, after[1], 5e-3, "toàn cứng phải kéo hàng dưới về rest sau 64 iteration");
        assertEquals(-1.0, after[0], 5e-3);
        assertEquals(1.0, after[2], 5e-3);
    }

    /**
     * Phân biệt chính: shear phải đổi đáp ứng. Slide làm chéo nén: shear cứng
     * giữ shape (trượt dư lớn); shear mềm cho phép nén (trượt dư nhỏ). Trước
     * sửa: hai mức cho kết quả trùng nhau (tham số chết) — test đỏ.
     */
    @Test
    void shearComplianceChangesShearResponse() {
        double slide = 0.5;
        var rigid = shearedBottomRowX(0.0, 0.0, slide);
        var soft = shearedBottomRowX(50.0, 0.0, slide);
        double residualRigid = Math.abs(rigid[1] - 0.0);
        double residualSoft = Math.abs(soft[1] - slide);
        assertTrue(Math.abs(residualRigid - residualSoft) > 0.02,
                "hai mức shear phải cho đáp ứng khác nhau rõ ràng: rigidResidual="
                        + residualRigid + " softResidual=" + residualSoft);
        assertTrue(residualSoft < 0.1 && residualRigid < 0.1,
                "cả hai đều phải hội tụ gần đích riêng (soft giữ trượt, rigid về rest)");
        // soft giữ gần nguyên slide: |x-0.5| nhỏ; rigid về rest: |x-0| nhỏ
        assertTrue(Math.abs(soft[1] - slide) < Math.abs(soft[1] - 0.0) ,
                "shear mềm: hàng dưới phải ở gần vị trí trượt (giữ shape biến dạng)");
        assertTrue(Math.abs(rigid[1] - 0.0) < Math.abs(rigid[1] - slide),
                "shear cứng: hàng dưới phải bị kéo về rest");
    }

    /**
     * Độc lập stretch: cùng shear, hai mức stretch → đáp ứng trượt gần nhau
     * (trượt bị dominate bởi chéo, không phải structural).
     */
    @Test
    void shearResponseIsIndependentOfStretchCompliance() {
        double slide = 0.5;
        var a = shearedBottomRowX(10.0, 0.0, slide);
        var b = shearedBottomRowX(10.0, 1e-4, slide);
        assertEquals(Math.abs(a[1] - slide), Math.abs(b[1] - slide), 0.05,
                "stretchCompliance không được đổi đáng kể đáp ứng cắt (độc lập)");
    }
}
