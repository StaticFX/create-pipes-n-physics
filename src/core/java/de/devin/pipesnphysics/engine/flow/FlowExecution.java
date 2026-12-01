package de.devin.pipesnphysics.engine.flow;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Executes one solved tick as CONSERVED plug flow through the pipes' own stored volume.
 *
 * The tick runs four phases over a {@link FlowNetwork} — the network resolved fresh through its
 * {@link FlowSite}, every endpoint a {@link Reservoir} carrying the per-tick give/take budgets and
 * lip caps. First one {@link BrigadePass} per solved fluid pass: every flowing edge becomes a
 * {@code FlowingRun} that advances its contents downstream by at most the solved rate,
 * consumers-first so a chain moves one step everywhere in the same tick; sources drain into the
 * pipes, sinks fill only from fluid that actually exits them. The plug gates require the run's
 * {@linkplain FlowNetwork#flowDepthMb flow depth}, not a full cell, so a trickle streams shallow
 * while pressure or back-up still packs full-bore. Then one {@link SettlePass} over everything that
 * did not flow — each idle edge is a {@code SettlingRun} moving toward its hydrostatic resting
 * profile. Then pumps are stamped and every changed cell flushes.
 *
 * Every move is integer mB and strictly paired (cell↔cell, or vessel↔cell via SIMULATE-then-EXECUTE),
 * so fluid is neither minted nor lost — EXCEPT where two different fluids are driven together, which
 * the network only RECORDS ({@link Outcome#collisions}); the game reacts to them after the flush.
 */
public final class FlowExecution {
    /**
     * What one execution did: the strongest per-edge boundary movement (also written into
     * {@link Plan#actualFlow} in place), whether anything moved at all, whether idle contents are
     * still settling (so the network must stay awake), and the collisions for the game to react to.
     */
    public record Outcome(int[] edgeMovedMb, boolean movedAny, boolean settling,
                          List<FlowNetwork.Collision> collisions) {}

    private FlowExecution() {}

    public static Outcome run(FlowNetwork network, Plan plan) {
        FlowLedger ledger = new FlowLedger(plan.actualFlow(), plan.settleNotes());
        Set<Integer> flowed = new HashSet<>();
        try {
            for (Plan.Pass pass : plan.passes()) {
                BrigadePass brigade = new BrigadePass(network, ledger, pass);
                flowed.addAll(brigade.flowingEdges());
                brigade.execute();
            }
            new SettlePass(network, ledger, plan).execute(flowed);
            // A pump owns no cell, so a delivery straight across a zero-cell edge would leave the
            // client no stamp to draw a pour from; give the pump one for what it actually moved.
            network.stampPumps(ledger);
        } finally {
            // Cell contents change the moment a move executes; the flush only syncs and saves them.
            // So if anything above throws, the moves already made must still reach disk and the
            // client, or a reload would roll back pipe cells whose vessel side was kept.
            network.flush();
        }
        return new Outcome(ledger.edgeMovedMb(), ledger.movedAny(), ledger.settling(), network.collisions());
    }
}
