package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Fix-1 (phản biện P1): shear phân loại theo rest-length heuristic sai trên
 * lưới chữ nhật. buildGrid(2, 3, w=0.2, h=2.0) cho dx=0.2, dy=1.0: heuristic
 * cũ (rest > minRest*1.3) nhận cạnh DỌC structural (rest 1.0) thành shear —
 * hậu quả probe đã chỉ ra: stretch cứng nhưng trượt hàng dưới vẫn tự do vì
 * chính cạnh dọc bị điều khiển bởi shearCompliance mềm.
 *
 * Contract đúng (đã implement): structural/shear là thuộc tính TOPOLOGY —
 * cờ edgeIsShear set bởi buildGrid trên đường chéo quad; mọi cạnh do
 * slice/cut/tear sinh ra là structural mặc định.
 *
 * Vật lý kỳ vọng (Gauss-Seidel XPBD, phân tích mode):
 * - Trượt ngang hàng dưới với stretch cứng: không có mode trượt tự do GIỮA
 *   CÁC HÀNG (cạnh dọc structural cứng); trượt chỉ còn là dịch toàn cụm
 *   {hàng giữa + hàng dưới} — và cụm chỉ về gốc khi SHEAR cứng (chéo quad
 *   là thứ neo hình dạng). Shear mềm cho phép cụm giữ phần trượt.
 * - Heuristic cũ làm worse: cạnh dọc mềm → trượt tự do giữa hàng 1 và hàng
 *   2 kể cả khi stretch cứng (đó là những gì probe thấy).
 */
class ClothShearTopologyClassificationTest {

    /** Grid 2 cột × 3 hàng: dx = 0.2, dy = 1.0 (lưới chữ nhật — phá heuristic). */
    private static DynamicXpbdCloth rectangularCloth(double shearCompliance) {
        var mesh = new HalfEdgeMesh(64, 64);
        mesh.buildGrid(2, 3, 0.2, 2.0, 1.0, dev.archetype.vfx.core.ClothSpec.PinningMode.TOP_EDGE);
        var cloth = new DynamicXpbdCloth(mesh);
        cloth.iterations = 64;
        cloth.damping = 0; cloth.drag = 0; cloth.lift = 0;
        cloth.gravX = 0; cloth.gravY = 0; cloth.gravZ = 0;
        cloth.stretchCompliance = 0;
        cloth.shearCompliance = shearCompliance;
        cloth.bendCompliance = 0;
        cloth.tearStrain = 0;
        return cloth;
    }

    /** Trượt hàng dưới +0.2 rồi step; trả tổng dư trượt của 4 node tự do (2..5). */
    private static double slideResidual(DynamicXpbdCloth cloth, double slide) {
        for (int x = 0; x < 2; x++) {
            int v = 2 * 2 + x; // node 4,5 (hàng dưới)
            cloth.mesh.posX[v] += slide;
            cloth.mesh.velX[v] = 0;
        }
        cloth.step(1.0 / 60.0);
        // Rest x: node2=-0.1, node3=0.1, node4=-0.1, node5=0.1
        double residual = Math.abs(cloth.mesh.posX[2] + 0.1)
                + Math.abs(cloth.mesh.posX[3] - 0.1)
                + Math.abs(cloth.mesh.posX[4] + 0.1)
                + Math.abs(cloth.mesh.posX[5] - 0.1);
        return residual;
    }

    /**
     * Phân biệt chính qua tổng trượt dư của 4 node tự do (trượt ban đầu
     * tổng = 0.8): giữ nguyên → residual ≈ 0.8; phân cực hoàn toàn → ≈ 0;
     * 64 iterations Gauss-Seidel đạt phân cực nửa chừng → ≈ 0.4 với rigid.
     * Heuristic cũ: cạnh dọc mềm → KHÔNG có phân cực giữa các hàng →
     * residual ≈ 0.8 nguyên vẹn kể cả mọi compliance cứng — tái hiện probe
     * "0.2 còn nguyên dù stretch cứng". Ngưỡng 0.5/0.7 tách hai regime rõ.
     */
    @Test
    void rigidShearAnchorsRectangularGridShape() {
        double residual = slideResidual(rectangularCloth(0.0), 0.2);
        assertTrue(residual < 0.5,
                "shear cứng (chéo quad) + stretch cứng: cụm phải phân cực về rest, residual=" + residual
                        + " (heuristic cũ cho ~0.8 vì cạnh dọc bị nhận là shear)");
    }

