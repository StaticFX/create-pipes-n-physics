package de.devin.pipesnphysics.engine.flow;

import de.devin.pipesnphysics.engine.core.Cell;
import de.devin.pipesnphysics.engine.core.CoreLog;
import de.devin.pipesnphysics.engine.core.CellStore;
import de.devin.pipesnphysics.engine.core.Edge;
import de.devin.pipesnphysics.engine.core.Parcel;
import de.devin.pipesnphysics.engine.core.PipeGeometry;

import java.util.List;
import java.util.Set;

/**
 * One edge carrying solved flow in one fluid pass: the cells oriented upstream→downstream, the
 * solved rate, and the per-tick EXIT budget (how much may still leave its downstream
 * end — consumers past a junction pull against it before this run itself ticks).
 *
 * {@link #tick()} is the whole brigade for this run, in the order that makes a chain move one
 * step everywhere in the same tick: deliver at the downstream end (or top up the junction slot),
 * shift every internal boundary forward by at most the solved rate, then take intake at the
 * upstream end. Movement is PLUG FLOW at the run's {@linkplain FlowNetwork#flowDepthMb flow
 * depth}: fluid entering a dry cell parks until the feeding cell carries the depth, so the
 * visible front is a coherent column — never a smear — and a sink only receives once the column
 * has actually arrived (a tail cell at depth). A fast run's depth is a full cell (the old FULL
 * gates); a trickle runs as a shallow stream that still primes cell by cell.
 */
final class FlowingRun {
    private final BrigadePass pass;
    private final FlowNetwork network;
    final Edge edge;
    private final Parcel fluid;
    /** The solved rate: the most any single boundary of this run moves this tick, in mB. */
    private final int solvedRateMb;
    /** The plug depth this run flows at — what every gate below requires instead of a full cell. */
    private final int flowDepthMb;
    private final boolean[] climbing;
    private final boolean flowsAToB;
    /** Cells upstream→downstream; empty when the endpoints touch directly (or cells hold nothing). */
    private final List<Cell> cells;
    private int exitBudget;
    /**
     * Whether the whole column has ARRIVED, cached for this pass: every gate on the run asks it and
     * the probe walks handlers, so it is answered once. Within a tick the stored column only ever
     * moves ALONG the run, which does not change what can still reach it.
     */
    private Boolean arrived;

    FlowingRun(BrigadePass pass, FlowNetwork network, Edge edge, Parcel fluid,
               int solvedRateMb, boolean flowsAToB) {
        this.pass = pass;
        this.network = network;
        this.edge = edge;
        this.fluid = fluid;
        this.solvedRateMb = solvedRateMb;
        this.flowDepthMb = FlowNetwork.flowDepthMb(solvedRateMb, network.cellCapacity);
        this.flowsAToB = flowsAToB;
        this.cells = network.cellCapacity <= 0 ? List.of()
                : flowsAToB ? edge.pipes() : edge.pipes().reversed();
        this.exitBudget = solvedRateMb;
        this.climbing = climbingCells();
    }

    /**
     * Which cells the flow CLIMBS through: the next position downstream stands higher, or the one
     * upstream lower. Those carry a FULL column whatever the rate — fluid cannot be lifted up a
     * pipe as a shallow stream, only pushed as a column — so a slow pumped riser no longer showed
     * every cell a third full (#84). Level and falling cells keep the rate's depth: a slow stream
     * really does run shallow along a level or descending pipe.
     */
    private boolean[] climbingCells() {
        boolean[] climbs = new boolean[cells.size()];
        for (int i = 0; i < cells.size(); i++) {
            Cell here = cells.get(i);
            Cell before = i == 0 ? network.graph.node(upstreamNode()).pos() : cells.get(i - 1);
            Cell after = i == cells.size() - 1 ? network.graph.node(downstreamNode()).pos() : cells.get(i + 1);
            climbs[i] = after.y() > here.y() || before.y() < here.y();
        }
        return climbs;
    }

    /** The depth the cell at {@code index} must carry before its column moves on. */
    private int depthAt(int index) {
        return climbing[index] ? network.cellCapacity : flowDepthMb;
    }

    int upstreamNode() {
        return flowsAToB ? edge.a() : edge.b();
    }

    /** The plug depth every gate on this run requires, in mB. */
    int flowDepth() {
        return flowDepthMb;
    }

    int downstreamNode() {
        return flowsAToB ? edge.b() : edge.a();
    }

