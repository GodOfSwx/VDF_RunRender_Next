package dev.archetype.vfx.core;

import java.util.Arrays;

/**
 * High-performance, zero-allocation XPBD 2D Cloth Simulation Solver.
 * Evaluates structural stretch, shear, and bending constraints, aerodynamic drag and lift,
 * node pinning, force fields (wind, turbulence, vortex), and analytical colliders.
 */
public final class XpbdClothSolver implements FluidCouplingSurface {
    private ClothSpec spec;

    public int nodeCount;
    public final int nodeCapacity;
    public final ClothTopology topology;
    private final ClothSelfCollision selfCollision;
    private SoftCollisionScene worldCollisions;
    private int stretchCount,shearCount,bendingCount;
    private final double[] plasticScale;
    private final int[] fanCounts;
    private final int[] stretchOrigin,shearOrigin;
    public final int quadCount;
    public final int triangleCount;

    // Topology arrays
    private final boolean[] isPinned;
    private final double[] invMass;
    private final double[] localX;
    private final double[] localY;
    private final double[] localZ;

    // Edges (flat arrays: pair A, B, restLength)
    private final int[] stretchEdgeA, stretchEdgeB;
    private final double[] stretchRest;
    private final int[] shearEdgeA, shearEdgeB;
    private final double[] shearRest;
    private final int[] bendOppositeA, bendOppositeB, bendEdgeA, bendEdgeB;

    // Triangles (flat: triA, triB, triC)
    private final int[] triA, triB, triC;

    // Physical state
    public final double[] positions;
    public final double[] previous;
    public final double[] velocities;
    public final double[] normals;

    // XPBD Lambdas
    private final double[] stretchLambda;
    private final double[] shearLambda;
    private final double[] bendLambda;

    // Transform and frame
    private double anchorX, anchorY, anchorZ;
    private double m00 = 1, m01, m02, m10, m11 = 1, m12, m20, m21, m22 = 1;
    private double time;
    private boolean initialized;

    // Scratches for zero allocation
    private final double[] forceScratch = new double[3];
    private final double[] noiseScratch = new double[3];
    private final double[] airScratch = new double[3];
    private final double[] hingeGradient = new double[12];
    private final double[] aerodynamicAcceleration;

