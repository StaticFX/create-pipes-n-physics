package de.devin.pipesnphysics.engine.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A pipe network's topology in core terms, with its adjacency precomputed. */
public final class Graph {
    private final List<Node> nodes;
    private final List<Edge> edges;
    private final List<List<Edge>> incident;
    private final List<Node> pumps = new ArrayList<>();
    private final Map<Cell, Node> byPos = new HashMap<>();

    public Graph(List<Node> nodes, List<Edge> edges) {
        this.nodes = List.copyOf(nodes);
        this.edges = List.copyOf(edges);
        List<List<Edge>> incident = new ArrayList<>(nodes.size());
        for (int i = 0; i < nodes.size(); i++) incident.add(new ArrayList<>());
        for (Edge edge : edges) {
            incident.get(edge.a()).add(edge);
            incident.get(edge.b()).add(edge);
        }
        List<List<Edge>> frozen = new ArrayList<>(incident.size());
        for (List<Edge> list : incident) frozen.add(Collections.unmodifiableList(list));
        this.incident = frozen;
        for (Node node : nodes) {
            if (node.isPump()) pumps.add(node);
            byPos.put(node.pos(), node);
        }
    }

    public List<Node> nodes() { return nodes; }
    public List<Edge> edges() { return edges; }
    public Node node(int index) { return nodes.get(index); }
    public Edge edge(int index) { return edges.get(index); }
    public List<Edge> edgesOf(int nodeIndex) { return incident.get(nodeIndex); }
    public List<Node> pumps() { return pumps; }
    public Node nodeAt(Cell pos) { return byPos.get(pos); }
}