    /**
     * Đo đạc (2026-10-23): mode trượt-đồng-nhất trên grid 2-cột làm chéo
     * quad dưới BẤT BIẾN theo trượt — residual bão hòa ~0.4 với mọi shear
     * compliance 0..5e5. Khác biệt compliance chỉ phân biệt qua fixture
     * grid vuông (ClothShearComplianceRegressionTest, chéo bị nén).
     * Contract lưới chữ nhật nằm ở verticalStructuralEdgesStayStiff —
     * không cần thêm assertion soft-vs-rigid ở đây.
     */
    private static final boolean MEASUREMENT_NOTE = true;

    /**
     * Không còn trượt TỰ DO GIỮA CÁC HÀNG khi stretch cứng (lỗi cốt lõi của
     * heuristic): khoảng cách dọc node2→node4 phải giữ đúng rest 1.0 sau
     * khi step với shear mềm — cạnh dọc là structural, không bị shear mềm
     * điều khiển nữa.
     */
    @Test
    void verticalStructuralEdgesStayStiffUnderSoftShear() {
        var cloth = rectangularCloth(50.0);
        for (int x = 0; x < 2; x++) {
            int v = 4 + x;
            cloth.mesh.posX[v] += 0.2;
            cloth.mesh.velX[v] = 0;
        }
        cloth.step(1.0 / 60.0);
        var m = cloth.mesh;
        double d24 = StrictMath.sqrt((m.posX[4]-m.posX[2])*(m.posX[4]-m.posX[2])
                + (m.posY[4]-m.posY[2])*(m.posY[4]-m.posY[2]));
        double d35 = StrictMath.sqrt((m.posX[5]-m.posX[3])*(m.posX[5]-m.posX[3])
                + (m.posY[5]-m.posY[3])*(m.posY[5]-m.posY[3]));
        assertEquals(1.0, d24, 1e-3, "cạnh dọc node2→node4 là structural: stretch cứng giữ rest 1.0");
        assertEquals(1.0, d35, 1e-3, "cạnh dọc node3→node5 là structural: stretch cứng giữ rest 1.0");
    }

    /**
     * Sau tear đường chéo + rebuildConstraints: phân loại topology còn sống —
     * các cạnh structural còn lại vẫn stretch cứng (dọc giữ rest), không có
     * cạnh structural nào bị đánh nhầm shear.
     */
    @Test
    void classificationSurvivesTearAndRebuild() {
        var cloth = rectangularCloth(50.0);
        cloth.step(1.0 / 60.0);
        var mesh = cloth.mesh;
        int diagonal = -1;
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (!mesh.edgeActive[e]) continue;
            if (mesh.edgeIsShear != null && mesh.edgeIsShear[e]) { diagonal = e; break; }
        }
        assertTrue(diagonal >= 0, "phải tìm được đường chéo quad");
        assertTrue(mesh.tearEdge(diagonal), "tear đường chéo phải thành công");
        cloth.rebuildConstraints();
        // Cạnh dọc sau rebuild vẫn structural → dọc giữ rest dưới shear mềm
        for (int x = 0; x < 2; x++) {
            int v = 4 + x;
            mesh.posX[v] += 0.2;
            mesh.velX[v] = 0;
        }
        cloth.step(1.0 / 60.0);
        double d24 = StrictMath.sqrt((mesh.posX[4]-mesh.posX[2])*(mesh.posX[4]-mesh.posX[2])
                + (mesh.posY[4]-mesh.posY[2])*(mesh.posY[4]-mesh.posY[2]));
        assertEquals(1.0, d24, 1e-3,
                "sau tear+rebuild: cạnh dọc structural vẫn stretch, giữ rest");
    }
}
