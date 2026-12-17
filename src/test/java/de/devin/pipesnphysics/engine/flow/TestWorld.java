package de.devin.pipesnphysics.engine.flow;

import de.devin.pipesnphysics.engine.EdgeStatics;
import de.devin.pipesnphysics.engine.FluidSolve;
import de.devin.pipesnphysics.engine.Solution;
import de.devin.pipesnphysics.engine.core.Cell;
import de.devin.pipesnphysics.engine.core.CellSlot;
import de.devin.pipesnphysics.engine.core.Edge;
import de.devin.pipesnphysics.engine.core.FluidKind;
import de.devin.pipesnphysics.engine.core.Graph;
import de.devin.pipesnphysics.engine.core.Node;
import de.devin.pipesnphysics.engine.core.Parcel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A pipe network held entirely in memory: cells, junction slots and tanks, with the game's own
 * window and tank-render geometry, so the executor can be driven tick after tick with no server.
 * Tanks render like Create's (inset floor and ceiling), because those are the surfaces the settle
 * really aims at in game.
 */
final class TestWorld implements FlowSite {
    static final FluidKind WATER = new FluidKind("water", false, null);
    static final int CELL_CAPACITY = 250;
    static final double BORE_BOTTOM = 0.5 - 3.0 / 16;
    static final double BORE_HEIGHT = 2 * (3.0 / 16);
    static final double LIP_BOTTOM = 6.0 / 16;
    static final double TANK_RENDER_FLOOR = 0.3125;
    static final double TANK_RENDER_LOSS = 0.5625;
    static final double TANK_RENDER_CEILING = 0.25;

    final Graph graph;
    final Map<Cell, Slot> slots = new LinkedHashMap<>();
    final Set<Cell> vertical = new HashSet<>();
    final Map<Integer, Tank> tanks = new LinkedHashMap<>();
    /** Running pumps by node index; a pump node absent here is off. */
    final Map<Integer, de.devin.pipesnphysics.engine.PumpState> pumps = new HashMap<>();
    SettleNote[] lastNotes = new SettleNote[0];

    TestWorld(Graph graph) {
        this.graph = graph;
        for (Edge edge : graph.edges()) {
            List<Cell> path = new ArrayList<>();
            path.add(graph.node(edge.a()).pos());
            path.addAll(edge.pipes());
            path.add(graph.node(edge.b()).pos());
            for (int i = 1; i < path.size() - 1; i++) {
                Cell cell = path.get(i);
                slots.put(cell, new Slot());
                Cell prev = path.get(i - 1), next = path.get(i + 1);
                // A straight VERTICAL pipe fills its whole block; anything else draws in the bore.
                if (prev.x() == cell.x() && prev.z() == cell.z() && next.x() == cell.x() && next.z() == cell.z()) {
                    vertical.add(cell);
                }
            }
        }
        for (Node node : graph.nodes()) {
            if (node.isJunction() || node.isClosedGate()) slots.put(node.pos(), new Slot());
        }
    }

    /** One tick of the executor against this world, with a plan carrying no solved flow. */
    FlowExecution.Outcome tick(Map<Integer, Double> nodeHeads) {
        Map<Integer, Vessel> vessels = new HashMap<>();
        for (Map.Entry<Integer, Tank> entry : tanks.entrySet()) {
            vessels.put(entry.getKey(), entry.getValue().snapshot());
        }
        int edges = graph.edges().size();
        Map<Integer, Parcel> rest = new HashMap<>();
        for (int e = 0; e < edges; e++) rest.put(e, Parcel.of(WATER, 1));
        lastNotes = new SettleNote[edges];
        Plan plan = new Plan(List.of(), new boolean[edges], new boolean[edges], Set.of(), nodeHeads,
                nodeHeads, rest, new int[edges], lastNotes);
        return FlowExecution.run(new FlowNetwork(graph, this, vessels, params()), plan);
    }

    /** The real solve alone, without executing it. */
    Solution solve() {
        return FluidSolve.solve(new FluidSolve.Input(graph, columns(), pumps, statics(), this,
                params(), kind -> 1000));
    }

