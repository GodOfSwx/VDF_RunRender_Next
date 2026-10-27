package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.BallisticPunctureCutter;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RadialTearBoundsTest {
    private static double[] point(double x, double y, int permutation, double translation) {
        return switch (permutation) {
            case 0 -> new double[]{translation+x, translation+y, translation};
            case 1 -> new double[]{translation, translation+y, translation-x};
            default -> new double[]{translation-x, translation, translation+y};
        };
    }

    private static HalfEdgeMesh face(double x, int permutation, double translation) {
        var mesh=new HalfEdgeMesh(32,32);
        for (double[] xy : new double[][]{{x,-.06},{x+.06,.02},{x+.04,-.02}}) {
            double[] p=point(xy[0],xy[1],permutation,translation);
            mesh.addVertex(p[0],p[1],p[2],0,0,1,false);
        }
        mesh.addTriangle(0,1,2);
        mesh.linkTwins();
        return mesh;
    }

    private static BallisticPunctureCutter cutter(int permutation, double translation) {
        double[] d=switch(permutation) {
            case 0 -> new double[]{0,0,1};
            case 1 -> new double[]{1,0,0};
            default -> new double[]{0,1,0};
        };
        var cutter=new BallisticPunctureCutter(translation,translation,translation,
                d[0],d[1],d[2],.05,1);
        cutter.numRadialTears=1;
        cutter.impulse=0;
        return cutter;
    }

    @Test void radialTearDoesNotCutBehindTheImpactOrBeyondItsAuthoredRadius() {
        for(int permutation=0;permutation<3;permutation++) for(double translation:new double[]{0,1e6}) {
            for(double x:new double[]{.10,-1.15}) {
                var mesh=face(x,permutation,translation);
                assertEquals(0,cutter(permutation,translation).puncture(mesh),
                        "A radial ray must not cut the opposite ray or extend past tearRadius");
                assertEquals(3,mesh.vertexCount);
                assertTrue(mesh.faceActive[0]);
            }
        }
    }

    @Test void radialTearStillCutsWithinItsSegmentAndPreservesMaterial() {
        for(int permutation=0;permutation<3;permutation++) for(double translation:new double[]{0,1e6}) {
            var mesh=face(-.5,permutation,translation);
            double mass=mesh.computeTotalMass(),area=mesh.computeFaceRestArea(0);
            assertEquals(1,cutter(permutation,translation).puncture(mesh));
            double childArea=0;
            for(int f=0;f<mesh.faceCount;f++) if(mesh.faceActive[f]) childArea+=mesh.computeFaceRestArea(f);
            assertEquals(area,childArea,area*1e-10);
            assertEquals(mass,mesh.computeTotalMass(),mass*1e-10);
        }
    }
}
