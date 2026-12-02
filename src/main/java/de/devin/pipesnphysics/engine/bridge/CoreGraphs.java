package de.devin.pipesnphysics.engine.bridge;

import de.devin.pipesnphysics.engine.core.Cell;
import de.devin.pipesnphysics.engine.core.Face;
import de.devin.pipesnphysics.engine.graph.Edge;
import de.devin.pipesnphysics.engine.graph.Graph;
import de.devin.pipesnphysics.engine.graph.Node;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Projects the game's network graph onto the core's own terms. A graph is immutable once built and
 * the cache hands the same instance to every tick until it is rebuilt, so each projection is made
 * once and remembered beside it (weakly, so it dies with the graph).
 */
public final class CoreGraphs {
    private static final Map<Graph, de.devin.pipesnphysics.engine.core.Graph> PROJECTED =
            Collections.synchronizedMap(new WeakHashMap<>());

    private CoreGraphs() {}

    public static de.devin.pipesnphysics.engine.core.Graph of(Graph graph) {
        return PROJECTED.computeIfAbsent(graph, CoreGraphs::project);
    }

    private static de.devin.pipesnphysics.engine.core.Graph project(Graph graph) {
        List<de.devin.pipesnphysics.engine.core.Node> nodes = new ArrayList<>(graph.nodes().size());
        for (Node node : graph.nodes()) {
            nodes.add(new de.devin.pipesnphysics.engine.core.Node(node.index(), cell(node.pos()),
                    de.devin.pipesnphysics.engine.core.Node.Kind.valueOf(node.kind().name()), node.worldY(),
                    face(node.pumpFacing()), face(node.openFace()), face(node.accessFace()),
                    face(node.gateFlow())));
        }
        List<de.devin.pipesnphysics.engine.core.Edge> edges = new ArrayList<>(graph.edges().size());
        for (Edge edge : graph.edges()) {
            List<Cell> cells = new ArrayList<>(edge.pipes().size());
            for (BlockPos pos : edge.pipes()) cells.add(cell(pos));
            edges.add(new de.devin.pipesnphysics.engine.core.Edge(edge.index(), edge.a(), edge.b(),
                    Collections.unmodifiableList(cells)));
        }
        return new de.devin.pipesnphysics.engine.core.Graph(nodes, edges);
    }

    public static Cell cell(BlockPos pos) {
        return new Cell(pos.getX(), pos.getY(), pos.getZ());
    }

    public static BlockPos pos(Cell cell) {
        return new BlockPos(cell.x(), cell.y(), cell.z());
    }

    /** Face and Direction share their ordinal order (down, up, north, south, west, east). */
    public static Face face(Direction direction) {
        return direction == null ? null : Face.values()[direction.ordinal()];
    }

    public static Direction direction(Face face) {
        return face == null ? null : Direction.values()[face.ordinal()];
    }
}
