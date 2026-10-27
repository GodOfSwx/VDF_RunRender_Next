package dev.archetype.vfx.core;

/** Stateless waves and seeded coherent gradient noise, shared by folding and runtime evaluation. */
public final class ProceduralMath {
    public enum Function {
        TRIANGLE(2), SAWTOOTH(2), SQUARE(3), DAMPED_BOUNCE(3), NOISE1D(2), NOISE2D(3);
        public final int arity;
        Function(int arity){this.arity=arity;}
    }
    private static final Function[] FUNCTIONS=Function.values();
    private ProceduralMath() { }
    public static Function function(int ordinal){return FUNCTIONS[ordinal];}
    public static double evaluate(Function f,double a,double b,double c) {
        if(!Double.isFinite(a)||!Double.isFinite(b)||!Double.isFinite(c))throw invalid("Arguments must be finite");
        if(f==Function.NOISE1D){return noise1d(a,seed(b));}
        if(f==Function.NOISE2D){return noise2d(a,b,seed(c));}
        if(f==Function.DAMPED_BOUNCE){if(b<0||c<0)throw invalid("Frequency and decay must be nonnegative");return Math.abs(Math.sin(2*Math.PI*b*Math.max(0,a)))*Math.exp(-c*Math.max(0,a));}
        if(b<=0)throw invalid("Period must be positive");
        double cycle=a/b;
        if(!Double.isFinite(cycle)||Math.abs(cycle)>0x1.0p52)throw invalid("Wave phase is outside the precise range");
        double phase=cycle-Math.floor(cycle);
        return switch(f) {
            case TRIANGLE -> 1-Math.abs(2*phase-1);
            case SAWTOOTH -> phase;
            case SQUARE -> {if(c<0||c>1)throw invalid("Duty must be in [0,1]");yield phase<c?1:0;}
            default -> throw new IllegalArgumentException("Unexpected function");
        };
    }
    private static long seed(double s){if(s!=Math.rint(s)||s<0||s>0xffffffffL)throw invalid("Seed must be a uint32 integer");return (long)s;}
    private static void coordinate(double x){if(!Double.isFinite(x)||Math.abs(x)>0x1.0p40)throw invalid("Noise coordinate is outside the supported range");}
    public static double noise1d(double x,long seed) {
        coordinate(x);long i=(long)Math.floor(x);double t=x-i,u=fade(t);
        double a=((hash(i,0,seed)&1)==0?t:-t),b=((hash(i+1,0,seed)&1)==0?t-1:1-t);
        return 2*(a+(b-a)*u);
    }
    public static double noise2d(double x,double y,long seed) {
        coordinate(x);coordinate(y);long i=(long)Math.floor(x),j=(long)Math.floor(y);double a=x-i,b=y-j,u=fade(a),v=fade(b);
        double p=gradient(hash(i,j,seed),a,b),q=gradient(hash(i+1,j,seed),a-1,b);
        double r=gradient(hash(i,j+1,seed),a,b-1),s=gradient(hash(i+1,j+1,seed),a-1,b-1);
        return Math.clamp(Math.sqrt(2)*(p+(q-p)*u+(r+(s-r)*u-p-(q-p)*u)*v),-1,1);
    }
    private static double gradient(long h,double x,double y){return switch((int)(h&3)){case 0->x;case 1->-x;case 2->y;default->-y;};}
    private static double fade(double t){return t*t*t*(t*(t*6-15)+10);}
    private static long hash(long x,long y,long seed){long h=x*0x9e3779b97f4a7c15L^y*0xd1b54a32d192ed03L^seed;h=(h^(h>>>30))*0xbf58476d1ce4e5b9L;h=(h^(h>>>27))*0x94d049bb133111ebL;return h^(h>>>31);}
    private static CoreException invalid(String message){return new CoreException("CORE_EXPR_PROCEDURAL","expression",message);}
}
