package dev.archetype.vfx.core;

/** Local XYZ control points; row stride is bounded by the existing 24-point schema. */
public final class SplineControlPoints {
    public static final int MAX_POINTS=24, STRIDE=MAX_POINTS*3;
    private SplineControlPoints() {}
    public static int evaluate(Model.GeometrySpec geometry,double[] parameters,double[] time,double[] stack,double[] out,int offset) {
        if(!(geometry instanceof Model.SplineMeshGeometry spline) || !spline.hasDynamicControlPoints())return 0;
        int count=spline.controlPointPrograms().size();
        VdfLoader.require(offset>=0 && out.length>=offset+count*3,"CORE_BUFFER_SIZE","splineControlPoints","Insufficient spline control buffer");
        for(int i=0;i<count;i++) {
            var p=spline.controlPointPrograms().get(i);int o=offset+i*3;
            out[o]=ExpressionEvaluator.evaluate(p.x(),parameters,time,stack);
            out[o+1]=ExpressionEvaluator.evaluate(p.y(),parameters,time,stack);
            out[o+2]=ExpressionEvaluator.evaluate(p.z(),parameters,time,stack);
        }
        validate(out,offset,count);return count;
    }
    public static void validate(double[] points,int offset,int count) {
        VdfLoader.require(count>=2 && count<=MAX_POINTS && offset>=0 && points.length>=offset+count*3,
                "CORE_SPLINE_MESH","control_points","Invalid control point buffer");
        for(int i=0;i<count;i++) {
            int o=offset+i*3;
            for(int a=0;a<3;a++)VdfLoader.require(Double.isFinite(points[o+a])&&Math.abs(points[o+a])<=100,
                    "CORE_SPLINE_MESH","control_points","Control points must be finite within [-100,100]");
            if(i>0)VdfLoader.require(Math.hypot(Math.hypot(points[o]-points[o-3],points[o+1]-points[o-2]),points[o+2]-points[o-1])>=1e-5,
                    "CORE_SPLINE_MESH","control_points","Adjacent control points must differ");
        }
    }
}
