package dev.archetype.vfx.core;

/** Each particle owns a persistent route and deterministic branch counter in its SoA pool. */
public final class BranchingSplineField {
    private SplineFlowSpec spec;
    private final String[] ids;
    private final SplineTubeField[] fields;
    private final int[] from,to;
    public BranchingSplineField(SplineFlowSpec spec,java.util.Map<String,Model.Path> paths) {
        var names=new java.util.LinkedHashSet<String>();names.add(spec.path());for(var b:spec.branches()){names.add(b.from());names.add(b.to());}
        ids=names.toArray(String[]::new);fields=new SplineTubeField[ids.length];from=new int[spec.branches().size()];to=new int[from.length];
        validate(spec,paths);
        for(int i=0;i<ids.length;i++)fields[i]=new SplineTubeField(spec,paths.get(ids[i]));
        for(int i=0;i<from.length;i++){from[i]=index(spec.branches().get(i).from());to[i]=index(spec.branches().get(i).to());}this.spec=spec;
    }
    public static void validate(SplineFlowSpec spec,java.util.Map<String,Model.Path> paths) {
        if(!paths.containsKey(spec.path()))throw error("Missing root path");
        var root=paths.get(spec.path());double rootLength=0;var rootPrevious=root.evaluate(0);for(int j=1;j<=spec.samples();j++){var p=root.evaluate(j/(double)spec.samples());rootLength+=p.subtract(rootPrevious).length();rootPrevious=p;}if(rootLength<1e-5)throw error("Root path must have positive length");
        var pairs=new java.util.HashSet<String>();var reachable=new java.util.HashSet<String>();reachable.add(spec.path());
        for(var branch:spec.branches()) {
            var a=paths.get(branch.from());var b=paths.get(branch.to());if(a==null||b==null)throw error("Missing branch path");
            if(!pairs.add(branch.from()+"\u0000"+branch.to()))throw error("Duplicate directed branch");
            if(a.space()!=b.space()||a.evaluate(1).subtract(b.evaluate(0)).length()>1e-5)throw error("Connected paths must share space and endpoint");
            double length=0;var old=b.evaluate(0);for(int j=1;j<=spec.samples();j++){var p=b.evaluate(j/(double)spec.samples());length+=p.subtract(old).length();old=p;}if(length<1e-5)throw error("Branch paths must have positive length");
        }
        for(int pass=0;pass<=spec.branches().size();pass++)for(var b:spec.branches())if(reachable.contains(b.from()))reachable.add(b.to());
        for(var b:spec.branches())if(!reachable.contains(b.from()))throw error("Branch unreachable from root: "+b.from());
    }
    private static CoreException error(String s){return new CoreException("CORE_SPLINE_GRAPH","flow_field.branches",s);}
    private int index(String id){for(int i=0;i<ids.length;i++)if(ids[i].equals(id))return i;throw error("Unknown route");}
    public void reconfigure(SplineFlowSpec next,java.util.Map<String,Model.Path> paths){if(!next.path().equals(spec.path())||!next.branches().stream().map(b->b.from()+"\u0000"+b.to()).toList().equals(spec.branches().stream().map(b->b.from()+"\u0000"+b.to()).toList()))throw error("Graph topology cannot change live");validate(next,paths);for(int i=0;i<fields.length;i++)fields[i].reconfigure(next,paths.get(ids[i]));spec=next;}
    public void setTransform(double x,double y,double z,double a,double b,double c,double d,double e,double f,double g,double h,double i){for(var field:fields)field.setTransform(x,y,z,a,b,c,d,e,f,g,h,i);}
    public String routeId(GpuParticleBuffer pool,int i){return ids[Math.max(0,pool.flowRoute[i])];}
    public void accelerationInto(GpuParticleBuffer pool,int particle,double[] out) {
        int route=pool.flowRoute[particle];if(route<0){route=0;pool.flowRoute[particle]=0;}
        if(route>=fields.length)throw error("Invalid checkpoint route index");
        for(int hop=0;hop<8;hop++) {
            fields[route].accelerationInto(pool.posX[particle],pool.posY[particle],pool.posZ[particle],out);
            if(fields[route].closestProgress()<1-1e-9||fields[route].closestDistanceSquared()>=spec.radius()*spec.radius())return;
            double total=0;for(int i=0;i<from.length;i++)if(from[i]==route)total+=spec.branches().get(i).weight();if(total==0)return;
            long seed=pool.seed[particle]+0x9E3779B97F4A7C15L*(++pool.flowBranchCount[particle]);seed=(seed^(seed>>>30))*0xBF58476D1CE4E5B9L;seed=(seed^(seed>>>27))*0x94D049BB133111EBL;seed^=seed>>>31;
            double pick=(seed>>>11)*0x1.0p-53*total;int selected=-1;for(int i=0;i<from.length;i++)if(from[i]==route){pick-=spec.branches().get(i).weight();selected=to[i];if(pick<0)break;}
            route=selected;pool.flowRoute[particle]=route;
        }
    }
}