    /** One full game tick: the real solve, then the executor running what it decided. */
    Solution tickSolved() {
        Solution solution = solve();
        Map<Integer, Vessel> vessels = new HashMap<>();
        for (Map.Entry<Integer, Tank> entry : tanks.entrySet()) {
            vessels.put(entry.getKey(), entry.getValue().snapshot());
        }
        lastNotes = solution.settleNotes();
        FlowExecution.run(new FlowNetwork(graph, this, vessels, params()),
                Plan.of(solution, graph.edges().size()));
        return solution;
    }

    static EngineParams params() {
        return new EngineParams(CELL_CAPACITY, 256, 8.0, false, false, 240, 5, 0.1);
    }

    private FluidSolve.Columns columns() {
        FluidSolve.Columns columns = new FluidSolve.Columns();
        tanks.forEach((index, tank) -> columns.add(index, tank.snapshot()));
        return columns;
    }

    /** Each run's fluid-independent statics, read off its cells exactly as the game reads its pipes. */
    private Map<Integer, EdgeStatics> statics() {
        Map<Integer, EdgeStatics> statics = new HashMap<>();
        for (Edge edge : graph.edges()) {
            double crestHeight = Double.NaN, crestPos = 0;
            Cell crestCell = null;
            boolean crestWet = true, split = false;
            Parcel carrying = Parcel.EMPTY;
            for (int i = 0; i < edge.pipes().size(); i++) {
                Cell cell = edge.pipes().get(i);
                Parcel held = slots.get(cell).content;
                if (Double.isNaN(crestHeight) || cell.y() > crestHeight) {
                    crestHeight = cell.y();
                    crestPos = (i + 1.0) / (edge.length() + 1);
                    crestCell = cell;
                    crestWet = !held.isEmpty();
                }
                if (held.isEmpty()) continue;
                if (carrying.isEmpty()) carrying = held.withAmount(1);
                else split |= !Parcel.same(carrying, held);
            }
            double crestFloor = crestCell != null ? lipY(crestCell) : Double.NaN;
            statics.put(edge.index(), new EdgeStatics(1, crestHeight, crestFloor, crestPos, crestWet, carrying, split));
        }
        return statics;
    }

    long totalMb() {
        long total = 0;
        for (Slot slot : slots.values()) total += slot.content.amount();
        for (Tank tank : tanks.values()) total += tank.amount;
        return total;
    }

    /** Every stored amount, in a fixed order — equal states mean nothing moved. */
    List<Integer> state() {
        List<Integer> state = new ArrayList<>();
        for (Slot slot : slots.values()) state.add(slot.content.amount());
        for (Tank tank : tanks.values()) state.add(tank.amount);
        return state;
    }

    // ---------------------------------------------------------------- the site

    @Override public CellSlot slotAt(Cell pos) { return slots.get(pos); }

    @Override public double centerY(Cell pos) { return pos.y(); }

    @Override public double windowBottomY(Cell pos) {
        return vertical.contains(pos) ? pos.y() - 0.5 : pos.y() - 0.5 + BORE_BOTTOM;
    }

    @Override public double windowHeight(Cell pos) { return vertical.contains(pos) ? 1.0 : BORE_HEIGHT; }

    @Override public double windowFill(Cell pos, double line) {
        return Math.clamp((line - windowBottomY(pos)) / windowHeight(pos), 0, 1);
    }

    @Override public double lipY(Cell pos) {
        return vertical.contains(pos) ? pos.y() - 0.5 : pos.y() - 0.5 + LIP_BOTTOM;
    }

    @Override public double drawLipY(Cell opening, boolean pumpPulls, boolean gas) {
        if (!gas) return pumpPulls ? opening.y() - 0.5 : lipY(opening);
        double cellTop = opening.y() + 0.5;
        if (pumpPulls) return -cellTop;
        return -(vertical.contains(opening) ? cellTop : cellTop - LIP_BOTTOM);
    }

    @Override public boolean admits(Cell runCell, Cell node, Parcel fluid) { return true; }
    @Override public boolean conducts(Cell from, Cell to, Parcel fluid) { return true; }
    @Override public boolean conductsAlong(List<Cell> path, Parcel fluid) { return true; }
    @Override public boolean fluidReachesPipe(Cell vessel, Cell opening, double fillFraction) { return true; }
    @Override public boolean pumpRunning(Node pump) { return pumps.containsKey(pump.index()); }
    @Override public int pumpFlowCapMb(Node pump) {
        var state = pumps.get(pump.index());
        return state == null ? 0 : (int) (state.head() * state.internalConductance());
    }