    void tick() {
        // A run driven for one fluid whose cells hold a DIFFERENT one is crossing the streams: react
        // at the boundary (Create breaks the pipe) instead of pistoning the resident fluid downstream
        // into the wrong sink. Skip the rest of the run this tick — the colliding cell breaks after
        // the flush and the network re-solves next tick.
        if (reactToForeignFluid()) return;
        deliver();
        shiftForward();
        intake();
        stampFlowAnimation();
    }

    /**
     * The first cell (from the source side) holding a fluid different from this run's pass fluid —
     * where this flow's front meets a foreign fluid. Records the collision and reports it so the run
     * moves nothing this tick; the resting-adjacent case (no driven flow) is left to the settle,
     * which just blocks, exactly as two idle fluids do.
     *
     * With mixed contents ALLOWED the recording is a no-op and this is simply the front stopping
     * behind the batch already in the pipe — the run still stands down for the tick, since a cell
     * holds one fluid and nothing of ours can pass the resident plug anyway. (Deliberately not the
     * old plug-piston that shoved the resident fluid onward: that delivered it into the wrong sink.)
     */
    private boolean reactToForeignFluid() {
        for (Cell pos : cells) {
            CellStore cell = network.cellAt(pos);
            if (cell == null || cell.amount() <= 0) continue;
            if (!Parcel.same(cell.fluid(), fluid)) {
                network.collide(pos, cell.fluid(), fluid);
                return true;
            }
        }
        return false;
    }

    /**
     * The downstream end: pour an arrived column into a sink reservoir, pull straight through a
     * zero-cell wire, or top up a junction/gate slot. Pass-through consumers were already served
     * (they ran first and PULLED via {@link #pullFromTail}); what they didn't take backs up here.
     */
    private void deliver() {
        Reservoir sink = network.reservoirAt(downstreamNode());
        if (sink != null) {
            if (cells.isEmpty()) deliverThroughWire(sink);
            else deliverFromTail(sink);
            return;
        }
        CellStore slot = network.slotAt(downstreamNode());
        if (slot == null) return;
        Cell slotPos = network.graph.node(downstreamNode()).pos();
        // Two fluids converging at a junction: this run's fluid meets a different one already pooled
        // in the slot — crossing the streams at the junction cell.
        if (network.collides(slotPos, slot, fluid)) return;
        if (cells.isEmpty()) {
            topUpSlotThroughWire(slot);
            return;
        }
        CellStore tail = network.cellAt(cells.getLast());
        if (tail != null) {
            int moved = plugMove(tail, cells.size() - 1, slot, exitBudget);
            exitBudget -= moved;
            pass.ledger().moved(edge, moved);
        }
    }

    /**
     * A zero-cell run into a junction/gate slot has no tail cell to conduct with, so it tops the
     * slot up by pulling straight through the wire — exactly what {@link #deliverThroughWire}
     * does for a reservoir sink. Without this a pump wedged flush against a junction never moves
     * anything: the slot stays empty, the consumer past the junction stays gated on it (a slot
     * passes fluid only once at the consumer's flow depth), and the whole line reads solved flow
     * with zero actual.
     */
    private void topUpSlotThroughWire(CellStore slot) {
        int want = Math.min(exitBudget, slot.room(fluid));
        if (want <= 0) return;
        Reservoir source = network.reservoirAt(upstreamNode());
        Parcel got = source != null
                ? source.drain(fluid, want)
                : pass.pullArrivingAt(this, fluid, want, pass.freshVisitSet());
        if (got.isEmpty()) return;
        slot.insert(got, got.amount());
        exitBudget -= got.amount();
        pass.ledger().moved(edge, got.amount());
    }

    /** Every internal boundary moves at most the solved rate, downstream-first (one step per tick). */
    private void shiftForward() {
        for (int i = cells.size() - 2; i >= 0; i--) {
            CellStore from = network.cellAt(cells.get(i));
            CellStore to = network.cellAt(cells.get(i + 1));
            if (from == null || to == null) continue;
            pass.ledger().moved(edge, plugMove(from, i, to, solvedRateMb));
        }
    }

    /** The upstream end: refill the head cell from a source reservoir or through the node. */
    private void intake() {
        if (cells.isEmpty()) return;
        CellStore head = network.cellAt(cells.getFirst());
        if (head == null) return;
        int want = Math.min(solvedRateMb, head.room(fluid));
        if (want <= 0) return;
        Reservoir source = network.reservoirAt(upstreamNode());
        Parcel got = source != null
                ? source.drain(fluid, want)
                : pass.pullArrivingAt(this, fluid, want, pass.freshVisitSet());
        if (!got.isEmpty()) {
            head.insert(got, got.amount());
            pass.ledger().moved(edge, got.amount());
        }
    }

