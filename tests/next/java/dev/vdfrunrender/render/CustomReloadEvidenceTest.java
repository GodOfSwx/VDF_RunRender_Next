package dev.vdfrunrender.render;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pins the C2 custom-mesh reload evidence contract. The validator is shared with the real client
 * mode; it judges recorded evidence only and cannot itself prove that a reload or bake happened —
 * the real client run is mandatory.
 *
 * <p>The published snapshot error is the pinned ObjLoader's generic wrapped message (bake
 * exceptions lose their cause at {@code VdfDefinitionRegistry}), so the corrupt-MTL cause is
 * evidenced separately: the exact MTL bytes served by the live ResourceManager, plus OBJ bytes
 * identical to the valid phase-A fixture.</p>
 */
class CustomReloadEvidenceTest {
    private static final String WRAPPED = "Could not read OBJ material library";
    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_C = "c".repeat(64);
    private static final String OBJ_A = TextureRenderProbe.Fixtures.sha256(
            TextureRenderProbe.Fixtures.buildObj(2));
    private static final String MTL_A = TextureRenderProbe.Fixtures.sha256(
            TextureRenderProbe.Fixtures.validMtl());
    private static final String MTL_BAD = TextureRenderProbe.Fixtures.sha256(
            TextureRenderProbe.Fixtures.badMtl());

