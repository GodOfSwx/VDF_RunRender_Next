package dev.archetype.vfx.core;
public record SplineBranch(String from,String to,double weight) {
    public SplineBranch {if(from==null||from.isBlank()||to==null||to.isBlank()||!Double.isFinite(weight)||weight<=0||weight>1000)throw new CoreException("CORE_SPLINE_GRAPH","branch","Path IDs and weight (0,1000] required");}
}
