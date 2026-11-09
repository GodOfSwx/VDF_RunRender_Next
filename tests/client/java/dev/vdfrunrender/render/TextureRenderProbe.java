package dev.vdfrunrender.render;

import com.google.gson.*;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.Model.Blend;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import java.nio.file.*;
import java.util.*;

/** Opt-in GPU/resource reload check, using only its own title-screen client and private resource pack. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class TextureRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/texture-probe");
    /** Custom-reload mode writes here only; legacy probe outputs are never overwritten. */
    static Path CUSTOM_OUT;
    private static final BasicRenderBackend BACKEND=new BasicRenderBackend();
    private static final Map<String,Object> REPORT=new LinkedHashMap<>();
    private static boolean started,ready,done;private static long beginning,revision;
    private static int[] haloBefore;private static Object haloType;private static Throwable reloadFailure;
    private static final ResourceLocation RING=ResourceLocation.parse("vdfrunrender:textures/vfx/ring_soft.png");
    /**
     * Presentation scope of this probe. Only the texture fixtures rendered below are admitted; the
     * rest of the registry (capability-disabled volume_test/distortion_test assets) is reported but
     * never treated as an error-free global requirement. Static nested so headless tests can load it
     * without initializing the outer probe's GL statics. Required IDs live here, not on the probe.
     */
    static final class Admission {
        static final String SUCCESS_SCOPE="selected-texture-fixtures";
        static final List<ResourceLocation> REQUIRED=List.of(
                ResourceLocation.parse("vdfrunrender:audit/texture_sparks"),
                ResourceLocation.parse("vdfrunrender:audit/texture_smoke"),
                ResourceLocation.parse("vdfrunrender:audit/texture_halo"));
        static final class Rejected extends IllegalStateException {
            private static final long serialVersionUID=1L;
            Rejected(String message){super(message);}
        }
        /** Selected-vs-other definition errors, kept separate so neither is described as global. */
        static Map<String,Object> scope(Map<ResourceLocation,String> errors) {
            var selected=new LinkedHashMap<String,String>();var unrelated=new LinkedHashMap<String,String>();
            for(var entry:errors.entrySet())(REQUIRED.contains(entry.getKey())?selected:unrelated).put(entry.getKey().toString(),entry.getValue());
            var result=new LinkedHashMap<String,Object>();
            result.put("success_scope",SUCCESS_SCOPE);
            result.put("selectedFixtures",REQUIRED.stream().map(ResourceLocation::toString).toList());
            result.put("selectedFixtureErrors",selected);
            result.put("unrelatedDefinitionErrors",unrelated);
            return result;
        }
        /** Every selected fixture must be admitted and error-free; anything else is report-only. */
        static void requireAdmitted(Map<ResourceLocation,?> definitions,Map<ResourceLocation,String> errors) {
            for(var id:REQUIRED){
                if(!definitions.containsKey(id))throw new Rejected("Selected texture fixture is not admitted: "+id);
                var error=errors.get(id);
                if(error!=null)throw new Rejected("Selected texture fixture reported an error: "+id+" => "+error);
            }
        }
        private Admission(){}
    }
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event) {
        if(!Boolean.getBoolean("vdfrunrender.textureProbe")||done)return;
        var mc=Minecraft.getInstance();if(beginning==0)beginning=System.nanoTime();
        boolean customMode=Boolean.getBoolean("vdfrunrender.textureProbe.customReloadOnly");
        try {
            if(customMode){
                // Custom mode polls its own lifecycle FIRST: restoration must keep progressing
                // regardless of overlay/deadline. C4 loads a real world first, so its startup window
                // is wider; non-C4 custom runs keep the original 90 s deadline exactly.
                long deadline = c4Mode() ? 240_000_000_000L : 90_000_000_000L;
                if(!crRestoring&&!crTerminal&&System.nanoTime()-beginning>deadline){
                    beginRestore(mc,new IllegalStateException("Texture probe timeout"));
                }
                customReloadFrame(mc);
                return;
            }
            if(System.nanoTime()-beginning>90_000_000_000L)throw new IllegalStateException("Texture probe timeout");
            if(mc.getOverlay()!=null||VdfDefinitionRegistry.INSTANCE.snapshot().revision()==0)return;
            if(!started) {
                started=true;mc.options.pauseOnLostFocus=false;Files.createDirectories(OUTPUT);
                var snapshot=VdfDefinitionRegistry.INSTANCE.snapshot();
                Admission.requireAdmitted(snapshot.definitions(),snapshot.errors());
                var admissionBefore=Admission.scope(snapshot.errors());
                REPORT.put("definitions",snapshot.definitions().size());revision=snapshot.revision();
                REPORT.put("success_scope",Admission.SUCCESS_SCOPE);
                REPORT.put("selectedFixtures",admissionBefore.get("selectedFixtures"));
                REPORT.put("errorsBeforeReload",snapshot.errors());
                REPORT.put("selectedFixtureErrorsBefore",admissionBefore.get("selectedFixtureErrors"));
                REPORT.put("unrelatedDefinitionErrorsBefore",admissionBefore.get("unrelatedDefinitionErrors"));
                var cases=new ArrayList<Map<String,Object>>();
                for(String name:List.of("texture_sparks","texture_smoke","texture_halo")) {
                    String json=Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/"+name+".vdf.json"));
                    var plain=JsonParser.parseString(json).getAsJsonObject();
                    for(var material:plain.getAsJsonArray("materials"))material.getAsJsonObject().remove("texture");
                    int[] textured=render(json,name+".png"),untextured=render(plain.toString(),name+"-plain.png");
                    int differences=differences(textured,untextured);
                    if(differences<100)throw new IllegalStateException("No visible texture difference: "+name);
                    cases.add(Map.of("effect",name,"differentPixelsFromUntextured",differences));
                    if(name.equals("texture_halo")) {
                        haloBefore=textured;var shades=new HashSet<Integer>();for(int pixel:textured)shades.add(pixel);
                        REPORT.put("haloShades",shades.size());if(shades.size()<64)throw new IllegalStateException("Sprite alpha does not produce soft gradients");
                    }
                    if(name.equals("texture_sparks")) {
                        int warm=0;for(int pixel:textured)if((pixel&255)>((pixel>>>16)&255)+10)warm++;
                        REPORT.put("warmSparkPixels",warm);if(warm<30)throw new IllegalStateException("Particle material tint is missing");
                    }
                }
                REPORT.put("cases",cases);
                haloType=PlaybackRenderTypes.material(Blend.ADDITIVE,RING);
                boolean renderTypeReused=haloType==PlaybackRenderTypes.material(Blend.ADDITIVE,RING);
                REPORT.put("renderTypeReused",renderTypeReused);
                if(!renderTypeReused)throw new IllegalStateException("PlaybackRenderTypes.material must reuse one RenderType per (blend,texture) until the cache is cleared");
                var pack=Path.of("resourcepacks/texture-probe-reload");Files.createDirectories(pack.resolve("assets/vdfrunrender/textures/vfx"));
                Files.writeString(pack.resolve("pack.mcmeta"),"{\"pack\":{\"pack_format\":34,\"description\":\"Private texture reload probe\"}}");
                try(var input=Files.newInputStream(Path.of("../runtime/build/resources/main/assets/vdfrunrender/textures/vfx/ring_soft.png"));var image=com.mojang.blaze3d.platform.NativeImage.read(input)) {
                    image.applyToAllPixels(pixel->(pixel&0xff000000)|0x0000ff00);
                    image.writeToFile(pack.resolve("assets/vdfrunrender/textures/vfx/ring_soft.png"));
                }
                var repository=mc.getResourcePackRepository();repository.reload();
                var selected=new ArrayList<>(repository.getSelectedIds());String id="file/texture-probe-reload";
                if(!repository.isAvailable(id))throw new IllegalStateException("Private probe pack unavailable: "+repository.getAvailableIds());
                selected.add(id);repository.setSelected(selected);
                mc.reloadResourcePacks().whenCompleteAsync((unused,failure)->{reloadFailure=failure;ready=true;},mc);
            } else if(ready) {
                if(reloadFailure!=null)throw new IllegalStateException("Resource reload failed",reloadFailure);
                String json=Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/texture_halo.vdf.json"));
                int[] after=render(json,"texture_halo-reloaded.png");int changed=differences(haloBefore,after);
                var snapshot=VdfDefinitionRegistry.INSTANCE.snapshot();
                if(changed<100||snapshot.revision()<=revision)throw new IllegalStateException("Reload did not update PNG/definitions");
                Admission.requireAdmitted(snapshot.definitions(),snapshot.errors());
                var admissionAfter=Admission.scope(snapshot.errors());
                REPORT.put("reloadChangedPixels",changed);REPORT.put("revisionBefore",revision);REPORT.put("revisionAfter",snapshot.revision());
                boolean renderTypeInvalidated=haloType!=PlaybackRenderTypes.material(Blend.ADDITIVE,RING);
                REPORT.put("renderTypeInvalidated",renderTypeInvalidated);
                if(!renderTypeInvalidated)throw new IllegalStateException("clearTextureCache must drop cached textured RenderTypes after a resource reload; the pre-reload RenderType was still returned");
                REPORT.put("errorsAfterReload",snapshot.errors());
                REPORT.put("selectedFixtureErrorsAfter",admissionAfter.get("selectedFixtureErrors"));
                REPORT.put("unrelatedDefinitionErrorsAfter",admissionAfter.get("unrelatedDefinitionErrors"));
                REPORT.put("success",true);finish(mc);
            }
        } catch(Throwable failure) {
            if(customMode){
                // Enter the SAME restore lifecycle as in-mode failures; never write the legacy report.
                beginRestore(mc,failure);
                return;
            }
            REPORT.put("success",false);REPORT.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Texture probe failed",failure);finish(mc);
        }
    }
    private static int[] render(String json,String filename)throws Exception {
        var effect=new VdfInstance(VdfLoader.load(json),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
        try {
            for(int tick=0;tick<24;tick++)effect.tick(.05);
            return render(effect,filename);
        } finally {
            effect.stop();
        }
    }
    /**
     * Captures an ALREADY-OWNED effect: the caller keeps instance identity across reload phases.
     * Owns its own FBO/modelview/projection/viewport scope per call (never spans a reload frame)
     * and never stops the instance.
     */
    private static int[] render(VdfInstance effect,String filename)throws Exception {
        int draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int[] viewport=new int[4];GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport);
        var mc=Minecraft.getInstance();var modelView=RenderSystem.getModelViewStack();modelView.pushMatrix();modelView.identity();RenderSystem.applyModelViewMatrix();
        RenderSystem.backupProjectionMatrix();RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(-2,2,-2,2,-10,10),VertexSorting.ORTHOGRAPHIC_Z);
        var target=new TextureTarget(512,512,true,false);
        try {
            for(int i=0;i<16&&GL11.glGetError()!=GL11.GL_NO_ERROR;i++){}
            RenderSystem.depthMask(true);target.setClearColor(.04F,.06F,.09F,1);target.clear(false);target.bindWrite(true);RenderSystem.setShaderColor(1,1,1,1);
            BACKEND.render(List.of(effect),new Camera(),1,mc.renderBuffers().bufferSource(),new Matrix4f());
            GL11.glFinish();int error=GL11.glGetError();if(error!=GL11.GL_NO_ERROR)throw new IllegalStateException("OpenGL error "+error+" in "+filename);
            try(var image=Screenshot.takeScreenshot(target)){image.writeToFile(normalizedOutput(filename));return image.getPixelsRGBA();}
        } finally {
            target.destroyBuffers();modelView.popMatrix();RenderSystem.applyModelViewMatrix();RenderSystem.restoreProjectionMatrix();
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);RenderSystem.viewport(viewport[0],viewport[1],viewport[2],viewport[3]);
        }
    }
    /** Custom-reload mode writes under its own directory; legacy names stay at the probe root. */
    private static Path normalizedOutput(String filename){
        var directory=CUSTOM_OUT!=null&&filename.startsWith("custom-")?CUSTOM_OUT:OUTPUT;
        try{Files.createDirectories(directory);}catch(Exception failure){
            throw new IllegalStateException("Cannot create probe output directory: "+directory,failure);
        }
        return directory.resolve(filename);
    }
    // ==================== C2 CUSTOM_MESH RELOAD / FAULT MODE ====================
    // Opt-in via -Dvdfrunrender.textureProbe.customReloadOnly=true on the title screen.
    // Isolated delta over the REAL resource pipeline: A (valid 2-quad OBJ/MTL) -> B (identical OBJ,
    // corrupt MTL only) -> C (3-quad OBJ + repaired MTL + changed VDF material). Proves the
    // published definition+binding PAIR is retained whole when the real ObjLoader bake fails, that
    // an instance created after the failure still pins payload A, and that a valid edit publishes a
    // new pair. Correctness only: no timing/allocation/perf claim.

    private static final String CR_DEF_ID = "vdfrunrender:c2/custom_reload";
    private static final String CR_OBJ_ID = "vdfrunrender:models/c2_reload.obj";
    private static final String CR_MTL_ID = "vdfrunrender:models/c2_reload.mtl";
    private static final String CR_MTL_FILE = "c2_reload.mtl";
    private static final String CR_PACK_NAME = "c2-custom-reload-probe";
    private static final String CR_MALFORMED_KD = "UNIQUE_INVALID_FLOAT";
    private static final int CR_FROZEN_TICKS = 20;
    private static final double CR_FROZEN_AGE = CR_FROZEN_TICKS * 0.05;
    private static final long CR_RESTORE_TIMEOUT_MS = 30_000L;

    private static Path crPack;
    private static boolean crPackOwned;
    private static List<String> crOriginalSelection;
    private static boolean crPending, crPendingDone;
    private static Throwable crPendingFailure;
    private static int crAwaited;
    private static long crRestoreDeadline;
    private static boolean crRestoring;
    private static boolean crTerminal;
    private static int crPhase;
    private static VdfRuntimeManager crManager;
    private static VdfInstance crOldA, crNewAfterB, crNewC;
    private static dev.archetype.vfx.core.Model.Definition crDefinitionA;
    private static CustomMeshResources.CollectedMesh crBindingA;
    private static String crOptionsHashBefore, crOptionsHashAtReport;
    private static List<String> crSavesBefore, crSavesAtReport;
    private static String crOriginalFailure;

    private static boolean crRestoreSucceeded;

    private static final Map<String, Object> crReport = new LinkedHashMap<>();
    private static final Map<String, Object> crPhaseA = new LinkedHashMap<>();
    private static final Map<String, Object> crPhaseB = new LinkedHashMap<>();
    private static final Map<String, Object> crPhaseC = new LinkedHashMap<>();

    // ==================== C4 ASSET / PNG RELOAD MODE ====================
    // Opt-in delta on top of customReloadOnly: runs the SAME three A/B/C reload phases for the
    // existing custom fixture, and additionally reloads the single orb_surface.png the three
    // selected texture fixtures use. A writes a magenta marker through the probe-owned pack;
    // B proves the live ResourceManager serves it, then writes the original bytes back; C proves
    // the original bytes are restored and that every capture is pixel-identical to A.
    private static final String C4_TEXTURE_ID = "vdfrunrender:textures/vfx/orb_surface.png";
    private static final String C4_PACK_NAME = "c4-asset-reload-probe";
    private static final String C4_ORB_REL = "assets/vdfrunrender/textures/vfx/orb_surface.png";
    private static final List<String> C4_ASSETS = List.of("cone_texture", "pyramid_texture", "spline_texture");
    private static final Vec3 C4_EYE = new Vec3(3, 1.7, 4), C4_TARGET = new Vec3(0, 1, 0);
    private static final Map<String, VdfInstance> c4Effects = new LinkedHashMap<>();
    private static final Map<String, Map<String, Object>> c4CapturesA = new LinkedHashMap<>();
    private static final Map<String, Object> c4ReportMap = new LinkedHashMap<>();
    private static final Map<String, Object> c4PhaseA = new LinkedHashMap<>();
    private static final Map<String, Object> c4PhaseB = new LinkedHashMap<>();
    private static final Map<String, Object> c4PhaseC = new LinkedHashMap<>();
    private static byte[] c4OriginalPng, c4MarkerPng;
    private static String c4OriginalSha, c4MarkerSha;
    private static Path c4Pack;
    private static boolean c4PackOwned;

    static boolean c4Mode() {
        return Boolean.getBoolean("vdfrunrender.textureProbe.c4AssetReload");
    }

    /** Entry point for this mode; any failure is routed through the same restore lifecycle. */
    static void customReloadFrame(Minecraft mc) {
        if (crTerminal) return;
        try {
            // Restoration ALWAYS progresses, regardless of overlay/revision.
            if (crRestoring) { pollRestore(mc); return; }
            // Before starting (and before each capture phase) the title screen must be ready:
            // an overlay-driven reload would race the probe's own reload requests. The callback
            // flag alone does not prove the title screen is usable.
            boolean titleReady = mc.getOverlay() == null
                    && VdfDefinitionRegistry.INSTANCE.snapshot().revision() > 0
                    && (!c4Mode() || mc.level != null);
            if (crPending) {
                if (!crPendingDone) return; // never block the render thread on a reload
                crPending = false;
                if (crPendingFailure != null) {
                    var failure = crPendingFailure;
                    crPendingFailure = null;
                    throw new IllegalStateException("Resource reload failed", failure);
                }
                if (!titleReady) { // hold the completed phase until the screen is ready again
                    crPending = true;
                    crPendingDone = true;
                    return;
                }
                switch (crAwaited) {
                    case 1 -> { phaseA(mc); requestReload(mc, 2); }
                    case 2 -> { phaseB(mc); requestReload(mc, 3); }
                    case 3 -> { phaseC(mc); beginRestore(mc, null); }
                    default -> { }
                }
                return;
            }
            if (crPhase == 0 && titleReady) beginScenario(mc);
        } catch (Throwable failure) {
            beginRestore(mc, failure);
        }
    }

    private static void requestReload(Minecraft mc, int awaited) {
        crAwaited = awaited;
        crPending = true;
        crPendingDone = false;
        crPendingFailure = null;
        mc.reloadResourcePacks().whenCompleteAsync((unused, failure) -> {
            crPendingFailure = failure;
            crPendingDone = true; // readiness flag, set by the callback itself
        }, mc);
    }

    private static void beginScenario(Minecraft mc) throws Exception {
        crPhase = 1;
        if (c4Mode()) {
            // The host passes an explicit, absolute, unique directory holding at most this run's
            // client.log/client-args.txt. Refuse anything else before the probe writes a byte.
            final Path admitted;
            try {
                admitted = C4Output.admit(System.getProperty("vdfrunrender.textureProbe.output"));
            } catch (C4Output.Rejected rejected) {
                // There is no safe place for a report on an inadmissible path, so none is written.
                VdfRunRenderMod.LOGGER.error("[C4] {}; refusing to start and writing no report",
                        rejected.getMessage());
                done = true;
                mc.execute(mc::stop);
                return;
            }
            CUSTOM_OUT = admitted;
        } else {
            CUSTOM_OUT = OUTPUT.resolve("custom-reload");
        }
        Files.createDirectories(CUSTOM_OUT);
        var repo = mc.getResourcePackRepository();
        crOriginalSelection = new ArrayList<>(repo.getSelectedIds());
        // A host-authored id makes the run identity precommitted, so a stale report can never be
        // mistaken for this attempt.
        var expectedRunId = System.getProperty("vdfrunrender.textureProbe.expectedRunId");
        crReport.put("runId", expectedRunId != null && !expectedRunId.isBlank()
                ? expectedRunId
                : "custom-reload-" + java.util.UUID.randomUUID());
        crReport.put("probe", "texture-custom-reload");
        crReport.put("mode", c4Mode() ? "customReloadOnly+c4AssetReload" : "customReloadOnly");
        crReport.put("scope", "correctness-only; no timing or allocation claim");
        crReport.put("originalSelection", List.copyOf(crOriginalSelection));
        crReport.put("environment", Map.of(
                "glRenderer", String.valueOf(GL11.glGetString(GL11.GL_RENDERER)),
                "glVersion", String.valueOf(GL11.glGetString(GL11.GL_VERSION)),
                "java", System.getProperty("java.version")));
        // Measured inputs, not self-certified flags.
        crOptionsHashBefore = hashIfPresent(Path.of("options.txt"));
        crSavesBefore = inventory(Path.of("saves"));
        crReport.put("optionsSha256Before", crOptionsHashBefore);
        crReport.put("savesBefore", crSavesBefore);

        BACKEND.profiler().setEnabled(true);
        BACKEND.visibility().setEnabled(true);
        BACKEND.quality().setEnabled(true);
        // C4 additionally owns three selected texture fixtures plus one in-memory spline variant.
        crManager = new VdfRuntimeManager(c4Mode() ? 8 : 3, 8192);

        crPack = Path.of("").toAbsolutePath().normalize().resolve("resourcepacks").normalize()
                .resolve(CR_PACK_NAME).normalize();
        if (!crPack.getParent().equals(Path.of("").toAbsolutePath().normalize().resolve("resourcepacks").normalize())) {
            throw new IllegalStateException("Probe pack path escaped the run resourcepacks directory");
        }
        // CREATE_NEW: a pre-existing user pack root makes us refuse before touching any of its files.
        crPackOwned = SafePack.createRoot(crPack);
        if (!crPackOwned) {
            throw new IllegalStateException("Refusing to reuse an existing pack root: " + crPack);
        }
        SafePack.writeOwned(crPack, "pack.mcmeta",
                "{\"pack\":{\"pack_format\":34,\"description\":\"C2 custom mesh reload probe\"}}");
        writePhase(crPack, 2, Fixtures.validMtl(), 30, "[0.30,0.60,1.0,1.0]");
        crReport.put("packPath", crPack.toString());

        // A freshly created pack root is only discoverable after the repository rescans.
        repo.reload();
        var packId = "file/" + CR_PACK_NAME;
        if (!repo.isAvailable(packId)) {
            throw new IllegalStateException("Probe pack not discoverable after repository reload: "
                    + repo.getAvailableIds());
        }
        var selected = new ArrayList<>(crOriginalSelection);
        selected.add(packId);
        repo.setSelected(selected);
        crReport.put("selectedWithProbePack", List.copyOf(repo.getSelectedIds()));
        requestReload(mc, 1);
    }

    /**
     * Fixture text shared by the real mode and the validator. Nested/static and free of
     * GL-dependent outer state so headless tests can reproduce the exact expected bytes.
     */
    static final class Fixtures {
        static final String MALFORMED_KD = "UNIQUE_INVALID_FLOAT";
        static final String DEF_ID = "vdfrunrender:c2/custom_reload";
        static final String OBJ_ID = "vdfrunrender:models/c2_reload.obj";
        static final String MTL_FILE = "c2_reload.mtl";

        static String validMtl() {
            return "newmtl M\nKd 0.30 0.60 1.0\nKa 0 0 0\nKs 0 0 0\nNs 0\nillum 1\n";
        }

        /** Syntactically fine MTL whose only defect is the unparsable Kd token. */
        static String badMtl() {
            return "newmtl M\nKd " + MALFORMED_KD + " 1 1\nKa 0 0 0\n";
        }

        static String goodMtl() {
            return "newmtl M\nKd 1.0 0.35 0.15\nKa 0 0 0\nKs 0 0 0\nNs 0\nillum 1\n";
        }

        static String malformedKdLine() {
            return "Kd " + MALFORMED_KD + " 1 1";
        }

        static String buildObj(int quads) {
            var text = new StringBuilder("mtllib " + MTL_FILE + "\nusemtl M\n");
            for (int q = 0; q < quads; q++) {
                double x0 = -0.40 + q * 0.50, x1 = x0 + 0.42;
                text.append("v ").append(x0).append(" 0.10 0\n");
                text.append("v ").append(x1).append(" 0.10 0\n");
                text.append("v ").append(x1).append(" 0.85 0\n");
                text.append("v ").append(x0).append(" 0.85 0\n");
                int b = q * 4;
                text.append("f ").append(b + 1).append(' ').append(b + 2).append(' ')
                        .append(b + 3).append(' ').append(b + 4).append('\n');
            }
            return text.toString();
        }

        static String buildVdf(int lifetime, String color) {
            return """
                    {"vdf_version":1,"id":"%s","parameters":{},"paths":[],
                     "geometries":[{"id":"g","kind":"CUSTOM_MESH","resource":"%s"}],
                     "materials":[{"id":"m","color":%s,"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                     "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                       "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":%d},"drivers":[]}],
                     "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                    """.formatted(DEF_ID, OBJ_ID, color, lifetime);
        }

        static String sha256(String text) {
            try {
                return java.util.HexFormat.of().formatHex(java.security.MessageDigest
                        .getInstance("SHA-256")
                        .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        }

        private Fixtures() {}
    }

    private static void writePhase(Path pack, int quads, String mtl, int lifetime, String color) throws Exception {
        SafePack.writeOwned(pack, "assets/vdfrunrender/models/c2_reload.obj", Fixtures.buildObj(quads));
        SafePack.writeOwned(pack, "assets/vdfrunrender/models/c2_reload.mtl", mtl);
        SafePack.writeOwned(pack, "assets/vdfrunrender/vdf/c2/custom_reload.vdf.json",
                Fixtures.buildVdf(lifetime, color));
    }

    private static ResourceLocation crId() { return ResourceLocation.parse(CR_DEF_ID); }

    /** Creates the instance through the REAL manager path, then advances only that instance. */
    private static VdfInstance spawnFrozen(long seed) {
        var effect = crManager.playDefinition(VdfDefinitionRegistry.INSTANCE.snapshot().definitions().get(crId()),
                Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), seed);
        for (int i = 0; i < CR_FROZEN_TICKS; i++) effect.tick(0.05);
        if (crManager.failureCount() != 0) throw new IllegalStateException(
                "Manager tick failure: " + crManager.lastFailure());
        return effect;
    }

    private static void phaseA(Minecraft mc) throws Exception {
        var snapshot = VdfDefinitionRegistry.INSTANCE.snapshot();
        var error = snapshot.errors().get(crId());
        if (error != null) throw new IllegalStateException("Phase A fixture not admitted: " + error);
        crDefinitionA = snapshot.definitions().get(crId());
        crBindingA = snapshot.customMesh(crId(), "g");
        if (crDefinitionA == null || crBindingA == null) {
            throw new IllegalStateException("Phase A published no definition/binding pair");
        }
        crOldA = spawnFrozen(24701L);
        requirePinned(crOldA, crBindingA, "Phase A instance");
        var objText = readResourceText(mc, CR_OBJ_ID);
        var mtlText = readResourceText(mc, CR_MTL_ID);
        var pixels = renderCustom(crOldA, "custom-a1.png");
        crPhaseA.putAll(capture("A", crOldA, pixels, "custom-a1.png", snapshot.revision(), crBindingA, crDefinitionA));
        crPhaseA.put("objSha256", sha256Text(objText));
        crPhaseA.put("mtlSha256", sha256Text(mtlText));
        crPhaseA.put("objFaceCount", preflight(objText).faceCount());
        crPhaseA.put("objPreflightValid", preflight(objText).problem().isEmpty());
        crReport.put("a", crPhaseA);
        VdfRunRenderMod.LOGGER.info("[C2-CR] A quads={} verts={} pixels={}",
                crBindingA.quadCount(), crPhaseA.get("submittedVertices"), pixels);
        // B: identical OBJ bytes, only the MTL becomes unparsable.
        writePhase(crPack, 2, Fixtures.badMtl(), 31,
                "[0.30,0.60,1.0,1.0]");
        if (c4Mode()) c4PhaseA(mc);
    }

    private static void phaseB(Minecraft mc) throws Exception {
        var snapshot = VdfDefinitionRegistry.INSTANCE.snapshot();
        var bad = new LinkedHashMap<String, Object>();
        bad.put("id", "B");
        bad.put("fixtureError", snapshot.errors().get(crId()));
        bad.put("definitionIdenticalToA", snapshot.definitions().get(crId()) == crDefinitionA);
        var bindingAfter = snapshot.customMesh(crId(), "g");
        bad.put("bindingIdenticalToA", bindingAfter == crBindingA);
        bad.put("publishedQuadCount", bindingAfter == null ? -1 : bindingAfter.quadCount());
        bad.put("revision", snapshot.revision());

        // Independent causal evidence: exactly what the live ResourceManager now serves.
        var objText = readResourceText(mc, CR_OBJ_ID);
        var mtlText = readResourceText(mc, CR_MTL_ID);
        bad.put("badMtlSha256", sha256Text(mtlText));
        bad.put("badMtlMalformedKdLine", mtlText.lines()
                .filter(l -> l.startsWith("Kd ") && l.contains(CR_MALFORMED_KD)).findFirst().orElse(null));
        bad.put("badObjSha256", sha256Text(objText));
        bad.put("badObjIdenticalToA", sha256Text(objText).equals(crPhaseA.get("objSha256")));
        var preflight = preflight(objText);
        bad.put("badObjPreflightValid", preflight.problem().isEmpty());
        bad.put("badObjFaceCount", preflight.faceCount());

        crNewAfterB = spawnFrozen(24702L);
        requirePinned(crNewAfterB, crBindingA, "Post-failure instance");
        bad.put("newInstanceUsesPinnedA", true);
        var newPixels = renderCustom(crNewAfterB, "custom-b-fallback.png");
        bad.putAll(capture("Bnew", crNewAfterB, newPixels, "custom-b-fallback.png", snapshot.revision(), crBindingA, crDefinitionA));
        var oldPixels = renderCustom(crOldA, "custom-olda-after-b.png");
        bad.put("oldAPixels", oldPixels);
        bad.put("oldAUnchanged", java.util.Objects.equals(sha256Of("custom-a1.png"),
                sha256Of("custom-olda-after-b.png")));
        crPhaseB.putAll(bad);
        crReport.put("b", crPhaseB);
        crReport.put("oldAAfterB", capture("oldA-B", crOldA, oldPixels, "custom-olda-after-b.png",
                snapshot.revision(), crBindingA, crDefinitionA));
        VdfRunRenderMod.LOGGER.info("[C2-CR] B error={} defSame={} bindSame={}",
                bad.get("fixtureError"), bad.get("definitionIdenticalToA"), bad.get("bindingIdenticalToA"));
        writePhase(crPack, 3, Fixtures.goodMtl(), 32,
                "[1.0,0.35,0.15,1.0]");
        if (c4Mode()) c4PhaseB(mc);
    }

    private static void phaseC(Minecraft mc) throws Exception {
        var snapshot = VdfDefinitionRegistry.INSTANCE.snapshot();
        var error = snapshot.errors().get(crId());
        if (error != null) throw new IllegalStateException("Phase C did not clear the error: " + error);
        var definitionAfter = snapshot.definitions().get(crId());
        var bindingAfter = snapshot.customMesh(crId(), "g");
        if (definitionAfter == null || bindingAfter == null) {
            throw new IllegalStateException("Phase C published no definition/binding pair");
        }
        crReport.put("definitionChangedAfterC", definitionAfter != crDefinitionA);
        crReport.put("bindingChangedAfterC", bindingAfter != crBindingA);
        crNewC = spawnFrozen(24703L);
        requirePinned(crNewC, bindingAfter, "Phase C instance");
        var pixels = renderCustom(crNewC, "custom-c.png");
        crPhaseC.putAll(capture("C", crNewC, pixels, "custom-c.png", snapshot.revision(), bindingAfter, definitionAfter));
        var objText = readResourceText(mc, CR_OBJ_ID);
        crPhaseC.put("objFaceCount", preflight(objText).faceCount());
        crPhaseC.put("objPreflightValid", preflight(objText).problem().isEmpty());
        crReport.put("c", crPhaseC);
        var oldPixels = renderCustom(crOldA, "custom-olda-after-c.png");
        crReport.put("oldAAfterC", capture("oldA-C", crOldA, oldPixels, "custom-olda-after-c.png",
                snapshot.revision(), crBindingA, crDefinitionA));
        VdfRunRenderMod.LOGGER.info("[C2-CR] C quads={} verts={} pixels={}",
                bindingAfter.quadCount(), crPhaseC.get("submittedVertices"), pixels);
        if (c4Mode()) c4PhaseC(mc);
    }

    // ---------- C4: asset reload of the one orb PNG used by the selected texture fixtures ----------

    private static ResourceLocation c4Texture() { return ResourceLocation.parse(C4_TEXTURE_ID); }

    private static VdfInstance c4Spawn(String asset, long seed) {
        var id = ResourceLocation.parse("vdfrunrender:test/" + asset);
        var definition = VdfDefinitionRegistry.INSTANCE.snapshot().definitions().get(id);
        if (definition == null) throw new IllegalStateException("C4 selected asset is not admitted: " + id
                + " => " + VdfDefinitionRegistry.INSTANCE.snapshot().errors().get(id));
        var effect = crManager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), seed);
        for (int i = 0; i < CR_FROZEN_TICKS; i++) effect.tick(.05);
        if (crManager.failureCount() != 0) throw new IllegalStateException(
                "C4 manager tick failure: " + crManager.lastFailure());
        return effect;
    }

    /** One capture through SceneRenderProbe: same camera/target for every asset and phase. */
    private static Map<String, Object> c4Capture(String asset, VdfInstance effect, String filename) throws Exception {
        return c4Capture(asset, effect, filename, C4_EYE, C4_TARGET);
    }

    private static Map<String, Object> c4Capture(String asset, VdfInstance effect, String filename,
                                                 Vec3 eye, Vec3 target) throws Exception {
        if (effect == null) throw new IllegalStateException("C4 has no effect for " + asset);
        int pixels = SceneRenderProbe.render(effect, filename, eye, target, 1f, CUSTOM_OUT);
        int submitted = (int) SceneRenderProbe.profiler().snapshot().frame().vertices();
        int reserved = (int) SceneRenderProbe.quality().stats().reservedVertices();
        int dropped = SceneRenderProbe.quality().stats().droppedCommands();
        int glError = GL11.glGetError();
        if (pixels <= 0) throw new IllegalStateException("C4 " + asset + " has no visible output");
        if (glError != 0) throw new IllegalStateException("C4 " + asset + " left GL error " + glError);
        if (submitted <= 0) throw new IllegalStateException("C4 " + asset + " submitted no vertices");
        if (reserved != submitted) throw new IllegalStateException(
                "C4 " + asset + " reserve/actual parity broken: " + reserved + " != " + submitted);
        if (dropped != 0) throw new IllegalStateException("C4 " + asset + " dropped commands: " + dropped);
        var capture = new LinkedHashMap<String, Object>();
        capture.put("visiblePixels", pixels);
        capture.put("submittedVertices", submitted);
        capture.put("reservedVertices", reserved);
        capture.put("droppedCommands", dropped);
        capture.put("glError", glError);
        capture.put("pngSha256", sha256Of(filename));
        capture.put("assetErrors", List.copyOf(VdfDefinitionRegistry.INSTANCE.snapshot().errors().keySet().stream()
                .filter(c4Assets()::contains).map(ResourceLocation::toString).toList()));
        return capture;
    }

    private static List<ResourceLocation> c4Assets() {
        return C4_ASSETS.stream().map(a -> ResourceLocation.parse("vdfrunrender:test/" + a)).toList();
    }

    private static void c4PhaseA(Minecraft mc) throws Exception {
        if (mc.level == null) throw new IllegalStateException("C4 phase A started without a loaded level");
        // SceneRenderProbe is the existing production-render capture path; turn its counters on once.
        SceneRenderProbe.profiler().setEnabled(true);
        SceneRenderProbe.quality().setEnabled(true);
        // The pack is created HERE (not in beginScenario) so the existing C2 pack/flow is untouched.
        crReport.put("c4AssetReload", true);
        crReport.put("c4Assets", C4_ASSETS);
        crReport.put("c4Texture", C4_TEXTURE_ID);
        c4OriginalPng = readResourceBytes(mc, C4_TEXTURE_ID);
        c4OriginalSha = sha256Bytes(c4OriginalPng);
        var orb = Path.of("").toAbsolutePath().normalize().resolve("resourcepacks").normalize()
                .resolve(C4_PACK_NAME).normalize();
        if (!orb.getParent().equals(Path.of("").toAbsolutePath().normalize()
                .resolve("resourcepacks").normalize())) {
            throw new IllegalStateException("C4 pack path escaped the run resourcepacks directory");
        }
        boolean owned = SafePack.createRoot(orb);
        if (!owned) throw new IllegalStateException("Refusing to reuse an existing C4 pack root: " + orb);
        c4Pack = orb;
        c4PackOwned = true;
        SafePack.writeOwned(orb, "pack.mcmeta",
                "{\"pack\":{\"pack_format\":34,\"description\":\"C4 orb asset reload probe\"}}");
        // Exact authored dimensions/alpha must survive the override.
        int width, height;
        try (var input = new java.io.ByteArrayInputStream(c4OriginalPng);
             var image = com.mojang.blaze3d.platform.NativeImage.read(input)) {
            width = image.getWidth();
            height = image.getHeight();
            image.applyToAllPixels(pixel -> (pixel & 0xff000000) | 0x00ff00ff); // magenta, alpha kept
            c4MarkerPng = image.asByteArray();
        }
        try (var input = new java.io.ByteArrayInputStream(c4MarkerPng);
             var image = com.mojang.blaze3d.platform.NativeImage.read(input)) {
            if (image.getWidth() != width || image.getHeight() != height) {
                throw new IllegalStateException("C4 marker changed PNG dimensions");
            }
            int alphaPixels = 0;
            for (int pixel : image.getPixelsRGBA()) if ((pixel >>> 24) != 0) alphaPixels++;
            if (alphaPixels == 0) throw new IllegalStateException("C4 marker lost every alpha byte");
        }
        SafePack.writeOwned(orb, C4_ORB_REL, c4MarkerPng);
        c4MarkerSha = sha256Bytes(c4MarkerPng);
        var repo = mc.getResourcePackRepository();
        repo.reload();
        var packId = "file/" + C4_PACK_NAME;
        if (!repo.isAvailable(packId)) {
            throw new IllegalStateException("C4 pack not discoverable after repository reload: "
                    + repo.getAvailableIds());
        }
        var selected = new ArrayList<>(repo.getSelectedIds());
        selected.add(packId);
        repo.setSelected(selected);
        // Spawn all effects ONCE, from the A registry, and keep the same instances across A/B/C.
        for (var asset : C4_ASSETS) c4Effects.put(asset, c4Spawn(asset, 30_001L));
        c4Effects.put("spline_variant", c4SpawnVariant());
        for (var asset : C4_ASSETS) {
            c4CapturesA.put(asset, c4Capture(asset, c4Effects.get(asset), "custom-c4-a-" + asset + ".png"));
        }
        c4CapturesA.put("spline_angled", c4Capture("spline_texture", c4Effects.get("spline_texture"),
                "custom-c4-a-spline-angled.png", new Vec3(3, 3, 4), C4_TARGET));
        Vec3 sideEye = new Vec3(4, 1, 0);
        Vec3 sideTarget = new Vec3(0, 1, 0);
        int side = SceneRenderProbe.render(c4Effects.get("spline_texture"),
                "custom-c4-a-spline-side.png", sideEye, sideTarget, 1f, CUSTOM_OUT);
        int below = SceneRenderProbe.render(c4Effects.get("spline_texture"),
                "custom-c4-a-spline-cap-below.png", new Vec3(0.01, 4, 0.01), sideTarget, 1f, CUSTOM_OUT);
        if (side <= 0 || below <= 0) throw new IllegalStateException("C4 spline view has no visible output");
        var variant = c4Capture("spline_variant", c4Effects.get("spline_variant"),
                "custom-c4-a-spline-variant.png");
        var channels = new LinkedHashMap<String, Object>();
        var sample = c4Effects.get("spline_texture").sample;
        channels.put("authoredWidth", sample.presentation[dev.archetype.vfx.core.PresentationChannels.SPLINE_WIDTH]);
        channels.put("authoredDepth", sample.presentation[dev.archetype.vfx.core.PresentationChannels.SPLINE_DEPTH]);
        channels.put("authoredTwist", sample.presentation[dev.archetype.vfx.core.PresentationChannels.SPLINE_TWIST]);
        var variantSample = c4Effects.get("spline_variant").sample;
        channels.put("variantWidth", variantSample.presentation[dev.archetype.vfx.core.PresentationChannels.SPLINE_WIDTH]);
        channels.put("variantDepth", variantSample.presentation[dev.archetype.vfx.core.PresentationChannels.SPLINE_DEPTH]);
        channels.put("variantTwist", variantSample.presentation[dev.archetype.vfx.core.PresentationChannels.SPLINE_TWIST]);
        c4PhaseA.put("originalSha256", c4OriginalSha);
        c4PhaseA.put("markerSha256", c4MarkerSha);
        c4PhaseA.put("width", width);
        c4PhaseA.put("height", height);
        c4PhaseA.put("captures", c4CapturesA);
        c4PhaseA.put("splineSideVisiblePixels", side);
        c4PhaseA.put("splineBelowVisiblePixels", below);
        c4PhaseA.put("splineVariant", variant);
        c4PhaseA.put("splineChannels", channels);
        crReport.put("c4", c4ReportMap);
        c4ReportMap.put("a", c4PhaseA);
        c4ReportMap.put("levelReady", true);
        c4ReportMap.put("levelDimension", String.valueOf(mc.level.dimension().location()));
        // Marker bytes are also saved as ordinary evidence next to the captures.
        Files.write(CUSTOM_OUT.resolve("custom-c4-marker.png"), c4MarkerPng);
        VdfRunRenderMod.LOGGER.info("[C4] A original={} marker={} assets={}", c4OriginalSha, c4MarkerSha,
                c4CapturesA.keySet());
    }

    /** Same authored spline JSON, edited ONLY in memory: width/depth/twist_degrees. */
    private static VdfInstance c4SpawnVariant() throws Exception {
        var json = readResourceText(Minecraft.getInstance(),
                "vdfrunrender:vdf/test/spline_texture.vdf.json");
        var root = JsonParser.parseString(json).getAsJsonObject();
        var geometry = root.getAsJsonArray("geometries").get(0).getAsJsonObject();
        var original = VdfLoader.load(json);
        var shape = (dev.archetype.vfx.core.Model.SplineMeshGeometry) original.geometries().get("g").spec();
        geometry.addProperty("width", shape.width() + .3);
        geometry.addProperty("depth", shape.depth() + .3);
        geometry.addProperty("twist_degrees", 60);
        var variant = VdfLoader.load(root.toString());
        var bounds = (dev.archetype.vfx.core.Model.SplineMeshGeometry) variant.geometries().get("g").spec();
        if (Math.abs(bounds.width() - (shape.width() + .3)) > 1e-9
                || Math.abs(bounds.depth() - (shape.depth() + .3)) > 1e-9
                || Math.abs(bounds.twistDegrees() - 60) > 1e-9) {
            throw new IllegalStateException("C4 in-memory spline variant did not apply its authored edit");
        }
        VdfDefinitionRegistry.validate(variant);
        var effect = crManager.playDefinition(variant, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 30_002L);
        for (int i = 0; i < CR_FROZEN_TICKS; i++) effect.tick(.05);
        if (crManager.failureCount() != 0) throw new IllegalStateException(
                "C4 variant manager failure: " + crManager.lastFailure());
        return effect;
    }

    private static void c4PhaseB(Minecraft mc) throws Exception {
        var served = readResourceBytes(mc, C4_TEXTURE_ID);
        if (!sha256Bytes(served).equals(c4MarkerSha)) {
            throw new IllegalStateException("C4 phase B did not serve the marker PNG");
        }
        var snapshot = VdfDefinitionRegistry.INSTANCE.snapshot();
        for (var asset : c4Assets()) {
            if (snapshot.errors().get(asset) != null) throw new IllegalStateException(
                    "C4 marker broke selected asset " + asset + ": " + snapshot.errors().get(asset));
            if (!snapshot.definitions().containsKey(asset)) throw new IllegalStateException(
                    "C4 marker dropped selected asset " + asset);
        }
        var changed = new LinkedHashMap<String, Map<String, Object>>();
        for (var asset : C4_ASSETS) {
            var capture = c4Capture(asset, c4Effects.get(asset), "custom-c4-b-" + asset + ".png");
            int changedPixels = c4ChangedPixels("custom-c4-a-" + asset + ".png",
                    "custom-c4-b-" + asset + ".png");
            if (changedPixels <= 0) throw new IllegalStateException(
                    "C4 marker PNG produced no visible change for " + asset);
            capture.put("changedPixelsFromA", changedPixels);
            changed.put(asset, capture);
        }
        // Restore the ORIGINAL bytes into the SAME probe-owned path, then let C verify it.
        SafePack.writeOwned(c4Pack, C4_ORB_REL, c4OriginalPng);
        c4PhaseB.put("servedMarkerSha256", sha256Bytes(served));
        c4PhaseB.put("expectedMarkerSha256", c4MarkerSha);
        c4PhaseB.put("captures", changed);
        c4PhaseB.put("assetDefinitionsRetained", C4_ASSETS.size());
        c4PhaseB.put("originalBytesRestored", sha256Bytes(Files.readAllBytes(c4Pack.resolve(C4_ORB_REL)))
                .equals(c4OriginalSha));
        c4ReportMap.put("b", c4PhaseB);
        VdfRunRenderMod.LOGGER.info("[C4] B servedMarker={} changed={}", c4MarkerSha, changed.keySet());
    }

    private static void c4PhaseC(Minecraft mc) throws Exception {
        var served = readResourceBytes(mc, C4_TEXTURE_ID);
        if (!sha256Bytes(served).equals(c4OriginalSha)) {
            throw new IllegalStateException("C4 phase C did not restore the original orb PNG bytes");
        }
        var parity = new LinkedHashMap<String, Object>();
        for (var asset : C4_ASSETS) {
            var after = c4Capture(asset, c4Effects.get(asset), "custom-c4-c-" + asset + ".png");
            var before = c4CapturesA.get(asset);
            if (!Objects.equals(after.get("pngSha256"), before.get("pngSha256"))) {
                throw new IllegalStateException("C4 " + asset + " image is not pixel-identical to A");
            }
            parity.put(asset, Map.of("imageIdenticalToA", true,
                    "visiblePixels", after.get("visiblePixels"),
                    "submittedVertices", after.get("submittedVertices"),
                    "reservedVertices", after.get("reservedVertices")));
        }
        c4PhaseC.put("servedOriginalSha256", c4OriginalSha);
        c4PhaseC.put("expectedOriginalSha256", c4OriginalSha);
        c4PhaseC.put("parity", parity);
        c4ReportMap.put("c", c4PhaseC);
        VdfRunRenderMod.LOGGER.info("[C4] C original restored; parity={}", parity.keySet());
    }

    private static byte[] readResourceBytes(Minecraft mc, String id) throws Exception {
        try (var in = mc.getResourceManager().getResourceOrThrow(ResourceLocation.parse(id)).open()) {
            return in.readAllBytes();
        }
    }

    /** Visible pixel delta between two probe captures; decoded from the written PNGs. */
    private static int c4ChangedPixels(String before, String after) throws Exception {
        int[] a, b;
        try (var input = Files.newInputStream(CUSTOM_OUT.resolve(before));
             var image = com.mojang.blaze3d.platform.NativeImage.read(input)) {
            a = image.getPixelsRGBA();
        }
        try (var input = Files.newInputStream(CUSTOM_OUT.resolve(after));
             var image = com.mojang.blaze3d.platform.NativeImage.read(input)) {
            b = image.getPixelsRGBA();
        }
        if (a.length != b.length) throw new IllegalStateException("C4 capture dimensions differ for " + after);
        int count = 0;
        for (int i = 0; i < a.length; i++) {
            int left = a[i], right = b[i];
            if (Math.abs((left & 255) - (right & 255))
                    + Math.abs(((left >>> 8) & 255) - ((right >>> 8) & 255))
                    + Math.abs(((left >>> 16) & 255) - ((right >>> 16) & 255)) > 12) count++;
        }
        return count;
    }

    private static String sha256Bytes(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static void requirePinned(VdfInstance effect, CustomMeshResources.CollectedMesh expected, String what) {
        if (expected == null || effect.pinnedCustomMesh("g") != expected) {
            throw new IllegalStateException(what + " did not pin the expected payload");
        }
    }

    private static int renderCustom(VdfInstance effect, String filename) throws Exception {
        var pixels = render(effect, filename);
        int background = pixels[0], count = 0;
        for (int pixel : pixels) {
            if (Math.abs((pixel & 255) - (background & 255))
                    + Math.abs(((pixel >>> 8) & 255) - ((background >>> 8) & 255))
                    + Math.abs(((pixel >>> 16) & 255) - ((background >>> 16) & 255)) > 12) count++;
        }
        return count;
    }

    /** Captures one render and the identity facts read from the instance's own getters. */
    private static Map<String, Object> capture(String id, VdfInstance effect, int pixels,
                                               String filename, long revision,
                                               CustomMeshResources.CollectedMesh expectedPin,
                                               dev.archetype.vfx.core.Model.Definition expectedDefinition) {
        var pinned = effect.pinnedCustomMesh("g");
        boolean pinsExpected = expectedPin != null && pinned == expectedPin;
        var map = new LinkedHashMap<String, Object>();
        map.put("id", id);
        map.put("bindingQuadCount", pinned == null ? -1 : pinned.quadCount());
        map.put("submittedVertices", BACKEND.profiler().snapshot().frame().vertices());
        map.put("reservedVertices", BACKEND.quality().stats().reservedVertices());
        map.put("visiblePixels", pixels);
        map.put("pngSha256", sha256Of(filename));
        map.put("effectTime", effect.current.effectTime);
        map.put("revision", revision);
        map.put("qualityDroppedCommands", BACKEND.quality().stats().droppedCommands());
        map.put("glError", GL11.glGetError());
        // Read from the real instance/definition getters, not inferred from images.
        map.put("instancePinsA", pinsExpected && expectedPin == crBindingA);
        map.put("instancePinsPublishedPayload", pinsExpected);
        map.put("definitionStillA", expectedDefinition != null && effect.definition() == expectedDefinition
                && expectedDefinition == crDefinitionA);
        // From the instance getter vs the definition published for this phase (A/C identity proof).
        map.put("instanceDefinitionMatchesPublished", expectedDefinition != null
                && effect.definition() == expectedDefinition);
        return map;
    }

    private static String readResourceText(Minecraft mc, String id) throws Exception {
        try (var in = mc.getResourceManager().getResourceOrThrow(ResourceLocation.parse(id)).open()) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static CustomMeshResources.Preflight preflight(String obj) {
        return CustomMeshResources.preflight(new java.io.ByteArrayInputStream(
                obj.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private static String sha256Text(String text) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception failure) {
            return null;
        }
    }

    private static String sha256Of(String filename) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(CUSTOM_OUT.resolve(filename))));
        } catch (Exception failure) {
            return null;
        }
    }

    private static String hashIfPresent(Path file) {
        try {
            if (!Files.isRegularFile(file)) return null;
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(file)));
        } catch (Exception failure) {
            return null;
        }
    }

    private static List<String> inventory(Path directory) {
        try {
            if (!Files.isDirectory(directory)) return List.of();
            try (var entries = Files.list(directory)) {
                return entries.map(p -> p.getFileName().toString()).sorted().toList();
            }
        } catch (Exception failure) {
            return List.of("<unreadable>");
        }
    }

    /** Single async restoration path for BOTH success and failure; ends in one terminal report. */
    private static void beginRestore(Minecraft mc, Throwable failure) {
        if (crTerminal) return;
        if (failure != null && crOriginalFailure == null) {
            crOriginalFailure = failure.toString();
            VdfRunRenderMod.LOGGER.error("[C2-CR] aborting; original failure preserved", failure);
        }
        if (crRestoring) return; // never start a second restoration
        crRestoring = true;
        crRestoreDeadline = System.currentTimeMillis() + CR_RESTORE_TIMEOUT_MS;
        try {
            if (crManager != null) crManager.stopAll();
        } catch (Throwable stopFailure) {
            crReport.put("managerStopFailure", stopFailure.toString());
            VdfRunRenderMod.LOGGER.error("[C2-CR] manager stopAll failed", stopFailure);
        }
        if (!crPackOwned || crOriginalSelection == null) {
            // Nothing of ours to restore: no reload is required, so completion is trivially true.
            crRestoreSucceeded = true;
            finishCustom(mc);
            return;
        }
        try {
            var repo = mc.getResourcePackRepository();
            repo.setSelected(new ArrayList<>(crOriginalSelection));
            crPending = true;
            crPendingDone = false;
            crPendingFailure = null;
            mc.reloadResourcePacks().whenCompleteAsync((unused, restoreFailure) -> {
                crPendingFailure = restoreFailure;
                crPendingDone = true;
            }, mc);
        } catch (Throwable restoreFailure) {
            crReport.put("restoreRequestFailure", restoreFailure.toString());
            VdfRunRenderMod.LOGGER.error("[C2-CR] restore request failed", restoreFailure);
            crRestoreSucceeded = false;
            finishCustom(mc);
        }
    }

    private static void pollRestore(Minecraft mc) {
        if (!crRestoring || crTerminal) return;
        if (crPending && !crPendingDone && System.currentTimeMillis() < crRestoreDeadline) return;
        boolean timedOut = crPending && !crPendingDone;
        if (timedOut) crReport.put("restoreTimeout", true);
        if (crPendingFailure != null) {
            crReport.put("restoreFailure", crPendingFailure.toString());
            VdfRunRenderMod.LOGGER.error("[C2-CR] restore reload failed", crPendingFailure);
        }
        crRestoreSucceeded = !timedOut && crPendingFailure == null;
        crPending = false;
        crPendingDone = false;
        crPendingFailure = null;
        finishCustom(mc);
    }

    /**
     * Terminal: stop/close everything first, capture failures, then decide success from MEASURED
     * cleanup outcomes. The owned pack is deleted only after the restore reload actually finished.
     */
    private static void finishCustom(Minecraft mc) {
        if (crTerminal) return;
        crTerminal = true;
        try { if (crManager != null) crManager.stopAll(); } catch (Throwable stopFailure) {
            crReport.put("managerStopFailure", stopFailure.toString());
            VdfRunRenderMod.LOGGER.error("[C2-CR] manager stopAll failed", stopFailure);
        }
        for (var effect : new VdfInstance[]{crOldA, crNewAfterB, crNewC}) {
            if (effect != null) effect.stop();
        }
        try { BACKEND.close(); } catch (Throwable closeFailure) {
            crReport.put("backendCloseFailure", closeFailure.toString());
            VdfRunRenderMod.LOGGER.error("[C2-CR] backend close failed", closeFailure);
        }
        boolean selectionRestored = selectionMatchesOriginal(mc);
        crReport.put("packRestored", selectionRestored && crRestoreSucceeded);
        // Only delete our own pack once the restore reload has actually finished; otherwise the
        // loader may still hold handles and the pack is left in place with a recorded reason.
        if (crPackOwned && crRestoreSucceeded) {
            crReport.put("packRemoved", SafePack.removeOwned(crPack, true));
        } else {
            crReport.put("packRemoved", false);
            crReport.put("packRemovalSkipped", crPackOwned
                    ? "restore reload did not complete successfully; owned pack left in place"
                    : "probe did not create the pack root");
        }
        if (c4Mode()) {
            // The C4 pack only ever owns the exact orb PNG and its directories; the pre-existing
            // selection was replaced by the same restore reload that just completed.
            if (c4PackOwned && crRestoreSucceeded) {
                crReport.put("c4PackRemoved", SafePack.removeOwned(c4Pack, true));
            } else {
                crReport.put("c4PackRemoved", false);
                crReport.put("c4PackRemovalSkipped", c4PackOwned
                        ? "restore reload did not complete successfully; owned C4 pack left in place"
                        : "probe did not create the C4 pack root");
            }
        }
        crOptionsHashAtReport = hashIfPresent(Path.of("options.txt"));
        crSavesAtReport = inventory(Path.of("saves"));
        crReport.put("optionsSha256AtReport", crOptionsHashAtReport);
        crReport.put("savesAtReport", crSavesAtReport);
        var failures = CustomReloadEvidence.validate(crReport);
        if (c4Mode()) {
            // C4's own measured outcomes: the marker must have differed, the original must be back,
            // and both owned packs must be gone. These are reported even when an earlier phase threw.
            if (c4OriginalSha == null || c4MarkerSha == null) {
                failures.add("C4 never captured the original/marker PNG");
            } else if (c4OriginalSha.equals(c4MarkerSha)) {
                failures.add("C4 marker PNG is byte-identical to the authored PNG");
            }
            if (c4PhaseB.get("servedMarkerSha256") == null) failures.add("C4 phase B did not run");
            if (c4PhaseC.get("servedOriginalSha256") == null) failures.add("C4 phase C did not run");
            if (!Boolean.TRUE.equals(crReport.get("c4PackRemoved"))) {
                failures.add("C4 owned pack was not removed");
            }
        }
        crReport.put("validationFailures", failures);
        if (crOriginalFailure != null) {
            // Cleanup problems are still recorded, but the original failure stays the headline.
            crReport.put("success", false);
            crReport.put("failure", crOriginalFailure);
            crReport.put("phase", "aborted");
        } else {
            crReport.put("success", failures.isEmpty());
            crReport.put("phase", failures.isEmpty() ? "terminal-pass" : "terminal-fail");
        }
        crReport.put("finishedUtc", java.time.Instant.now().toString());
        writeCustomReport();
        done = true;
        mc.execute(mc::stop);
    }

    private static boolean selectionMatchesOriginal(Minecraft mc) {
        if (crOriginalSelection == null) return true;
        try {
            return new ArrayList<>(mc.getResourcePackRepository().getSelectedIds()).equals(crOriginalSelection);
        } catch (Throwable failure) {
            return false;
        }
    }

    private static void writeCustomReport() {
        if (CUSTOM_OUT == null) {
            // An inadmissible C4 path was rejected before admission; no report is written there.
            VdfRunRenderMod.LOGGER.error("No admitted output directory; custom reload report not written");
            return;
        }
        try {
            Files.createDirectories(CUSTOM_OUT);
            Files.writeString(CUSTOM_OUT.resolve("custom-reload.json"),
                    new GsonBuilder().setPrettyPrinting().create().toJson(crReport));
        } catch (Exception failure) {
            VdfRunRenderMod.LOGGER.error("Cannot write custom reload report", failure);
        }
    }

    /**
     * Admission for the C4 output directory. Nested/static and free of the outer probe's
     * GL-dependent statics so headless tests can exercise it. The host promises a fresh, absolute
     * directory whose only possible content is this run's own {@code client.log}/{@code
     * client-args.txt}; a relative path, a link, a missing directory, or any foreign entry (notably
     * a previous report) is refused before {@code CUSTOM_OUT} is assigned or any report is written.
     */
    static final class C4Output {
        static final class Rejected extends IllegalStateException {
            private static final long serialVersionUID = 1L;
            Rejected(String message) { super(message); }
        }

        static final java.util.Set<String> HOST_FILES = java.util.Set.of("client.log", "client-args.txt");

        static Path admit(String supplied) throws Exception {
            if (supplied == null || supplied.isBlank()) {
                throw new Rejected("C4 requires an explicit -Dvdfrunrender.textureProbe.output");
            }
            final Path suppliedPath;
            try {
                suppliedPath = Path.of(supplied);
            } catch (RuntimeException malformed) {
                throw new Rejected("C4 output is not a valid path: " + supplied);
            }
            if (!suppliedPath.isAbsolute()) {
                throw new Rejected("C4 output must be an absolute path, got: " + supplied);
            }
            var resolved = suppliedPath.normalize();
            if (!Files.isDirectory(resolved, LinkOption.NOFOLLOW_LINKS)) {
                throw new Rejected("C4 output must be an existing real directory: " + resolved);
            }
            // A Windows junction reports isDirectory(NOFOLLOW)=true, so the reparse-point check is
            // separate; refusing it keeps every later write on a path the host actually created.
            if (SafePack.isLink(resolved)) {
                throw new Rejected("C4 output must not be a link/reparse directory: " + resolved);
            }
            try (var entries = Files.list(resolved)) {
                for (var entry : entries.toList()) {
                    var name = entry.getFileName().toString();
                    boolean hostFile = HOST_FILES.contains(name)
                            && (!Files.exists(entry, LinkOption.NOFOLLOW_LINKS)
                                || Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS));
                    if (!hostFile) {
                        throw new Rejected("C4 output directory contains a foreign entry: " + entry);
                    }
                }
            }
            return resolved;
        }

        private C4Output() {}
    }

    /**
     * Safe filesystem operations for the probe-owned pack. Nested and static so headless tests can
     * exercise them WITHOUT initializing this probe's GL-dependent outer statics. Every check uses
     * NOFOLLOW: a lexical {@code startsWith} alone cannot prove a path stays inside the run.
     */
    static final class SafePack {
        static final List<String> OWNED_FILES = List.of(
                "pack.mcmeta",
                "assets/vdfrunrender/vdf/c2/custom_reload.vdf.json",
                "assets/vdfrunrender/models/c2_reload.obj",
                "assets/vdfrunrender/models/c2_reload.mtl",
                // C4's ONLY owned asset: the exact orb PNG it reloads. No other C4 files exist.
                "assets/vdfrunrender/textures/vfx/orb_surface.png");
        static final List<String> OWNED_DIRS = List.of(
                "assets/vdfrunrender/vdf/c2", "assets/vdfrunrender/vdf",
                "assets/vdfrunrender/models",
                "assets/vdfrunrender/textures/vfx", "assets/vdfrunrender/textures",
                "assets/vdfrunrender", "assets");

        /** True only when the path exists and is a symlink/junction/reparse point. */
        static boolean isLink(Path path) {
            try {
                var attributes = Files.readAttributes(path,
                        java.nio.file.attribute.BasicFileAttributes.class,
                        java.nio.file.LinkOption.NOFOLLOW_LINKS);
                return attributes.isSymbolicLink() || attributes.isOther();
            } catch (java.nio.file.NoSuchFileException absent) {
                return false; // a missing owned file is not a link
            } catch (Exception failure) {
                return true; // unreadable: treat as unsafe
            }
        }

        /** Walks the real (NOFOLLOW) parent chain; refuses any link from the root through `path`. */
        static void requireNoLinks(Path path) throws Exception {
            var absolute = path.toAbsolutePath().normalize();
            for (Path current = absolute; current != null; current = current.getParent()) {
                if (!Files.exists(current, java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue;
                if (isLink(current)) {
                    throw new IllegalStateException("Refusing to traverse a link/reparse path: " + current);
                }
            }
        }

        /** Creates the pack root with CREATE_NEW semantics; returns false if it already exists. */
        static boolean createRoot(Path pack) throws Exception {
            requireNoLinks(pack.getParent());
            try {
                Files.createDirectory(pack);
                return true;
            } catch (java.nio.file.FileAlreadyExistsException refused) {
                return false;
            }
        }

        /**
         * Writes one owned fixture file, refusing to go through any link on the whole path —
         * including an existing LEAF, which {@code Files.writeString} would otherwise follow.
         */
        static void writeOwned(Path pack, String relative, String content) throws Exception {
            writeOwned(pack, relative, content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        /**
         * Byte form of the SAME guarded write (PNG overrides need exact bytes, not UTF-8 text).
         * Every path check, NOFOLLOW leaf refusal and fail-closed link option is shared with the
         * String overload above; only the payload type differs.
         */
        static void writeOwned(Path pack, String relative, byte[] content) throws Exception {
            var target = pack.resolve(relative).normalize();
            if (!target.startsWith(pack)) throw new IllegalStateException("Path escaped the pack: " + target);
            requireNoLinks(target.getParent());
            if (Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                if (isLink(target)) {
                    throw new IllegalStateException("Refusing to overwrite a linked file: " + target);
                }
                if (!Files.isRegularFile(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    throw new IllegalStateException("Refusing to overwrite a non-regular file: " + target);
                }
            }
            Files.createDirectories(target.getParent());
            requireNoLinks(target.getParent());
            var options = new java.util.HashSet<java.nio.file.OpenOption>();
            options.add(java.nio.file.StandardOpenOption.CREATE);
            options.add(java.nio.file.StandardOpenOption.TRUNCATE_EXISTING);
            options.add(java.nio.file.StandardOpenOption.WRITE);
            options.add(java.nio.file.LinkOption.NOFOLLOW_LINKS); // fail closed if it became a link
            Files.write(target, content, options.toArray(new java.nio.file.OpenOption[0]));
        }

        /**
         * Deletes ONLY this probe's known files and its own now-empty directories. Refuses as soon
         * as any link is found on an ancestor chain, and refuses to proceed past an unknown file.
         */
        static boolean removeOwned(Path pack, boolean owned) {
            if (!owned || pack == null) return false;
            try {
                requireNoLinks(pack);
                for (var relative : OWNED_FILES) {
                    var target = pack.resolve(relative).normalize();
                    if (!target.startsWith(pack)) return false;
                    requireNoLinks(target.getParent());
                    if (isLink(target)) return false;
                    if (Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) Files.delete(target);
                }
                for (var relative : OWNED_DIRS) {
                    var directory = pack.resolve(relative).normalize();
                    if (!directory.startsWith(pack)) return false;
                    requireNoLinks(directory.getParent());
                    if (!Files.isDirectory(directory, java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue;
                    try (var entries = Files.list(directory)) {
                        if (entries.findAny().isPresent()) return false; // unknown user file: leave it
                    }
                    Files.delete(directory);
                }
                try (var entries = Files.list(pack)) {
                    if (entries.findAny().isPresent()) return false;
                }
                Files.delete(pack);
                return true;
            } catch (Exception failure) {
                return false;
            }
        }

        private SafePack() {}
    }

    /**
     * Report/evidence validator shared by the real mode and headless tests. Report shape only.
     *
     * <p>The published error is the pinned ObjLoader's generic wrapped message (bake exceptions lose
     * their cause at {@code VdfDefinitionRegistry}), so the corrupt-MTL cause is evidenced
     * separately: the exact MTL bytes served by the live ResourceManager, plus an OBJ that is
     * byte-identical to A and still preflights clean.</p>
     */
    static final class CustomReloadEvidence {
        static List<String> validate(Map<String, Object> report) {
            var failures = new ArrayList<String>();
            if (report == null) return List.of("missing custom-reload report");
            if (report.get("runId") == null) failures.add("missing runId");
            var a = phase(report, "a");
            var b = phase(report, "b");
            var c = phase(report, "c");
            var oldB = phase(report, "oldAAfterB");
            var oldC = phase(report, "oldAAfterC");
            if (a == null || b == null || c == null || oldB == null || oldC == null) {
                failures.add("missing A/B/C/old-A evidence");
                return failures;
            }
            for (var captured : List.of(a, c, oldB, oldC)) {
                String id = String.valueOf(captured.get("id"));
                long submitted = number(captured, "submittedVertices");
                if (submitted <= 0) failures.add(id + " submitted no vertices");
                if (number(captured, "reservedVertices") != submitted) {
                    failures.add(id + " reserved/actual parity broken");
                }
                if (number(captured, "visiblePixels") <= 0) failures.add(id + " has no visible pixels");
                if (!hex(captured.get("pngSha256"))) failures.add(id + " png hash missing or malformed");
                if (number(captured, "qualityDroppedCommands") != 0) failures.add(id + " dropped commands");
                if (number(captured, "glError") != 0) failures.add(id + " left a GL error");
                double age = numberD(captured, "effectTime");
                if (!Double.isFinite(age) || Math.abs(age - CR_FROZEN_AGE) > 1e-6) {
                    failures.add(id + " was not captured at the frozen age");
                }
            }
            if (number(a, "bindingQuadCount") != 2 || number(a, "submittedVertices") != 8) {
                failures.add("phase A is not the 2-quad / 8-vertex fixture");
            }
            if (!Boolean.TRUE.equals(a.get("objPreflightValid")) || number(a, "objFaceCount") != 2) {
                failures.add("phase A OBJ did not preflight as a valid 2-face mesh");
            }
            if (!Fixtures.sha256(Fixtures.buildObj(2)).equals(a.get("objSha256"))) {
                failures.add("phase A served OBJ bytes are not the expected valid fixture");
            }
            if (!Fixtures.sha256(Fixtures.validMtl()).equals(a.get("mtlSha256"))) {
                failures.add("phase A served MTL bytes are not the expected valid fixture");
            }
            if (number(c, "bindingQuadCount") != 3 || number(c, "submittedVertices") != 12) {
                failures.add("phase C is not the 3-quad / 12-vertex fixture");
            }
            if (!Boolean.TRUE.equals(c.get("objPreflightValid")) || number(c, "objFaceCount") != 3) {
                failures.add("phase C OBJ did not preflight as a valid 3-face mesh");
            }
            if (java.util.Objects.equals(c.get("pngSha256"), a.get("pngSha256"))) {
                failures.add("phase C rendered the same image as phase A");
            }
            if (!Boolean.TRUE.equals(c.get("instancePinsPublishedPayload"))) {
                failures.add("phase C instance did not pin the newly published binding");
            }
            if (!Boolean.FALSE.equals(c.get("instancePinsA"))) {
                failures.add("phase C instance reported pinning the OLD payload A (missing counts as bad)");
            }
            if (!Boolean.TRUE.equals(c.get("instanceDefinitionMatchesPublished"))) {
                failures.add("phase C instance definition does not match the published one");
            }
            if (!Boolean.TRUE.equals(a.get("instanceDefinitionMatchesPublished"))) {
                failures.add("phase A instance definition does not match the published one");
            }
            if (!Boolean.TRUE.equals(report.get("definitionChangedAfterC"))) {
                failures.add("phase C did not publish a new definition");
            }
            if (!Boolean.TRUE.equals(report.get("bindingChangedAfterC"))) {
                failures.add("phase C did not publish a new binding");
            }

            if (!(b.get("fixtureError") instanceof String error) || error.isBlank()) {
                failures.add("phase B recorded no bake error for the selected CUSTOM_MESH");
            } else if (!loaderWrappedMessage(error)) {
                failures.add("phase B error is not the loader's wrapped OBJ/MTL message: " + error);
            }
            if (!Fixtures.sha256(Fixtures.badMtl()).equals(b.get("badMtlSha256"))) {
                failures.add("phase B served MTL bytes are not the expected corrupt fixture");
            }
            if (!Fixtures.malformedKdLine().equals(b.get("badMtlMalformedKdLine"))) {
                failures.add("phase B did not prove the exact corrupt Kd line");
            }
            if (!Boolean.TRUE.equals(b.get("badObjPreflightValid"))) {
                failures.add("phase B OBJ did not preflight clean, so the fault is not isolated to the MTL");
            }
            if (!Fixtures.sha256(Fixtures.buildObj(2)).equals(b.get("badObjSha256"))) {
                failures.add("phase B OBJ bytes are not the same valid fixture as A");
            }
            if (!Boolean.TRUE.equals(b.get("badObjIdenticalToA"))) {
                failures.add("phase B OBJ bytes differ from A, so the delta is not MTL-only");
            }
            if (!Boolean.TRUE.equals(b.get("definitionIdenticalToA"))) {
                failures.add("failed reload mixed definitions instead of retaining definition A");
            }
            if (!Boolean.TRUE.equals(b.get("bindingIdenticalToA"))) {
                failures.add("failed reload mixed bindings instead of retaining binding A");
            }
            if (!Boolean.TRUE.equals(b.get("newInstanceUsesPinnedA"))) {
                failures.add("post-failure instance did not pin payload A");
            }
            if (!Boolean.TRUE.equals(b.get("instancePinsA"))) {
                failures.add("post-failure instance getter did not report payload A");
            }
            if (!Boolean.TRUE.equals(b.get("definitionStillA"))) {
                failures.add("post-failure instance definition getter did not report definition A");
            }
            if (!hex(b.get("pngSha256"))) {
                failures.add("post-failure instance image hash missing or malformed");
            } else if (!java.util.Objects.equals(b.get("pngSha256"), a.get("pngSha256"))) {
                failures.add("post-failure instance did not render the retained A image");
            }
            if (number(b, "submittedVertices") != number(a, "submittedVertices")) {
                failures.add("post-failure instance did not draw the retained A geometry");
            }
            if (number(b, "reservedVertices") != number(a, "reservedVertices")) {
                failures.add("post-failure instance did not reserve the retained A vertex budget");
            }
            if (number(b, "bindingQuadCount") != 2 || number(b, "visiblePixels") <= 0) {
                failures.add("post-failure instance did not render the retained A geometry");
            }
            if (!Boolean.TRUE.equals(b.get("oldAUnchanged"))) failures.add("old A image changed after the failed reload");

            for (var old : List.of(oldB, oldC)) {
                String id = String.valueOf(old.get("id"));
                if (number(old, "submittedVertices") != number(a, "submittedVertices")) {
                    failures.add("old A vertex count drifted at " + id);
                }
                if (number(old, "reservedVertices") != number(a, "reservedVertices")) {
                    failures.add("old A reserved/actual parity drifted at " + id);
                }
                if (number(old, "bindingQuadCount") != 2) {
                    failures.add("old A stopped rendering the 2-quad payload at " + id);
                }
                if (!java.util.Objects.equals(old.get("pngSha256"), a.get("pngSha256"))) {
                    failures.add("old A image changed at " + id);
                }
                if (!Boolean.TRUE.equals(old.get("instancePinsA"))) {
                    failures.add("old A stopped pinning payload A at " + id);
                }
                if (!Boolean.TRUE.equals(old.get("definitionStillA"))) {
                    failures.add("old A definition identity changed at " + id);
                }
            }
            long revisionA = number(a, "revision");
            long revisionB = number(b, "revision");
            long revisionC = number(c, "revision");
            if (!(revisionA < revisionB && revisionB < revisionC)) {
                failures.add("revisions are not strictly increasing across A/B/C: "
                        + revisionA + "/" + revisionB + "/" + revisionC);
            }
            for (var captured : List.of(a, b, c, oldB, oldC)) {
                String id = String.valueOf(captured.get("id"));
                if (number(captured, "qualityDroppedCommands") != 0) {
                    failures.add(id + " dropped render commands");
                }
                if (number(captured, "glError") != 0) failures.add(id + " left a GL error");
                double age = numberD(captured, "effectTime");
                if (!Double.isFinite(age) || Math.abs(age - CR_FROZEN_AGE) > 1e-6) {
                    failures.add(id + " was not captured at the frozen 1.0 s age");
                }
            }
            if (!Boolean.TRUE.equals(report.get("packRestored"))) failures.add("packRestored is false");
            if (!Boolean.TRUE.equals(report.get("packRemoved"))) failures.add("packRemoved is false");
            for (String field : List.of("backendCloseFailure", "managerStopFailure",
                    "restoreRequestFailure", "restoreFailure", "restoreTimeout")) {
                if (report.get(field) != null) failures.add(field + " was recorded: " + report.get(field));
            }
            // Measured, not self-certified: the report-time observation must equal the pre-change one.
            if (report.get("optionsSha256Before") == null
                    || !report.get("optionsSha256Before").equals(report.get("optionsSha256AtReport"))) {
                failures.add("options.txt bytes changed during the run");
            }
            if (!java.util.Objects.equals(report.get("savesBefore"), report.get("savesAtReport"))) {
                failures.add("save directory inventory changed during the run");
            }
            return failures;
        }

        private static boolean loaderWrappedMessage(String message) {
            return message.contains("Could not read OBJ model")
                    || message.contains("Could not read OBJ material library")
                    || message.contains("Could not find OBJ material library")
                    || message.contains("Could not find OBJ model");
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> phase(Map<String, Object> report, String key) {
            return report.get(key) instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
        }

        private static long number(Map<String, Object> map, String key) {
            return map.get(key) instanceof Number value ? value.longValue() : Long.MIN_VALUE;
        }

        private static double numberD(Map<String, Object> map, String key) {
            return map.get(key) instanceof Number value ? value.doubleValue() : Double.NaN;
        }

        private static boolean hex(Object value) {
            return value instanceof String text && text.matches("[0-9a-f]{64}");
        }

        private CustomReloadEvidence() {}
    }

    private static int differences(int[] before,int[] after){int count=0;for(int i=0;i<before.length;i++)if(before[i]!=after[i])count++;return count;}
    private static void finish(Minecraft mc) {
        done=true;try{Files.createDirectories(OUTPUT);Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(REPORT));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot write texture probe report",failure);}
        VdfRunRenderMod.LOGGER.info("TEXTURE_PROBE {}",REPORT);mc.stop();
    }
}