    private static Map<String, Object> capture(String id, int quads, String hash, long revision) {
        var map = new LinkedHashMap<String, Object>();
        map.put("id", id);
        map.put("bindingQuadCount", quads);
        map.put("submittedVertices", quads * 4);
        map.put("reservedVertices", quads * 4);
        map.put("visiblePixels", 812);
        map.put("pngSha256", hash);
        map.put("effectTime", 1.0);
        map.put("revision", revision);
        map.put("qualityDroppedCommands", 0);
        map.put("glError", 0);
        map.put("instancePinsA", true);
        map.put("instancePinsPublishedPayload", true);
        map.put("definitionStillA", true);
        map.put("instanceDefinitionMatchesPublished", true);
        return map;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> evidence() {
        var map = new LinkedHashMap<String, Object>();
        map.put("runId", "custom-reload-test");
        var a = capture("A", 2, HASH_A, 11L);
        a.put("objSha256", OBJ_A);
        a.put("mtlSha256", MTL_A);
        a.put("objFaceCount", 2);
        a.put("objPreflightValid", true);
        map.put("a", a);

        var b = new LinkedHashMap<String, Object>();
        b.put("id", "Bnew");
        b.put("fixtureError", WRAPPED);
        b.put("definitionIdenticalToA", true);
        b.put("bindingIdenticalToA", true);
        b.put("publishedQuadCount", 2);
        b.put("badMtlSha256", MTL_BAD);
        b.put("badMtlMalformedKdLine", TextureRenderProbe.Fixtures.malformedKdLine());
        b.put("badObjSha256", OBJ_A);
        b.put("badObjIdenticalToA", true);
        b.put("badObjPreflightValid", true);
        b.put("badObjFaceCount", 2);
        b.put("newInstanceUsesPinnedA", true);
        b.put("bindingQuadCount", 2);
        b.put("submittedVertices", 8L);
        b.put("reservedVertices", 8L);
        b.put("visiblePixels", 812);
        b.put("pngSha256", HASH_A);
        b.put("effectTime", 1.0);
        b.put("revision", 12L);
        b.put("qualityDroppedCommands", 0);
        b.put("glError", 0);
        b.put("instancePinsA", true);
        b.put("instancePinsPublishedPayload", true);
        b.put("definitionStillA", true);
        b.put("oldAUnchanged", true);
        map.put("b", b);

        var c = capture("C", 3, HASH_C, 13L);
        c.put("objFaceCount", 3);
        c.put("objPreflightValid", true);
        c.put("instancePinsA", false);
        c.put("instancePinsPublishedPayload", true);
        c.put("instanceDefinitionMatchesPublished", true);
        c.put("definitionStillA", false);
        map.put("c", c);
        map.put("oldAAfterB", capture("oldA-B", 2, HASH_A, 12L));
        map.put("oldAAfterC", capture("oldA-C", 2, HASH_A, 13L));
        map.put("definitionChangedAfterC", true);
        map.put("bindingChangedAfterC", true);
        map.put("packRestored", true);
        map.put("packRemoved", true);
        map.put("optionsSha256Before", "e".repeat(64));
        map.put("optionsSha256AtReport", "e".repeat(64));
        map.put("savesBefore", List.of("probe-world"));
        map.put("savesAtReport", List.of("probe-world"));
        return map;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> phase(Map<String, Object> map, String key) {
        return (Map<String, Object>) map.get(key);
    }

    private static List<String> validate(Map<String, Object> report) {
        return TextureRenderProbe.CustomReloadEvidence.validate(report);
    }

    private static void assertRejected(Map<String, Object> report, String why) {
        var failures = validate(report);
        assertFalse(failures.isEmpty(), why + " must be rejected, got acceptance");
    }

    @Test void completeThreePhaseEvidenceIsAccepted() {
        var failures = validate(evidence());
        assertTrue(failures.isEmpty(), "expected acceptance, got: " + failures);
    }

    @Test void missingSelectedBakeErrorIsRejected() {
        var missing = evidence();
        phase(missing, "b").put("fixtureError", null);
        assertRejected(missing, "a missing bake error");
        var blank = evidence();
        phase(blank, "b").put("fixtureError", "  ");
        assertRejected(blank, "a blank bake error");
    }

    @Test void errorThatIsNotTheLoaderWrappedMessageIsRejected() {
        var map = evidence();
        phase(map, "b").put("fixtureError", "some unrelated admission rejection");
        assertRejected(map, "a non-loader error");
    }

    @Test void badMtlEvidenceMustMatchTheExactCorruptFixture() {
        var noHash = evidence();
        phase(noHash, "b").put("badMtlSha256", null);
        assertRejected(noHash, "a missing MTL digest");

        var wrongHash = evidence();
        phase(wrongHash, "b").put("badMtlSha256", MTL_A);
        assertRejected(wrongHash, "the VALID MTL digest standing in for the corrupt one");

        var wrongLine = evidence();
        phase(wrongLine, "b").put("badMtlMalformedKdLine", "Kd 0.30 0.60 1.0");
        assertRejected(wrongLine, "a well-formed Kd line standing in for the corrupt one");
    }

    @Test void badPhaseObjectMustBeTheSameValidFixtureAsA() {
        var broken = evidence();
        phase(broken, "b").put("badObjPreflightValid", false);
        assertRejected(broken, "an OBJ that no longer preflights");

        var otherBytes = evidence();
        phase(otherBytes, "b").put("badObjSha256", TextureRenderProbe.Fixtures.sha256(
                TextureRenderProbe.Fixtures.buildObj(3)));
        assertRejected(otherBytes, "OBJ bytes that differ from A");

        var notIdentical = evidence();
        phase(notIdentical, "b").put("badObjIdenticalToA", false);
        assertRejected(notIdentical, "a declared OBJ mismatch");
    }

    @Test void phaseAFixtureDigestsAreRequired() {
        var noObj = evidence();
        phase(noObj, "a").put("objSha256", null);
        assertRejected(noObj, "a missing phase-A OBJ digest");

        var wrongMtl = evidence();
        phase(wrongMtl, "a").put("mtlSha256", MTL_BAD);
        assertRejected(wrongMtl, "the corrupt MTL digest standing in for the valid one");
    }

    @Test void mixedDefinitionOrBindingIsRejectedIndependently() {
        var definition = evidence();
        phase(definition, "b").put("definitionIdenticalToA", false);
        assertRejected(definition, "a changed definition on failure");

        var binding = evidence();
        phase(binding, "b").put("bindingIdenticalToA", false);
        assertRejected(binding, "a changed binding on failure");
    }

    @Test void postFailureInstanceMustPinAndRenderA() {
        var notPinned = evidence();
        phase(notPinned, "b").put("newInstanceUsesPinnedA", false);
        assertRejected(notPinned, "an instance that did not pin payload A");

        var wrongVertices = evidence();
        phase(wrongVertices, "b").put("submittedVertices", 12L);
        assertRejected(wrongVertices, "a post-failure instance drawing C geometry");

        var wrongReserved = evidence();
        phase(wrongReserved, "b").put("reservedVertices", 12L);
        assertRejected(wrongReserved, "a post-failure instance reserving the wrong budget");

        var noPixels = evidence();
        phase(noPixels, "b").put("visiblePixels", 0);
        assertRejected(noPixels, "a post-failure instance showing no pixels");

        var oldChanged = evidence();
        phase(oldChanged, "b").put("oldAUnchanged", false);
        assertRejected(oldChanged, "an old-A image change after the failure");
    }

    @Test void recoveryMustChangeDefinitionBindingAndGeometryIndependently() {
        var sameDefinition = evidence();
        sameDefinition.put("definitionChangedAfterC", false);
        assertRejected(sameDefinition, "an unchanged definition in phase C");

        var sameBinding = evidence();
        sameBinding.put("bindingChangedAfterC", false);
        assertRejected(sameBinding, "an unchanged binding in phase C");

        var sameImage = evidence();
        phase(sameImage, "c").put("pngSha256", HASH_A);
        assertRejected(sameImage, "an unchanged image in phase C");

        var sameQuads = evidence();
        var c = phase(sameQuads, "c");
        c.put("bindingQuadCount", 2);
        c.put("submittedVertices", 8L);
        c.put("reservedVertices", 8L);
        assertRejected(sameQuads, "phase C still rendering the 2-quad fixture");

        var pinsA = evidence();
        phase(pinsA, "c").put("instancePinsPublishedPayload", false);
        assertRejected(pinsA, "a C instance that pinned the old payload");
    }

    @Test void postFailureImageMustEqualTheRetainedAImage() {
        var missing = evidence();
        phase(missing, "b").put("pngSha256", null);
        assertRejected(missing, "a missing post-failure image hash");

        var malformed = evidence();
        phase(malformed, "b").put("pngSha256", "not-a-hash");
        assertRejected(malformed, "a malformed post-failure image hash");

        var different = evidence();
        phase(different, "b").put("pngSha256", HASH_C);
        assertRejected(different, "a post-failure image that is not the retained A image");
    }

    @Test void instanceGetterIdentityIsRequiredIndependentlyOfReportFlags() {
        var bPin = evidence();
        phase(bPin, "b").put("instancePinsA", false);
        assertRejected(bPin, "a post-failure instance whose getter lost payload A");

        var bDefinition = evidence();
        phase(bDefinition, "b").put("definitionStillA", false);
        assertRejected(bDefinition, "a post-failure instance whose getter lost definition A");

        var cPin = evidence();
        phase(cPin, "c").put("instancePinsA", true);
        assertRejected(cPin, "a C instance reported as pinning the old payload A");

        var cPinMissing = evidence();
        phase(cPinMissing, "c").remove("instancePinsA");
        assertRejected(cPinMissing, "a C instance with no pin-A observation (missing must not pass)");

        var cDefinition = evidence();
        phase(cDefinition, "c").put("instanceDefinitionMatchesPublished", false);
        assertRejected(cDefinition, "a C instance bound to a different definition");

        var aDefinition = evidence();
        phase(aDefinition, "a").put("instanceDefinitionMatchesPublished", false);
        assertRejected(aDefinition, "an A instance bound to a different definition");
    }

    @Test void everyCaptureNeedsPositiveWorkAndFrozenAge() {        for (String id : List.of("a", "b", "c", "oldAAfterB", "oldAAfterC")) {
            var noVerts = evidence();
            phase(noVerts, id).put("submittedVertices", 0L);
            assertRejected(noVerts, id + " with zero vertices");

            var noPixels = evidence();
            phase(noPixels, id).put("visiblePixels", 0);
            assertRejected(noPixels, id + " with zero pixels");

            var parity = evidence();
            phase(parity, id).put("reservedVertices", 4L);
            assertRejected(parity, id + " with broken reserved/actual parity");

            var dropped = evidence();
            phase(dropped, id).put("qualityDroppedCommands", 2);
            assertRejected(dropped, id + " with dropped commands");

            var gl = evidence();
            phase(gl, id).put("glError", 1282);
            assertRejected(gl, id + " with a GL error");

            var missingAge = evidence();
            phase(missingAge, id).remove("effectTime");
            assertRejected(missingAge, id + " with no captured age");

            var nanAge = evidence();
            phase(nanAge, id).put("effectTime", Double.NaN);
            assertRejected(nanAge, id + " with a non-finite age");

            var wrongAge = evidence();
            phase(wrongAge, id).put("effectTime", 1.5);
            assertRejected(wrongAge, id + " advancing past the frozen age");
        }
    }

    @Test void oldInstanceIdentityMustBeProvenNotInferred() {
        var drifted = evidence();
        phase(drifted, "oldAAfterC").put("pngSha256", HASH_C);
        assertRejected(drifted, "an old-A image change at C");

        var unpinned = evidence();
        phase(unpinned, "oldAAfterB").put("instancePinsA", false);
        assertRejected(unpinned, "old A no longer pinning payload A");

        var redefined = evidence();
        phase(redefined, "oldAAfterC").put("definitionStillA", false);
        assertRejected(redefined, "old A's definition identity changing");

        var wrongQuads = evidence();
        phase(wrongQuads, "oldAAfterB").put("bindingQuadCount", 3);
        assertRejected(wrongQuads, "old A rendering the 3-quad payload");
    }

    @Test void revisionsMustIncreaseStrictlyAcrossPhases() {
        var flat = evidence();
        phase(flat, "b").put("revision", 11L);
        assertRejected(flat, "an unchanged revision from A to B");

        var backwards = evidence();
        phase(backwards, "c").put("revision", 12L);
        assertRejected(backwards, "a revision that did not advance at C");
    }

    @Test void cleanupAndRestoreFailuresAreRejected() {
        for (String field : List.of("packRestored", "packRemoved")) {
            var map = evidence();
            map.put(field, false);
            assertRejected(map, field + " false");
        }
        for (String field : List.of("backendCloseFailure", "managerStopFailure",
                "restoreRequestFailure", "restoreFailure", "restoreTimeout")) {
            var map = evidence();
            map.put(field, "boom");
            assertRejected(map, field + " recorded");
        }
    }

    @Test void measuredOptionsAndSavesMustBeUnchanged() {
        var options = evidence();
        options.put("optionsSha256AtReport", "f".repeat(64));
        assertRejected(options, "changed options.txt bytes");

        var missingOptions = evidence();
        missingOptions.put("optionsSha256Before", null);
        assertRejected(missingOptions, "an unmeasured options.txt");

        var saves = evidence();
        saves.put("savesAtReport", List.of("probe-world", "new-world"));
        assertRejected(saves, "a changed save inventory");
    }

    @Test void missingPhaseIsRejected() {
        var map = evidence();
        map.remove("c");
        assertRejected(map, "a report without phase C");
    }

    // ===== Safe pack ownership (filesystem, no GL) =====

    /**
     * Creates a real link/reparse directory at {@code link} pointing outside the run. Tries a
     * symbolic link first, then a Windows directory junction (no elevation needed). Returns false
     * only if the filesystem supports neither.
     */
    private static boolean createExternalLink(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
            return true;
        } catch (UnsupportedOperationException | java.io.IOException | SecurityException unsupported) {
            // fall through to a junction
        }
        try {
            var process = new ProcessBuilder("cmd", "/c", "mklink", "/J",
                    link.toAbsolutePath().toString(), target.toAbsolutePath().toString())
                    .redirectErrorStream(true).start();
            process.getInputStream().readAllBytes();
            return process.waitFor() == 0 && Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    && TextureRenderProbe.SafePack.isLink(link);
        } catch (Exception failure) {
            return false;
        }
    }

    /** Deletes the link itself (never its target) so temp-dir cleanup can succeed. */
    private static void deleteLink(Path link) {
        try {
            if (Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)) Files.delete(link);
        } catch (Exception ignored) {
            // best effort: the assertion already recorded the important outcome
        }
    }

