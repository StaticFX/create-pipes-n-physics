package de.devin.pipesnphysics.engine.flow;

import de.devin.pipesnphysics.engine.core.Cell;
import de.devin.pipesnphysics.engine.core.Edge;
import de.devin.pipesnphysics.engine.core.Graph;
import de.devin.pipesnphysics.engine.core.Node;
import de.devin.pipesnphysics.engine.core.Parcel;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * The executor's REST behaviour over random networks, driven tick after tick in memory: no solved
 * flow anywhere, only the settle — the code path behind most of this engine's "it sits there" and
 * "it never stops" reports. Laws, not expected outcomes:
 *
 * - CONSERVATION: the fluid in every tank and pipe cell sums to the same integer every tick.
 * - NO CLIMB: with no pump, no fluid comes to stand above the highest line any fluid stood at
 *   initially, and no tank whose floor sits above that line ever gains.
 * - CONVERGENCE: the network reaches a state that stops changing, and never revisits an earlier
 *   state after moving away from it (that would be a limit cycle — the basin circulation, the
 *   lip-equilibrium ping-pong and the gas churn were all of this shape).
 *
 * A failure names its seed; {@link #replay} rebuilds the network.
 */
class SettlePropertyTest {
    private static final int CASES = Integer.getInteger("settle.cases", 300);
    private static final int MAX_TICKS = Integer.getInteger("settle.ticks", 12000);
    /** Ticks without any change that count as settled. */
    private static final int QUIET_TICKS = 40;
    private static final double EPS = 1e-6;

    @Test
    void headlessNetworksConserveNeverClimbAndSettle() {
        List<String> failures = new ArrayList<>();
        for (long seed = 1; seed <= CASES; seed++) {
            try {
                run(seed);
            } catch (AssertionError failure) {
                failures.add(failure.getMessage());
            }
        }
        if (!failures.isEmpty()) {
            org.junit.jupiter.api.Assertions.fail(failures.size() + " of " + CASES + " networks broke a law:\n"
                    + String.join("\n", failures));
        }
    }

    /**
     * The same laws with the REAL solve in the loop: every tick solves the network, then executes
     * what it decided — flowing passes, the brigade, the flowing top-up and shed, and the settle with
     * real node heads, exactly the game's tick. Settled means the state stopped changing.
     *
     * Tanks here share one height AND one base: see {@link #solvedNetworksOfMixedTankHeightsSettle}.
     */
    @Test
    void solvedNetworksConserveNeverClimbAndSettle() {
        sweep(true, true);
    }

    /**
     * Tanks that differ in height or elevation. The solve equalizes LIQUID surfaces while the settle
     * aims at RENDERED ones — for a Create tank {@code 0.3125 − 0.5625·f} apart, an offset that depends
     * on the fill — so two tanks level to the solve can stand ~0.3 apart to the settle. A flowing
     * run's settle therefore moves fluid only in the solved direction ({@code SettlingRun.topUp} /
     * {@code shed}); before that ~3% of these networks circulated forever.
     *
     * KNOWN RESIDUE, measured at 10,000 networks (2026-12-01): ~0.6% of mixed-geometry networks and
     * ~0.1% even of identical-tank ones (the sweep above passes its default seeds, not every seed) —
     * mostly limit cycles of many periods, a few never-settling, a few small "climbs" (fluid levelled
     * cell-to-cell from a riser into a bore window starting above the riser's line: the settle's
     * cell-to-cell moves compare blocks, not windows). Samples of 1,000 were too small to tell patches
     * apart: three discrete patches looked like fixes there and measured neutral or worse here — see
     * CLAUDE.md §10.1. Run with -Dsettle.cases=10000 to see the residue.
     */
    @Test
    void solvedNetworksOfMixedTankHeightsSettle() {
        sweep(true, false);
    }

    private static void sweep(boolean solved, boolean uniformHeight) {
        List<String> failures = new ArrayList<>();
        for (long seed = 1; seed <= CASES; seed++) {
            try {
                run(seed, solved, uniformHeight);
            } catch (AssertionError failure) {
                failures.add(failure.getMessage());
            }
        }
        if (!failures.isEmpty()) {
            org.junit.jupiter.api.Assertions.fail(failures.size() + " of " + CASES + " networks broke a law:\n"
                    + String.join("\n", failures));
        }
    }

    @Test
    void replay() {
        run(Long.getLong("settle.seed", 1L), Boolean.getBoolean("settle.solved"), false);
    }

    private static void run(long seed) {
        run(seed, false, false);
    }

    private static void run(long seed, boolean solved, boolean uniformHeight) {
        TestWorld world = generate(seed, uniformHeight);
        long total = world.totalMb();
        double highest = highestLine(world);
        Map<Integer, Integer> startAmounts = new HashMap<>();
        world.tanks.forEach((index, tank) -> startAmounts.put(index, tank.amount));

        Map<List<Integer>, Integer> seen = new HashMap<>();
        List<Integer> last = world.state();
        seen.put(last, 0);
        int quiet = 0;
        for (int tick = 1; tick <= MAX_TICKS; tick++) {
            if (solved) world.tickSolved(); else world.tick(Map.of());
            long now = world.totalMb();
            if (now != total) fail(seed, "tick " + tick + ": fluid went from " + total + " to " + now + " mB");
            checkNoClimb(seed, tick, world, highest, startAmounts);

            List<Integer> state = world.state();
            if (state.equals(last)) {
                if (++quiet >= QUIET_TICKS) return;
                continue;
            }
            quiet = 0;
            Integer before = seen.putIfAbsent(state, tick);
            if (before != null) {
                fail(seed, "limit cycle: tick " + tick + " returned to the state of tick " + before
                        + " (period " + (tick - before) + ") " + describe(world));
            }
            last = state;
        }
        fail(seed, "still moving after " + MAX_TICKS + " ticks " + describe(world));
    }

    private static void checkNoClimb(long seed, int tick, TestWorld world, double highest,
                                     Map<Integer, Integer> startAmounts) {
        for (Map.Entry<Cell, TestWorld.Slot> entry : world.slots.entrySet()) {
            if (entry.getValue().content.isEmpty()) continue;
            double bottom = world.windowBottomY(entry.getKey());
            if (bottom > highest + EPS) {
                fail(seed, "tick " + tick + ": fluid stands in " + entry.getKey().toShortString()
                        + " whose window starts at " + bottom + ", above every initial line " + highest);
            }
        }
        for (Map.Entry<Integer, TestWorld.Tank> entry : world.tanks.entrySet()) {
            TestWorld.Tank tank = entry.getValue();
            if (tank.amount > startAmounts.get(entry.getKey())
                    && tank.baseY + TestWorld.TANK_RENDER_FLOOR > highest + EPS) {
                fail(seed, "tick " + tick + ": tank at node " + entry.getKey() + " gained fluid though its floor "
                        + (tank.baseY + TestWorld.TANK_RENDER_FLOOR) + " stands above every initial line " + highest);
            }
        }
    }

    /** The highest fluid line anywhere at the start: a tank's rendered surface, a cell's waterline. */
    private static double highestLine(TestWorld world) {
        double highest = Double.NEGATIVE_INFINITY;
        for (TestWorld.Tank tank : world.tanks.values()) {
            if (tank.amount > 0) highest = Math.max(highest, tank.renderedSurface(tank.amount));
        }
        for (Map.Entry<Cell, TestWorld.Slot> entry : world.slots.entrySet()) {
            int amount = entry.getValue().content.amount();
            if (amount <= 0) continue;
            Cell cell = entry.getKey();
            highest = Math.max(highest, world.windowBottomY(cell)
                    + world.windowHeight(cell) * amount / (double) TestWorld.CELL_CAPACITY);
        }
        return highest;
    }

    // ---------------------------------------------------------------- the generator

    /**
     * 1..3 tanks (1×1 columns of 1..5 blocks, their pipe opening anywhere up their side; mostly
     * Create-tank sized, some machine-sized) and 0..3
     * junctions on a 10×7×10 grid, joined into a tree plus up to two extra runs by L-shaped routes
     * that cross neither a tank column nor another run. Tanks start anywhere from empty to brimming,
     * and about a third of the pipe cells start holding some water.
     */
    static TestWorld generate(long seed) {
        return generate(seed, false);
    }

    static TestWorld generate(long seed, boolean uniformHeight) {
        Random rng = new Random(seed);
        int sharedAbove = rng.nextInt(3), sharedBelow = rng.nextInt(3), sharedY = 2 + rng.nextInt(4);
        Set<Cell> occupied = new HashSet<>();
        List<Node> nodes = new ArrayList<>();
        Map<Integer, TestWorld.Tank> tanks = new HashMap<>();
        int tankCount = 1 + rng.nextInt(3);
        int junctionCount = rng.nextInt(4);
        int attempts = 0;
        while (nodes.size() < tankCount + junctionCount && attempts++ < 500) {
            boolean tank = nodes.size() < tankCount;
            Cell pos = new Cell(rng.nextInt(10), tank && uniformHeight ? sharedY : rng.nextInt(7), rng.nextInt(10));
            if (tank) {
                int below = uniformHeight ? sharedBelow : rng.nextInt(3);
                int above = uniformHeight ? sharedAbove : rng.nextInt(3);
                List<Cell> column = new ArrayList<>();
                for (int dy = -below; dy <= above; dy++) column.add(new Cell(pos.x(), pos.y() + dy, pos.z()));
                if (column.stream().anyMatch(occupied::contains)) continue;
                occupied.addAll(column);
                int height = below + 1 + above;
                // Mostly Create tanks (8000 mB a block), some machine-sized vessels (1000 mB a block).
                int capacity = (rng.nextDouble() < 0.7 ? 8000 : 1000) * height;
                int amount = switch (rng.nextInt(10)) {
                    case 0, 1 -> 0;
                    case 2 -> capacity;
                    default -> rng.nextInt(capacity + 1);
                };
                TestWorld.Tank made = new TestWorld.Tank(pos.y() - below - 0.5, height, capacity, amount);
                made.pos = pos;
                tanks.put(nodes.size(), made);
                nodes.add(new Node(nodes.size(), pos, Node.Kind.HANDLER, pos.y(), null, null, null, null));
            } else {
                if (occupied.contains(pos)) continue;
                occupied.add(pos);
                nodes.add(new Node(nodes.size(), pos, Node.Kind.JUNCTION, pos.y(), null, null, null, null));
            }
        }
        List<Edge> edges = new ArrayList<>();
        for (int i = 1; i < nodes.size(); i++) connect(rng, nodes, edges, occupied, rng.nextInt(i), i);
        int extra = rng.nextInt(3);
        for (int k = 0; k < extra && nodes.size() > 1; k++) {
            int a = rng.nextInt(nodes.size()), b = rng.nextInt(nodes.size());
            if (a != b) connect(rng, nodes, edges, occupied, a, b);
        }
        TestWorld world = new TestWorld(new Graph(nodes, edges));
        world.tanks.putAll(tanks);
        for (TestWorld.Slot slot : world.slots.values()) {
            if (rng.nextDouble() < 0.33) {
                slot.content = Parcel.of(TestWorld.WATER, 1 + rng.nextInt(TestWorld.CELL_CAPACITY));
            }
        }
        return world;
    }

    /** Route a run from node a to node b one axis at a time, in a random axis order that stays clear. */
    private static void connect(Random rng, List<Node> nodes, List<Edge> edges, Set<Cell> occupied, int a, int b) {
        List<Integer> axes = new ArrayList<>(List.of(0, 1, 2));
        Collections.shuffle(axes, rng);
        Cell from = nodes.get(a).pos(), to = nodes.get(b).pos();
        List<Cell> path = new ArrayList<>();
        Cell at = from;
        for (int axis : axes) {
            while (coord(at, axis) != coord(to, axis)) {
                int step = Integer.signum(coord(to, axis) - coord(at, axis));
                at = switch (axis) {
                    case 0 -> new Cell(at.x() + step, at.y(), at.z());
                    case 1 -> new Cell(at.x(), at.y() + step, at.z());
                    default -> new Cell(at.x(), at.y(), at.z() + step);
                };
                if (at.equals(to)) break;
                if (occupied.contains(at)) return;
                path.add(at);
            }
        }
        occupied.addAll(path);
        edges.add(new Edge(edges.size(), a, b, List.copyOf(path)));
    }

    private static int coord(Cell cell, int axis) {
        return switch (axis) {
            case 0 -> cell.x();
            case 1 -> cell.y();
            default -> cell.z();
        };
    }

    private static String describe(TestWorld world) {
        StringBuilder out = new StringBuilder("| tanks:");
        world.tanks.forEach((i, t) -> out.append(String.format(" n%d base=%.1f h=%.0f %d/%d", i, t.baseY, t.height, t.amount, t.capacity)));
        out.append(" | runs:");
        for (Edge edge : world.graph.edges()) {
            out.append(" e").append(edge.index()).append("(n").append(edge.a()).append("→n").append(edge.b()).append("):");
            for (Cell cell : edge.pipes()) out.append(' ').append(world.slots.get(cell).content.amount())
                    .append('@').append(cell.y()).append(world.vertical.contains(cell) ? "v" : "");
        }
        return out.toString();
    }

    private static void fail(long seed, String what) {
        org.junit.jupiter.api.Assertions.fail("seed " + seed + ": " + what);
    }
}
