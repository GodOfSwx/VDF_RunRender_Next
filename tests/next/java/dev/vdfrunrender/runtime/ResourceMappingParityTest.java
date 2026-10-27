package dev.vdfrunrender.runtime;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4 (ARCHITECTURE_DEBT_REPAIR_PLAN): resource mapping parity — mọi mapping
 * id↔file phải đi qua FileToIdConverter của phiên bản game đang pin, thay vì
 * ghép chuỗi tay. Oracle là ngữ nghĩa converter của game: fileToId(idToFile)
 * == id và mapping template khớp mapping effect về cấu trúc prefix/extension.
 */
class ResourceMappingParityTest {

    // ===== Mapping effect (đã dùng converter — characterize parity) =====

    @Test
    void effectMappingRoundTripsThroughGameConverter() {
        var id = ResourceLocation.parse("vdfrunrender:audit/projectile_sparks");
        var file = FlightDocuments.effectFile(id);
        assertEquals("vdfrunrender:vdf/audit/projectile_sparks.vdf.json", file.toString());
        assertEquals(id, FlightDocuments.EFFECT_FILES.fileToId(file), "fileToId(idToFile) phải trả về đúng id");
    }

    @Test
    void effectMappingHandlesNestedPathsAndNonDefaultNamespace() {
        var id = ResourceLocation.parse("other_ns:deep/nested/effect");
        var file = FlightDocuments.effectFile(id);
        assertEquals("other_ns:vdf/deep/nested/effect.vdf.json", file.toString());
        assertEquals(id, FlightDocuments.EFFECT_FILES.fileToId(file));
    }

    // ===== Mapping template (P4: chuyển ghép chuỗi tay qua converter) =====

    @Test
    void templateMappingRoundTripsThroughGameConverter() {
        var id = ResourceLocation.parse("vdfrunrender:impacts/basic_hit");
        var file = VisualTemplates.templateFile(id);
        assertEquals("vdfrunrender:vfx_templates/impacts/basic_hit.json", file.toString());
        var back = VisualTemplates.TEMPLATE_FILES.fileToId(file);
        assertEquals(id, back, "template fileToId(idToFile) phải trả về đúng id");
    }

    @Test
    void templateMappingMatchesLegacyHandConcatenation() {
        // Parity với mapping cũ: "vfx_templates/" + path + ".json" — cùng prefix/extension
        var id = ResourceLocation.parse("vdfrunrender:impacts/basic_hit");
        var legacy = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                id.getNamespace(), "vfx_templates/" + id.getPath() + ".json");
        assertEquals(legacy, VisualTemplates.templateFile(id),
                "converter phải cho kết quả giống hệt ghép chuỗi cũ");
    }

    @Test
    void templateMappingHandlesNonDefaultNamespace() {
        var id = ResourceLocation.parse("custom_pack:motions/straight_line");
        var file = VisualTemplates.templateFile(id);
        assertEquals("custom_pack:vfx_templates/motions/straight_line.json", file.toString());
        assertEquals(id, VisualTemplates.TEMPLATE_FILES.fileToId(file));
    }
}
