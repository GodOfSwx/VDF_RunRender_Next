package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G3b — Rod legacy mass contract (kế hoạch CORE_RUNTIME_REPAIR §7.G3b,
 * G1-CONTRACT §2): node mass = mass / nodes cho MỌI node (kể cả node neo
 * trong phân phối); inverse-mass hiệu dụng của node neo = 0; constraint,
 * integration và coupling dùng CÙNG một nguồn inverse mass.
 *
 * Lỗi production: XpbdRodSolver.distanceConstraint dùng 1/spec.mass()
 * (nguyên khối lượng mỗi node) trong khi accessor inverseMass() và
 * FluidSolidCoupler dùng nodes/mass — hai trọng số lệch hệ số N.
 *
 * Oracle độc lập (không dùng accessor đang sửa): một constraint XPBD
 * alpha = compliance/h^2, C = L - L0, với w0 = 0 (endpoint neo),
 * correction của endpoint tự do = -C / (w1 + alpha) * w1.
 */
class RodMassConstraintRegressionTest {

    private static RodSpec freeFallSpec(int nodes, double mass, double stretchCompliance) {
        return new RodSpec(nodes, 2.0, mass, 8, stretchCompliance, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0,
                new Model.Vec3(0, 0, 1), new Model.Vec3(0, 0, 0),
                List.of(), List.of(), SoftBodySpec.DEFAULT, null,
                false, 8, 0.04, 1, 2, false);
    }

    /**
     * Oracle một constraint, tính tay không dùng solver: rod 2 node (1
     * segment), node 0 neo (w=0), node 1 tự do. Kéo node 1 lệch d so với
     * rest; một iteration XPBD với compliance c, bước h:
     *   alpha = c / h^2
     *   C = d  (L - L0)
     *   w1 = nodes / mass  (node mass = mass/N)
     *   lambda = -C / (w1 + alpha)
     *   correction node1 = w1 * lambda  (hướng về rest)
     * Với c = 0 (rigid): node1 phải về ĐÚNG rest length sau 1 iteration.
     * Với c > 0: correction = -C * w1 / (w1 + alpha) — tính tay so sánh.
     */
    @Test
    void rigidConstraintRestoresExactRestLengthWithNodalMass() {
        double mass = 2.0; int nodes = 2;
        var rod = new XpbdRodSolver(freeFallSpec(nodes, mass, 0.0));
        rod.setBasis(1, 0, 0, 0, 1, 0);
        rod.setAnchor(0, 0, 0);
        // positions sau setAnchor: node i tại x = h*i với h = length/(nodes-1)
        double rest = 2.0 / (nodes - 1);
        // Kéo node 1 ra xa dọc trục x thêm 50% rest
        double overshoot = rest * 1.5;
        var positions = rod.positions;
        positions[3] = overshoot; positions[4] = 0; positions[5] = 0;
        // prev = vị trí neo cũ để velocities không can thiệp (-dt update cuối)
        // Trực tiếp gọi private qua substep không thể; dùng step(1/60) với
        // damping=0, grav=0, iterations=1, cosserat=null → 1 vòng constraint.
        rod.step(1.0 / 60.0);

        double after = Math.hypot(Math.hypot(positions[3] - positions[0], positions[4] - positions[1]), positions[5] - positions[2]);
        // Rigid (compliance 0), w0=0: một iteration phải kéo node 1 về đúng rest.
        // Với w1 = nodes/mass (đúng contract): về rest.
        // Với w1 = 1/mass (bug hiện tại): correction w1*dl/... vẫn về rest
        // cho trường hợp rigid hai node vì w0=0 và alpha=0 → cả hai về rest.
        // Phân biệt ở test compliance > 0 bên dưới.
        assertEquals(rest, after, 1e-9, "rigid constraint phải khôi phục đúng rest length");
    }

    /**
     * Oracle phân biệt hai quy ước mass: compliance > 0, neo w0=0.
     * Sau 1 iteration: node1_correction = -C * w1 / (w1 + alpha).
     *  - w1 đúng = nodes/mass: correction lớn (nội dung mass/N).
     *  - w1 sai = 1/mass: correction nhỏ hơn N lần → dư lượng strain lớn hơn.
     * Chọn h, c sao cho alpha đáng kể so w1: h=1/60, c=1e-3 → alpha = 3.6.
     */
    @Test
    void compliantConstraintCorrectionMatchesNodalMassOracle() {
        double mass = 2.0; int nodes = 2;
        double compliance = 1.0e-3;
        double h = 1.0 / 60.0;
        var rod = new XpbdRodSolver(freeFallSpec(nodes, mass, compliance));
        rod.setBasis(1, 0, 0, 0, 1, 0);
        rod.setAnchor(0, 0, 0);
        double rest = 2.0 / (nodes - 1);
        double stretch = rest * 1.5;
        var positions = rod.positions;
        positions[3] = stretch; positions[4] = 0; positions[5] = 0;
        rod.step(h);

        double C = stretch - rest;
        double alpha = compliance / (h * h);
        double w1 = nodes / mass;                 // node mass = mass/N (contract)
        double expectedCorrection = -C * w1 / (w1 + alpha);
        double expectedX = stretch + expectedCorrection;

        double actualX = positions[3];
        assertEquals(expectedX, actualX, Math.abs(expectedX) * 1e-6,
                "correction phải theo oracle w=nodes/mass; bug 1/mass cho correction lệch N lần");

        // Bằng chứng phân biệt: với w sai = 1/mass, kết quả sẽ là:
        double wBug = 1.0 / mass;
        double bugX = stretch + (-C * wBug / (wBug + alpha));
        assertNotEquals(bugX, actualX, Math.abs(bugX - actualX) * 0.5,
                "oracle đúng và oracle bug phải cho kết quả khác nhau (test phải phân biệt được)");
    }

    /**
     * Cross-check integration: dv = a*dt độc lập mass (semi-implicit Euler).
     * Node cuối của rod (không bị constraint kéo về trong bước đầu khi rod
     * thẳng đứng vì mọi constraint đều thỏa ở hướng khác vy) — dùng node cuối,
     * đo TRƯỚC khi constraint điều chỉnh: thực tế constraint cuối substep
     * ghi đè velocity từ vị trí. Cách chắc chắn: đo tại bước đầu tiên với
     * rod THẲNG NGANG và acceleration theo x — các node rơi theo y không
     * va constraint (constraint dọc x). vy node cuối = g*h.
     */
    @Test
    void integrationVelocityIsMassIndependent() {
        int nodes = 4;
        var rodA = new XpbdRodSolver(new RodSpec(nodes, 2.0, 3.0, 8, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0,
                new Model.Vec3(1, 0, 0), new Model.Vec3(0, -10.0, 0),
                List.of(), List.of(), SoftBodySpec.DEFAULT, null,
                false, 8, 0.04, 1, 2, false));
        rodA.setBasis(1, 0, 0, 0, 1, 0);
        rodA.setAnchor(0, 0, 0);
        double h = 1.0 / 60.0;
        rodA.step(h);
        // Node cuối: constraint ngang chỉ tác động trục x; vy được tính từ
        // (pos-prev)/dt SAU constraint — vi phân vị trí y không bị constraint
        // chạm nên vy = g*h (bậc 1).
        double vyLast = rodA.velocities[(nodes - 1) * 3 + 1];
        assertEquals(-10.0 * h, vyLast, 1e-9,
                "dv=a*dt độc lập mass; node cuối rod ngang không bị constraint can vy");
    }
}
