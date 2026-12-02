package de.devin.pipesnphysics.engine;

import de.devin.pipesnphysics.engine.core.Edge;
import de.devin.pipesnphysics.engine.core.FluidKind;
import de.devin.pipesnphysics.engine.core.Graph;
import de.devin.pipesnphysics.engine.core.Parcel;
import de.devin.pipesnphysics.engine.flow.EngineParams;
import de.devin.pipesnphysics.engine.flow.FlowSite;
import de.devin.pipesnphysics.engine.flow.SettleNote;
import de.devin.pipesnphysics.engine.flow.Vessel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

/**
 * One network's hydraulic solve, in core terms: one {@link FluidPass} per fluid present (largest
 * volume first, so it claims empty endpoints first) over the shared topology, then the blocked-run
 * fallback, then the {@link Solution}. Everything it reads of the world arrives in an {@link Input}
 * the game gathers once per tick.
 */
public final class FluidSolve {
    /** Flows below this (mB/t) count as idle for the network's active/sleep decision. */
    public static final double ACTIVE_FLOW_EPS = 0.05;
    /** Flows below this (mB/t) are numerical noise, not a direction. */
    public static final double FLOW_TOLERANCE = 1.0e-7;

    private FluidSolve() {}

    /**
     * What one solve reads of the world.
     *
     * @param columns   every endpoint, once per physical vessel, and which nodes reach it
     * @param pumps     each pump node's state (a turbine is a pump with its head negated)
     * @param statics   each edge's fluid-independent statics
     * @param viscosity the viscosity a fluid flows at HERE (a molten fluid thins in an ultrawarm dimension)
     */
    public record Input(Graph graph, Columns columns, Map<Integer, PumpState> pumps,
                        Map<Integer, EdgeStatics> statics, FlowSite site, EngineParams params,
                        ToDoubleFunction<FluidKind> viscosity) {}

    public static Solution solve(Input input) {
        Graph graph = input.graph();
        if (graph.nodes().isEmpty() || graph.edges().isEmpty()) return Solution.idle(graph);
        if (input.columns().distinct().isEmpty()) return Solution.idle(graph);
        List<Parcel> groupSamples = groupSamplesByVolume(input.columns().distinct());
        if (groupSamples.isEmpty()) return Solution.idle(graph);

        GroupResults results = new GroupResults(graph.edges().size());
        Set<Vessel> claimedEmpties = Collections.newSetFromMap(new IdentityHashMap<>());
        boolean active = false;
        for (Parcel sample : groupSamples) {
            active |= new FluidPass(input, sample, claimedEmpties, results).run();
        }
        settleBlockedRuns(graph, input.columns(), results);

        Set<Integer> stalled = new HashSet<>(results.stalledEdges);
        stalled.removeAll(results.movingEdges);
        Set<Integer> noHead = new HashSet<>(results.noHeadEdges);
        noHead.removeAll(results.movingEdges);
        Set<Integer> blocked = new HashSet<>(results.blockedEdges);
        blocked.removeAll(results.movingEdges);
        Set<Integer> held = new HashSet<>(results.heldEdges);
        held.removeAll(results.movingEdges);
        return new Solution(toEdgeFlows(graph, results.edgeFlow), results.transfers,
                results.passes, new int[graph.edges().size()],
                new SettleNote[graph.edges().size()],
                results.nodeHeads, results.nodeCeilings, results.nodeAnchors,
                results.gasHeadNodes, results.edgeFluids, results.restFluids, blocked, stalled, noHead, held,
                results.edgeReasons, results.pumpLoads, active);
    }

/**
     * Mutable accumulators shared by the per-fluid passes of one solve. {@code edgeFlow} sums each
     * pass's signed flow per edge; {@code strongestEdgeFlow} tracks the strongest single pass so the
     * dominant fluid claims the edge's display entry.
     */
    public static final class GroupResults {
        final double[] edgeFlow;
        final double[] strongestEdgeFlow;
        final Map<Integer, Double> nodeHeads = new HashMap<>();
        final Map<Integer, Double> nodeCeilings = new HashMap<>();
        final Map<Integer, Double> nodeAnchors = new HashMap<>();
        /** Nodes whose published head is a GAS (buoyancy) quantity rather than a world elevation. */
        final Set<Integer> gasHeadNodes = new HashSet<>();
        final Map<Integer, Parcel> edgeFluids = new HashMap<>();
        final Map<Integer, Parcel> restFluids = new HashMap<>();
        final Set<Integer> blockedEdges = new HashSet<>();
        final Set<Integer> stalledEdges = new HashSet<>();
        final Set<Integer> noHeadEdges = new HashSet<>();
        final Set<Integer> heldEdges = new HashSet<>();
        final Set<Integer> movingEdges = new HashSet<>();
        /**
         * The runs an earlier pass has taken for its own fluid this tick — a pipe carries one at a
         * time, so a later pass is walled off them (the edge twin of {@code claimedEmpties}). Every
         * pass that solves real flow claims, STALLED ones included: a stalled pass still runs its
         * brigade over the pipes, so its column would meet the other fluid there.
         */
        final Set<Integer> claimedRuns = new HashSet<>();
        final Map<Integer, Solution.Reason> edgeReasons = new HashMap<>();
        final Map<Integer, Solution.PumpLoad> pumpLoads = new HashMap<>();
        final List<Solution.Transfer> transfers = new ArrayList<>();
        final List<Solution.FlowPass> passes = new ArrayList<>();

