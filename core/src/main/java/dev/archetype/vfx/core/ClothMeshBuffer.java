package dev.archetype.vfx.core;

/**
 * Neutral buffer representation of a 2D cloth triangular mesh.
 * Stores vertex positions, smooth normals, UVs and triangle indices for renderer adapters.
 * Zero heap allocation during simulation updates.
 */
public final class ClothMeshBuffer {
    public final int gridWidth;
    public final int gridHeight;
    public int vertexCount;
    public final int vertexCapacity;
    public final int quadCount;
    public final int triangleCount;
    public final int indexCount;

    public final float[] positions;
    public final float[] normals;
    public final float[] uvs;
    public final int[] indices;

    public ClothMeshBuffer(int gridWidth, int gridHeight) {
        this(gridWidth,gridHeight,gridWidth*gridHeight);
    }
    public ClothMeshBuffer(int gridWidth,int gridHeight,int capacity) {
        if(gridWidth<2||gridHeight<2||capacity<gridWidth*gridHeight)throw new IllegalArgumentException("Cloth mesh capacity");
        this.gridWidth = gridWidth;
        this.gridHeight = gridHeight;
        this.vertexCount = gridWidth * gridHeight;
        vertexCapacity=capacity;
        this.quadCount = (gridWidth - 1) * (gridHeight - 1);
        this.triangleCount = quadCount * 2;
        this.indexCount = triangleCount * 3;

        this.positions = new float[capacity * 3];
        this.normals = new float[capacity * 3];
        this.uvs = new float[capacity * 2];
        this.indices = new int[indexCount];

        initUvsAndIndices();
    }

    public ClothMeshBuffer(ClothSpec spec) {
        this(spec.gridWidth(), spec.gridHeight(),spec.softBody().tearing()?(spec.gridWidth()-1)*(spec.gridHeight()-1)*6:spec.gridWidth()*spec.gridHeight());
    }
    public void updateTopology(ClothTopology topology) {
        if(topology.nodeCount()>vertexCapacity||indices.length!=topology.indices.length)throw new IllegalArgumentException("Cloth topology layout");
        vertexCount=topology.nodeCount();System.arraycopy(topology.indices,0,indices,0,indices.length);
        for(int n=0;n<vertexCount;n++){int original=topology.original[n];uvs[n*2]=(original%gridWidth)/(float)(gridWidth-1);uvs[n*2+1]=(original/gridWidth)/(float)(gridHeight-1);}
    }

    private void initUvsAndIndices() {
        float invW = 1.0f / (gridWidth - 1.0f);
        float invH = 1.0f / (gridHeight - 1.0f);

        for (int y = 0; y < gridHeight; y++) {
            for (int x = 0; x < gridWidth; x++) {
                int v = y * gridWidth + x;
                uvs[v * 2] = x * invW;
                uvs[v * 2 + 1] = y * invH;
            }
        }

        int idx = 0;
        for (int y = 0; y < gridHeight - 1; y++) {
            for (int x = 0; x < gridWidth - 1; x++) {
                int v00 = y * gridWidth + x;
                int v10 = y * gridWidth + (x + 1);
                int v01 = (y + 1) * gridWidth + x;
                int v11 = (y + 1) * gridWidth + (x + 1);

                // Triangle 1
                indices[idx++] = v00;
                indices[idx++] = v10;
                indices[idx++] = v01;

                // Triangle 2
                indices[idx++] = v10;
                indices[idx++] = v11;
                indices[idx++] = v01;
            }
        }
    }

    /**
     * Copies solver state into float render buffers. Zero allocations.
     */
    public void update(double[] solverPositions, double[] solverNormals) {
        int count = vertexCount * 3;
        for (int i = 0; i < count; i++) {
            positions[i] = (float) solverPositions[i];
            normals[i] = (float) solverNormals[i];
        }
    }
}
