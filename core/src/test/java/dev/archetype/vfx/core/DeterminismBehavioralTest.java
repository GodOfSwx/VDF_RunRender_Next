package dev.archetype.vfx.core;

import dev.archetype.vfx.core.expression.ExpressionMachine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Fix-4 (phản biện): bằng chứng determinism BEHAVIOR (bổ sung
 * DeterminismMathInventoryTest vốn chỉ đọc/đếm source):
 *
 * 1. Runtime machine sin/cos phải bit-khớp Math.sin/cos (intrinsic policy
 *    G6) — hành vi, không phải grep.
 * 2. Runtime machine pow phải bit-khớp StrictMath.pow (op 0-alloc policy).
 * 3. Spawn SPHERE bit-identical giữa 2 simulator độc lập cùng seed
 *    (StrictMath.cbrt path trong spawn shape).
 *
 * Fold-constant parity được bảo chứng bởi 1+2: ExpressionCompilation fold
 * dùng cùng Math.sin/StrictMath.pow các op tương ứng (ghim bởi cặp test
 * sincosSemanticsMatchBetweenFoldingAndRuntime trong inventory test);
 * ở đây khẳng định vế runtime của cặp đó bằng giá trị toán học trực tiếp.
 */
class DeterminismBehavioralTest {

    private static double runMachine(byte[] opcodes, int[] operands, double[] constants) {
        ScalarProgram p = new ScalarProgram(opcodes, operands, constants, 2);
        return ExpressionMachine.evaluate(p.opcodesInternal(), p.operandsInternal(),
                p.constantsInternal(), new double[0], new double[2], new double[2]);
    }

    @Test
    void runtimeSinCosMatchMathIntrinsicBitwise() {
        for (double x : new double[]{0.7, 1.3, 2.9, -0.4, 5.5, 12.9}) {
            double machineSin = runMachine(
                    new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_SIN},
                    new int[]{0, 0}, new double[]{x});
            assertEquals(Double.doubleToLongBits(Math.sin(x)), Double.doubleToLongBits(machineSin),
                    "machine sin phải bit-khớp Math.sin tại x=" + x);

            double machineCos = runMachine(
                    new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_COS},
                    new int[]{0, 0}, new double[]{x});
            assertEquals(Double.doubleToLongBits(Math.cos(x)), Double.doubleToLongBits(machineCos),
                    "machine cos phải bit-khớp Math.cos tại x=" + x);
        }
    }

    @Test
    void runtimePowMatchesStrictMathBitwise() {
        for (double[] args : new double[][]{{2.0, 0.5}, {3.0, 1.7}, {0.9, -2.0}, {7.5, 3.3}}) {
            double machine = runMachine(
                    new byte[]{ScalarProgram.OP_CONST, ScalarProgram.OP_CONST, ScalarProgram.OP_POW},
                    new int[]{0, 1, 0}, new double[]{args[0], args[1]});
            assertEquals(Double.doubleToLongBits(StrictMath.pow(args[0], args[1])), Double.doubleToLongBits(machine),
                    "machine pow phải bit-khớp StrictMath.pow tại " + args[0] + "^" + args[1]);
        }
    }

    @Test
    void sphereSpawnIsBitIdenticalAcrossInstances() {
        var spec = new Model.GpuParticleGeometry(64, Model.ParticleSpawnShape.SPHERE,
                Model.ParticleFacing.CAMERA, 1, 1, Model.Vec3.ZERO, Model.Vec3.ZERO, Model.Vec3.ZERO,
                0, 1, 0, 1, Model.ScalarCurve.constant(1), Model.ScalarCurve.constant(1),
                Model.ColorGradient.constant(1, 1, 1, 1), 12345, Model.ParticleSilhouette.TEXTURE,
                null, null, null, null, null, java.util.List.of(), java.util.List.of());
        var simA = new GpuParticleSimulator(spec);
        var simB = new GpuParticleSimulator(spec);
        var poolA = new GpuParticleBuffer(64);
        var poolB = new GpuParticleBuffer(64);
        simA.spawn(poolA, 32, 424242L, 7, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 1);
        simB.spawn(poolB, 32, 424242L, 7, 0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1, 1);
        assertEquals(poolA.aliveCount, poolB.aliveCount);
        for (int i = 0; i < poolA.aliveCount; i++) {
            assertEquals(Float.floatToIntBits(poolA.posX[i]), Float.floatToIntBits(poolB.posX[i]), "posX " + i);
            assertEquals(Float.floatToIntBits(poolA.posY[i]), Float.floatToIntBits(poolB.posY[i]), "posY " + i);
            assertEquals(Float.floatToIntBits(poolA.posZ[i]), Float.floatToIntBits(poolB.posZ[i]), "posZ " + i);
            assertEquals(Float.floatToIntBits(poolA.velX[i]), Float.floatToIntBits(poolB.velX[i]), "velX " + i);
        }
    }
}
