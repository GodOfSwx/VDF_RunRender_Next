package dev.archetype.vfx.core;
import com.google.gson.JsonElement;

/** Symmetric positive-definite material stiffness, with all cross-axis terms. */
public record StiffnessTensor(double xx,double xy,double xz,double yy,double yz,double zz) {
    public StiffnessTensor {
        double scale=Math.max(xx,Math.max(yy,zz));
        if(!Double.isFinite(xx+xy+xz+yy+yz+zz)||scale>1e9||xx<1e-8||yy<1e-8||zz<1e-8)
            throw new CoreException("CORE_TENSOR","stiffness","Finite bounded positive stiffness required");
        double a=xx/scale,b=xy/scale,c=xz/scale,d=yy/scale,e=yz/scale,f=zz/scale;
        if(a*d-b*b<=1e-15||a*(d*f-e*e)-b*(b*f-c*e)+c*(b*e-c*d)<=1e-18)
            throw new CoreException("CORE_TENSOR","stiffness","Tensor must be symmetric positive definite");
    }
    public void inverseInto(double[] out) {
        double determinant=xx*(yy*zz-yz*yz)-xy*(xy*zz-xz*yz)+xz*(xy*yz-xz*yy);
        out[0]=(yy*zz-yz*yz)/determinant;out[1]=out[3]=(xz*yz-xy*zz)/determinant;out[2]=out[6]=(xy*yz-xz*yy)/determinant;
        out[4]=(xx*zz-xz*xz)/determinant;out[5]=out[7]=(xy*xz-xx*yz)/determinant;out[8]=(xx*yy-xy*xy)/determinant;
    }
    public static StiffnessTensor parse(JsonElement value) {
        if(!value.isJsonArray())throw new CoreException("CORE_TENSOR","stiffness","Use a 3x3 matrix or three diagonal values");
        var a=value.getAsJsonArray();
        if(a.size()==3&&!a.get(0).isJsonArray())return new StiffnessTensor(a.get(0).getAsDouble(),0,0,a.get(1).getAsDouble(),0,a.get(2).getAsDouble());
        if(a.size()!=3)throw new CoreException("CORE_TENSOR","stiffness","Expected 3x3 matrix");
        double[] m=new double[9];for(int r=0;r<3;r++){var row=a.get(r).getAsJsonArray();if(row.size()!=3)throw new CoreException("CORE_TENSOR","stiffness","Expected 3x3 matrix");for(int c=0;c<3;c++)m[r*3+c]=row.get(c).getAsDouble();}
        if(Math.abs(m[1]-m[3])>1e-10||Math.abs(m[2]-m[6])>1e-10||Math.abs(m[5]-m[7])>1e-10)throw new CoreException("CORE_TENSOR","stiffness","Symmetric tensor required");
        return new StiffnessTensor(m[0],m[1],m[2],m[4],m[5],m[8]);
    }
}