    @Test void preExistingPackRootIsRefusedAndLeftUntouched(@TempDir Path temp) throws Exception {
        var packs = Files.createDirectories(temp.resolve("resourcepacks"));
        var pack = Files.createDirectories(packs.resolve("c2-custom-reload-probe"));
        var marker = pack.resolve("pack.mcmeta");
        Files.writeString(marker, "user-owned");
        var owned = pack.resolve("assets/vdfrunrender/models/c2_reload.obj");
        Files.createDirectories(owned.getParent());
        Files.writeString(owned, "user obj");

        assertFalse(TextureRenderProbe.SafePack.createRoot(pack),
                "an existing root must be refused, not adopted");
        // The probe must not delete files it did not create, even with matching names.
        assertFalse(TextureRenderProbe.SafePack.removeOwned(pack, false),
                "an unowned pack must never be cleaned");
        assertEquals("user-owned", Files.readString(marker));
        assertEquals("user obj", Files.readString(owned));
    }

    @Test void ownedPackIsCreatedAndFullyRemoved(@TempDir Path temp) throws Exception {
        var packs = Files.createDirectories(temp.resolve("resourcepacks"));
        var pack = packs.resolve("c2-custom-reload-probe");
        assertTrue(TextureRenderProbe.SafePack.createRoot(pack), "fresh root must be created");
        for (var relative : TextureRenderProbe.SafePack.OWNED_FILES) {
            TextureRenderProbe.SafePack.writeOwned(pack, relative, "probe");
        }
        assertTrue(Files.isRegularFile(pack.resolve(TextureRenderProbe.SafePack.OWNED_FILES.get(0))));
        assertTrue(TextureRenderProbe.SafePack.removeOwned(pack, true), "owned pack must be removed");
        assertFalse(Files.exists(pack), "owned root must be gone");
    }

