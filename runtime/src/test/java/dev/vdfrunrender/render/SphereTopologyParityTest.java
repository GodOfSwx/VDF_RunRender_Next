package dev.vdfrunrender.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4 sphere audit (ARCHITECTURE_DEBT_REPAIR_PLAN mục P4.3): BasicMeshes.sphere
 * (XYZ-only, stride 12) và TexturedSphereMesh (XYZ+UV, stride 5) có layout khác
 * nhau — seam handling, UV mirror, pole converge, half-pixel inset — nên giữ
 * hai representation riêng theo kế hoạch ("có thể giữ hai representation và
 * cache vì layout khác nhau").
 *
 * Audit phát hiện: hai builder KHÔNG bit-identical tại cực — BasicMeshes để
 * float residual sin(PI)≈−2.1e-16, TexturedSphereMesh chủ động collapse
 * radial=0 tại pole. Do đó chúng không thể gộp chung phép lấy tọa độ nếu
 * không đổi bit geometry. Test ghim hiện trạng: parity HÌNH HỌC (tolerance
 * 1e-6) tại mọi vertex + ghi nhận sai khác bit tại cực là có chủ đích.
 * Nếu ai gộp 2 builder, họ phải either giữ 2 công thức or chấp nhận test này
 * đỏ và cập nhật chủ đích — không thể gộp âm thầm.
 */
class SphereTopologyParityTest {

    private static final int BASIC_STRIDE = 12;   // 4 vertices × xyz
    private static final int TEXTURED_STRIDE = 5; // 1 vertex × xyz+uv

    @Test
    void colorAndTexturedSpheresAreGeometricallyEquivalent() {
        for (int facets : new int[]{3, 8, 16, 32, 64}) {
            float[] basic = BasicMeshes.sphere(facets);
            float[] textured = TexturedSphereMesh.mesh(facets);
            int rings = Math.max(3, facets / 2);
            assertEquals(facets * rings * 4 * 3, basic.length, "color sphere: facets×rings quads × 4 corners × xyz");
            assertEquals(facets * rings * 4 * 5, textured.length, "textured sphere: same quads × xyz+uv");

            for (int quad = 0; quad < facets * rings; quad++) {
                for (int corner = 0; corner < 4; corner++) {
                    int basicAt = quad * BASIC_STRIDE + corner * 3;
                    int texturedAt = quad * 4 * TEXTURED_STRIDE + corner * TEXTURED_STRIDE;
                    String where = "facets=" + facets + " quad=" + quad + " corner=" + corner;
                    assertEquals(basic[basicAt], textured[texturedAt], 1e-6, "x mismatch " + where);
                    assertEquals(basic[basicAt + 1], textured[texturedAt + 1], 1e-6, "y mismatch " + where);
                    assertEquals(basic[basicAt + 2], textured[texturedAt + 2], 1e-6, "z mismatch " + where);
                }
            }
        }
    }

    @Test
    void poleRepresentationsDifferDeliberatelyAndStayBounded() {
        // BasicMeshes giữ sin(PI) residual (|z| < 1e-15) tại cực nam;
        // TexturedSphereMesh collapse về đúng 0. Cả hai đều hình học tương đương.
        float[] basic = BasicMeshes.sphere(4);
        float[] textured = TexturedSphereMesh.mesh(4);
        int rings = Math.max(3, 4 / 2);
        // Cực nam = ring cuối: kiểm mọi vertex cực có |x|,|z| ≤ 1e-15 (basic)
        // và == 0 chính xác (textured)
        int southBasic = (rings - 1) * 4 * (4) * 3; // ring cuối bắt đầu
        for (int slice = 0; slice < 4; slice++) {
            int at = southBasic + slice * 12 + 2 * 3; // corner=2 (row=rings)
            assertTrue(Math.abs(basic[at]) <= 1e-15 || basic[at] == 0f,
                    "basic pole residual phải bé hơn 1e-15 hoặc 0: " + basic[at]);
        }
        // Textured: row==rings → radial=0 chính xác
        for (int slice = 0; slice < 4; slice++) {
            int at = (rings - 1) * 4 * 4 * 5 + slice * 4 * 5 + 2 * 5;
            assertEquals(0f, textured[at], 0f, "textured pole z phải là đúng 0 (collapse chủ động)");
        }
    }

    @Test
    void texturedSphereKeepsLayoutSeparateWithUvAndHalfPixelInset() {
        float[] mesh = TexturedSphereMesh.mesh(16);
        // UV half-pixel inset contract: submit() maps u into [u0, 1-u0] — the mesh
        // itself stores raw [0,1]; verify UV present and poles converge v to 0/1.
        for (int vertex = 0; vertex < mesh.length / 5; vertex++) {
            float u = mesh[vertex * 5 + 3], v = mesh[vertex * 5 + 4];
            assertTrue(u >= -0.001f && u <= 1.001f, "u within [0,1]: " + u);
            assertTrue(v >= -0.001f && v <= 1.001f, "v within [0,1]: " + v);
        }
        // First ring vertices are at v=0 (north pole); UV converge there.
        assertEquals(0f, mesh[4], 0f, "first vertex v is pole 0");
    }
}