    // ---------------------------------------------------------------- storage

    static final class Slot implements CellSlot {
        Parcel content = Parcel.EMPTY;
        int flowData;

        @Override public Parcel content() { return content; }
        @Override public void setContent(Parcel content) { this.content = content; }
        @Override public int flowData() { return flowData; }
        @Override public void setFlowData(int data) { this.flowData = data; }
        @Override public void sync() {}
    }

    /** A Create-style 1×1 tank column: {@code baseY} is its bottom face, fluid rises through {@code height} blocks. */
    static final class Tank {
        Cell pos;
        final double baseY;
        final double height;
        final int capacity;
        int amount;

        Tank(double baseY, double height, int capacity, int amount) {
            this.baseY = baseY;
            this.height = height;
            this.capacity = capacity;
            this.amount = amount;
        }

        double renderedSurface(int mb) {
            return baseY + TANK_RENDER_FLOOR + (mb / (double) capacity) * (height - TANK_RENDER_LOSS);
        }

        /** The tank as one tick's vessel: its surfaces frozen at the tick's start, like a resolved column. */
        Vessel snapshot() {
            int start = amount;
            double fraction = start / (double) capacity;
            return new Vessel() {
                @Override public Parcel drain(Parcel wanted, boolean simulate) {
                    if (wanted.kind() != WATER || amount <= 0) return Parcel.EMPTY;
                    int n = Math.min(wanted.amount(), amount);
                    if (!simulate) amount -= n;
                    return Parcel.of(WATER, n);
                }

                @Override public int fill(Parcel offered, boolean simulate) {
                    if (offered.kind() != WATER) return 0;
                    int n = Math.min(offered.amount(), capacity - amount);
                    if (!simulate) amount += n;
                    return n;
                }

                @Override public boolean holds(FluidKind kind) { return kind == WATER && amount > 0; }
                @Override public boolean allows(Parcel fluid) { return true; }
                @Override public void recordMoved(int signedMb) {}
                @Override public void recordRefunded(int mb) {}
                @Override public void delivered() {}
                @Override public boolean present() { return true; }
                @Override public boolean isOpenEnd() { return false; }
                @Override public boolean isInfiniteSource() { return false; }
                @Override public boolean isFiniteReservoir() { return true; }
                @Override public boolean isBottomlessSink() { return false; }
                @Override public boolean isEmpty() { return start <= 0; }
                @Override public Parcel contents() { return Parcel.of(WATER, start); }
                @Override public int contentMb() { return start; }
                @Override public double capacitance() { return capacity / (height - TANK_RENDER_LOSS); }
                @Override public double renderedSurface(int deltaMb) {
                    return Tank.this.renderedSurface(Math.clamp(start + deltaMb, 0, capacity));
                }
                @Override public double drawSurface(int deltaMb) { return renderedSurface(deltaMb); }
                @Override public double drawHead(boolean gas, int deltaMb) {
                    return gas ? -gasSurface(deltaMb) : drawSurface(deltaMb);
                }
                @Override public double gasSurface(int deltaMb) {
                    double f = Math.clamp(start + deltaMb, 0, capacity) / (double) capacity;
                    return baseY + height - (TANK_RENDER_CEILING + f * (height - TANK_RENDER_LOSS));
                }
                @Override public boolean holdsSeveralFluids() { return false; }
                @Override public List<Parcel> heldFluids() {
                    return start > 0 ? List.of(Parcel.of(WATER, start)) : List.of();
                }
                @Override public double head(boolean gas) {
                    return gas ? -gasSurface(0) : renderedSurface(0);
                }
                @Override public double fullHead(boolean gas) {
                    return gas ? -gasSurface(capacity - start) : renderedSurface(capacity - start);
                }
                @Override public double baseY() { return baseY; }
                @Override public double span() { return height; }
                @Override public double fillFraction() { return fraction; }
                @Override public boolean receiveOnly() { return false; }
                @Override public boolean givesFromAnyLevel() { return false; }
                @Override public Cell accessPos() { return pos; }
                @Override public de.devin.pipesnphysics.engine.core.Face accessFace() { return null; }
            };
        }
    }
}