    /**
     * Deliver the tail cell's own fluid (plug flow may carry a different fluid than the pass)
     * into the sink — but the column must ARRIVE first: a tail cell still filling toward the flow
     * depth delivers nothing, unless the whole column has already arrived ({@link
     * #columnFullyArrived}) and drains forward.
     */
    private void deliverFromTail(Reservoir sink) {
        CellStore tail = network.cellAt(cells.getLast());
        if (tail == null) return;
        int tailDepth = depthAt(cells.size() - 1);
        boolean arrived = tail.amount() < tailDepth && columnFullyArrived();
        if (tail.amount() < tailDepth && !arrived) return;
        int budget = Math.min(exitBudget, tail.amount());
        if (budget > 0) {
            int filled = sink.fill(tail.fluid(), budget);
            if (filled > 0) {
                tail.extract(filled);
                exitBudget -= filled;
                pass.ledger().moved(edge, filled);
            }
        }
        // A fully-arrived run conducts THROUGH to its source for the remainder — the sub-depth
        // endgame degenerates to a wire, so the sink still receives the source's last dregs
        // (which sit a consumers-first tick behind the tail and would otherwise orbit).
        if (arrived) deliverThroughWire(sink);
    }

    /** A zero-cell edge is a wire: pull straight through from the upstream side into the sink. */
    private void deliverThroughWire(Reservoir sink) {
        int budget = exitBudget;
        int want = sink.probeFill(fluid, budget);
        if (want <= 0) return;
        Reservoir source = network.reservoirAt(upstreamNode());
        Parcel got = source != null
                ? source.drain(fluid, want)
                : pass.pullArrivingAt(this, fluid, want, pass.freshVisitSet());
        if (got.isEmpty()) return;
        int filled = sink.fill(got, got.amount());
        if (filled < got.amount()) reinsertLeftover(got.withAmount(got.amount() - filled));
        exitBudget -= filled;
        pass.ledger().moved(edge, filled);
    }

    /**
     * Let a downstream consumer take up to {@code amount} out of this run's downstream end —
     * from a tail cell at this run's flow depth (the column must have arrived, plug flow), or
     * straight through a wire — bounded by the remaining exit budget.
     */
    Parcel pullFromTail(Parcel wanted, int amount, Set<Integer> visited) {
        int budget = Math.min(amount, exitBudget);
        if (budget <= 0) return Parcel.EMPTY;
        Parcel got;
        if (cells.isEmpty()) {
            got = pass.pullArrivingAt(this, wanted, budget, visited);
        } else {
            CellStore tail = network.cellAt(cells.getLast());
            if (tail == null) return Parcel.EMPTY;
            if (tail.amount() > 0 && !Parcel.same(tail.fluid(), wanted)) {
                return Parcel.EMPTY;
            }
            int tailDepth = depthAt(cells.size() - 1);
            boolean arrived = tail.amount() < tailDepth && columnFullyArrived();
            if (tail.amount() < tailDepth && !arrived) return Parcel.EMPTY;
            got = tail.amount() > 0 ? tail.extract(budget) : Parcel.EMPTY;
            // The wire-remnant pull-through: the consumer reaches past the arrived column into
            // the source's last dregs, which a consumers-first tick could never catch in the tail.
            if (arrived && got.amount() < budget) {
                Reservoir source = network.reservoirAt(upstreamNode());
                if (source != null) got = Parcel.merge(got, source.drain(wanted, budget - got.amount()));
            }
        }
        exitBudget -= got.amount();
        pass.ledger().moved(edge, got.amount());
        return got;
    }

    /**
     * Whether the tail is the end of everything this run will ever carry: the whole stored column
     * plus what the source reservoir can still give no longer reaches the flow depth, so the
     * depth gate could never open again — the column has fully ARRIVED and drains forward (the
     * "dry source lets the column drain forward" rule). Without this, the last sub-depth residual
     * strands in the pipe once the source runs dry — and beside an open bowl it ORBITS: the
     * settle pours it back into the empty basin, the pump lifts it out again, forever (the
     * separation-rig oscillation). A run fed through a junction/pump keeps the plain gate (its
     * remaining supply is unknowable); a self-refilling source always answers in full, so the
     * gate holds there.
     *
     * The boundary is INCLUSIVE — a total of EXACTLY the depth is arrived too: its tail can only
     * meet the gate on the tick the source gives its last mB, and by the next solve the pass is
     * dead (an empty source assembles no flow), so no consumer ever observes it — the total
     * orbited basin↔pipe forever at precisely one value ("still oscillates at around 60 mB").
     * The probe therefore asks one mB PAST the shortfall: a live supply answers beyond the
     * depth, an exhausted one cannot.
     */
    private boolean columnFullyArrived() {
        if (arrived == null) arrived = probeFullyArrived();
        return arrived;
    }

