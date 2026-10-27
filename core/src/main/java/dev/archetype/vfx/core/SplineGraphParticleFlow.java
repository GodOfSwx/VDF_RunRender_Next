package dev.archetype.vfx.core;

import java.util.*;

/** Bounded visual cursors on a moving four-knot spline tree. No forces or collision response. */
public final class SplineGraphParticleFlow {
    /** Radius and junction blend are world units; temporal rotation is degrees/second, winding is turns/world unit.
     * Reference axes must be orthonormal. Radius zero preserves the centerline kernel exactly. */
    public record Orbit(double radius, double degreesPerSecond, double phaseDegrees, double angleSpreadDegrees,
                        double turnsPerUnit, double junctionBlendDistance, Model.Vec3 referenceTangent, Model.Vec3 referenceRight) {
        public static final Orbit NONE = new Orbit(0,0,0,0,0,.25,new Model.Vec3(0,0,1),new Model.Vec3(1,0,0));
        public Orbit {
            Objects.requireNonNull(referenceTangent); Objects.requireNonNull(referenceRight);
            if (!Double.isFinite(radius) || radius < 0 || radius > 1024 || !Double.isFinite(junctionBlendDistance)
                    || junctionBlendDistance <= 0 || junctionBlendDistance > 4096) throw new IllegalArgumentException("Invalid orbit radius/junction blend");
            new Model.SplineFollowSpec(0, Model.SplineFollowEnd.CLAMP, degreesPerSecond, phaseDegrees, angleSpreadDegrees, 0, turnsPerUnit, null);
            double t = Math.hypot(Math.hypot(referenceTangent.x(),referenceTangent.y()),referenceTangent.z());
            double r = Math.hypot(Math.hypot(referenceRight.x(),referenceRight.y()),referenceRight.z());
            double dot = referenceTangent.x()*referenceRight.x()+referenceTangent.y()*referenceRight.y()+referenceTangent.z()*referenceRight.z();
            if (!Double.isFinite(t+r+dot) || Math.abs(t-1)>1e-9 || Math.abs(r-1)>1e-9 || Math.abs(dot)>1e-9)
                throw new IllegalArgumentException("Orbit reference axes must be orthonormal");
        }
    }
    private final SplineGraphTopology topology;
    private final Orbit orbit;
    private final Model.SplineFollowSpec orbitAngle;
    private final SplineGraphOrbitFrames orbitFrames;
    private final double[] axes = new double[9];
    private final double[] ages, previousAges, travel, traceTravelFrom, traceTravelTo;
    private final double[] spinBases,spinDeltas;
    private final double[] previousRootSeeds,currentRootSeeds;
    private final int capacity,rings,traceStride;
    private final double speed;
    private final String[] edgeIds;
    private final int[] parents;
    private final double[] weights,branchWeights,previousCenters,currentCenters,cdf,renderCenters,currentLengths,previousLengths,previousDistances,currentDistances;
    private final boolean[] available,previousAvailable,prepared;
    private final long[] ids,visits,seeds;
    private final boolean[] occupied,seen;
    private final int[] edges,hops,free,hash,traces,traceEdges;
    private final double[] fractions,births,retired,traceStarts,traceEnds,traceFrom,traceTo;
    private int freeCount,alive;
    private double dt,renderAlpha=Double.NaN;
    private double tickSpeed,tickSpin;
    private boolean motionControlled;
    private final double[] scratchA=new double[3],scratchB=new double[3];
    public SplineGraphParticleFlow(SplineGraphTopology topology,Map<String,Double> weights,int capacity,int subdivisions,double speed) {
        this(topology,weights,capacity,subdivisions,speed,Orbit.NONE);
    }
    public SplineGraphParticleFlow(SplineGraphTopology topology,Map<String,Double> weights,int capacity,int subdivisions,double speed,Orbit orbit) {
        this.topology=Objects.requireNonNull(topology);this.orbit=Objects.requireNonNull(orbit);
        orbitAngle=new Model.SplineFollowSpec(0,Model.SplineFollowEnd.CLAMP,orbit.degreesPerSecond(),orbit.phaseDegrees(),orbit.angleSpreadDegrees(),0,orbit.turnsPerUnit(),null);
        if(capacity<1||capacity>2048||subdivisions<2||subdivisions>64||!Double.isFinite(speed)||speed<=0||speed>4096)throw new IllegalArgumentException("Invalid graph particle budget/speed");
        this.capacity=capacity;this.rings=subdivisions*3+1;this.speed=speed;tickSpeed=speed;tickSpin=orbit.degreesPerSecond();traceStride=topology.edges().size()+2;
        edgeIds=topology.edges().stream().map(SplineGraphTopology.Edge::id).toArray(String[]::new);
        if(!weights.keySet().equals(Set.of(edgeIds)))throw new IllegalArgumentException("Weight keys must match tree edges");
        this.weights=new double[edgeIds.length];branchWeights=new double[edgeIds.length];parents=new int[edgeIds.length];Arrays.fill(parents,-1);
        double roots=0;
        for(int e=0;e<edgeIds.length;e++) {
            Double w=weights.get(edgeIds[e]);if(w==null||!Double.isFinite(w)||w<0||w>1e6)throw new IllegalArgumentException("Nonnegative finite branch weight required");
            this.weights[e]=w;var edge=topology.edges().get(e);
            if(edge.from().equals(topology.root()))roots+=w;
            else for(int p=0;p<e;p++)if(topology.edges().get(p).to().equals(edge.from())){parents[e]=p;break;}
        }
        if(roots==0)throw new IllegalArgumentException("At least one root edge needs positive weight");
        for(int e=0;e<edgeIds.length;e++){
            int parent=parents[e];if(parent<0){branchWeights[e]=this.weights[e]/roots;continue;}
            double total=0;for(int child=0;child<edgeIds.length;child++)if(parents[child]==parent)total+=this.weights[child];
            branchWeights[e]=total>0?branchWeights[parent]*this.weights[e]/total:0;
        }
        int nodes=edgeIds.length*rings;previousCenters=new double[nodes*3];currentCenters=new double[nodes*3];renderCenters=new double[nodes*3];cdf=new double[nodes];
        currentLengths=new double[edgeIds.length];previousLengths=new double[edgeIds.length];previousDistances=new double[nodes];currentDistances=new double[nodes];available=new boolean[edgeIds.length];previousAvailable=new boolean[edgeIds.length];prepared=new boolean[edgeIds.length];
        orbitFrames=orbit.radius()>0?new SplineGraphOrbitFrames(edgeIds.length,rings):null;
        previousRootSeeds=new double[edgeIds.length*6];currentRootSeeds=new double[edgeIds.length*6];
        for(int e=0;e<edgeIds.length;e++){
            int b=e*6;currentRootSeeds[b]=orbit.referenceTangent().x();currentRootSeeds[b+1]=orbit.referenceTangent().y();currentRootSeeds[b+2]=orbit.referenceTangent().z();
            currentRootSeeds[b+3]=orbit.referenceRight().x();currentRootSeeds[b+4]=orbit.referenceRight().y();currentRootSeeds[b+5]=orbit.referenceRight().z();
        }
        System.arraycopy(currentRootSeeds,0,previousRootSeeds,0,currentRootSeeds.length);
        ages=new double[capacity];previousAges=new double[capacity];travel=new double[capacity];
        spinBases=new double[capacity];spinDeltas=new double[capacity];
        ids=new long[capacity];visits=new long[capacity];seeds=new long[capacity];occupied=new boolean[capacity];seen=new boolean[capacity];edges=new int[capacity];hops=new int[capacity];
        fractions=new double[capacity];births=new double[capacity];retired=new double[capacity];free=new int[capacity];for(int i=0;i<capacity;i++)free[i]=capacity-1-i;freeCount=capacity;
        int size=1;while(size<capacity*4)size*=2;hash=new int[size];Arrays.fill(hash,-1);
        traces=new int[capacity];traceEdges=new int[capacity*traceStride];traceStarts=new double[traceEdges.length];traceEnds=new double[traceEdges.length];traceFrom=new double[traceEdges.length];traceTo=new double[traceEdges.length];traceTravelFrom=new double[traceEdges.length];traceTravelTo=new double[traceEdges.length];
    }
    public int edgeCount(){return edgeIds.length;}
    public String edgeId(int index){return edgeIds[index];}
    public int capacity(){return capacity;}
    public int aliveCount(){return alive;}
    public int edge(int slot){return edges[slot];}
    public double fraction(int slot){return fractions[slot];}
    public double sampledLength(int edge){return currentLengths[edge];}
    /** Arc distance from the graph root to a cursor, interpolated on this tick's sampled curves. */
    public double distanceFromRoot(int slot,double alpha){
        if(slot<0||slot>=capacity||!occupied[slot]||!Double.isFinite(alpha)||alpha<0||alpha>1)return Double.NaN;
        int k=traceAt(slot,alpha);if(k<0)return Double.NaN;
        double span=traceEnds[k]-traceStarts[k],t=span<=1e-15?1:Math.clamp((alpha-traceStarts[k])/span,0,1);
        double fraction=traceFrom[k]+(traceTo[k]-traceFrom[k])*t;
        return distanceAlongGraph(traceEdges[k],fraction,alpha);
    }
    /** Root-relative arc distance for an arbitrary edge coordinate; useful for geometry and material drivers. */
    public double distanceAlongGraph(int edge,double fraction,double alpha){
        if(edge<0||edge>=edgeCount()||!Double.isFinite(fraction)||fraction<0||fraction>1||!Double.isFinite(alpha)||alpha<0||alpha>1)return Double.NaN;
        int cursor=edge;double distance=0;
        while(cursor>=0){double length=previousLengths[cursor]+(currentLengths[cursor]-previousLengths[cursor])*alpha;
            distance+=cursor==edge?length*fraction:length;cursor=parents[cursor];}
        return distance;
    }
    /** Fraction of the initial stream energy assigned to a specified edge at its junctions. */
    public double branchWeightForEdge(int edge){return edge<0||edge>=edgeCount()?0:branchWeights[edge];}
    /** Fraction of initial stream energy assigned to the edge occupied at this partial tick. */
    public double branchWeight(int slot,double alpha){
        if(slot<0||slot>=capacity||!occupied[slot]||!Double.isFinite(alpha)||alpha<0||alpha>1)return 0;
        int k=traceAt(slot,alpha);return k<0?0:branchWeights[traceEdges[k]];
    }
    public boolean available(int edge){return available[edge]&&prepared[edge];}
    public boolean available(int edge,double alpha){return edge>=0&&edge<edgeCount()&&prepared[edge]&&Double.isFinite(alpha)&&alpha>=0&&alpha<=1
            &&(previousAvailable[edge]?1-alpha:0)+(available[edge]?alpha:0)>.5;}
    public boolean needsBirth(long id,long visit){int slot=find(id,visit);return slot<0||edges[slot]==-1;}
    /** World-relative control coordinates, preserving precision under large world translations. */
    public void prepare(int edge,double[] previous,double[] current,boolean visible) {
        if(edge<0||edge>=edgeIds.length||previous.length!=12||current.length!=12)throw new IllegalArgumentException("Four-knot edge required");
        validate(previous);validate(current);
        int base=edge*rings*3;
        // Validate sampled length before publishing the new tables.
        double oldLength=length(previous),newLength=length(current);
        if(!(oldLength>1e-6&&newLength>1e-6))throw new IllegalArgumentException("Degenerate flow edge");
        for(int r=0;r<rings;r++)for(int a=0;a<3;a++) {
            previousCenters[base+r*3+a]=SplineCurve.coordinate(previous,4,r/(rings-1.),a);
            currentCenters[base+r*3+a]=SplineCurve.coordinate(current,4,r/(rings-1.),a);
        }
        previousLengths[edge]=oldLength;currentLengths[edge]=newLength;
        metrics(edge,previousCenters,previousDistances);metrics(edge,currentCenters,currentDistances);
        if(orbitFrames!=null&&parents[edge]<0){
            System.arraycopy(currentRootSeeds,edge*6,previousRootSeeds,edge*6,6);
            SplineGraphOrbitFrames.updateRoot(previousCenters,base,previousRootSeeds,edge*6,previousRootSeeds);
            SplineGraphOrbitFrames.updateRoot(currentCenters,base,previousRootSeeds,edge*6,currentRootSeeds);
        }
        previousAvailable[edge]=prepared[edge]?available[edge]:visible;available[edge]=visible;prepared[edge]=true;renderAlpha=Double.NaN;
    }
    public void disable(int edge){previousAvailable[edge]=available[edge];available[edge]=false;renderAlpha=Double.NaN;}
    private void metrics(int edge,double[] centers,double[] distance){int b=edge*rings;distance[b]=0;for(int r=1;r<rings;r++){int p=(b+r)*3;
        distance[b+r]=distance[b+r-1]+Math.hypot(Math.hypot(centers[p]-centers[p-3],centers[p+1]-centers[p-2]),centers[p+2]-centers[p-1]);}}
    private static void validate(double[] p){for(double v:p)if(!Double.isFinite(v)||Math.abs(v)>1e6)throw new IllegalArgumentException("Invalid relative control coordinate");}
    private double length(double[] p){double sum=0,x=p[0],y=p[1],z=p[2];for(int r=1;r<rings;r++){
        double t=r/(rings-1.),nx=SplineCurve.coordinate(p,4,t,0),ny=SplineCurve.coordinate(p,4,t,1),nz=SplineCurve.coordinate(p,4,t,2);
        sum+=Math.hypot(Math.hypot(nx-x,ny-y),nz-z);x=nx;y=ny;z=nz;
    }return sum;}
    public void begin(double dt){validateMotion(dt,speed,orbit.degreesPerSecond());this.dt=dt;tickSpeed=speed;tickSpin=orbit.degreesPerSecond();Arrays.fill(seen,false);}
    /** Piecewise-constant controls over this step. Zero speed holds material position; signed spin integrates without phase jumps. */
    public void begin(double dt,double unitsPerSecond,double degreesPerSecond){
        validateMotion(dt,unitsPerSecond,degreesPerSecond);
        if(!motionControlled){
            for(int slot=0;slot<capacity;slot++)if(occupied[slot]){spinBases[slot]=wrap(orbit.degreesPerSecond()*ages[slot]/360);spinDeltas[slot]=0;}
            motionControlled=true;
        }
        this.dt=dt;tickSpeed=unitsPerSecond;tickSpin=degreesPerSecond;Arrays.fill(seen,false);
    }
    private static void validateMotion(double dt,double speed,double spin){
        if(!Double.isFinite(dt)||dt<0||dt>3600||!Double.isFinite(speed)||speed<0||speed>4096||!Double.isFinite(spin)||Math.abs(spin)>23040)
            throw new IllegalArgumentException("Step 0..3600 s, speed 0..4096 units/s and spin ±23040 degrees/s required");
    }
    private static double wrap(double turns){return turns-Math.floor(turns);}
    /** Temporal rotation only, independent of birth angle and spatial winding. */
    public double spinTurns(int slot,double alpha){
        if(slot<0||slot>=capacity||!occupied[slot]||!Double.isFinite(alpha)||alpha<0||alpha>1)throw new IllegalArgumentException("Invalid spin sample");
        if(!motionControlled)return 0;
        double t=births[slot]==1?0:Math.clamp((alpha-births[slot])/(1-births[slot]),0,1);
        return wrap(spinBases[slot]+spinDeltas[slot]*t);
    }
    /** Retain existing lifecycle identities before recycling dead slots or adding births. */
    public void retain(long id,long visit){int slot=find(id,visit);if(slot>=0)seen[slot]=true;}
    public void recycle(){for(int i=0;i<capacity;i++)if(occupied[i]&&!seen[i]){
        int h=hashIndex(ids[i],visits[i]);for(int n=0;n<hash.length;n++,h=(h+1)&(hash.length-1))if(hash[h]==i){hash[h]=-2;break;}
        occupied[i]=false;free[freeCount++]=i;alive--;
    }}
    private int hashIndex(long id,long visit){return (int)mix(id^Long.rotateLeft(visit,23))&(hash.length-1);}
    private static long mix(long s){s=(s^(s>>>30))*0xBF58476D1CE4E5B9L;s=(s^(s>>>27))*0x94D049BB133111EBL;return s^(s>>>31);}
    public int find(long id,long visit){int h=hashIndex(id,visit);for(int n=0;n<hash.length;n++,h=(h+1)&(hash.length-1)){
        int slot=hash[h];if(slot==-1)return -1;if(slot>=0&&ids[slot]==id&&visits[slot]==visit)return slot;
    }return -1;}
    private int insert(long id,long visit,long seed){
        if(freeCount==0)throw new IllegalStateException("Graph particle capacity exhausted");
        int slot=free[--freeCount],h=hashIndex(id,visit),target=-1;
        for(int n=0;n<hash.length;n++,h=(h+1)&(hash.length-1)){if(hash[h]<0&&target<0)target=h;if(hash[h]==-1)break;}
        if(target<0)throw new IllegalStateException("Graph identity table exhausted");
        hash[target]=slot;ids[slot]=id;visits[slot]=visit;seeds[slot]=seed;occupied[slot]=true;ages[slot]=0;previousAges[slot]=0;travel[slot]=0;spinBases[slot]=spinDeltas[slot]=0;hops[slot]=0;fractions[slot]=0;edges[slot]=-1;alive++;return slot;
    }
    private boolean connected(int parent,int child){if(parent<0)return true;int a=(parent*rings+rings-1)*3,b=child*rings*3;
        return Math.hypot(Math.hypot(currentCenters[a]-currentCenters[b],currentCenters[a+1]-currentCenters[b+1]),currentCenters[a+2]-currentCenters[b+2])<=1e-6;
    }
    private int choose(int parent,int slot){double total=0;for(int e=0;e<edgesCount();e++)if(parents[e]==parent&&available[e]&&prepared[e]&&connected(parent,e))total+=weights[e];
        if(total==0)return -1;long random=mix(seeds[slot]+0x9E3779B97F4A7C15L*(hops[slot]+1));double pick=(random>>>11)*0x1.0p-53*total;int last=-1;
        for(int e=0;e<edgesCount();e++)if(parents[e]==parent&&available[e]&&prepared[e]&&weights[e]>0&&connected(parent,e)){last=e;pick-=weights[e];if(pick<0){hops[slot]++;return e;}}
        hops[slot]++;return last;
    }
    private int edgesCount(){return edgeIds.length;}
    private boolean hasChildren(int edge){for(int parent:parents)if(parent==edge)return true;return false;}
    private void trace(int slot,int edge,double from,double to,double start,double end){int k=slot*traceStride+traces[slot]++;
        if(traces[slot]>traceStride)throw new IllegalStateException("Tree traversal budget exceeded");traceEdges[k]=edge;traceFrom[k]=from;traceTo[k]=to;traceStarts[k]=start;traceEnds[k]=end;traceTravelFrom[k]=travel[slot];travel[slot]+=(to-from)*currentLengths[edge];traceTravelTo[k]=travel[slot];
    }
    /** Existing particles use birthAlpha=0; births specify their time within this tick. */
    public int advance(long id,long visit,long seed,double birthAlpha){
        return advance(id,visit,seed,birthAlpha,-1,0,false);
    }
    /** A distributed birth can start inside any available edge; -1 waits for an eligible birth table. */
    public int advanceAt(long id,long visit,long seed,double birthAlpha,int initialEdge,double initialFraction){
        if(initialEdge<-1||initialEdge>=edgeCount()||!Double.isFinite(initialFraction)||initialFraction<0||initialFraction>1)
            throw new IllegalArgumentException("Invalid graph birth coordinate");
        return advance(id,visit,seed,birthAlpha,initialEdge,initialFraction,true);
    }
    private int advance(long id,long visit,long seed,double birthAlpha,int initialEdge,double initialFraction,boolean distributed){
        if(!Double.isFinite(birthAlpha)||birthAlpha<0||birthAlpha>1)throw new IllegalArgumentException("Invalid birth time");
        int slot=find(id,visit);boolean fresh=slot<0;if(fresh)slot=insert(id,visit,seed);seen[slot]=true;traces[slot]=0;births[slot]=fresh?birthAlpha:0;retired[slot]=2;
        previousAges[slot]=ages[slot];ages[slot]+=dt*(1-births[slot]);
        if(motionControlled){spinBases[slot]=wrap(spinBases[slot]+spinDeltas[slot]);spinDeltas[slot]=tickSpin/360*dt*(1-births[slot]);}
        if(edges[slot]==-2){retired[slot]=0;return slot;}
        double time=births[slot],remaining=tickSpeed*dt*(1-time);
        if(edges[slot]<0){
            if(distributed){if(initialEdge<0||!available(initialEdge))return slot;edges[slot]=initialEdge;fractions[slot]=initialFraction;}
            else edges[slot]=choose(-1,slot);
        }
        if(dt==0||tickSpeed==0){if(edges[slot]>=0)trace(slot,edges[slot],fractions[slot],fractions[slot],time,1);return slot;}
        for(int guard=0;guard<traceStride;guard++) {
            int edge=edges[slot];if(edge<0)return slot;
            double f=fractions[slot];
            if(!available[edge]){trace(slot,edge,f,f,time,1);return slot;}
            double distance=(1-f)*currentLengths[edge];
            if(remaining<distance){double to=f+remaining/currentLengths[edge];trace(slot,edge,f,to,time,1);fractions[slot]=to;return slot;}
            double end=Math.min(1,time+distance/(tickSpeed*dt));trace(slot,edge,f,1,time,end);remaining=Math.max(0,remaining-distance);time=end;fractions[slot]=1;
            if(!hasChildren(edge)){edges[slot]=-2;retired[slot]=time;return slot;}
            int next=choose(edge,slot);
            if(next<0){trace(slot,edge,1,1,time,1);return slot;}
            edges[slot]=next;fractions[slot]=0;
            if(time>=1){trace(slot,next,0,0,1,1);return slot;}
        }
        throw new IllegalStateException("Invalid tree traversal");
    }
    private int traceAt(int slot,double alpha){int base=slot*traceStride;for(int n=0;n<traces[slot];n++)if(alpha<=traceEnds[base+n])return base+n;return traces[slot]==0?-1:base+traces[slot]-1;}
    /** Edge and material fraction on a traversal segment; no new allocation or lifecycle mutation. */
    public boolean sampleCoordinates(int slot,double alpha,double[] out){
        if(slot<0||slot>=capacity||!occupied[slot]||out.length<2||!Double.isFinite(alpha)||alpha<0||alpha>1)return false;
        int k=traceAt(slot,alpha);if(k<0)return false;double span=traceEnds[k]-traceStarts[k];
        double t=span<=1e-15?1:Math.clamp((alpha-traceStarts[k])/span,0,1);
        out[0]=traceEdges[k];out[1]=traceFrom[k]+(traceTo[k]-traceFrom[k])*t;return true;
    }
    /** Radial surface funnel, matching the orbit's C0 junction policy. */
    public double junctionEnvelope(int edge,double fraction,double alpha,double width){
        if(edge<0||edge>=edgeCount()||!Double.isFinite(fraction)||fraction<0||fraction>1||!Double.isFinite(alpha)||alpha<0||alpha>1||!Double.isFinite(width)||width<=0)
            throw new IllegalArgumentException("Invalid surface funnel coordinate");
        renderTables(alpha);double length=cdf[(edge+1)*rings-1],distance=fraction*length;
        return (parents[edge]<0?1:smooth(distance/width))*(hasChildren(edge)?smooth((length-distance)/width):1);
    }
    public boolean visible(int slot,double alpha){
        if(slot<0||slot>=capacity||!occupied[slot]||alpha<births[slot]||alpha>=retired[slot])return false;
        int k=traceAt(slot,alpha);if(k<0)return false;int e=traceEdges[k];
        if(orbitFrames!=null){if(!Double.isFinite(alpha)||alpha<0||alpha>1)return false;renderTables(alpha);if(!orbitFrames.valid(e))return false;}
        return (previousAvailable[e]?1-alpha:0)+(available[e]?alpha:0)>.5;
    }
    private void renderTables(double alpha){if(alpha==renderAlpha)return;renderAlpha=alpha;
        for(int e=0;e<edgesCount();e++){int base=e*rings;cdf[base]=0;
            for(int r=0;r<rings;r++){int p=(base+r)*3;for(int a=0;a<3;a++)renderCenters[p+a]=previousCenters[p+a]+(currentCenters[p+a]-previousCenters[p+a])*alpha;
                if(r>0)cdf[base+r]=cdf[base+r-1]+Math.hypot(Math.hypot(renderCenters[p]-renderCenters[p-3],renderCenters[p+1]-renderCenters[p-2]),renderCenters[p+2]-renderCenters[p-1]);}
        }
        if(orbitFrames!=null)orbitFrames.build(renderCenters,parents,previousRootSeeds);
    }
    private int lower(int edge,double target,double[] distances){int b=edge*rings,lo=1,hi=rings-1;while(lo<hi){int m=(lo+hi)>>>1;if(distances[b+m]<target)lo=m+1;else hi=m;}return b+lo;}
    private void position(int edge,double fraction,double[] centers,double[] distances,double[] out){int b=edge*rings;
        if(fraction<=0){System.arraycopy(centers,b*3,out,0,3);return;}if(fraction>=1){System.arraycopy(centers,(b+rings-1)*3,out,0,3);return;}
        int hi=lower(edge,fraction*distances[b+rings-1],distances),lo=hi-1;double span=distances[hi]-distances[lo],w=span<=1e-15?0:(fraction*distances[b+rings-1]-distances[lo])/span;
        for(int a=0;a<3;a++)out[a]=centers[lo*3+a]+(centers[hi*3+a]-centers[lo*3+a])*w;
    }
    /** XYZ and a visual tangent velocity estimate, sampled on the interpolated centerline. */
    public boolean sample(int slot,double alpha,double[] out){
        if(slot<0||slot>=capacity||!occupied[slot]||out.length<6||!Double.isFinite(alpha)||alpha<0||alpha>1)return false;
        int k=traceAt(slot,alpha);if(k<0)return false;int e=traceEdges[k];double span=traceEnds[k]-traceStarts[k];double t=span<=1e-15?1:Math.clamp((alpha-traceStarts[k])/span,0,1);
        double f=traceFrom[k]+(traceTo[k]-traceFrom[k])*t;renderTables(alpha);position(e,f,renderCenters,cdf,out);
        double eps=1e-5;position(e,Math.max(0,f-eps),renderCenters,cdf,scratchA);position(e,Math.min(1,f+eps),renderCenters,cdf,scratchB);
        double width=Math.min(1,f+eps)-Math.max(0,f-eps),rate=span<=1e-15||dt==0?0:(traceTo[k]-traceFrom[k])/(span*dt);
        // Centerline transport velocity is a visual estimate at fixed sampled material fraction.
        for(int a=0;a<3;a++)out[3+a]=(scratchB[a]-scratchA[a])/width*rate;
        position(e,f,previousCenters,previousDistances,scratchA);position(e,f,currentCenters,currentDistances,scratchB);
        for(int a=0;a<3;a++)out[3+a]+=(scratchB[a]-scratchA[a])/(dt>0?dt:1);
        if(orbitFrames!=null&&!offset(slot,k,e,f,t,span,out))return false;
        return true;
    }
    private static double smooth(double t){t=Math.clamp(t,0,1);return t*t*(3-2*t);}
    private static double smoothDerivative(double distance,double width){double t=distance/width;return t<=0||t>=1?0:6*t*(1-t)/width;}
    private boolean offset(int slot,int k,int e,double f,double t,double span,double[] out){
        int b=e*rings;double length=cdf[b+rings-1];if(length<=1e-12)return false;
        double distance=f*length;int hi=lower(e,distance,cdf);double segment=cdf[hi]-cdf[hi-1];
        double blend=segment<=1e-15?0:Math.clamp((distance-cdf[hi-1])/segment,0,1);
        if(!orbitFrames.sample(e,hi,blend,axes))return false;
        double width=orbit.junctionBlendDistance(),head=parents[e]<0?1:smooth(distance/width),tail=hasChildren(e)?smooth((length-distance)/width):1;
        double envelope=head*tail;
        double derivative=(parents[e]<0?0:smoothDerivative(distance,width))*tail-head*(hasChildren(e)?smoothDerivative(length-distance,width):0);
        double age=previousAges[slot]+(ages[slot]-previousAges[slot])*Math.clamp((renderAlpha-births[slot])/(1-births[slot]),0,1);
        if(births[slot]==1)age=previousAges[slot];
        double traveled=traceTravelFrom[k]+(traceTravelTo[k]-traceTravelFrom[k])*t;
        double unit=(mix(seeds[slot]^0xD1B54A32D192ED03L)>>>11)*0x1.0p-53;
        double turns=motionControlled?wrap(unit*(orbit.angleSpreadDegrees()/360)+orbit.phaseDegrees()/360+spinTurns(slot,renderAlpha)+orbit.turnsPerUnit()*traveled):orbitAngle.angle(unit,age,f,traveled);
        double angle=2*Math.PI*turns,cos=Math.cos(angle),sin=Math.sin(angle);
        double rate=dt==0||span<=1e-15?0:(traceTravelTo[k]-traceTravelFrom[k])/(span*dt);
        double omega=Math.toRadians(motionControlled?tickSpin:orbit.degreesPerSecond())+2*Math.PI*orbit.turnsPerUnit()*rate;
        for(int a=0;a<3;a++){
            double radial=cos*axes[a]+sin*axes[3+a],angular=-sin*axes[a]+cos*axes[3+a];
            out[a]+=orbit.radius()*envelope*radial;
            // Visual velocity includes spin and funnel contraction. It is not a physical force/CCD input.
            out[3+a]+=orbit.radius()*(derivative*rate*radial+envelope*omega*angular);
        }
        return true;
    }
    public static final class State {
        private final SplineGraphTopology topology;private final double[] weights;private final int capacity,rings;private final double speed,dt,tickSpeed,tickSpin;private final boolean motionControlled;private final Orbit orbit;
        private final long[][] longs;private final int[][] ints;private final double[][] doubles;private final boolean[][] booleans;private final int freeCount,alive;
        private State(SplineGraphParticleFlow f){topology=f.topology;weights=f.weights.clone();capacity=f.capacity;rings=f.rings;speed=f.speed;dt=f.dt;tickSpeed=f.tickSpeed;tickSpin=f.tickSpin;motionControlled=f.motionControlled;orbit=f.orbit;freeCount=f.freeCount;alive=f.alive;
            longs=new long[][]{f.ids.clone(),f.visits.clone(),f.seeds.clone()};ints=new int[][]{f.edges.clone(),f.hops.clone(),f.free.clone(),f.hash.clone(),f.traces.clone(),f.traceEdges.clone()};
            doubles=new double[][]{f.previousCenters.clone(),f.currentCenters.clone(),f.currentLengths.clone(),f.previousLengths.clone(),f.fractions.clone(),f.births.clone(),f.retired.clone(),f.traceStarts.clone(),f.traceEnds.clone(),f.traceFrom.clone(),f.traceTo.clone(),f.ages.clone(),f.previousAges.clone(),f.travel.clone(),f.traceTravelFrom.clone(),f.traceTravelTo.clone(),f.previousRootSeeds.clone(),f.currentRootSeeds.clone(),f.spinBases.clone(),f.spinDeltas.clone()};
            booleans=new boolean[][]{f.available.clone(),f.previousAvailable.clone(),f.prepared.clone(),f.occupied.clone(),f.seen.clone()};
        }
        public long estimatedBytes(){long n=2048+weights.length*8L;for(var a:longs)n+=a.length*8L;for(var a:ints)n+=a.length*4L;for(var a:doubles)n+=a.length*8L;for(var a:booleans)n+=a.length;return n;}
    }
    public State checkpoint(){return new State(this);}
    public void restore(State s){if(!orbit.equals(s.orbit)||capacity!=s.capacity||rings!=s.rings||speed!=s.speed||!Arrays.equals(weights,s.weights)||!topology.root().equals(s.topology.root())||!topology.edges().equals(s.topology.edges()))throw new IllegalArgumentException("Incompatible graph particle checkpoint");
        long[][] l={ids,visits,seeds};int[][] i={edges,hops,free,hash,traces,traceEdges};double[][] d={previousCenters,currentCenters,currentLengths,previousLengths,fractions,births,retired,traceStarts,traceEnds,traceFrom,traceTo,ages,previousAges,travel,traceTravelFrom,traceTravelTo,previousRootSeeds,currentRootSeeds,spinBases,spinDeltas};boolean[][] b={available,previousAvailable,prepared,occupied,seen};
        for(int k=0;k<l.length;k++)System.arraycopy(s.longs[k],0,l[k],0,l[k].length);for(int k=0;k<i.length;k++)System.arraycopy(s.ints[k],0,i[k],0,i[k].length);
        for(int k=0;k<d.length;k++)System.arraycopy(s.doubles[k],0,d[k],0,d[k].length);for(int k=0;k<b.length;k++)System.arraycopy(s.booleans[k],0,b[k],0,b[k].length);
        freeCount=s.freeCount;alive=s.alive;dt=s.dt;tickSpeed=s.tickSpeed;tickSpin=s.tickSpin;motionControlled=s.motionControlled;renderAlpha=Double.NaN;
        for(int e=0;e<edgesCount();e++){metrics(e,previousCenters,previousDistances);metrics(e,currentCenters,currentDistances);}
    }
}

