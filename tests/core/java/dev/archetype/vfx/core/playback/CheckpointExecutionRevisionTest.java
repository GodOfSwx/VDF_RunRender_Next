package dev.archetype.vfx.core.playback;

import com.google.gson.JsonParser;
import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Fix-2 (phản biện P1): bảo vệ tương thích checkpoint + luật thực thi.
 *
 * Bối cảnh: đợt sửa G3a đổi luật tear (authored ratio → relative tại
 * adapter). Checkpoint sinh từ build TRƯỚC đợt sửa mang luật cũ nhưng
 * definition fingerprint giống hệt (fingerprint chỉ hash JSON, không hash
 * luật) → continuation qua ranh giới luật là âm thầm sai. Asset quản lý
 * (core/examples/advanced_soft.vdf.json) dùng tear_strain 1.8 — ngưỡng
 * hiệu dụng đã đổi từ ratio 2.8 (luật cũ: raw relative 1.8) sang 1.8
 * (luật mới: authored ratio) — phải được guard test ghi nhận có chủ đích.
 *
 * Contract (G1-CONTRACT §5 cập nhật):
 * - Checkpoint ghi executionRevision của LUẬT thực thi hiện hành
 *   (schemaVersion 10); restore reject checkpoint thiếu revision (schema
 *   ≤9 = luật cũ) với CoreException mã rõ — không continuation âm thầm.
 * - Mọi checkpoint do build hiện hành sinh ra luôn restore được (mặc định
 *   roundtrip).
 */
class CheckpointExecutionRevisionTest {

    private static final String PARTICLE_DOC = """
            {"vdf_version":1,"id":"rev_check","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5.0},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    /**
     * Checkpoint hiện tại phải ghi executionRevision (schema 10) — guard
     * trống cũng là lỗi.
     */
    @Test
    void currentCheckpointsCarryExecutionRevision() throws Exception {
        var inst = CoreEffectInstance.start(VdfLoader.load(PARTICLE_DOC));
        inst.advance(0.05);
        String json = inst.exportCheckpointJson();
        assertTrue(json.contains("\"schemaVersion\":10"),
                "checkpoint mới phải dùng schema 10");
        assertTrue(json.contains("executionRevision"),
                "checkpoint mới phải ghi executionRevision của luật thực thi");
    }

    /**
     * Checkpoint luật cũ (schema 9, không executionRevision) phải bị REJECT
     * với mã lỗi đặt tên — không âm thầm continuation dưới luật khác.
     * Fixture: lấy checkpoint thật của build hiện hành, hạ schemaVersion
     * về 9 và bỏ field — mô phỏng chính xác checkpoint sinh từ build trước.
     */
    @Test
    void preRevisionCheckpointIsRejectedWithNamedDiagnostic() throws Exception {
        var inst = CoreEffectInstance.start(VdfLoader.load(PARTICLE_DOC));
        inst.advance(0.05);
        String current = inst.exportCheckpointJson();

        var root = JsonParser.parseString(current).getAsJsonObject();
        root.addProperty("schemaVersion", 9);
        root.remove("executionRevision");
        String legacy = root.toString();

        var restored = CoreEffectInstance.start(VdfLoader.load(PARTICLE_DOC));
        var error = assertThrows(CoreException.class, () -> restored.restoreCheckpointJson(legacy),
                "checkpoint schema 9 (luật tear cũ, không revision) phải bị reject rõ ràng");
        assertEquals("CORE_CHECKPOINT_REVISION", error.code(),
                "mã lỗi phải đặt tên đúng nguyên nhân luật thực thi");
    }

    /**
     * Asset quản lý advanced_soft.vdf.json (core/examples) dùng
     * tear_strain=1.8 hai nơi. Guard này ghim: asset vẫn LOAD được (không
     * đổi asset im lặng), và ngưỡng hiệu dụng theo luật MỚI (authored
     * ratio 1.8) được chuyển đúng tại adapter (relative 0.8) — đúng chủ đích
     * contract đã công bố, khác luật cũ (raw relative 1.8 = ratio 2.8).
     * Sự khác nhau giữa hai luật là CÓ CHỦ ĐÍCH (G1-CONTRACT), không phải
     * âm thầm: asset này do dự án quản lý, mọi visual parity phải kiểm qua
     * probe khi môi trường cho phép.
     */
    @Test
    void managedAssetAdvancedSoftUsesNewTearLawExplicitly() throws Exception {
        Path file = Path.of("examples/advanced_soft.vdf.json");
        if (!Files.exists(file)) file = Path.of("core/examples/advanced_soft.vdf.json");
        var definition = VdfLoader.load(Files.readString(file));
        var geom = (dev.archetype.vfx.core.Model.ClothGeometry) definition.geometries().get("banner_cloth").spec();
        var soft = geom.cloth().softBody();
        assertEquals(1.8, soft.tearStrain(), 1e-12, "asset giữ nguyên authored 1.8 — không đổi asset");
        assertTrue(soft.tearing(), "asset bật tearing");

        // Adapter contract: authored ratio 1.8 → relative 0.8 cho solver V2
        double relative = CoreMeshPlayback.toRelativeTearStrain(soft);
        assertEquals(0.8, relative, 1e-12,
                "luật MỚI: authored 1.8 convert thành relative 0.8 (luật cũ truyền raw 1.8 = ratio 2.8)");
    }

    /**
     * Runtime protocol phải nhận diện build luật khác: registrar version
     * được bump khi luật thực thi đổi (2 → 3) để client cũ/không khớp
     * không replay chung dưới luật khác. Guard chuỗi version ở nguồn runtime.
     */
    @Test
    void networkProtocolVersionBumpedForNewExecutionLaw() throws Exception {
        // Core tests may run with core/ as working dir; resolve repo root by walking up.
        Path source = null;
        for (Path p = Path.of(".").toAbsolutePath(); p != null; p = p.getParent()) {
            Path candidate = p.resolve("src/next/java/dev/vdfrunrender/network/VfxNetwork.java");
            if (Files.exists(candidate)) { source = candidate; break; }
            candidate = p.resolve("runtime/src/main/java/dev/vdfrunrender/network/VfxNetwork.java");
            if (Files.exists(candidate)) { source = candidate; break; }
        }
        assertNotNull(source, "phải tìm được VfxNetwork.java từ repository");
        assertTrue(Files.readString(source).contains("registrar(\"3\")"),
                "protocol registrar phải là \"3\" sau đổi luật tear/mass/shear — client cũ luật cũ không được replay chung");
    }
}
