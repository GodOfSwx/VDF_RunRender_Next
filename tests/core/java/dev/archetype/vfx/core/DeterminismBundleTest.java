package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class DeterminismBundleTest {
    @TempDir Path temp;

    @Test void includesLateParticleIdentityAndAllAxes() {
        var frame = new CoreEffectInstance.ParticleFrameBuffer(17);
        frame.count = 17;
        frame.componentIds[16] = "late";
        frame.spawnIndices[16] = 42;
        frame.velocityZ[16] = 2.0;
        var out = new StringBuilder();
        DeterminismBundleMain.appendParticleFrame(out, "tick=1", frame);
        assertTrue(out.toString().contains("p16.component=late"));
        assertTrue(out.toString().contains("p16.spawn=42"));
        assertTrue(out.toString().contains("p16.vz=4000000000000000"));
        frame.velocityZ[16] = 3.0;
        var changed = new StringBuilder();
        DeterminismBundleMain.appendParticleFrame(changed, "tick=1", frame);
        assertTrue(DeterminismBundleMain.firstDifference(out.toString(), changed.toString()).contains("p16.vz"));
    }

    @Test void includesLateMeshVertexAllAxesAndTopology() {
        var mesh = new MeshFrameBuffer(1);
        var entry = mesh.getOrCreate("cloth");
        entry.setMetadata("cloth", 1, 0, 0, 0, 25, 1, 0, 0, 0, 0, 0, 0, false, true);
        float[] vertices = new float[25 * 8];
        vertices[24 * 8] = 1.0f;
        vertices[24 * 8 + 2] = -2.0f;
        entry.writeVertices(vertices, vertices.length);
        entry.writeIndices(new int[]{0, 1, 24}, 3);
        var out = new StringBuilder();
        DeterminismBundleMain.appendMeshFrame(out, "tick=1", mesh);
        assertTrue(out.toString().contains("v24.x=3f800000"));
        assertTrue(out.toString().contains("v24.z=c0000000"));
        assertTrue(out.toString().contains("index2=24"));
        entry.writeIndices(new int[]{0, 1, 23}, 3);
        var changed = new StringBuilder();
        DeterminismBundleMain.appendMeshFrame(changed, "tick=1", mesh);
        assertTrue(DeterminismBundleMain.firstDifference(out.toString(), changed.toString()).contains("index2"));
    }

    @Test void referenceIsReadOnlyAndCorruptionOrMissingFilesFail() throws Exception {
        Path reference = temp.resolve("reference");
        Path candidate = temp.resolve("candidate");
        DeterminismBundleMain.dump(reference);
        byte[] stream = Files.readAllBytes(reference.resolve("state-stream.txt"));
        assertTrue(new String(stream, java.nio.charset.StandardCharsets.UTF_8).startsWith(
                "determinism-stream schema=3 capture=raw-typed segments=continuation+observables\n"),
                "Reference must declare schema 3 raw capture");
        byte[] digest = Files.readAllBytes(reference.resolve("digest.txt"));
        assertNull(DeterminismBundleMain.verify(reference, candidate));
        assertArrayEquals(stream, Files.readAllBytes(reference.resolve("state-stream.txt")));
        assertArrayEquals(digest, Files.readAllBytes(reference.resolve("digest.txt")));
        assertFalse(Files.isSameFile(candidate.resolve("state-stream.txt"), reference.resolve("state-stream.txt")));
        assertFalse(Files.isSameFile(candidate.resolve("digest.txt"), reference.resolve("digest.txt")));
        assertThrows(IllegalArgumentException.class, () -> DeterminismBundleMain.verify(reference, reference));
        assertThrows(IllegalArgumentException.class, () -> DeterminismBundleMain.verify(reference, reference.resolve("nested")));
        assertArrayEquals(stream, Files.readAllBytes(reference.resolve("state-stream.txt")));
        Files.delete(candidate.resolve("state-stream.txt"));
        Files.delete(candidate.resolve("digest.txt"));
        Files.createLink(candidate.resolve("state-stream.txt"), reference.resolve("state-stream.txt"));
        Files.createLink(candidate.resolve("digest.txt"), reference.resolve("digest.txt"));
        assertNull(DeterminismBundleMain.verify(reference, candidate));
        assertArrayEquals(stream, Files.readAllBytes(reference.resolve("state-stream.txt")));
        assertArrayEquals(digest, Files.readAllBytes(reference.resolve("digest.txt")));
        assertFalse(Files.isSameFile(candidate.resolve("state-stream.txt"), reference.resolve("state-stream.txt")));
        assertFalse(Files.isSameFile(candidate.resolve("digest.txt"), reference.resolve("digest.txt")));
        byte[] wrongSchema = "determinism-stream schema=99\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(reference.resolve("state-stream.txt"), wrongSchema);
        Files.writeString(reference.resolve("digest.txt"), DeterminismBundleMain.hash(wrongSchema));
        assertTrue(DeterminismBundleMain.verify(reference, candidate).contains("schema"));
        assertArrayEquals(wrongSchema, Files.readAllBytes(reference.resolve("state-stream.txt")));
        String original = new String(stream, java.nio.charset.StandardCharsets.UTF_8);
        // Schema 3 streams field paths from the typed raw capture, so the seed line looks like
        // "<case> particleRandomSeed type=long value=<16 hex>".
        String field = " particleRandomSeed type=long value=";
        int position = original.indexOf(field);
        assertTrue(position >= 0, "real raw seed field must be present");
        int valueStart = position + field.length();
        int valueEnd = original.indexOf('\n', valueStart);
        String originalValue = original.substring(valueStart, valueEnd);
        String alteredValue = originalValue.endsWith("0")
                ? originalValue.substring(0, originalValue.length() - 1) + "1"
                : originalValue.substring(0, originalValue.length() - 1) + "0";
        String altered = original.substring(0, valueStart) + alteredValue + original.substring(valueEnd);
        byte[] rngChange = altered.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(reference.resolve("state-stream.txt"), rngChange);
        String rngHash = DeterminismBundleMain.hash(rngChange);
        Files.writeString(reference.resolve("digest.txt"), rngHash);
        String rngDifference = DeterminismBundleMain.verify(reference, candidate);
        assertNotNull(rngDifference);
        assertTrue(rngDifference.contains("particleRandomSeed"), "Difference must name the field");
        assertArrayEquals(rngChange, Files.readAllBytes(reference.resolve("state-stream.txt")));
        assertEquals(rngHash, Files.readString(reference.resolve("digest.txt")));
        byte[] changedStream = new String(stream, java.nio.charset.StandardCharsets.UTF_8)
                .replace("case=particle-sphere", "case=particle-modified")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(reference.resolve("state-stream.txt"), changedStream);
        String changedHash = DeterminismBundleMain.hash(changedStream);
        Files.writeString(reference.resolve("digest.txt"), changedHash);
        assertNotNull(DeterminismBundleMain.verify(reference, candidate));
        assertArrayEquals(changedStream, Files.readAllBytes(reference.resolve("state-stream.txt")));
        assertEquals(changedHash, Files.readString(reference.resolve("digest.txt")));
        Files.write(reference.resolve("state-stream.txt"), stream);
        Files.writeString(reference.resolve("digest.txt"), "bad");
        byte[] bad = Files.readAllBytes(reference.resolve("digest.txt"));
        assertNotNull(DeterminismBundleMain.verify(reference, candidate));
        assertArrayEquals(stream, Files.readAllBytes(reference.resolve("state-stream.txt")));
        assertArrayEquals(bad, Files.readAllBytes(reference.resolve("digest.txt")));
        Files.delete(reference.resolve("state-stream.txt"));
        assertThrows(Exception.class, () -> DeterminismBundleMain.verify(reference, candidate));
    }

    @Test void firstDifferenceIdentifiesContextAndField() {
        String mismatch = DeterminismBundleMain.firstDifference(
                "case=cloth\ntick=25 component=cloth v24.x=3f800000\n",
                "case=cloth\ntick=25 component=cloth v24.x=40000000\n");
        assertTrue(mismatch.contains("case=cloth"));
        assertTrue(mismatch.contains("tick=25"));
        assertTrue(mismatch.contains("component=cloth"));
        assertTrue(mismatch.contains("v24.x"));
        assertTrue(mismatch.contains("3f800000"));
        assertTrue(mismatch.contains("40000000"));
    }
}
