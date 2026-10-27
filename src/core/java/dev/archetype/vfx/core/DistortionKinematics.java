package dev.archetype.vfx.core;

/** Shared renderer/gameplay velocity convention for solver-backed distortion components. */
public final class DistortionKinematics {
    private DistortionKinematics() {}
    public static void velocityInto(Model.Component component, Model.Path path, double progress, double age,
            double forwardX, double forwardY, double forwardZ, double lifetime, double[] basis, double[] scratch, double[] out) {
        out[0]=out[1]=out[2]=0;
        if (path != null) {
            path.derivativeInto(progress, scratch);
            double speed=lifetime>0 ? Math.hypot(Math.hypot(scratch[0],scratch[1]),scratch[2])/lifetime : 0;
            out[0]=forwardX*speed; out[1]=forwardY*speed; out[2]=forwardZ*speed;
        } else if (component.emission().motion()!=null) {
            var v=component.emission().motion().velocity(); var a=component.emission().motion().acceleration();
            double x=v.x()+a.x()*age,y=v.y()+a.y()*age,z=v.z()+a.z()*age;
            out[0]=basis[0]*x+basis[3]*y+basis[6]*z;
            out[1]=basis[1]*x+basis[4]*y+basis[7]*z;
            out[2]=basis[2]*x+basis[5]*y+basis[8]*z;
        }
    }
}
