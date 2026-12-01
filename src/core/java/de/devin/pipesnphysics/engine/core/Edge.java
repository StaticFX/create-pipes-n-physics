package de.devin.pipesnphysics.engine.core;

import java.util.List;

/** A run of pipe cells between two nodes, listed from node {@code a} to node {@code b}. */
public record Edge(int index, int a, int b, List<Cell> pipes) {
    public int length() { return pipes.size(); }

    public int other(int nodeIndex) {
        if (nodeIndex == a) return b;
        if (nodeIndex == b) return a;
        throw new IllegalArgumentException("Node " + nodeIndex + " is not an endpoint of edge " + index);
    }
}
