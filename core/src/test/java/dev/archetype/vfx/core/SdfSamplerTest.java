package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import static org.junit.jupiter.api.Assertions.*;

class SdfSamplerTest {
    @Test void everySupportedOperatorProducesFiniteFieldsAndGradients() {
        var expressions=new ArrayList<>(SdfOperatorCapabilityTest.samplerExpressions());
        String sphere=ProceduralDynamicsTest.SPHERE;
        for(String op:new String[]{"UNION","SUBTRACT","INTERSECT","SMOOTH_SUBTRACT","SMOOTH_INTERSECT"})expressions.add("{\"op\":\""+op+"\","+(op.startsWith("SMOOTH")?"\"smoothness\":0.2,":"")+"\"left\":"+sphere+",\"right\":"+sphere+"}");
        for(String op:new String[]{"SPLINE_BEND","SPLINE_REPEAT"})expressions.add("{\"op\":\""+op+"\",\"axis\":[0,1,0],\"control_points\":[[0,-2,0],[1,-1,0],[-1,1,0],[0,2,0]],\"segments\":8,"+(op.equals("SPLINE_REPEAT")?"\"count\":4,":"")+"\"child\":"+sphere+"}");
        double[] gradient=new double[3];
        for(String expression:expressions){var s=ProceduralDynamicsTest.sdf(expression);for(double t:new double[]{0,.5,1}){s.setProgress(t);for(double x:new double[]{-2.3,-.37,.41,2.7})for(double y:new double[]{-1.7,.29,1.9})for(double z:new double[]{-.83,.13,1.27}){assertTrue(Double.isFinite(s.distance(x,y,z)),expression);s.gradientInto(x,y,z,1e-4,gradient);for(double g:gradient)assertTrue(Double.isFinite(g),expression);}}}
    }
    @Test void primitiveDistancesHaveCorrectSignsAndBezierSectionsAreFinite() {
        for(String fields:new String[]{
                "\"shape\":\"SPHERE\",\"radius\":1",
                "\"shape\":\"ROUNDED_BOX\",\"half_extents\":[1,1,1],\"corner_radius\":0.2",
                "\"shape\":\"CAPSULE\",\"radius\":0.5,\"half_height\":1",
                "\"shape\":\"CYLINDER\",\"radius\":1,\"half_height\":1",
                "\"shape\":\"CONE\",\"radius\":1,\"half_height\":1",
                "\"shape\":\"HEX_PRISM\",\"radius\":1,\"half_height\":1",
                "\"shape\":\"OCTAHEDRON\",\"radius\":1",
                "\"shape\":\"STAR_PRISM\",\"points\":5,\"outer_radius\":1,\"inner_radius\":0.5,\"half_height\":1"}) {
            var s=ProceduralDynamicsTest.sdf("{\"center\":[0,0,0],"+fields+"}");assertTrue(s.distance(0,0,0)<=0);assertTrue(s.distance(10,10,10)>0);for(double x:new double[]{0,.1,.5,1,2})assertTrue(Double.isFinite(s.distance(x,.17,.27)));
        }
        var torus=ProceduralDynamicsTest.sdf("{\"shape\":\"TORUS\",\"center\":[0,0,0],\"major_radius\":2,\"minor_radius\":0.5}");assertEquals(-.5,torus.distance(2,0,0),1e-12);
        String points="[[0,-1,0],[1,0,0],[-1,1,0],[0,2,0]]";
        for(String extra:new String[]{"",",\"cross_section_ratio\":0.5"}) {
            var s=ProceduralDynamicsTest.sdf("{\"shape\":\"BEZIER_TUBE\",\"center\":[0,0,0],\"control_points\":"+points+",\"radius\":0.2,\"segments\":8"+extra+"}");assertTrue(s.distance(0,-1,0)<=0);assertTrue(s.distance(10,0,0)>0);
        }
        var animated=ProceduralDynamicsTest.sdf("{\"shape\":\"SPHERE\",\"center\":[0,0,0],\"radius\":1,\"animation\":{\"radius\":{\"keys\":[{\"time\":0,\"value\":1},{\"time\":1,\"value\":2}]}}}");animated.setProgress(1);assertEquals(-2,animated.distance(0,0,0),1e-12);
    }
}
