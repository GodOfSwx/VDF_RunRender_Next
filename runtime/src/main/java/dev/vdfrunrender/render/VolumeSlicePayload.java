package dev.vdfrunrender.render;

/**
 * Reused read-only view of prepared volume slice vertices.
 * Layers are stored nearest-to-farthest; each layer's vertices are global array
 * indices and are shared by the attenuation and emission passes.
 */
public final class VolumeSlicePayload {
    public enum Diagnostic {
        NONE(""),
        NOT_PREPARED("Payload has not been prepared"),
        INVALID_INPUT("Invalid volume input"),
        SUBSET_REJECTED("Volume input is outside the supported S1 subset"),
        INVALID_TRANSFORM("Volume transform is singular or non-finite"),
        INVALID_CAMERA("Camera or projection is invalid"),
        NON_PERSPECTIVE_PROJECTION("Projection must be finite perspective"),
        DENSITY_WORK_BUDGET("Volume density evaluation budget exceeded"),
        PAYLOAD_BUDGET("Volume prepared payload budget exceeded"),
        ISSUED_VERTEX_BUDGET("Volume issued vertex budget exceeded"),
        OPTICAL_FAILURE("Volume optical integration failed"),
        NON_FINITE_SAMPLE("Volume sample produced a non-finite value");

        private final String message;
        Diagnostic(String message) { this.message = message; }
        public String message() { return message; }
    }

    static final int MAX_LAYERS = 260;
    static final int MAX_VERTICES = 131_072; // 6 vertices per cell; both passes issue 12.

    private final int[] layerStarts = new int[MAX_LAYERS];
    private final int[] layerVertexCounts = new int[MAX_LAYERS];
    private final double[] positions = new double[MAX_VERTICES * 3];
    private final double[] optics = new double[MAX_VERTICES * 4];
    private int layerCount;
    private int vertexCount;
    private long actualIssuedVertices;
    private boolean valid;
    private Diagnostic diagnostic = Diagnostic.NOT_PREPARED;
    private String diagnosticDetail;

    VolumeSlicePayload() {}

    /** Starts a fresh preparation and clears every observable count. */
    void begin() {
        layerCount = 0;
        vertexCount = 0;
        actualIssuedVertices = 0L;
        valid = false;
        diagnostic = Diagnostic.NOT_PREPARED;
        diagnosticDetail = null;
    }

    /** Begins one stored near-to-far layer. */
    boolean beginLayer() {
        if (layerCount >= MAX_LAYERS) return false;
        layerStarts[layerCount] = vertexCount;
        layerVertexCounts[layerCount] = 0;
        layerCount++;
        return true;
    }

    /**
     * Appends a retained quad as two triangles with a fixed 0-2 diagonal.
     * Source arrays use packed xyz and T/Er/Eg/Eb node values.
     */
    boolean appendCell(
            int i0, int i1, int i2, int i3,
            double[] gridPositions, double[] gridOptics
    ) {
        if (layerCount == 0 || gridPositions == null || gridOptics == null
                || !validNode(i0, gridPositions, gridOptics)
                || !validNode(i1, gridPositions, gridOptics)
                || !validNode(i2, gridPositions, gridOptics)
                || !validNode(i3, gridPositions, gridOptics)
                || vertexCount > MAX_VERTICES - 6) return false;

        int before = vertexCount;
        appendVertex(i0, gridPositions, gridOptics);
        appendVertex(i1, gridPositions, gridOptics);
        appendVertex(i2, gridPositions, gridOptics);
        appendVertex(i0, gridPositions, gridOptics);
        appendVertex(i2, gridPositions, gridOptics);
        appendVertex(i3, gridPositions, gridOptics);
        int added = vertexCount - before;
        layerVertexCounts[layerCount - 1] += added;
        actualIssuedVertices += (long) added * 2L;
        return true;
    }

    private static boolean validNode(int node, double[] gridPositions, double[] gridOptics) {
        if (node < 0 || node > (gridPositions.length / 3) - 1 || node > (gridOptics.length / 4) - 1) return false;
        int p = node * 3;
        int o = node * 4;
        return Double.isFinite(gridPositions[p]) && Double.isFinite(gridPositions[p + 1])
                && Double.isFinite(gridPositions[p + 2])
                && Double.isFinite(gridOptics[o]) && gridOptics[o] >= 0.0 && gridOptics[o] <= 1.0
                && Double.isFinite(gridOptics[o + 1]) && gridOptics[o + 1] >= 0.0
                && Double.isFinite(gridOptics[o + 2]) && gridOptics[o + 2] >= 0.0
                && Double.isFinite(gridOptics[o + 3]) && gridOptics[o + 3] >= 0.0;
    }

    private void appendVertex(int node, double[] gridPositions, double[] gridOptics) {
        int dstP = vertexCount * 3;
        int srcP = node * 3;
        positions[dstP] = gridPositions[srcP];
        positions[dstP + 1] = gridPositions[srcP + 1];
        positions[dstP + 2] = gridPositions[srcP + 2];
        int dstO = vertexCount * 4;
        int srcO = node * 4;
        optics[dstO] = gridOptics[srcO];
        optics[dstO + 1] = gridOptics[srcO + 1];
        optics[dstO + 2] = gridOptics[srcO + 2];
        optics[dstO + 3] = gridOptics[srcO + 3];
        vertexCount++;
    }

    /** Marks complete output as readable. */
    void finish() {
        valid = true;
        diagnostic = Diagnostic.NONE;
        diagnosticDetail = null;
    }

    /** Invalidates the entire payload; partially written capacity is not observable. */
    void invalidate(Diagnostic diagnostic, String detail) {
        layerCount = 0;
        vertexCount = 0;
        actualIssuedVertices = 0L;
        valid = false;
        this.diagnostic = diagnostic == null ? Diagnostic.INVALID_INPUT : diagnostic;
        diagnosticDetail = detail;
    }

    public boolean valid() { return valid; }
    public Diagnostic diagnosticCode() { return diagnostic; }
    public String diagnostic() { return diagnosticDetail == null ? diagnostic.message() : diagnosticDetail; }
    public int layerCount() { return valid ? layerCount : 0; }
    public int vertexCount() { return valid ? vertexCount : 0; }
    public int layerStart(int layer) {
        checkLayer(layer);
        return layerStarts[layer];
    }
    /** Number of vertices for one optical pass in this layer. */
    public int layerVertexCount(int layer) {
        checkLayer(layer);
        return layerVertexCounts[layer];
    }
    public double vertexX(int vertex) { return positions[checkedVertex(vertex) * 3]; }
    public double vertexY(int vertex) { return positions[checkedVertex(vertex) * 3 + 1]; }
    public double vertexZ(int vertex) { return positions[checkedVertex(vertex) * 3 + 2]; }
    public double transmittance(int vertex) { return optics[checkedVertex(vertex) * 4]; }
    public double emissionR(int vertex) { return optics[checkedVertex(vertex) * 4 + 1]; }
    public double emissionG(int vertex) { return optics[checkedVertex(vertex) * 4 + 2]; }
    public double emissionB(int vertex) { return optics[checkedVertex(vertex) * 4 + 3]; }
    public long actualIssuedVertices() { return valid ? actualIssuedVertices : 0L; }

    private int checkedVertex(int vertex) {
        if (!valid || vertex < 0 || vertex >= vertexCount) throw new IndexOutOfBoundsException("vertex " + vertex);
        return vertex;
    }

    private void checkLayer(int layer) {
        if (!valid || layer < 0 || layer >= layerCount) throw new IndexOutOfBoundsException("layer " + layer);
    }
}