        GroupResults(int edgeCount) {
            edgeFlow = new double[edgeCount];
            strongestEdgeFlow = new double[edgeCount];
        }
    }

/**
     * A BLOCKED run — an unpowered pump, a shut filter — that touches a reservoir STILL HOLDING fluid
     * has that fluid sitting in the pipe up to the blockage: it must render as settled water, not
     * blank. The blocked branch never assembled, so it got no rest fluid or heads; supply them here
     * from the filled reservoir (flat at its surface, so {@code restEdge} fills the submerged cells).
     * Gated on the endpoint reservoir being NON-EMPTY, so the downstream of a shut gate into an empty
     * tank still renders DRY (the "no phantom water past a barrier" invariant). Moving edges are
     * skipped — a later pass carried real flow across the same cut.
     */
    private static void settleBlockedRuns(Graph graph, Columns columns, GroupResults results) {
        for (int edgeIndex : results.blockedEdges) {
            if (results.movingEdges.contains(edgeIndex) || results.restFluids.containsKey(edgeIndex)) continue;
            Edge edge = graph.edge(edgeIndex);
            Vessel supply = filledReservoir(columns, edge.a());
            if (supply == null) supply = filledReservoir(columns, edge.b());
            if (supply == null) continue;
            boolean gas = supply.contents().lighterThanAir();
            double head = supply.head(gas);
            results.restFluids.put(edgeIndex, supply.contents().withAmount(1));
            tagHead(results, edge.a(), head, gas);
            tagHead(results, edge.b(), head, gas);
        }
    }

    /** Publish a fallback head for a node that has none, remembering whether it is a GAS quantity. */
    private static void tagHead(GroupResults results, int node, double head, boolean gas) {
        if (results.nodeHeads.putIfAbsent(node, head) != null) return;
        if (gas) results.gasHeadNodes.add(node);
    }

    /** The finite reservoir at a graph node if it currently HOLDS fluid, else null. */
    private static Vessel filledReservoir(Columns columns, int node) {
        Vessel column = columns.byNode(node);
        return column != null && column.isFiniteReservoir() && !column.isEmpty() ? column : null;
    }

    /**
     * The network's fluid endpoints, one per physical vessel however many graph nodes reach it;
     * {@code byNode} resolves each graph node to its (possibly shared) vessel.
     */
    public static final class Columns {
        private final Map<Integer, Vessel> byNode = new HashMap<>();
        private final List<Vessel> distinct = new ArrayList<>();
        private final Map<Vessel, List<Integer>> members = new IdentityHashMap<>();

        /** Register a node's vessel; the same vessel object at several nodes is ONE column. */
        public void add(int nodeIndex, Vessel vessel) {
            if (!members.containsKey(vessel)) {
                distinct.add(vessel);
                members.put(vessel, new ArrayList<>());
            }
            members.get(vessel).add(nodeIndex);
            byNode.put(nodeIndex, vessel);
        }

        /** Every column once, regardless of how many graph nodes connect to it. */
        public List<Vessel> distinct() { return distinct; }

        /** The column a graph node connects to, or null for junctions/pumps. */
        public Vessel byNode(int nodeIndex) { return byNode.get(nodeIndex); }

        /** The graph nodes reaching this column. */
        public List<Integer> memberNodes(Vessel vessel) { return members.getOrDefault(vessel, List.of()); }

        public Map<Integer, Vessel> byNodeView() { return byNode; }
    }

    /** Present fluids ordered by total held volume, largest first — that pass claims empties first. */
    private static List<Parcel> groupSamplesByVolume(List<Vessel> columns) {
        List<Parcel> samples = new ArrayList<>();
        List<Double> volumes = new ArrayList<>();
        for (Vessel column : columns) {
            for (Parcel held : column.heldFluids()) {
                if (held.isEmpty()) continue;
                double volume = column.isInfiniteSource() ? 0 : held.amount();
                int index = indexOfSameFluid(samples, held);
                if (index < 0) {
                    samples.add(held.withAmount(1));
                    volumes.add(volume);
                } else {
                    volumes.set(index, volumes.get(index) + volume);
                }
            }
        }
        List<Parcel> ordered = new ArrayList<>(samples);
        ordered.sort((x, y) -> Double.compare(
                volumes.get(samples.indexOf(y)), volumes.get(samples.indexOf(x))));
        return ordered;
    }

    private static int indexOfSameFluid(List<Parcel> samples, Parcel stack) {
        for (int i = 0; i < samples.size(); i++) {
            if (Parcel.same(samples.get(i), stack)) return i;
        }
        return -1;
    }

    private static List<EdgeFlow> toEdgeFlows(Graph graph, double[] edgeFlow) {
        List<EdgeFlow> flows = new ArrayList<>(graph.edges().size());
        for (Edge edge : graph.edges()) {
            double flow = edgeFlow[edge.index()];
            int mb = (int) Math.round(Math.abs(flow));
            if (mb == 0) {
                flows.add(EdgeFlow.none(edge.index()));
            } else {
                flows.add(new EdgeFlow(edge.index(),
                        flow > 0 ? EdgeFlow.Direction.A_TO_B : EdgeFlow.Direction.B_TO_A, mb));
            }
        }
        return flows;
    }
}