    public XpbdClothSolver(ClothSpec spec) {
        this.spec = spec;
        int W = spec.gridWidth();
        int H = spec.gridHeight();
        this.nodeCount = W * H;
        this.quadCount = (W - 1) * (H - 1);
        this.triangleCount = quadCount * 2;
        topology=new ClothTopology(W,H);
        fanCounts=new int[topology.baseNodes];
        nodeCapacity=spec.softBody().tearing()?topology.capacity:nodeCount;
        selfCollision=spec.softBody().selfCollision()?new ClothSelfCollision(triangleCount):null;
        plasticScale=new double[topology.edgeCount];Arrays.fill(plasticScale,1);

        this.positions = new double[nodeCapacity * 3];
        this.previous = new double[nodeCapacity * 3];
        this.velocities = new double[nodeCapacity * 3];
        this.normals = new double[nodeCapacity * 3];
        this.aerodynamicAcceleration = new double[nodeCapacity * 3];

        this.isPinned = new boolean[nodeCapacity];
        this.invMass = new double[nodeCapacity];
        this.localX = new double[nodeCapacity];
        this.localY = new double[nodeCapacity];
        this.localZ = new double[nodeCapacity];

        double nodeMass = spec.mass() / nodeCount;
        double invM = 1.0 / nodeMass;

        // Initialize pinning and local rest coordinates
        double dx = spec.width() / (W - 1.0);
        double dy = spec.height() / (H - 1.0);
        double halfW = spec.width() * 0.5;

        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                int i = y * W + x;
                localX[i] = x * dx - halfW;
                localY[i] = -y * dy; // Hang downwards from top anchor
                localZ[i] = 0.0;

                boolean pin = switch (spec.pin()) {
                    case TOP_EDGE -> y == 0;
                    case LEFT_EDGE -> x == 0;
                    case TOP_CORNERS -> (y == 0 && (x == 0 || x == W - 1));
                    case ALL_CORNERS -> (y == 0 || y == H - 1) && (x == 0 || x == W - 1);
                    case NONE -> false;
                };

                isPinned[i] = pin;
                invMass[i] = pin ? 0.0 : invM;
            }
        }

        // Build structural edges
        int numH = H * (W - 1);
        int numV = W * (H - 1);
        int numStretch = numH + numV;
        int stretchCapacity=spec.softBody().tearing()?triangleCount*3:numStretch;
        this.stretchEdgeA = new int[stretchCapacity];
        this.stretchEdgeB = new int[stretchCapacity];
        this.stretchRest = new double[stretchCapacity];
        this.stretchLambda = new double[stretchCapacity];
        stretchOrigin=new int[stretchCapacity];stretchCount=numStretch;

        int eIdx = 0;
        // Horizontal stretch
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W - 1; x++) {
                stretchEdgeA[eIdx] = y * W + x;
                stretchEdgeB[eIdx] = y * W + (x + 1);
                stretchRest[eIdx] = dx;
                eIdx++;
            }
        }
        // Vertical stretch
        for (int y = 0; y < H - 1; y++) {
            for (int x = 0; x < W; x++) {
                stretchEdgeA[eIdx] = y * W + x;
                stretchEdgeB[eIdx] = (y + 1) * W + x;
                stretchRest[eIdx] = dy;
                eIdx++;
            }
        }

        // Build shear edges (diagonals of each quad)
        int numShear = quadCount * 2;
        int shearCapacity=spec.softBody().tearing()?triangleCount*3:numShear;
        this.shearEdgeA = new int[shearCapacity];
        this.shearEdgeB = new int[shearCapacity];
        this.shearRest = new double[shearCapacity];
        this.shearLambda = new double[shearCapacity];
        shearOrigin=new int[shearCapacity];shearCount=numShear;

        double diagRest = Math.hypot(dx, dy);
        int sIdx = 0;
        for (int y = 0; y < H - 1; y++) {
            for (int x = 0; x < W - 1; x++) {
                shearEdgeA[sIdx] = y * W + x;
                shearEdgeB[sIdx] = (y + 1) * W + (x + 1);
                shearRest[sIdx] = diagRest;
                sIdx++;

                shearEdgeA[sIdx] = y * W + (x + 1);
                shearEdgeB[sIdx] = (y + 1) * W + x;
                shearRest[sIdx] = diagRest;
                sIdx++;
            }
        }

        // Build triangles
        this.triA = new int[triangleCount];
        this.triB = new int[triangleCount];
        this.triC = new int[triangleCount];

        int tIdx = 0;
        for (int y = 0; y < H - 1; y++) {
            for (int x = 0; x < W - 1; x++) {
                int v00 = y * W + x;
                int v10 = y * W + (x + 1);
                int v01 = (y + 1) * W + x;
                int v11 = (y + 1) * W + (x + 1);

                triA[tIdx] = v00; triB[tIdx] = v10; triC[tIdx] = v01;
                tIdx++;
                triA[tIdx] = v10; triB[tIdx] = v11; triC[tIdx] = v01;
                tIdx++;
            }
        }

        // One four-vertex hinge per interior triangle edge. The regular rest grid is planar (angle zero).
        int hingeCount = quadCount + (W - 1) * (H - 2) + (W - 2) * (H - 1);
        bendOppositeA = new int[hingeCount]; bendOppositeB = new int[hingeCount];
        bendEdgeA = new int[hingeCount]; bendEdgeB = new int[hingeCount]; bendLambda = new double[hingeCount];
        var edges = new java.util.HashMap<Long, int[]>();
        int hinge = 0;
        for (int t = 0; t < triangleCount; t++) {
            hinge = registerHinge(edges, triA[t], triB[t], triC[t], hinge);
            hinge = registerHinge(edges, triB[t], triC[t], triA[t], hinge);
            hinge = registerHinge(edges, triC[t], triA[t], triB[t], hinge);
        }
        if (hinge != hingeCount) throw new IllegalStateException("Cloth hinge topology mismatch");
        bendingCount=hingeCount;
        rebuildConstraints();
        setBasis(spec.direction().x(), spec.direction().y(), spec.direction().z(), 0, 1, 0);
    }

    private int registerHinge(java.util.Map<Long,int[]> edges, int a, int b, int opposite, int hinge) {
        long key = ((long)Math.min(a,b) << 32) | Math.max(a,b);
        var first = edges.putIfAbsent(key, new int[]{a,b,opposite});
        if (first == null) return hinge;
        bendEdgeA[hinge] = first[0]; bendEdgeB[hinge] = first[1];
        bendOppositeA[hinge] = first[2]; bendOppositeB[hinge] = opposite;
        return hinge + 1;
    }
    public int hingeCount() { return bendingCount; }
    public double inverseMass(int node){return invMass[node];}
    @Override public String couplingGroup(){return spec.softBody().couplingGroup();}
    @Override public double couplingThickness(){return spec.softBody().thickness();}
    @Override public void prepareCoupling(){}
    @Override public double[] couplingPositions(){return positions;}
    @Override public double[] couplingVelocities(){return velocities;}
    @Override public int[] couplingTriangles(){return topology.indices;}
    @Override public int couplingTriangleCount(){return triangleCount;}
    @Override public double couplingInverseMass(int vertex){return inverseMass(vertex);}
    @Override public void commitCoupling(){refreshSurface();}
    public void setWorldCollisions(SoftCollisionScene scene){worldCollisions=scene;}

    public boolean cutEdge(int edge) {
        if(!spec.softBody().tearing())throw new CoreException("CORE_TEAR_DISABLED","cloth","Enable soft_body.tearing to reserve vertex capacity");
        if(!topology.cutEdge(edge))return false;
        rebuildTopology();return true;
    }
    public int cutPlane(double x,double y,double z,double nx,double ny,double nz) {
        if(!spec.softBody().tearing())throw new CoreException("CORE_TEAR_DISABLED","cloth","Enable soft_body.tearing");
        if(!Double.isFinite(x+y+z+nx+ny+nz)||nx*nx+ny*ny+nz*nz<1e-20)throw new IllegalArgumentException("Cut plane");
        int cuts=0;
        boolean aligned=false;
        for(int e=0;e<topology.edgeCount;e++) {
            int a=mappedNode(topology.faceA[e],topology.edgeA[e]),b=mappedNode(topology.faceA[e],topology.edgeB[e]);
            double da=(positions[a*3]-x)*nx+(positions[a*3+1]-y)*ny+(positions[a*3+2]-z)*nz;
            double db=(positions[b*3]-x)*nx+(positions[b*3+1]-y)*ny+(positions[b*3+2]-z)*nz;
            if(Math.abs(da)<1e-8&&Math.abs(db)<1e-8)aligned=true;
        }
        for(int e=0;e<topology.edgeCount;e++) {
            int a=mappedNode(topology.faceA[e],topology.edgeA[e]),b=mappedNode(topology.faceA[e],topology.edgeB[e]);
            double da=(positions[a*3]-x)*nx+(positions[a*3+1]-y)*ny+(positions[a*3+2]-z)*nz;
            double db=(positions[b*3]-x)*nx+(positions[b*3+1]-y)*ny+(positions[b*3+2]-z)*nz;
            if((aligned?Math.abs(da)<1e-8&&Math.abs(db)<1e-8:da*db<0)&&topology.cutEdge(e))cuts++;
        }
        if(cuts>0)rebuildTopology();return cuts;
    }
    private int mappedNode(int face,int original) {for(int j=0;j<3;j++){int n=topology.indices[face*3+j];if(topology.original[n]==original)return n;}throw new IllegalStateException("Cloth edge incidence");}
    private void rebuildTopology() {
        topology.rebuild(positions,previous,velocities,localX,localY,localZ,isPinned,invMass,topology.baseNodes/spec.mass());
        nodeCount=topology.nodeCount();rebuildConstraints();updateNormals();
    }
    private void rebuildConstraints() {
        stretchCount=shearCount=bendingCount=0;
        for(int t=0;t<triangleCount;t++){triA[t]=topology.indices[t*3];triB[t]=topology.indices[t*3+1];triC[t]=topology.indices[t*3+2];}
        for(int e=0;e<topology.edgeCount;e++) {
            int f=topology.faceA[e],other=topology.faceB[e];
            for(int side=0;side<2;side++) {
                int face=side==0?f:other;if(face<0||side==1&&!topology.cut[e])continue;
                int a=mappedNode(face,topology.edgeA[e]),b=mappedNode(face,topology.edgeB[e]);
                boolean diagonal=localX[a]!=localX[b]&&localY[a]!=localY[b];
                if(diagonal){int k=shearCount++;shearEdgeA[k]=a;shearEdgeB[k]=b;shearOrigin[k]=e;}
                else {int k=stretchCount++;stretchEdgeA[k]=a;stretchEdgeB[k]=b;stretchOrigin[k]=e;}
            }
            if(other>=0&&!topology.cut[e]) {
                int a=mappedNode(f,topology.edgeA[e]),b=mappedNode(f,topology.edgeB[e]),c=-1,d=-1;
                for(int j=0;j<3;j++){int n=topology.indices[f*3+j];if(n!=a&&n!=b)c=n;n=topology.indices[other*3+j];if(n!=a&&n!=b)d=n;}
                int k=bendingCount++;bendEdgeA[k]=a;bendEdgeB[k]=b;bendOppositeA[k]=c;bendOppositeB[k]=d;
                // The other quad diagonal preserves the original shear model until its seam is cut.
                if(localX[a]!=localX[b]&&localY[a]!=localY[b]){k=shearCount++;shearEdgeA[k]=c;shearEdgeB[k]=d;shearOrigin[k]=e;}
            }
        }
        updateRestLengths();
    }

    public ClothSpec spec() { return spec; }
    public boolean initialized() { return initialized; }

    public void clear() {
        initialized = false;
        time = 0;
        Arrays.fill(velocities, 0);
        topology.reset();nodeCount=topology.baseNodes;Arrays.fill(plasticScale,1);rebuildConstraints();
        for(int n=0;n<nodeCount;n++)invMass[n]=isPinned[n]?0:topology.baseNodes/spec.mass();
    }

    public void setBasis(double fx, double fy, double fz, double ux, double uy, double uz) {
        if (!Double.isFinite(fx) || !Double.isFinite(fy) || !Double.isFinite(fz)
                || !Double.isFinite(ux) || !Double.isFinite(uy) || !Double.isFinite(uz))
            throw new IllegalArgumentException("Finite cloth basis required");
        double fLen = Math.hypot(Math.hypot(fx, fy), fz);
        if (fLen < 1e-12) { fx = 0; fy = 0; fz = 1; } else { fx /= fLen; fy /= fLen; fz /= fLen; }

        double rx = uy * fz - uz * fy;
        double ry = uz * fx - ux * fz;
        double rz = ux * fy - uy * fx;
        double rLen = Math.hypot(Math.hypot(rx, ry), rz);
        if (rLen < 1e-12) {
            ux = Math.abs(fy) < 0.9 ? 0 : 1; uy = Math.abs(fy) < 0.9 ? 1 : 0; uz = 0;
            rx = uy * fz; ry = -ux * fz; rz = ux * fy - uy * fx;
            rLen = Math.hypot(Math.hypot(rx, ry), rz);
        }
        rx /= rLen; ry /= rLen; rz /= rLen;

        // Orthogonal up = f x r
        ux = fy * rz - fz * ry;
        uy = fz * rx - fx * rz;
        uz = fx * ry - fy * rx;

        this.m00 = rx; this.m01 = ux; this.m02 = fx;
        this.m10 = ry; this.m11 = uy; this.m12 = fy;
        this.m20 = rz; this.m21 = uz; this.m22 = fz;
        updateRestLengths();
    }

    /** Row-major affine attachment basis, including component scale. */
    public void setTransformBasis(double a,double b,double c,double d,double e,double f,double g,double h,double i) {
        if (!Double.isFinite(a)||!Double.isFinite(b)||!Double.isFinite(c)||!Double.isFinite(d)||!Double.isFinite(e)
                ||!Double.isFinite(f)||!Double.isFinite(g)||!Double.isFinite(h)||!Double.isFinite(i)
                || Math.abs(a*(e*i-f*h)-b*(d*i-f*g)+c*(d*h-e*g))<1e-12)
            throw new IllegalArgumentException("Finite nonsingular cloth transform required");
        if(m00==a&&m01==b&&m02==c&&m10==d&&m11==e&&m12==f&&m20==g&&m21==h&&m22==i)return;
        m00=a;m01=b;m02=c;m10=d;m11=e;m12=f;m20=g;m21=h;m22=i;
        updateRestLengths();
    }

    public void reconfigure(ClothSpec next) {
        if(next.gridWidth()!=spec.gridWidth()||next.gridHeight()!=spec.gridHeight()||next.pin()!=spec.pin()
                ||next.softBody().tearing()!=spec.softBody().tearing()||next.softBody().selfCollision()!=spec.softBody().selfCollision()||next.softBody().worldCollision()!=spec.softBody().worldCollision())
            throw new CoreException("CORE_LAYOUT_UPDATE","cloth","Cloth grid and pinning cannot change live");
        spec=next;
        countFans();
        for(int n=0;n<nodeCount;n++) {
            int x=topology.original[n]%spec.gridWidth(),y=topology.original[n]/spec.gridWidth(),fans=fanCounts[topology.original[n]];
            localX[n]=x*spec.width()/(spec.gridWidth()-1)-spec.width()/2;
            localY[n]=-y*spec.height()/(spec.gridHeight()-1);
            invMass[n]=isPinned[n]?0:spec.gridWidth()*spec.gridHeight()*fans/spec.mass();
        }
        updateRestLengths();
    }
    private void countFans(){Arrays.fill(fanCounts,0);for(int n=0;n<nodeCount;n++)fanCounts[topology.original[n]]++;}

    private void updateRestLengths() {
        for(int k=0;k<stretchCount;k++)stretchRest[k]=plasticScale[stretchOrigin[k]]*transformedRestDistance(stretchEdgeA[k],stretchEdgeB[k]);
        for(int k=0;k<shearCount;k++)shearRest[k]=plasticScale[shearOrigin[k]]*transformedRestDistance(shearEdgeA[k],shearEdgeB[k]);
    }
    private double transformedRestDistance(int a,int b) {
        double x=localX[a]-localX[b],y=localY[a]-localY[b];
        return Math.hypot(Math.hypot(m00*x+m01*y,m10*x+m11*y),m20*x+m21*y);
    }

    public void setAnchor(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
            throw new IllegalArgumentException("Finite cloth anchor required");
        double dx = x - anchorX, dy = y - anchorY, dz = z - anchorZ;
        double maxDim = Math.max(spec.width(), spec.height());
        boolean reset = !initialized || (dx * dx + dy * dy + dz * dz > maxDim * maxDim * 16.0);
        anchorX = x; anchorY = y; anchorZ = z;

        if (reset) {
            for (int i = 0; i < nodeCount; i++) {
                int o = i * 3;
                double lx = localX[i], ly = localY[i], lz = localZ[i];
                positions[o] = anchorX + m00 * lx + m01 * ly + m02 * lz;
                positions[o + 1] = anchorY + m10 * lx + m11 * ly + m12 * lz;
                positions[o + 2] = anchorZ + m20 * lx + m21 * ly + m22 * lz;
            }
            Arrays.fill(velocities, 0);
            System.arraycopy(positions, 0, previous, 0, positions.length);
            initialized = true;
            updateNormals();
        }
    }

    public void step(double dt) {
        if (!Double.isFinite(dt) || dt < 0) throw new IllegalArgumentException("Finite nonnegative cloth step required");
        if (dt == 0) return;
        if (!initialized) return;

        int steps = (int) Math.ceil(dt * 60.0);
        if (steps > 4096) throw new CoreException("CORE_CLOTH_STEP", "cloth", "Cloth substep budget exceeded");
        double h = dt / steps;
        for (int s = 0; s < steps; s++) {
            substep(h);
        }
        updateNormals();
    }

    private void substep(double dt) {
        double damping = Math.exp(-spec.damping() * dt);
        time += dt;

        System.arraycopy(positions, 0, previous, 0, positions.length);
        resetPinnedNodes();
        for(int i=0;i<nodeCount;i++)if(isPinned[i])for(int a=0;a<3;a++)velocities[i*3+a]=(positions[i*3+a]-previous[i*3+a])/dt;

        // 1. External forces & semi-implicit Euler prediction for free nodes
        double gx = spec.acceleration().x(), gy = spec.acceleration().y(), gz = spec.acceleration().z();
        var fields = spec.forceFields();

        for (int i = 0; i < nodeCount; i++) {
            if (isPinned[i]) continue;
            int o = i * 3;

            if (!fields.isEmpty()) {
                ForceFieldSampler.accelerationInto(fields, positions[o] - anchorX, positions[o + 1] - anchorY, positions[o + 2] - anchorZ, time, forceScratch, noiseScratch, false);
                velocities[o] += forceScratch[0] * dt;
                velocities[o + 1] += forceScratch[1] * dt;
                velocities[o + 2] += forceScratch[2] * dt;
            }

            velocities[o] = (velocities[o] + gx * dt) * damping;
            velocities[o + 1] = (velocities[o + 1] + gy * dt) * damping;
            velocities[o + 2] = (velocities[o + 2] + gz * dt) * damping;

            positions[o] += velocities[o] * dt;
            positions[o + 1] += velocities[o + 1] * dt;
            positions[o + 2] += velocities[o + 2] * dt;
        }

        // 2. Aerodynamic drag and lift per triangle
        if ((spec.drag() > 0 || spec.lift() > 0) && triangleCount > 0) {
            applyAerodynamics(dt);
        }

        // 3. Reset pinned nodes to anchor-transformed world positions
        resetPinnedNodes();

        // 4. XPBD Constraint Solver iterations
        boolean changed=false,fractured=false;
        var soft=spec.softBody();
        if(soft.tearStrain()>0||soft.plasticYield()>0)for(int e=0;e<topology.edgeCount;e++) {
            if(topology.cut[e])continue;int a=mappedNode(topology.faceA[e],topology.edgeA[e]),b=mappedNode(topology.faceA[e],topology.edgeB[e]);
            double rest=transformedRestDistance(a,b)*plasticScale[e],dx=positions[a*3]-positions[b*3],dy=positions[a*3+1]-positions[b*3+1],dz=positions[a*3+2]-positions[b*3+2];
            double ratio=Math.sqrt(dx*dx+dy*dy+dz*dz)/rest;
            if(soft.tearing()&&soft.tearStrain()>0&&ratio>soft.tearStrain()){topology.cutEdge(e);fractured=true;}
            else if(soft.plasticYield()>0&&ratio>soft.plasticYield()&&soft.plasticCreep()>0){plasticScale[e]=Math.min(100,plasticScale[e]*(1+Math.min(.1,soft.plasticCreep()*dt*(ratio-soft.plasticYield()))));changed=true;}
        }
        if(fractured)rebuildTopology();else if(changed)updateRestLengths();
        Arrays.fill(stretchLambda, 0);
        Arrays.fill(shearLambda, 0);
        Arrays.fill(bendLambda, 0);

        double invDt2 = 1.0 / (dt * dt);
        double sa = spec.stretchCompliance() * invDt2;
        double sha = spec.shearCompliance() * invDt2;
        double ba = spec.bendCompliance() * invDt2;

        var colliders = spec.colliders();
        int colCount = colliders.size();

        for (int iteration = 0; iteration < spec.iterations(); iteration++) {
            // Structural stretch constraints
            for (int e = 0; e < stretchCount; e++) {
                solveDistanceConstraint(stretchEdgeA[e], stretchEdgeB[e], stretchRest[e], sa, stretchLambda, e);
            }

            // Shear constraints
            for (int e = 0; e < shearCount; e++) {
                solveDistanceConstraint(shearEdgeA[e], shearEdgeB[e], shearRest[e], sha, shearLambda, e);
            }

            // Bending constraints
            for (int e = 0; e < bendingCount; e++) {
                solveHinge(e, ba);
            }

            // Keep pinned nodes at their positions
            resetPinnedNodes();

            // Analytical Colliders
            if(selfCollision!=null){
                // Refresh broad phase at both ends; reproject retained unilateral contacts between.
                if(iteration==0||iteration==spec.iterations()-1)selfCollision.solve(positions,previous,invMass,nodeCount,topology,soft.thickness(),soft.friction());
                else selfCollision.solveCached(positions,previous,invMass,soft.thickness(),soft.friction());
            }
            if(soft.worldCollision()&&worldCollisions!=null)for(int n=0;n<nodeCount;n++)if(!isPinned[n])worldCollisions.resolve(positions,previous,n*3,soft.thickness(),soft.friction());
            if (colCount > 0) {
                for (int i = 0; i < nodeCount; i++) {
                    if (isPinned[i]) continue;
                    int o = i * 3;
                    for (int c = 0; c < colCount; c++) {
                        colliders.get(c).resolveXpbd(positions, previous, o);
                    }
                }
            }
        }

        // 5. Update velocities: v = (x - x_prev) / dt
        double invDt = 1.0 / dt;
        for (int i = 0; i < nodeCount; i++) {
            int o = i * 3;
            velocities[o] = (positions[o] - previous[o]) * invDt;
            velocities[o + 1] = (positions[o + 1] - previous[o + 1]) * invDt;
            velocities[o + 2] = (positions[o + 2] - previous[o + 2]) * invDt;
        }
    }

    private void applyAerodynamics(double dt) {
        Arrays.fill(aerodynamicAcceleration, 0);
        double cDrag = spec.drag() * 0.5;
        double cLift = spec.lift() * 0.5;
        double invTriMass = 1.0 / 3.0;

        for (int t = 0; t < triangleCount; t++) {
            int a = triA[t] * 3, b = triB[t] * 3, c = triC[t] * 3;

            double e1x = positions[b] - positions[a];
            double e1y = positions[b + 1] - positions[a + 1];
            double e1z = positions[b + 2] - positions[a + 2];

            double e2x = positions[c] - positions[a];
            double e2y = positions[c + 1] - positions[a + 1];
            double e2z = positions[c + 2] - positions[a + 2];

            double nx = e1y * e2z - e1z * e2y;
            double ny = e1z * e2x - e1x * e2z;
            double nz = e1x * e2y - e1y * e2x;
            double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (nLen < 1e-12) continue;

            double area = 0.5 * nLen;
            nx /= nLen; ny /= nLen; nz /= nLen;

            // Relative air velocity
            double vx = (velocities[a] + velocities[b] + velocities[c]) / 3.0;
            double vy = (velocities[a + 1] + velocities[b + 1] + velocities[c + 1]) / 3.0;
            double vz = (velocities[a + 2] + velocities[b + 2] + velocities[c + 2]) / 3.0;

            ForceFieldSampler.airVelocityInto(spec.forceFields(),
                    (positions[a]+positions[b]+positions[c])/3-anchorX,
                    (positions[a+1]+positions[b+1]+positions[c+1])/3-anchorY,
                    (positions[a+2]+positions[b+2]+positions[c+2])/3-anchorZ,
                    time, airScratch, noiseScratch);
            double vRelX = airScratch[0]-vx, vRelY = airScratch[1]-vy, vRelZ = airScratch[2]-vz;
            double vn = vRelX * nx + vRelY * ny + vRelZ * nz;
            double absVn = Math.abs(vn);

            // Drag force: in direction of normal * sign(vn)
            double fDragMag = cDrag * area * absVn * vn;
            double fdx = fDragMag * nx, fdy = fDragMag * ny, fdz = fDragMag * nz;

            // Lift is perpendicular to relative airflow and invariant under face-normal reversal.
            double speed2=vRelX*vRelX+vRelY*vRelY+vRelZ*vRelZ;
            double fLiftMag = speed2>1e-24 ? cLift*area*vn/Math.sqrt(speed2) : 0;
            double flx = fLiftMag*(speed2*nx-vn*vRelX);
            double fly = fLiftMag*(speed2*ny-vn*vRelY);
            double flz = fLiftMag*(speed2*nz-vn*vRelZ);

            double ax = (fdx + flx) * invTriMass * dt;
            double ay = (fdy + fly) * invTriMass * dt;
            double az = (fdz + flz) * invTriMass * dt;

            aerodynamicAcceleration[a]+=ax*invMass[triA[t]]; aerodynamicAcceleration[a+1]+=ay*invMass[triA[t]]; aerodynamicAcceleration[a+2]+=az*invMass[triA[t]];
            aerodynamicAcceleration[b]+=ax*invMass[triB[t]]; aerodynamicAcceleration[b+1]+=ay*invMass[triB[t]]; aerodynamicAcceleration[b+2]+=az*invMass[triB[t]];
            aerodynamicAcceleration[c]+=ax*invMass[triC[t]]; aerodynamicAcceleration[c+1]+=ay*invMass[triC[t]]; aerodynamicAcceleration[c+2]+=az*invMass[triC[t]];
        }
        for(int i=0;i<nodeCount;i++)if(!isPinned[i]) {
            int o=i*3;
            for(int axis=0;axis<3;axis++) {
                double dv=aerodynamicAcceleration[o+axis];
                velocities[o+axis]+=dv;
                positions[o+axis]+=dv*dt;
            }
        }
    }

    private void solveHinge(int hinge,double compliance) {
        int a=bendOppositeA[hinge],b=bendOppositeB[hinge],c=bendEdgeA[hinge],d=bendEdgeB[hinge];
        double angle=DihedralConstraint.angleAndGradient(positions,a,b,c,d,hingeGradient);
        if(!Double.isFinite(angle))return;
        double denominator=0;
        for(int k=0;k<4;k++) {
            int n=k==0?a:k==1?b:k==2?c:d, g=k*3;
            denominator+=invMass[n]*(hingeGradient[g]*hingeGradient[g]+hingeGradient[g+1]*hingeGradient[g+1]+hingeGradient[g+2]*hingeGradient[g+2]);
        }
        if(denominator<1e-20)return;
        double dl=(-angle-compliance*bendLambda[hinge])/(denominator+compliance);
        bendLambda[hinge]+=dl;
        for(int k=0;k<4;k++) {
            int n=k==0?a:k==1?b:k==2?c:d, g=k*3, p=n*3;
            for(int axis=0;axis<3;axis++)positions[p+axis]+=invMass[n]*dl*hingeGradient[g+axis];
        }
    }

    private void resetPinnedNodes() {
        for (int i = 0; i < nodeCount; i++) {
            if (!isPinned[i]) continue;
            int o = i * 3;
            double lx = localX[i], ly = localY[i], lz = localZ[i];
            positions[o] = anchorX + m00 * lx + m01 * ly + m02 * lz;
            positions[o + 1] = anchorY + m10 * lx + m11 * ly + m12 * lz;
            positions[o + 2] = anchorZ + m20 * lx + m21 * ly + m22 * lz;
        }
    }

    private void solveDistanceConstraint(int a, int b, double rest, double compliance, double[] lambdas, int index) {
        int pa = a * 3, pb = b * 3;
        double dx = positions[pb] - positions[pa];
        double dy = positions[pb + 1] - positions[pa + 1];
        double dz = positions[pb + 2] - positions[pa + 2];
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist < 1e-12) return;

        double wa = invMass[a], wb = invMass[b];
        double wSum = wa + wb;
        if (wSum < 1e-12) return;

        double c = dist - rest;
        double dl = (-c - compliance * lambdas[index]) / (wSum + compliance);
        lambdas[index] += dl;

        double s = dl / dist;
        if (wa > 0) {
            positions[pa] -= wa * dx * s;
            positions[pa + 1] -= wa * dy * s;
            positions[pa + 2] -= wa * dz * s;
        }
        if (wb > 0) {
            positions[pb] += wb * dx * s;
            positions[pb + 1] += wb * dy * s;
            positions[pb + 2] += wb * dz * s;
        }
    }

    public void refreshSurface(){if(initialized)updateNormals();}
    private void updateNormals() {
        Arrays.fill(normals, 0);

        for (int t = 0; t < triangleCount; t++) {
            int a = triA[t] * 3, b = triB[t] * 3, c = triC[t] * 3;

            double e1x = positions[b] - positions[a];
            double e1y = positions[b + 1] - positions[a + 1];
            double e1z = positions[b + 2] - positions[a + 2];

            double e2x = positions[c] - positions[a];
            double e2y = positions[c + 1] - positions[a + 1];
            double e2z = positions[c + 2] - positions[a + 2];

            double nx = e1y * e2z - e1z * e2y;
            double ny = e1z * e2x - e1x * e2z;
            double nz = e1x * e2y - e1y * e2x;

            normals[a] += nx; normals[a + 1] += ny; normals[a + 2] += nz;
            normals[b] += nx; normals[b + 1] += ny; normals[b + 2] += nz;
            normals[c] += nx; normals[c + 1] += ny; normals[c + 2] += nz;
        }

        for (int i = 0; i < nodeCount; i++) {
            int o = i * 3;
            double nx = normals[o], ny = normals[o + 1], nz = normals[o + 2];
            double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (len > 1e-12) {
                normals[o] = nx / len;
                normals[o + 1] = ny / len;
                normals[o + 2] = nz / len;
            } else {
                normals[o] = 0;
                normals[o + 1] = 1;
                normals[o + 2] = 0;
            }
        }
    }

    public int stateSize() {
        return positions.length*2 + 14+topology.stateSize()+plasticScale.length;
    }

    public double[] saveState() {
        double[] out = new double[stateSize()];
        saveState(out);
        return out;
    }

    public void saveState(double[] out) {
        if (out.length != stateSize()) throw new IllegalArgumentException("Cloth state layout size mismatch");
        int o = 0;
        System.arraycopy(positions, 0, out, o, positions.length); o += positions.length;
        System.arraycopy(velocities, 0, out, o, velocities.length); o += velocities.length;
        out[o++] = anchorX; out[o++] = anchorY; out[o++] = anchorZ;
        out[o++] = m00; out[o++] = m01; out[o++] = m02;
        out[o++] = m10; out[o++] = m11; out[o++] = m12;
        out[o++] = m20; out[o++] = m21; out[o++] = m22;
        out[o++] = time;
        out[o] = initialized ? 1.0 : 0.0;
        o=topology.saveState(out,o+1);System.arraycopy(plasticScale,0,out,o,plasticScale.length);
    }

    public void restoreState(double[] in) {
        if (in.length != stateSize()) throw new IllegalArgumentException("Cloth state layout size mismatch");
        for (double v : in) if (!Double.isFinite(v)) throw new IllegalArgumentException("Finite cloth state required");
        int o = 0;
        System.arraycopy(in, o, positions, 0, positions.length); o += positions.length;
        System.arraycopy(in, o, velocities, 0, velocities.length); o += velocities.length;
        anchorX = in[o++]; anchorY = in[o++]; anchorZ = in[o++];
        m00 = in[o++]; m01 = in[o++]; m02 = in[o++];
        m10 = in[o++]; m11 = in[o++]; m12 = in[o++];
        m20 = in[o++]; m21 = in[o++]; m22 = in[o++];
        time = in[o++];
        initialized = in[o] == 1.0;
        o=topology.restoreState(in,o+1);nodeCount=topology.nodeCount();if(nodeCount>nodeCapacity)throw new IllegalArgumentException("Cloth vertex capacity");
        System.arraycopy(in,o,plasticScale,0,plasticScale.length);
        for(double scale:plasticScale)if(scale<1||scale>100)throw new IllegalArgumentException("Cloth plastic rest scale");
        for(int n=topology.baseNodes;n<nodeCount;n++){int source=topology.original[n];localX[n]=localX[source];localY[n]=localY[source];localZ[n]=localZ[source];isPinned[n]=isPinned[source];}
        countFans();for(int n=0;n<nodeCount;n++)invMass[n]=isPinned[n]?0:topology.baseNodes/spec.mass()*fanCounts[topology.original[n]];
        rebuildConstraints();
        System.arraycopy(positions, 0, previous, 0, positions.length);
        if (initialized) updateNormals();
    }
}
