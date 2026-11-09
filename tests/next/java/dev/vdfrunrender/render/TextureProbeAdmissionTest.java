package dev.vdfrunrender.render;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Pins the selected-fixture admission contract of TextureRenderProbe: only the texture fixtures the
 * probe renders are in scope, so unrelated definition errors (capability-disabled volume_test /
 * distortion_test assets) must never fail this probe, while a missing or errored selected fixture
 * must fail it in both probe phases. The helper is a static nested class so this test runs headless
 * and cannot initialize the probe's outer GL statics.
 */
class TextureProbeAdmissionTest {
    private static final ResourceLocation SPARKS=ResourceLocation.parse("vdfrunrender:audit/texture_sparks");
    private static final ResourceLocation SMOKE=ResourceLocation.parse("vdfrunrender:audit/texture_smoke");
    private static final ResourceLocation HALO=ResourceLocation.parse("vdfrunrender:audit/texture_halo");

    /** Stand-in for snapshot.definitions(); only presence matters to the guard. */
    private static Map<ResourceLocation,Object> admitted(ResourceLocation... ids) {
        var definitions=new LinkedHashMap<ResourceLocation,Object>();
        for(var id:ids)definitions.put(id,new Object());
        return definitions;
    }

    private static Map<ResourceLocation,String> unrelatedErrors() {
        return Map.of(
                ResourceLocation.parse("vdfrunrender:volume_test/cylinder"),
                "Runtime chưa hỗ trợ: Geometry renderer unavailable",
                ResourceLocation.parse("vdfrunrender:distortion_test/rift"),
                "Runtime chưa hỗ trợ: DISTORTION_WAVE unavailable");
    }

    @Test void guardIsScopedToTheTextureFixturesTheProbeRenders() {
        assertEquals(List.of(SPARKS,SMOKE,HALO),TextureRenderProbe.Admission.REQUIRED);
    }

    @Test void unrelatedDefinitionRejectionsDoNotFailSelectedTextureFixtures() {
        var definitions=admitted(SPARKS,SMOKE,HALO);
        var errors=unrelatedErrors();
        assertDoesNotThrow(()->TextureRenderProbe.Admission.requireAdmitted(definitions,errors),
                "unrelated volume_test/distortion_test errors must be report-only");
        var scope=TextureRenderProbe.Admission.scope(errors);
        assertEquals("selected-texture-fixtures",scope.get("success_scope"));
        assertEquals(Map.of(),scope.get("selectedFixtureErrors"));
        assertEquals(errors.size(),((Map<?,?>)scope.get("unrelatedDefinitionErrors")).size());
        assertEquals(List.of(SPARKS.toString(),SMOKE.toString(),HALO.toString()),scope.get("selectedFixtures"));
    }

    @Test void missingSelectedFixtureIsRejectedInBothProbePhases() {
        for(String phase:List.of("before","after"))
            for(var missing:List.of(SPARKS,SMOKE,HALO)) {
                var errors=new LinkedHashMap<ResourceLocation,String>();
                var definitions=admitted(SPARKS,SMOKE,HALO);
                definitions.remove(missing);
                var rejected=assertThrows(TextureRenderProbe.Admission.Rejected.class,
                        ()->TextureRenderProbe.Admission.requireAdmitted(definitions,errors),phase);
                assertTrue(rejected.getMessage().contains(missing.toString()),phase+" must name "+missing);
            }
    }

    @Test void errorForSelectedFixtureIsRejectedEvenWhenItsLastValidDefinitionIsRetained() {
        for(String phase:List.of("before","after")) {
            var definitions=admitted(SPARKS,SMOKE,HALO);
            var errors=new LinkedHashMap<ResourceLocation,String>();
            errors.put(HALO,"Invalid PNG while reloading");
            var rejected=assertThrows(TextureRenderProbe.Admission.Rejected.class,
                    ()->TextureRenderProbe.Admission.requireAdmitted(definitions,errors),phase);
            assertTrue(rejected.getMessage().contains(HALO.toString()),"retained last-valid definition must not mask its error");
        }
    }

    @Test void scopeKeepsUnrelatedAndSelectedErrorsSeparateAndNeverEmptyByOmission() {
        var errors=new LinkedHashMap<ResourceLocation,String>(unrelatedErrors());
        errors.put(SPARKS,"boom");
        var scope=TextureRenderProbe.Admission.scope(errors);
        assertEquals(Map.of(SPARKS.toString(),"boom"),scope.get("selectedFixtureErrors"));
        assertEquals(2,((Map<?,?>)scope.get("unrelatedDefinitionErrors")).size());
    }

    @Test void requiredIdsMatchTheAuthoredAuditFixtures()throws Exception {
        var assets=java.nio.file.Path.of(System.getProperty("runrender.next.project"))
                .resolve("src/next/resources/assets/vdfrunrender/vdf/audit");
        var authored=new ArrayList<String>();
        for(var id:TextureRenderProbe.Admission.REQUIRED) {
            var name=id.getPath().substring(id.getPath().lastIndexOf('/')+1);
            var json=com.google.gson.JsonParser.parseString(
                    java.nio.file.Files.readString(assets.resolve(name+".vdf.json"))).getAsJsonObject();
            authored.add(json.get("id").getAsString());
        }
        assertEquals(List.of(SPARKS.toString(),SMOKE.toString(),HALO.toString()),authored,
                "probe fixtures must be the authored audit definitions");
        assertEquals("selected-texture-fixtures",TextureRenderProbe.Admission.SUCCESS_SCOPE);
    }
}
