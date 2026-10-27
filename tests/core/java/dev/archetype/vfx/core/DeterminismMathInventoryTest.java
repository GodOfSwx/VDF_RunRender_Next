package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6 — Determinism math inventory (kế hoạch CORE_RUNTIME_REPAIR §10,
 * mục 2-3). Kiểm kê chính tắc các callsite transcendental trong những file
 * CORE sở hữu state authoritative (spawn/seed/motion/force/events).
 *
 * Quyết định có đo lường (2026-10-23, JDK 21.0.12/Windows amd64, ThreadMXBean):
 * - cbrt/exp/log/pow/asin/acos/atan2 → StrictMath (0-alloc, bit-exact
 *   cross-platform) — bắt buộc trong tập guarantee.
 * - sin/cos → giữ Math.* (JIT intrinsic, 0-alloc, bit-stable trong cùng
 *   JIT build). StrictMath.sin/cos CẤP PHÁT ~40-64 byte/call trên JDK này
 *   (không intrinsic) → vi phạm zero-allocation steady state (AGENTS.md #3).
 * - Math.sqrt/hypot/abs/floor là IEEE-754 chính xác bit — không cần đổi.
 *
 * File trong tập guarantee (authoritative state):
 *   GpuParticleSimulator, CoreParticlePlayback (spawn), ParticleMotionSampler,
 *   DivergenceFreeTurbulence, FluidImpactSplash, TriangleSurfaceSampler,
 *   VoronoiFractureEngine, ExpressionMachine, ExpressionCompilation,
 *   ExpressionBatches.
 *
 * File render/authoring-only (KHÔNG đổi): CoreFrameInterpolator,
 * QuickVdfPatternAuthoring, các sampler Spline, wake, Geometry và render buffer.
 */
class DeterminismMathInventoryTest {

    private static final List<String> GUARANTEE_FILES = List.of(
            "GpuParticleSimulator.java",
            "CoreParticlePlayback.java",
            "ParticleMotionSampler.java",
            "DivergenceFreeTurbulence.java",
            "FluidImpactSplash.java",
            "TriangleSurfaceSampler.java",
            "VoronoiFractureEngine.java",
            "ExpressionMachine.java",
            "ExpressionCompilation.java",
            "ExpressionBatches.java"
    );

    /** Các op phải là StrictMath trong guarantee files (đã đo 0-alloc). */
    private static final java.util.regex.Pattern MANDATORY_STRICT = java.util.regex.Pattern.compile(
            "(?<!Strict)Math\\.(cbrt|exp|log|pow|asin|acos|atan2|sinh|cosh|tanh|expm1|log1p)\\(");

    /** sin/cos được phép Math.* — quyết định zero-alloc, ghi ở Javadoc. */
    private static final java.util.regex.Pattern ALLOWED_MATH_SINCOS = java.util.regex.Pattern.compile(
            "(?<!Strict)Math\\.(sin|cos)\\(");

    private static final java.util.regex.Pattern STRICT_EQUIV = java.util.regex.Pattern.compile(
            "StrictMath\\.(sin|cos|cbrt|exp|log|pow|asin|acos|atan2|sinh|cosh|tanh|expm1|log1p)\\(");

    @Test
    void guaranteeFilesUseStrictMathForAllocatingTranscendentals() throws Exception {
        List<String> violations = new ArrayList<>();
        for (String fileName : GUARANTEE_FILES) {
            Path path = findCoreFile(fileName);
            if (path == null) { fail("Missing core file: " + fileName); continue; }
            String source = Files.readString(path);
            var matcher = MANDATORY_STRICT.matcher(source);
            int mathUses = 0;
            while (matcher.find()) mathUses++;
            if (mathUses > 0) violations.add(fileName + ": " + mathUses + " Math.* transcendental cần StrictMath");
        }
        assertTrue(violations.isEmpty(),
                "Các file guarantee phải dùng StrictMath cho cbrt/exp/log/pow/asin/acos/atan2 "
                        + "(0-alloc, bit-exact): " + String.join("; ", violations));
    }

    /**
     * sin/cos phải đồng bộ folding ↔ runtime (cả hai Math.* hoặc cả hai
     * StrictMath); hiện cả hai Math.* theo quyết định zero-alloc.
     */
    @Test
    void sincosSemanticsMatchBetweenFoldingAndRuntime() throws Exception {
        String fold = Files.readString(findCoreFile("ExpressionCompilation.java"));
        String runtime = Files.readString(findCoreFile("ExpressionMachine.java"));
        assertEquals(countMatches(ALLOWED_MATH_SINCOS, fold), countMatches(ALLOWED_MATH_SINCOS, runtime),
                "số callsite sin/cos folding phải bằng runtime (đồng bộ semantics)");
    }

    /**
     * Folding và runtime phải cùng semantics cho MỌI op: số callsite
     * StrictMath của từng op phải khớp giữa ExpressionCompilation
     * (folding) và ExpressionMachine (runtime), để hằng số fold không
     * lệch giá trị runtime trên CPU khác.
     */
    @Test
    void expressionFoldingAndRuntimeShareStrictSemantics() throws Exception {
        String fold = Files.readString(findCoreFile("ExpressionCompilation.java"));
        String runtime = Files.readString(findCoreFile("ExpressionMachine.java"));
        assertEquals(countMatches(MANDATORY_STRICT, fold), 0, "folding: cbrt/exp/log/pow phải StrictMath");
        assertEquals(countMatches(MANDATORY_STRICT, runtime), 0, "runtime: cbrt/exp/log/pow phải StrictMath");
        // Mỗi op hiện diện ở một phía phải hiện diện ở phía kia với cùng lớp (Math hoặc Strict).
        for (String op : new String[]{"sin", "cos", "pow"}) {
            int foldMath = countMatches(java.util.regex.Pattern.compile("(?<!Strict)Math\\." + op + "\\("), fold);
            int runtimeMath = countMatches(java.util.regex.Pattern.compile("(?<!Strict)Math\\." + op + "\\("), runtime);
            int foldStrict = countMatches(java.util.regex.Pattern.compile("StrictMath\\." + op + "\\("), fold);
            int runtimeStrict = countMatches(java.util.regex.Pattern.compile("StrictMath\\." + op + "\\("), runtime);
            boolean foldUsesMath = foldMath > 0, runtimeUsesMath = runtimeMath > 0;
            boolean foldUsesStrict = foldStrict > 0, runtimeUsesStrict = runtimeStrict > 0;
            assertFalse(foldUsesMath && runtimeUsesStrict || foldUsesStrict && runtimeUsesMath,
                    "op '" + op + "': folding và runtime phải dùng cùng lớp Math/StrictMath");
        }
    }

    /**
     * Math.sqrt/hypot/abs/floor/ceil được phép giữ lại (IEEE-754 chính xác
     * bit): kiểm kê không được đòi thay mọi Math.* — chỉ transcendental.
     */
    @Test
    void exactIeeeCallsAreAllowedToStayMath() throws Exception {
        String sampler = Files.readString(findCoreFile("ForceFieldSampler.java"));
        assertTrue(sampler.contains("Math.sqrt"), "Math.sqrt IEEE-754 chính xác — giữ");
    }

    private static int countMatches(java.util.regex.Pattern pattern, String source) {
        var m = pattern.matcher(source);
        int c = 0;
        while (m.find()) c++;
        return c;
    }

    private static Path findCoreFile(String fileName) {
        // Robust against any working directory: resolve the core source root
        // from this test class's own .class location (build/classes or jar),
        // then walk up to core/src/main/java. Fallback: scan candidate roots.
        try {
            Path here = Path.of(DeterminismMathInventoryTest.class
                    .getProtectionDomain().getCodeSource().getLocation().toURI());
            for (Path p = here; p != null; p = p.getParent()) {
                for (var sub : new String[]{"", "/playback", "/expression", "/v2/fracture"}) {
                    Path candidate = p.resolve("src/core/java/dev/archetype/vfx/core" + sub).resolve(fileName);
                    if (Files.exists(candidate)) return candidate;
                    candidate = p.resolve("src/main/java/dev/archetype/vfx/core" + sub).resolve(fileName);
                    if (Files.exists(candidate)) return candidate;
                    candidate = p.resolve("core/src/main/java/dev/archetype/vfx/core" + sub).resolve(fileName);
                    if (Files.exists(candidate)) return candidate;
                }
            }
        } catch (Exception ignored) { }
        // Fallback: direct relative candidates from the working directory.
        for (var root : new String[]{
                "src/core/java/dev/archetype/vfx/core",
                "src/core/java/dev/archetype/vfx/core/playback",
                "src/core/java/dev/archetype/vfx/core/expression",
                "src/core/java/dev/archetype/vfx/core/v2/fracture",
                "core/src/main/java/dev/archetype/vfx/core",
                "core/src/main/java/dev/archetype/vfx/core/playback",
                "core/src/main/java/dev/archetype/vfx/core/expression",
                "core/src/main/java/dev/archetype/vfx/core/v2/fracture",
                "src/main/java/dev/archetype/vfx/core",
                "src/main/java/dev/archetype/vfx/core/playback",
                "src/main/java/dev/archetype/vfx/core/expression",
                "src/main/java/dev/archetype/vfx/core/v2/fracture"}) {
            Path p = Path.of(root, fileName);
            if (Files.exists(p)) return p;
        }
        return null;
    }
}
