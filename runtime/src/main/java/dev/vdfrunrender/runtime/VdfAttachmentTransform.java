package dev.vdfrunrender.runtime;
public record VdfAttachmentTransform(double right,double up,double forward){public static final VdfAttachmentTransform IDENTITY=new VdfAttachmentTransform(0,0,0);}
