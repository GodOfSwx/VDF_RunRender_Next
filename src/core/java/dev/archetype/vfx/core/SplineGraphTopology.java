package dev.archetype.vfx.core;

import java.util.*;

/** Bounded rooted tree for independently rendered, moving spline connections. */
public final class SplineGraphTopology {
    public record Edge(String id,String from,String to) {
        public Edge { name(id);name(from);name(to);if(from.equals(to))throw new IllegalArgumentException("Self edge"); }
    }
    private final String root;
    private final List<Edge> edges;
    private final Set<String> nodes;
    public SplineGraphTopology(String root,List<Edge> edges) {
        name(root);this.root=root;
        if(edges.isEmpty()||edges.size()>31)throw new IllegalArgumentException("Tree requires 1..31 edges");
        var ids=new HashSet<String>();var incoming=new HashSet<String>();var all=new LinkedHashSet<String>();all.add(root);
        for(var e:edges) {
            Objects.requireNonNull(e);
            if(!ids.add(e.id())||!incoming.add(e.to())||root.equals(e.to()))throw new IllegalArgumentException("Duplicate edge, merge or incoming root");
            all.add(e.from());all.add(e.to());
        }
        var ordered=new ArrayList<Edge>();var reached=new LinkedHashSet<String>();reached.add(root);
        while(ordered.size()<edges.size()) {
            int before=ordered.size();
            for(var e:edges)if(reached.contains(e.from())&&!reached.contains(e.to())){ordered.add(e);reached.add(e.to());}
            if(before==ordered.size())throw new IllegalArgumentException("Disconnected or cyclic tree");
        }
        this.edges=List.copyOf(ordered);this.nodes=Collections.unmodifiableSet(all);
    }
    private static void name(String value){if(value==null||value.isBlank())throw new IllegalArgumentException("Nonblank graph identifier required");}
    public String root(){return root;}
    /** Parent edges precede child edges, independently of author input order. */
    public List<Edge> edges(){return edges;}
    public Set<String> nodes(){return nodes;}
}
