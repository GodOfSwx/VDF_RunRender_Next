package dev.archetype.vfx.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class CoreCliTest {
    @TempDir Path tempDir;

    @Test void strictCompileRejectsUnsupportedTargetBeforeWritingArtifacts() throws Exception {
        Path input=Path.of("examples/golden_dome.vdf.json");
        Path capabilities=writeCapabilitiesWithNoGeometrySupport();
        Path output=tempDir.resolve("effect.core-ir.json");

        var result=runCapturingStderr(new String[]{"compile",input.toString(),output.toString(),capabilities.toString(),"--strict-target"});

        assertEquals(1,result.exitCode());
        assertTrue(result.stderr().contains("UNSUPPORTED geometry:"));
        assertTrue(result.stderr().contains(" at $.geometries[?(@.id == "));
        assertFalse(Files.exists(output));
        assertFalse(Files.exists(Path.of(output+".capabilities.json")));
    }

    @Test void strictCompileWritesIrAndReportForSupportedTarget() throws Exception {
        Path input=Path.of("examples/golden_dome.vdf.json");
        Path capabilities=Path.of("targets/vdf-runrender-0.5.capabilities.json");
        Path output=tempDir.resolve("effect.core-ir.json");

        int exitCode=CoreCli.run(new String[]{"compile",input.toString(),output.toString(),"--strict-target",capabilities.toString()});

        assertEquals(0,exitCode);
        assertTrue(Files.exists(output));
        assertTrue(Files.readString(output).contains("\"irVersion\""));
        assertTrue(Files.exists(Path.of(output+".capabilities.json")));
        assertTrue(Files.readString(Path.of(output+".capabilities.json")).contains("\"location\""));
    }

    @Test void migrateWritesCanonicalAssetAndAuditableReport() throws Exception {
        Path input=tempDir.resolve("legacy.vdf.json");
        Path output=tempDir.resolve("canonical.vdf.json");
        Path report=tempDir.resolve("migration-report.json");
        Files.copy(Path.of("examples/particle_simulation.vdf.json"),input);

        int exitCode=CoreCli.run(new String[]{"migrate",input.toString(),output.toString(),report.toString()});

        assertEquals(0,exitCode);
        assertTrue(Files.readString(output).contains("\"keys\""));
        String reportJson=Files.readString(report);
        assertTrue(reportJson.contains("PAIR_TO_KEY_OBJECT"));
        assertTrue(reportJson.contains("COLOR_KEY_TO_VALUE"));
        assertTrue(reportJson.contains("particle_simulation.size_over_life"));
    }

    private Path writeCapabilitiesWithNoGeometrySupport() throws Exception {
        var capabilities=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();
        capabilities.add("geometryKinds",new JsonArray());
        Path path=tempDir.resolve("no-geometry-target.json");
        Files.writeString(path,capabilities.toString());
        return path;
    }

    private record CliResult(int exitCode,String stderr) {}

    private static CliResult runCapturingStderr(String[] args) {
        var bytes=new ByteArrayOutputStream();
        PrintStream previous=System.err;
        try {
            System.setErr(new PrintStream(bytes,true,StandardCharsets.UTF_8));
            return new CliResult(CoreCli.run(args),bytes.toString(StandardCharsets.UTF_8));
        } finally {
            System.setErr(previous);
        }
    }
}