    @Test void unknownUserFileInsideOwnedPackBlocksDeletion(@TempDir Path temp) throws Exception {
        var packs = Files.createDirectories(temp.resolve("resourcepacks"));
        var pack = packs.resolve("c2-custom-reload-probe");
        assertTrue(TextureRenderProbe.SafePack.createRoot(pack));
        for (var relative : TextureRenderProbe.SafePack.OWNED_FILES) {
            TextureRenderProbe.SafePack.writeOwned(pack, relative, "probe");
        }
        var userFile = pack.resolve("assets/vdfrunrender/models/user_notes.txt");
        Files.writeString(userFile, "keep me");
        assertFalse(TextureRenderProbe.SafePack.removeOwned(pack, true),
                "an unknown user file must block recursive deletion");
        assertEquals("keep me", Files.readString(userFile), "the user file must survive");
    }

    @Test void linkedDescendantIsRefusedAndOutsideTargetSurvives(@TempDir Path temp) throws Exception {
        var outside = Files.createDirectories(temp.resolve("outside"));
        var precious = outside.resolve("precious.obj");
        Files.writeString(precious, "outside data");

        var packs = Files.createDirectories(temp.resolve("resourcepacks"));
        var pack = packs.resolve("c2-custom-reload-probe");
        assertTrue(TextureRenderProbe.SafePack.createRoot(pack));
        // A real directory junction/symlink standing in for the owned assets directory.
        boolean linked = createExternalLink(pack.resolve("assets"), outside);
        if (!linked) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false,
                    "no symlink or junction support on this filesystem; link refusal not exercised");
        }
        try {
            assertTrue(TextureRenderProbe.SafePack.isLink(pack.resolve("assets")),
                    "the created descendant link must be detected");
            assertFalse(TextureRenderProbe.SafePack.removeOwned(pack, true),
                    "cleanup must refuse a linked descendant");
            assertEquals("outside data", Files.readString(precious), "data outside the run must survive");
            assertTrue(Files.exists(pack), "the pack root must be left in place on refusal");
        } finally {
            deleteLink(pack.resolve("assets"));
        }
    }

    @Test void writingThroughALinkedDescendantIsRefused(@TempDir Path temp) throws Exception {
        var outside = Files.createDirectories(temp.resolve("outside"));
        var packs = Files.createDirectories(temp.resolve("resourcepacks"));
        var pack = packs.resolve("c2-custom-reload-probe");
        assertTrue(TextureRenderProbe.SafePack.createRoot(pack));
        boolean linked = createExternalLink(pack.resolve("assets"), outside);
        if (!linked) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false,
                    "no symlink or junction support on this filesystem; link refusal not exercised");
        }
        try {
            assertThrows(IllegalStateException.class, () -> TextureRenderProbe.SafePack.writeOwned(
                            pack, "assets/vdfrunrender/models/c2_reload.obj", "probe"),
                    "writing through a linked descendant must be refused");
            assertFalse(Files.exists(outside.resolve("vdfrunrender/models/c2_reload.obj")),
                    "nothing may be written outside the run");
        } finally {
            deleteLink(pack.resolve("assets"));
        }
    }

    /**
     * The leaf-safety branch of {@code writeOwned}, exercised with a junction placed AT the leaf
     * path (no privilege needed). A naive write would follow it into the outside directory.
     */
    @Test void linkedLeafPositionIsRefusedAndOutsideDirectorySurvives(@TempDir Path temp) throws Exception {
        var outside = Files.createDirectories(temp.resolve("outside"));
        var precious = outside.resolve("c2_reload.obj");
        Files.writeString(precious, "outside data");

        var packs = Files.createDirectories(temp.resolve("resourcepacks"));
        var pack = packs.resolve("c2-custom-reload-probe");
        assertTrue(TextureRenderProbe.SafePack.createRoot(pack));
        var models = Files.createDirectories(pack.resolve("assets/vdfrunrender/models"));
        var leaf = models.resolve("c2_reload.obj");
        if (!createExternalLink(leaf, outside)) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false,
                    "no symlink or junction support on this filesystem; leaf refusal not exercised");
        }
        try {
            assertTrue(TextureRenderProbe.SafePack.isLink(leaf), "the leaf link must be detected");
            assertThrows(IllegalStateException.class, () -> TextureRenderProbe.SafePack.writeOwned(
                            pack, "assets/vdfrunrender/models/c2_reload.obj", "probe"),
                    "writing over a linked LEAF must be refused");
            assertEquals("outside data", Files.readString(precious),
                    "the outside target must keep its original bytes");
        } finally {
            deleteLink(leaf);
        }
    }

    /**
     * A symlink FILE leaf would be followed by a naive write. This refuses it and proves the
     * outside target is untouched. Symlink creation needs privilege on Windows, so the case is
     * honestly skipped there rather than pretending coverage.
     */
    @Test void linkedFileLeafIsRefusedAndOutsideFileSurvives(@TempDir Path temp) throws Exception {
        var outside = Files.createDirectories(temp.resolve("outside"));
        var precious = outside.resolve("precious.obj");
        Files.writeString(precious, "outside data");

        var packs = Files.createDirectories(temp.resolve("resourcepacks"));
        var pack = packs.resolve("c2-custom-reload-probe");
        assertTrue(TextureRenderProbe.SafePack.createRoot(pack));
        var models = Files.createDirectories(pack.resolve("assets/vdfrunrender/models"));
        var leaf = models.resolve("c2_reload.obj");
        boolean linked;
        try {
            Files.createSymbolicLink(leaf, precious);
            linked = true;
        } catch (UnsupportedOperationException | java.io.IOException | SecurityException unsupported) {
            linked = false;
        }
        if (!linked) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false,
                    "file symlinks need privilege on this platform; leaf refusal not exercised");
        }
        try {
            assertTrue(TextureRenderProbe.SafePack.isLink(leaf), "the leaf link must be detected");
            assertThrows(IllegalStateException.class, () -> TextureRenderProbe.SafePack.writeOwned(
                            pack, "assets/vdfrunrender/models/c2_reload.obj", "probe"),
                    "writing through a linked FILE leaf must be refused");
            assertEquals("outside data", Files.readString(precious),
                    "the outside target must keep its original bytes");
        } finally {
            deleteLink(leaf);
        }
    }

    @Test void c4OutputAdmitsOnlyAFreshDirectoryHoldingHostRunFiles(@TempDir Path temp) throws Exception {
        var fresh = Files.createDirectories(temp.resolve("c4-run"));
        assertEquals(fresh, TextureRenderProbe.C4Output.admit(fresh.toString()),
                "an empty absolute directory is admissible");
        Files.writeString(fresh.resolve("client.log"), "host log");
        Files.writeString(fresh.resolve("client-args.txt"), "host args");
        assertEquals(fresh, TextureRenderProbe.C4Output.admit(fresh.toString()),
                "the host's own run files are allowed");
        // A later launch must not reuse a populated report directory.
        Files.writeString(fresh.resolve("custom-reload.json"), "{}");
        assertThrows(IllegalStateException.class, () -> TextureRenderProbe.C4Output.admit(fresh.toString()),
                "a directory holding a previous report must be refused");
    }

    @Test void c4OutputRejectsRelativeMissingAndLinkedPaths(@TempDir Path temp) throws Exception {
        assertThrows(IllegalStateException.class,
                () -> TextureRenderProbe.C4Output.admit("relative/c4-run"),
                "a relative path must be refused before any filesystem write");
        assertThrows(IllegalStateException.class,
                () -> TextureRenderProbe.C4Output.admit(temp.resolve("absent").toString()),
                "a missing directory must be refused rather than created");
        var real = Files.createDirectories(temp.resolve("real"));
        var link = temp.resolve("linked");
        boolean linked = createExternalLink(link, real);
        if (!linked) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false,
                    "directory links need privilege on this platform; link refusal not exercised");
        }
        try {
            assertThrows(IllegalStateException.class,
                    () -> TextureRenderProbe.C4Output.admit(link.toString()),
                    "a linked output directory must be refused (NOFOLLOW)");
        } finally {
            deleteLink(link);
        }
    }
}


