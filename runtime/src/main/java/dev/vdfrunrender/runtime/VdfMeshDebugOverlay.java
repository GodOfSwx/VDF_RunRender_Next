package dev.vdfrunrender.runtime;
public final class VdfMeshDebugOverlay {
    public static final int OFF=0,WIREFRAME=1;private static int mode;
    private VdfMeshDebugOverlay(){}public static int getGlobalMode(){return mode;}public static void setGlobalMode(int value){mode=value==WIREFRAME?WIREFRAME:OFF;}
}
