package de.devin.pipesnphysics.engine.flow;

import de.devin.pipesnphysics.engine.EdgeStatics;
import de.devin.pipesnphysics.engine.FluidSolve;
import de.devin.pipesnphysics.engine.PumpState;
import de.devin.pipesnphysics.engine.Solution;
import de.devin.pipesnphysics.engine.core.Cell;
import de.devin.pipesnphysics.engine.core.CellSlot;
import de.devin.pipesnphysics.engine.core.Edge;
import de.devin.pipesnphysics.engine.core.Face;
import de.devin.pipesnphysics.engine.core.Graph;
import de.devin.pipesnphysics.engine.core.Node;
import de.devin.pipesnphysics.engine.core.Parcel;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression tests for Issue #101: tanks and pipes on a moving, accelerating, or spinning Sable
 * contraption must share ONE effective-elevation frame. When only tanks are shifted, a tank's
 * draw surface drops below its own unshifted pipe lip and pumps/centrifuges stall.
 */
class MotionFrameInvarianceTest {
    /**
     * A {@link FlowSite} wrapper that applies a per-cell motion head shift to every pipe elevation
     * (centerY, windowBottomY, lipY, drawLipY) — mirroring {@code MotionHead.effectiveY} in the game.
     */
    private static final class ShiftedSite implements FlowSite {
        private final TestWorld delegate;
        private final ToDoubleFunction<Cell> shiftOf;

        ShiftedSite(TestWorld delegate, ToDoubleFunction<Cell> shiftOf) {
            this.delegate = delegate;
            this.shiftOf = shiftOf;
        }

        private double effectiveY(Cell pos) {
            return pos.y() + shiftOf.applyAsDouble(pos);
        }

        @Override public CellSlot slotAt(Cell pos) { return delegate.slotAt(pos); }
        @Override public double centerY(Cell pos) { return effectiveY(pos); }
        @Override public double windowBottomY(Cell pos) {
            double bottom = effectiveY(pos) - 0.5;
            return delegate.vertical.contains(pos) ? bottom : bottom + TestWorld.BORE_BOTTOM;
        }
        @Override public double windowHeight(Cell pos) { return delegate.windowHeight(pos); }
        @Override public double windowFill(Cell pos, double line) {
            return Math.clamp((line - windowBottomY(pos)) / windowHeight(pos), 0, 1);
        }
        @Override public double lipY(Cell pos) {
            double bottom = effectiveY(pos) - 0.5;
            return delegate.vertical.contains(pos) ? bottom : bottom + TestWorld.LIP_BOTTOM;
        }
        @Override public double drawLipY(Cell opening, boolean pumpPulls, boolean gas) {
            if (!gas) return pumpPulls ? effectiveY(opening) - 0.5 : lipY(opening);
            double top = effectiveY(opening) + 0.5;
            if (pumpPulls) return -top;
            return -(delegate.vertical.contains(opening) ? top : top - TestWorld.LIP_BOTTOM);
        }
        @Override public boolean admits(Cell runCell, Cell node, Parcel fluid) { return true; }
        @Override public boolean conducts(Cell from, Cell to, Parcel fluid) { return true; }
        @Override public boolean conductsAlong(List<Cell> path, Parcel fluid) { return true; }
        @Override public boolean fluidReachesPipe(Cell vessel, Cell opening, double fillFraction) { return true; }
        @Override public boolean pumpRunning(Node pump) { return delegate.pumpRunning(pump); }
        @Override public int pumpFlowCapMb(Node pump) { return delegate.pumpFlowCapMb(pump); }
    }

    private static Solution solveAndExecute(TestWorld world, ShiftedSite site) {
        FluidSolve.Columns columns = new FluidSolve.Columns();
        world.tanks.forEach((index, tank) -> columns.add(index, tank.snapshot()));

        Map<Integer, EdgeStatics> statics = new HashMap<>();
        for (Edge edge : world.graph.edges()) {
            double crestHeight = Double.NaN, crestPos = 0;
            Cell crestCell = null;
            boolean crestWet = true, split = false;
            Parcel carrying = Parcel.EMPTY;
            for (int i = 0; i < edge.pipes().size(); i++) {
                Cell cell = edge.pipes().get(i);
                double cellY = site.centerY(cell);
                Parcel held = world.slots.get(cell).content;
                if (Double.isNaN(crestHeight) || cellY > crestHeight) {
                    crestHeight = cellY;
                    crestPos = (i + 1.0) / (edge.length() + 1);
                    crestCell = cell;
                    crestWet = !held.isEmpty();
                }
                if (held.isEmpty()) continue;
                if (carrying.isEmpty()) carrying = held.withAmount(1);
                else split |= !Parcel.same(carrying, held);
            }
            double crestFloor = crestCell != null ? site.lipY(crestCell) : Double.NaN;
            statics.put(edge.index(), new EdgeStatics(1, crestHeight, crestFloor, crestPos, crestWet, carrying, split));
        }

        Solution solution = FluidSolve.solve(new FluidSolve.Input(
                world.graph, columns, world.pumps, statics, site, TestWorld.params(), kind -> 1000));
        Map<Integer, Vessel> vessels = new HashMap<>();
        world.tanks.forEach((index, tank) -> vessels.put(index, tank.snapshot()));
        FlowExecution.run(new FlowNetwork(world.graph, site, vessels, TestWorld.params()),
                Plan.of(solution, world.graph.edges().size()));
        return solution;
    }

