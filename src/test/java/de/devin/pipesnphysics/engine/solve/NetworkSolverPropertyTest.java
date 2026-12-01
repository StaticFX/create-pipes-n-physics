package de.devin.pipesnphysics.engine.solve;

import de.devin.pipesnphysics.engine.solve.NetworkSolver.BranchSpec;
import de.devin.pipesnphysics.engine.solve.NetworkSolver.NodeSpec;
import de.devin.pipesnphysics.engine.solve.NetworkSolver.Result;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * Invariants of the solve over thousands of RANDOM networks — no expected outcome anywhere, only
 * laws every outcome has to obey. The hand-written suite pins the points bugs were found at; this
 * sweeps the space between them, including the degenerate shapes no one would build on purpose
 * (all-junction islands, a single tank, parallel branches, check valves facing each other).
 *
 * A failure names its seed: re-run {@link #replay} with it to get the network back.
 */
class NetworkSolverPropertyTest {
    private static final int CASES = 3000;
    private static final double DT = 1.0;
    private static final double SUCTION = 8.0;
    /** Linear-solve slack: Gaussian elimination is exact to ~1e-9 here, CG to its own tolerance. */
    private static final double EPS = 1e-4;

    /** One random network: its nodes, branches, and whether any pump or check valve is in it. */
    private record Net(List<NodeSpec> nodes, List<BranchSpec> branches, boolean driven) {}

    @Test
    void everySolveObeysConservationAndItsWalls() {
        for (long seed = 1; seed <= CASES; seed++) {
            Net net = generate(seed, true);
            Result r = NetworkSolver.solve(net.nodes(), net.branches(), DT, SUCTION);
            checkStep(seed, net, r);
        }
    }

    @Test
    void passiveNetworksNeverPushUphillNorOvershoot() {
        for (long seed = 1; seed <= CASES; seed++) {
            Net net = generate(seed, false);
            Result r = NetworkSolver.solve(net.nodes(), net.branches(), DT, SUCTION);
            checkStep(seed, net, r);
            for (int e = 0; e < net.branches().size(); e++) {
                BranchSpec br = net.branches().get(e);
                double q = r.flows()[e];
                double drop = r.heads()[br.a()] - r.heads()[br.b()];
                if (q * drop < -EPS) {
                    fail(seed, "branch " + e + " carries " + q + " against a head drop of " + drop);
                }
            }
            // Discrete maximum principle: with no source of head, no capacitor ends a step outside
            // the range of capacitor heads it started from. Implicit Euler guarantees it; an
            // explicit step would not, which is the oscillation v1 died of.
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            for (NodeSpec node : net.nodes()) {
                if (node.capacitance() <= 0) continue;
                lo = Math.min(lo, node.head());
                hi = Math.max(hi, node.head());
            }
            for (int i = 0; i < net.nodes().size(); i++) {
                if (net.nodes().get(i).capacitance() <= 0) continue;
                double h = r.heads()[i];
                if (h < lo - EPS || h > hi + EPS) {
                    fail(seed, "node " + i + " overshot to " + h + " outside [" + lo + ", " + hi + "]");
                }
            }
        }
    }

    /**
     * Stepping a passive network forward — feeding each solve's end heads back in as the next start,
     * exactly as the engine does tick to tick — must settle, never cycle. The law that rules a cycle
     * out whatever the network's time scale: every implicit-Euler step DISSIPATES at least
     * {@code 2·dt·Σ q²/G} of the stored {@code Σ C·h²}, so a network still carrying flow can never
     * hold its energy level, let alone return to an earlier state.
     *
     * Columns are unboxed here: the engine's transfer layer enforces a column's limits by moving
     * less on BOTH sides of a branch, which a test clamping heads after the fact cannot reproduce
     * without inventing fluid at the bound.
     */
    @Test
    void passiveNetworksSettleInsteadOfCycling() {
        for (long seed = 1; seed <= CASES / 3; seed++) {
            Net net = unboxed(generate(seed, false));
            List<NodeSpec> nodes = net.nodes();
            double energy = energy(nodes);
            for (int step = 0; step < 200; step++) {
                Result r = NetworkSolver.solve(nodes, net.branches(), DT, SUCTION);
                checkStep(seed, new Net(nodes, net.branches(), false), r);
                double dissipated = 0;
                for (int e = 0; e < net.branches().size(); e++) {
                    double q = r.flows()[e];
                    if (q != 0) dissipated += 2 * DT * q * q / net.branches().get(e).conductance();
                }
                nodes = advance(nodes, r);
                double next = energy(nodes);
                double slack = 1e-7 * Math.max(1, Math.abs(energy));
                if (energy - next < dissipated - slack) {
                    fail(seed, "step " + step + " shed " + (energy - next) + " of stored energy but "
                            + "dissipated " + dissipated + " in its pipes — a cycle could hold here");
                }
                energy = next;
            }
        }
    }

    /** Re-runs one seed; point a debugger here when a property names it. */
    @Test
    void replay() {
        long seed = 1;
        Net net = generate(seed, true);
        checkStep(seed, net, NetworkSolver.solve(net.nodes(), net.branches(), DT, SUCTION));
    }

    // ------------------------------------------------------------------ the laws

    private static void checkStep(long seed, Net net, Result r) {
        List<NodeSpec> nodes = net.nodes();
        List<BranchSpec> branches = net.branches();
        for (int i = 0; i < nodes.size(); i++) {
            NodeSpec node = nodes.get(i);
            double in = r.netInflow()[i];
            if (!Double.isFinite(r.heads()[i]) || !Double.isFinite(in)) {
                fail(seed, "node " + i + " solved to a non-finite value");
            }
            if (node.capacitance() <= 0) {
                // A junction or pump holds nothing: what enters must leave in the same tick.
                if (Math.abs(in) > EPS * scale(branches)) {
                    fail(seed, "junction " + i + " keeps " + in + " mB (Kirchhoff)");
                }
            } else {
                // Implicit Euler: the volume a column gains is exactly its capacitance times its rise.
                double stored = node.capacitance() * (r.heads()[i] - node.head());
                if (Math.abs(stored - in) > EPS * Math.max(1, Math.abs(in))) {
                    fail(seed, "node " + i + " gained " + in + " mB but its head implies " + stored);
                }
                // A column starting full may not take more; one starting empty may not give.
                if (node.head() >= node.ceiling() && in > EPS) {
                    fail(seed, "full node " + i + " received " + in + " mB");
                }
                if (node.head() <= node.floor() && in < -EPS) {
                    fail(seed, "empty node " + i + " gave " + (-in) + " mB");
                }
            }
        }
        for (int e = 0; e < branches.size(); e++) {
            BranchSpec br = branches.get(e);
            double q = r.flows()[e];
            if (!r.active()[e] && Math.abs(q) > EPS) {
                fail(seed, "inactive branch " + e + " carries " + q);
            }
            if (br.allowedSign() != 0 && q * br.allowedSign() < -EPS) {
                fail(seed, "branch " + e + " flows " + q + " against its one-way sign " + br.allowedSign());
            }
        }
    }

    // ------------------------------------------------------------------ the generator

    /**
     * A connected random network: a random tree over 2..32 nodes plus a few extra branches
     * (parallel runs and loops included), roughly half junctions. Reservoirs get a capacity box
     * and sometimes start AT a bound, so the saturation walls are exercised. {@code driven} adds
     * pumps (EMF + forward check valve) and bare check valves.
     */
    private static Net generate(long seed, boolean driven) {
        Random rng = new Random(seed);
        int n = 2 + rng.nextInt(31);
        List<NodeSpec> nodes = new ArrayList<>();
        boolean anyReservoir = false;
        for (int i = 0; i < n; i++) {
            boolean reservoir = rng.nextDouble() < 0.5 || (i == n - 1 && !anyReservoir);
            if (!reservoir) {
                nodes.add(new NodeSpec(0, rng.nextDouble() * 10));
                continue;
            }
            anyReservoir = true;
            double floor = rng.nextDouble() * 6;
            double ceiling = floor + 0.5 + rng.nextDouble() * 6;
            double head = switch (rng.nextInt(6)) {
                case 0 -> floor;
                case 1 -> ceiling;
                default -> floor + rng.nextDouble() * (ceiling - floor);
            };
            double capacitance = 50 + rng.nextDouble() * 4000;
            boolean boxed = rng.nextDouble() < 0.8;
            nodes.add(boxed ? new NodeSpec(capacitance, head, floor, ceiling)
                    : new NodeSpec(capacitance, head));
        }
        List<BranchSpec> branches = new ArrayList<>();
        boolean anyDrive = false;
        for (int i = 1; i < n; i++) branches.add(branch(rng, rng.nextInt(i), i, driven));
        int extra = rng.nextInt(1 + n / 2);
        for (int k = 0; k < extra; k++) {
            int a = rng.nextInt(n), b = rng.nextInt(n);
            if (a != b) branches.add(branch(rng, a, b, driven));
        }
        for (BranchSpec br : branches) anyDrive |= br.emf() != 0 || br.allowedSign() != 0;
        return new Net(nodes, branches, anyDrive);
    }

    private static BranchSpec branch(Random rng, int a, int b, boolean driven) {
        double conductance = 1 + rng.nextDouble() * 240;
        if (driven) {
            double roll = rng.nextDouble();
            if (roll < 0.15) return new BranchSpec(a, b, conductance, 1 + rng.nextDouble() * 16, +1, Double.NaN, 0);
            if (roll < 0.25) return new BranchSpec(a, b, conductance, 0, rng.nextBoolean() ? 1 : -1, Double.NaN, 0);
        }
        return BranchSpec.passive(a, b, conductance);
    }

    // ------------------------------------------------------------------ helpers

    private static List<NodeSpec> advance(List<NodeSpec> nodes, Result r) {
        List<NodeSpec> next = new ArrayList<>(nodes.size());
        for (int i = 0; i < nodes.size(); i++) {
            NodeSpec node = nodes.get(i);
            if (node.capacitance() <= 0) {
                next.add(node);
                continue;
            }
            double head = node.head() + r.netInflow()[i] / node.capacitance();
            next.add(new NodeSpec(node.capacitance(), head, node.floor(), node.ceiling(), head));
        }
        return next;
    }

    private static Net unboxed(Net net) {
        List<NodeSpec> nodes = new ArrayList<>();
        for (NodeSpec node : net.nodes()) nodes.add(new NodeSpec(node.capacitance(), node.head()));
        return new Net(nodes, net.branches(), net.driven());
    }

    private static double energy(List<NodeSpec> nodes) {
        double total = 0;
        for (NodeSpec node : nodes) total += node.capacitance() * node.head() * node.head();
        return total;
    }

    private static double maxFlow(Result r) {
        double max = 0;
        for (double q : r.flows()) max = Math.max(max, Math.abs(q));
        return max;
    }

    private static double scale(List<BranchSpec> branches) {
        double total = 1;
        for (BranchSpec br : branches) total = Math.max(total, br.conductance());
        return total;
    }

    private static void fail(long seed, String what) {
        org.junit.jupiter.api.Assertions.fail("seed " + seed + ": " + what);
    }
}
