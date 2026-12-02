package de.devin.pipesnphysics.engine.flow;

import de.devin.pipesnphysics.engine.Solution;
import de.devin.pipesnphysics.engine.core.Parcel;

import java.util.ArrayList;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the solve decided, in the terms the executor reads: the flow of each fluid pass, the head
 * fields the settle aims at, and which runs are backed up or crest-broken. {@code actualFlow} and
 * {@code settleNotes} are OUTPUT arrays the executor fills in place, shared with whoever reports them.
 */
public record Plan(List<Pass> passes, boolean[] backedUp, boolean[] crestBroken,
                   Set<Integer> gasHeadNodes, Map<Integer, Double> nodeHeads,
                   Map<Integer, Double> nodeCeilings, Map<Integer, Parcel> restFluids,
                   int[] actualFlow, SettleNote[] settleNotes) {
    /** One fluid pass's solved flow, signed per edge index (positive = a→b), in mB/t. */
    public record Pass(Parcel fluid, double[] edgeFlow) {}

    /** The slice of a solve the executor reads. */
    public static Plan of(Solution solution, int edgeCount) {
        List<Pass> passes = new ArrayList<>(solution.passes().size());
        for (Solution.FlowPass pass : solution.passes()) passes.add(new Pass(pass.fluid(), pass.edgeFlow()));
        boolean[] backedUp = new boolean[edgeCount];
        boolean[] crestBroken = new boolean[edgeCount];
        for (int e = 0; e < edgeCount; e++) {
            backedUp[e] = solution.isBackedUp(e);
            crestBroken[e] = solution.isCrestBroken(e);
        }
        return new Plan(passes, backedUp, crestBroken, solution.gasHeadNodes(), solution.nodeHeads(),
                solution.nodeCeilings(), solution.restFluids(), solution.actualFlow(), solution.settleNotes());
    }

    /** Whether a run is held packed by pressure: dead-headed, out of lift, or pressed into a full sink. */
    public boolean isBackedUp(int edgeIndex) {
        return backedUp[edgeIndex];
    }

    /** Whether the solver broke this run's column at its crest (a broken siphon). */
    public boolean isCrestBroken(int edgeIndex) {
        return crestBroken[edgeIndex];
    }
}