    /**
     * When BOTH tanks and pipes share the same uniform motion head shift (e.g. a tank+pump pair
     * sitting at an off-center position on a moving/accelerating/spinning craft), the pump must
     * keep drawing and delivering normally instead of stalling on a mismatched draw lip.
     */
    @Test
    void pumpKeepsDeliveringWhenTankAndPipesShareMotionShift() {
        double uniformShift = -5.0; // equivalent to ~10 m/s centrifuge or 5-block momentum offset
        Node source = new Node(0, new Cell(0, 0, 0), Node.Kind.HANDLER, 0, null, null, null, null);
        Node pump = new Node(1, new Cell(1, 0, 0), Node.Kind.PUMP, 0, Face.EAST, null, null, null);
        Node sink = new Node(2, new Cell(3, 0, 0), Node.Kind.HANDLER, 0, null, null, null, null);
        Edge suction = new Edge(0, 0, 1, List.of());
        Edge outlet = new Edge(1, 1, 2, List.of(new Cell(2, 0, 0)));

        TestWorld world = new TestWorld(new Graph(List.of(source, pump, sink), List.of(suction, outlet)));
        TestWorld.Tank full = new TestWorld.Tank(-0.5 + uniformShift, 1, 8000, 8000);
        full.pos = source.pos();
        TestWorld.Tank empty = new TestWorld.Tank(-0.5 + uniformShift, 1, 8000, 0);
        empty.pos = sink.pos();
        world.tanks.put(0, full);
        world.tanks.put(2, empty);
        world.pumps.put(1, new PumpState(true, 8, Face.EAST, 4, true));

        ShiftedSite sharedFrame = new ShiftedSite(world, cell -> uniformShift);
        for (int tick = 0; tick < 60; tick++) solveAndExecute(world, sharedFrame);

        assertTrue(empty.amount > 500,
                "pump must deliver when tank and pipes share the same motion shift, got sink=" + empty.amount);
        assertTrue(full.amount < 7500,
                "source tank must drain when tank and pipes share the same motion shift, got source=" + full.amount);
    }

    /**
     * On a spinning centrifuge (radial potential -0.5 * (omega * r)^2 / g), an inner tank at r = 2
     * connected radially through pipes to an outer tank at r = 6 must fling its fluid outward
     * instead of having its surface drop below an unshifted adjacent pipe lip.
     */
    @Test
    void centrifugeFlingsFluidOutwardWithoutLipStall() {
        double omega = 3.0; // rad/s; at r = 2, shift = -1.84 blocks (would drop 1-tall tank below unshifted lip!)
        ToDoubleFunction<Cell> radialShift = cell -> {
            double r = cell.x();
            return -0.5 * (omega * r) * (omega * r) / 9.8;
        };

        Node innerNode = new Node(0, new Cell(2, 0, 0), Node.Kind.HANDLER, 0, null, null, null, null);
        Node outerNode = new Node(1, new Cell(6, 0, 0), Node.Kind.HANDLER, 0, null, null, null, null);
        Edge radialRun = new Edge(0, 0, 1, List.of(new Cell(3, 0, 0), new Cell(4, 0, 0), new Cell(5, 0, 0)));

        TestWorld world = new TestWorld(new Graph(List.of(innerNode, outerNode), List.of(radialRun)));
        TestWorld.Tank inner = new TestWorld.Tank(-0.5 + radialShift.applyAsDouble(innerNode.pos()), 1, 8000, 6000);
        inner.pos = innerNode.pos();
        TestWorld.Tank outer = new TestWorld.Tank(-0.5 + radialShift.applyAsDouble(outerNode.pos()), 1, 8000, 0);
        outer.pos = outerNode.pos();
        world.tanks.put(0, inner);
        world.tanks.put(1, outer);

        ShiftedSite centrifugeFrame = new ShiftedSite(world, radialShift);
        for (int tick = 0; tick < 120; tick++) solveAndExecute(world, centrifugeFrame);

        assertTrue(outer.amount > 1000,
                "centrifuge must fling fluid from inner tank (r=2) to outer tank (r=6), got outer=" + outer.amount);
        assertTrue(inner.amount < 5000,
                "inner tank must drain outward on a spinning centrifuge, got inner=" + inner.amount);
    }
}
