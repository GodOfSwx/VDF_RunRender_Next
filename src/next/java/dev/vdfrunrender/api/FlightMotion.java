package dev.vdfrunrender.api;

/** Immutable authoring choices. RunRender prepares the path once; Core owns playback. */
public sealed interface FlightMotion {
    record Straight() implements FlightMotion {}
    record Arc(double height) implements FlightMotion {public Arc{amount(height,"height");}}
    record Helix(double radius,int turns) implements FlightMotion {public Helix{amount(radius,"radius");cycles(turns);}}
    record Spiral(double radius,int turns) implements FlightMotion {public Spiral{amount(radius,"radius");cycles(turns);}}
    record Zigzag(double amplitude,int bends,boolean smooth) implements FlightMotion {public Zigzag{amount(amplitude,"amplitude");if(bends<1||bends>32)throw new IllegalArgumentException("Zigzag bends must be 1..32");}}
    static FlightMotion straight(){return new Straight();}
    static FlightMotion arc(double height){return new Arc(height);}
    static FlightMotion helix(double radius,int turns){return new Helix(radius,turns);}
    static FlightMotion spiral(double radius,int turns){return new Spiral(radius,turns);}
    static FlightMotion zigzag(double amplitude,int bends){return new Zigzag(amplitude,bends,false);}
    static FlightMotion smoothZigzag(double amplitude,int bends){return new Zigzag(amplitude,bends,true);}
    private static void amount(double value,String name){if(!Double.isFinite(value)||value<0||value>64)throw new IllegalArgumentException(name+" must be finite and within 0..64 blocks");}
    private static void cycles(int value){if(value==0||Math.abs((long)value)>16)throw new IllegalArgumentException("Turns must be a nonzero integer within -16..16");}
}
