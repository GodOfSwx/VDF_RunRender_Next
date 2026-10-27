package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;

/** Reused only while profiling. Counts actual submissions, including both flipbook cells and wire edges. */
final class CountingVertexConsumer implements VertexConsumer {
    private VertexConsumer delegate;
    private long vertices;
    VertexConsumer bind(VertexConsumer target){delegate=target;return this;}
    long vertices(){return vertices;}
    void reset(){vertices=0;delegate=null;}
    void release(){delegate=null;}
    public VertexConsumer addVertex(float x,float y,float z){delegate.addVertex(x,y,z);vertices++;return this;}
    public VertexConsumer setColor(int r,int g,int b,int a){delegate.setColor(r,g,b,a);return this;}
    public VertexConsumer setColor(float r,float g,float b,float a){delegate.setColor(r,g,b,a);return this;}
    public VertexConsumer setUv(float u,float v){delegate.setUv(u,v);return this;}
    public VertexConsumer setUv1(int u,int v){delegate.setUv1(u,v);return this;}
    public VertexConsumer setUv2(int u,int v){delegate.setUv2(u,v);return this;}
    public VertexConsumer setNormal(float x,float y,float z){delegate.setNormal(x,y,z);return this;}
}
