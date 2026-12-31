package de.devin.pipesnphysics.engine.probe;

import de.devin.pipesnphysics.engine.FlowTrace;
import de.devin.pipesnphysics.engine.Solution;
import de.devin.pipesnphysics.engine.flow.SettleNote;
import de.devin.pipesnphysics.engine.graph.Edge;
import de.devin.pipesnphysics.engine.graph.Graph;
import de.devin.pipesnphysics.engine.graph.GraphCache;
import de.devin.pipesnphysics.engine.graph.Node;
import de.devin.pipesnphysics.engine.motion.MotionHead;
import de.devin.pipesnphysics.engine.net.PipeExpert;
import de.devin.pipesnphysics.engine.store.PipeStore;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** Gathers the goggle expert section: the same solve facts {@code /pipegraph} prints, for one cell. */
final class PipeExpertProbe {
    private PipeExpertProbe() {}

    static PipeExpert edgeCell(ServerLevel level, Graph graph, Solution solution, Edge edge, int cell, BlockPos pos) {
        float headA = head(solution, edge.a());
        float headB = head(solution, edge.b());
        float frac = (cell + 1f) / (edge.length() + 1);
        float head = headA + (headB - headA) * frac;
        Solution.Reason reason = solution.edgeReasons().get(edge.index());
        SettleNote settle = solution.settleNotes()[edge.index()];
        return new PipeExpert(solution.edgeFlows().get(edge.index()).mbPerTick(), head,
                (float) MotionHead.effectiveY(level, pos), headA, headB, cell, edge.length(),
                PipeStore.capacityMb(), graph.nodes().size(), graph.edges().size(),
                reason == null ? -1 : (byte) reason.ordinal(), settle == null ? -1 : (byte) settle.ordinal(),
                solveAge(level, graph), recent(level, graph, edge));
    }

    static PipeExpert node(ServerLevel level, Graph graph, Solution solution, Node node, BlockPos pos) {
        int solved = 0;
        for (Edge edge : graph.edgesOf(node.index())) {
            solved = Math.max(solved, solution.edgeFlows().get(edge.index()).mbPerTick());
        }
        float head = head(solution, node.index());
        return new PipeExpert(solved, head, (float) MotionHead.effectiveY(level, pos), Float.NaN, Float.NaN,
                -1, 0, PipeStore.capacityMb(), graph.nodes().size(), graph.edges().size(),
                (byte) -1, (byte) -1, solveAge(level, graph), new int[0]);
    }

    private static float head(Solution solution, int node) {
        Double head = solution.nodeHeads().get(node);
        return head == null ? Float.NaN : head.floatValue();
    }

    private static int solveAge(ServerLevel level, Graph graph) {
        return (int) Math.min(Integer.MAX_VALUE, GraphCache.ticksSinceSolve(graph, level.getGameTime()));
    }

    private static int[] recent(ServerLevel level, Graph graph, Edge edge) {
        return FlowTrace.recent(level, graph, edge).stream().mapToInt(FlowTrace.Sample::mb).toArray();
    }
}
