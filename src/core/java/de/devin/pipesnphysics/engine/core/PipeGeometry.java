package de.devin.pipesnphysics.engine.core;

/** Small geometric facts about runs. */
public final class PipeGeometry {
    private PipeGeometry() {}

    /** The face of {@code from} that {@code to} sits against, or null when they are not neighbours. */
    public static Face between(Cell from, Cell to) {
        return Face.fromDelta(to.x() - from.x(), to.y() - from.y(), to.z() - from.z());
    }

    /** The cell of {@code edge} next to the given end node — or the far node itself on a zero-cell run. */
    public static Cell adjacentCell(Graph graph, Edge edge, int nodeIndex) {
        if (edge.pipes().isEmpty()) return graph.node(edge.other(nodeIndex)).pos();
        return nodeIndex == edge.a()
                ? edge.pipes().get(0)
                : edge.pipes().get(edge.pipes().size() - 1);
    }
}
