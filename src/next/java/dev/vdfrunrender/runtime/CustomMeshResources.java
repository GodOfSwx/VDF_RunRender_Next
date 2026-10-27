package dev.vdfrunrender.runtime;

import net.neoforged.neoforge.client.model.obj.ObjTokenizer;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

/**
 * G6-A CUSTOM_MESH resource pipeline (thiết kế bản 5):
 *
 * - PREFLIGHT (headless, chạy trong registry prepare()): line-scan OBJ qua
 *   {@link ObjTokenizer} công khai — đúng face-order material rule của
 *   loader (material hiện hành GIỮ NGUYÊN qua o/g; chỉ usemtl mới đổi —
 *   bytecode parse offset 540/1235/700), reject N-gon ≥5, no-face, và
 *   face-xuất-hiện-trước-usemtl-đầu. Thu danh sách mtllib + usemtl names
 *   để đối chiếu MTL headless.
 *
 * - BAKE (chạy trong registry apply() — KHÔNG trong render callback):
 *   adapter CHỦ ĐỘNG clear modelCache+materialCache của ObjLoader rồi
 *   loadModel→bake→decode. Tính đúng dựa trên nguồn-resource-mới-từ-đầu
 *   reload (createReload thay nguồn trước mọi listener) + clear chủ động —
 *   KHÔNG dựa vào thứ tự listener.
 *
 * Ranh giới kiểm chứng (bản 5): preflight được test headless THẬT;
 * loadModel/bake thật chỉ kiểm được qua client probe — không claim.
 */
public final class CustomMeshResources {
    private CustomMeshResources() {}

    /** Kết quả preflight một OBJ: problem rỗng = hợp lệ cho admission. */
    public record Preflight(Optional<String> problem, int faceCount, int vertexCount,
                            Set<String> materialNames, Set<String> materialLibraries) {
        public Preflight {
            materialNames = Set.copyOf(materialNames);
            materialLibraries = Set.copyOf(materialLibraries);
        }
    }

    /**
     * Face-order material preflight — quét tuần tự mô phỏng đúng state
     * machine của ObjModel.parse: material hiện hành null ban đầu, usemtl
     * đặt/đổi, o/g GIỮ NGUYÊN, mọi face cần material hiện hành khác null.
     * Face ≥5 vertex reject (loader sẽ cắt 4 — thay đổi hình học, không
     * chấp nhận âm thầm). Line numbers 1-based đếm từ đầu stream.
     */
    public static Preflight preflight(InputStream obj) {
        int line = 0, faces = 0, vertices = 0;
        String currentMaterial = null;
        var materials = new LinkedHashSet<String>();
        var libraries = new LinkedHashSet<String>();
        try (var tokenizer = new ObjTokenizer(obj)) {
            String[] parts;
            while ((parts = tokenizer.readAndSplitLine(true)) != null) {
                line++;
                var keyword = parts[0];
                switch (keyword) {
                    case "v" -> vertices++;
                    case "mtllib" -> {
                        if (parts.length < 2) return problem(line, "mtllib requires a file name");
                        libraries.add(parts[1]);
                    }
                    case "usemtl" -> {
                        if (parts.length < 2) return problem(line, "usemtl requires a material name");
                        currentMaterial = parts[1];
                        materials.add(currentMaterial);
                    }
                    case "o", "g" -> {
                        // Group/object KHÔNG reset material (đúng loader —
                        // bytecode o/g không đụng material hiện hành).
                    }
                    case "f" -> {
                        int corners = parts.length - 1;
                        if (corners < 3) return problem(line, "face needs at least 3 vertices (got " + corners + ")");
                        if (corners > 4)
                            return problem(line, "OBJ face at line " + line + " has " + corners
                                    + " vertices; max supported is 4 (N-gon would be silently truncated by the loader)");
                        if (currentMaterial == null)
                            return problem(line, "OBJ face at line " + line + " appears before any usemtl"
                                    + " (the loader drops faces without a current material)");
                        faces++;
                    }
                    default -> { /* vt/vn/vp/s và dòng khác không ảnh hưởng preflight */ }
                }
            }
        } catch (IOException error) {
            return new Preflight(Optional.of("Cannot read OBJ: " + error), faces, vertices, materials, libraries);
        }
        if (faces == 0) return new Preflight(Optional.of("OBJ contains no faces"), 0, vertices, materials, libraries);
        return new Preflight(Optional.empty(), faces, vertices, materials, libraries);
    }

    private static Preflight problem(int line, String message) {
        return new Preflight(Optional.of(message), 0, 0, Set.of(), Set.of());
    }

    // ===== Bake phase (apply()) — triển khai khi dựng binding per-definition =====

    /** Collected mesh payload: immutable, mảng nội bộ không phơi ra. */
    public static final class CollectedMesh {
        private final float[] positions; // xyz per vertex, quad-major (4 vtx/quad)
        private final int quadCount;
        private final double[] localAabb; // minX..maxZ
        CollectedMesh(float[] positions, int quadCount, double[] localAabb) {
            this.positions = positions;
            this.quadCount = quadCount;
            this.localAabb = localAabb;
        }
        public int quadCount() { return quadCount; }
        public float positionX(int quad, int corner) { return positions[(quad * 4 + corner) * 3]; }
        public float positionY(int quad, int corner) { return positions[(quad * 4 + corner) * 3 + 1]; }
        public float positionZ(int quad, int corner) { return positions[(quad * 4 + corner) * 3 + 2]; }
        public double minX() { return localAabb[0]; }
        public double minY() { return localAabb[1]; }
        public double minZ() { return localAabb[2]; }
        public double maxX() { return localAabb[3]; }
        public double maxY() { return localAabb[4]; }
        public double maxZ() { return localAabb[5]; }
    }

    /**
     * Fixture payload cho JUnit (KHÔNG phải đường ObjLoader thật): quads
     * hình vuông đơn vị dọc trục X, mỗi quad rộng 1 — dùng để pin binding/
     * ownership/chia sẻ payload mà không cần client. Ranh giới ghi trong
     * test names: không claim loadModel/bake thật đã kiểm.
     */
    public static CollectedMesh fixtureMesh(int quads) {
        var positions = new float[quads * 4 * 3];
        var aabb = new double[]{Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE,
                -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (int q = 0; q < quads; q++) {
            float x0 = q, x1 = q + 1;
            var corners = new float[][]{{x0, 0, 0}, {x1, 0, 0}, {x1, 1, 0}, {x0, 1, 0}};
            for (int c = 0; c < 4; c++) {
                positions[(q * 4 + c) * 3] = corners[c][0];
                positions[(q * 4 + c) * 3 + 1] = corners[c][1];
                positions[(q * 4 + c) * 3 + 2] = corners[c][2];
                aabb[0] = Math.min(aabb[0], corners[c][0]);
                aabb[1] = Math.min(aabb[1], corners[c][1]);
                aabb[2] = Math.min(aabb[2], corners[c][2]);
                aabb[3] = Math.max(aabb[3], corners[c][0]);
                aabb[4] = Math.max(aabb[4], corners[c][1]);
                aabb[5] = Math.max(aabb[5], corners[c][2]);
            }
        }
        return new CollectedMesh(positions, quads, aabb);
    }
}