    private boolean probeFullyArrived() {
        int stored = storedMb();
        if (stored >= flowDepthMb) return false;
        // Ask whatever is upstream — reservoir, junction slot, or feeding runs — rather than
        // giving up when it is not a reservoir. That bail was the documented "a junction-fed run
        // keeps the plain gate" gap, and in a MANIFOLD it is not a corner case but the normal
        // shape: small sources pooling at a junction can never build the depth a fast run's solved
        // rate demands, so the gate never opens and the line deadlocks with a full solve on it.
        return stored + pass.arrivingSupply(upstreamNode(), fluid,
                flowDepthMb - stored + 1, pass.freshVisitSet()) <= flowDepthMb;
    }

    /** This run's whole stored column, in mB. */
    private int storedMb() {
        int stored = 0;
        for (Cell pos : cells) {
            CellStore cell = network.cellAt(pos);
            if (cell != null) stored += cell.amount();
        }
        return stored;
    }

    /**
     * What this run could still hand on to a consumer past its downstream end: its own stored
     * column plus whatever can still reach it. The probe half of {@link #pullFromTail}, used to
     * decide whether a depth gate downstream is waiting for something that will never come.
     */
    int availableToPass(Parcel wanted, int want, Set<Integer> visited) {
        if (!Parcel.same(fluid, wanted)) return 0;
        int stored = storedMb();
        if (stored >= want) return want;
        return stored + pass.arrivingSupply(upstreamNode(), wanted, want - stored, visited);
    }

    /** The dual of {@link #pullFromTail}: put refused fluid back into this run's downstream end. */
    int refundToTail(Parcel refused, int amount, Set<Integer> visited) {
        if (cells.isEmpty()) return pass.refundArrivingAt(upstreamNode(), refused, amount, visited);
        CellStore tail = network.cellAt(cells.getLast());
        return tail == null ? 0 : tail.insert(refused, amount);
    }

    /**
     * Plug flow, not a smear: fluid entering a DRY cell parks there until the feeding cell
     * carries the flow depth. A wet destination (the front itself, or a draining column) moves
     * freely.
     */
    private int plugMove(CellStore from, int fromIndex, CellStore to, int amount) {
        // A column that has fully ARRIVED may cross a dry boundary below the depth — otherwise the
        // last sub-depth parcel parks one cell short of the end for good, which is the same
        // deadlock the delivery gate has been relieved of since the arrived-column rule shipped.
        if (to.amount() <= 0 && from.amount() < depthAt(fromIndex) && !columnFullyArrived()) return 0;
        return from.moveInto(to, amount);
    }

    /**
     * Fluid a two-phase wire move could not place after all is refunded to where the pull took it
     * from — the upstream reservoir, junction slot, or feeder tails — never voided silently. The
     * SIMULATE probe makes any leftover a foreign sink's contract violation, and the pull just made
     * the room, so the warn is a genuinely unreachable last resort.
     */
    private void reinsertLeftover(Parcel spare) {
        int leftover = spare.amount() - pass.refundArrivingAt(upstreamNode(), spare, spare.amount(), pass.freshVisitSet());
        if (leftover > 0) {
            CoreLog.warn("Voided " + leftover + " mB of " + spare.kind() + " at "
                    + network.graph.node(upstreamNode()).pos().toShortString()
                    + " (sink accepted less than simulated)");
        }
    }

    /** Stamp the scroll direction + rate on the wet cells; dry cells ahead of the front stay still. */
    private void stampFlowAnimation() {
        double rate = network.cellCapacity > 0 ? solvedRateMb / (double) network.cellCapacity : 0;
        Cell downstream = network.graph.node(downstreamNode()).pos();
        for (int i = 0; i < cells.size(); i++) {
            CellStore cell = network.cellAt(cells.get(i));
            if (cell == null) continue;
            if (cell.amount() <= 0) {
                cell.clearFlow();
                continue;
            }
            Cell next = i < cells.size() - 1 ? cells.get(i + 1) : downstream;
            cell.setFlow(PipeGeometry.between(cells.get(i), next), rate);
        }
    }
}
