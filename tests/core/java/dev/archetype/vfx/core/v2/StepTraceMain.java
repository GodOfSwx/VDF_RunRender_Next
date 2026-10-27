package dev.archetype.vfx.core.v2;
public class StepTraceMain {
  public static void main(String[] a) throws Exception {
    for (double sc : new double[]{0.0, 50.0, 5e3, 5e4, 5e5}) {
      var mesh = new dev.archetype.vfx.core.v2.topology.HalfEdgeMesh(64,64);
      mesh.buildGrid(2, 3, 0.2, 2.0, 1.0, dev.archetype.vfx.core.ClothSpec.PinningMode.TOP_EDGE);
      var cloth = new dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth(mesh);
      cloth.iterations = 64; cloth.damping = 0; cloth.drag = 0; cloth.lift = 0;
      cloth.gravX = 0; cloth.gravY = 0; cloth.gravZ = 0;
      cloth.stretchCompliance = 0; cloth.shearCompliance = sc; cloth.bendCompliance = 0; cloth.tearStrain = 0;
      for (int x = 0; x < 2; x++) { int v = 4 + x; mesh.posX[v] += 0.2; mesh.velX[v] = 0; }
      cloth.step(1.0/60.0);
      double r = StrictMath.abs(mesh.posX[2]+0.1)+StrictMath.abs(mesh.posX[3]-0.1)+StrictMath.abs(mesh.posX[4]+0.1)+StrictMath.abs(mesh.posX[5]-0.1);
      System.out.println("shear=" + sc + " residual=" + r);
    }
  }
}
