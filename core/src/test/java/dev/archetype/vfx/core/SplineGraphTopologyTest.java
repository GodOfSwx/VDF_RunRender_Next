package dev.archetype.vfx.core;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class SplineGraphTopologyTest {
    private static SplineGraphTopology.Edge edge(String id,String a,String b){return new SplineGraphTopology.Edge(id,a,b);}
    @Test void ordersAndCopiesTree(){
        var source=new ArrayList<>(List.of(edge("leaf","j","a"),edge("trunk","root","j"),edge("other","j","b")));
        var t=new SplineGraphTopology("root",source);source.clear();
        assertEquals("trunk",t.edges().getFirst().id());assertEquals(4,t.nodes().size());
        assertThrows(UnsupportedOperationException.class,()->t.nodes().clear());assertThrows(UnsupportedOperationException.class,()->t.edges().clear());
    }
    @Test void rejectsCyclesDisconnectedMergesDuplicates(){
        for(var edges:List.of(List.of(edge("a","r","j"),edge("b","x","y")),List.of(edge("a","r","j"),edge("b","j","r")),
                List.of(edge("a","r","j"),edge("b","r","j")),List.of(edge("a","r","j"),edge("a","j","k"))))
            assertThrows(IllegalArgumentException.class,()->new SplineGraphTopology("r",edges));
        assertThrows(IllegalArgumentException.class,()->edge("a","r","r"));assertThrows(IllegalArgumentException.class,()->edge(" ","r","j"));
    }
    @Test void boundsTreeSize(){
        assertThrows(IllegalArgumentException.class,()->new SplineGraphTopology("r",List.of()));
        var edges=new ArrayList<SplineGraphTopology.Edge>();for(int k=0;k<31;k++)edges.add(edge("e"+k,"r","n"+k));
        assertEquals(32,new SplineGraphTopology("r",edges).nodes().size());edges.add(edge("extra","r","last"));
        assertThrows(IllegalArgumentException.class,()->new SplineGraphTopology("r",edges));
    }
}
