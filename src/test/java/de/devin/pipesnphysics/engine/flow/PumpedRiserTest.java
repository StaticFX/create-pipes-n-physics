package de.devin.pipesnphysics.engine.flow;

import de.devin.pipesnphysics.engine.PumpState;
import de.devin.pipesnphysics.engine.core.Cell;
import de.devin.pipesnphysics.engine.core.Edge;
import de.devin.pipesnphysics.engine.core.Face;
import de.devin.pipesnphysics.engine.core.Graph;
import de.devin.pipesnphysics.engine.core.Node;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Issue #84: a pump lifting fluid up a riser showed every riser cell only partly full while it
 * flowed. Fluid cannot be lifted up a pipe as a shallow stream — a climbing pipe carries a full
 * column — so once the column reaches the sink, every riser cell must be full while it still flows.
 */
class PumpedRiserTest {
    @Test
    void aSlowPumpedRiserCarriesAFullColumn() {
        // full tank (0,0,0) → pump at (1,0,0) pushing EAST → (2,0,0) then straight up (2,1..4,0)
        // into an empty tank entered from below at (2,5,0).
        Node source = new Node(0, new Cell(0, 0, 0), Node.Kind.HANDLER, 0, null, null, null, null);
        Node pump = new Node(1, new Cell(1, 0, 0), Node.Kind.PUMP, 0, Face.EAST, null, null, null);
        Node sink = new Node(2, new Cell(2, 5, 0), Node.Kind.HANDLER, 5, null, null, null, null);
        List<Cell> riser = List.of(new Cell(2, 1, 0), new Cell(2, 2, 0), new Cell(2, 3, 0), new Cell(2, 4, 0));
        Edge suction = new Edge(0, 0, 1, List.of());
        Edge outlet = new Edge(1, 1, 2, List.of(new Cell(2, 0, 0), riser.get(0), riser.get(1), riser.get(2), riser.get(3)));
        TestWorld world = new TestWorld(new Graph(List.of(source, pump, sink), List.of(suction, outlet)));
        TestWorld.Tank full = new TestWorld.Tank(-0.5, 1, 8000, 8000);
        full.pos = source.pos();
        TestWorld.Tank empty = new TestWorld.Tank(4.5, 1, 8000, 0);
        empty.pos = sink.pos();
        world.tanks.put(0, full);
        world.tanks.put(2, empty);
        // 32 RPM at the stock 0.25 blocks/RPM: 8 blocks of head, ~10 mB/t up a ~5-block lift — a
        // plug depth of ~40 mB, so a shallow-stream riser would read ~16% full.
        world.pumps.put(1, new PumpState(true, 8, Face.EAST, 4, true));

        for (int tick = 0; tick < 2000 && empty.amount < 200; tick++) world.tickSolved();
        assertTrue(empty.amount >= 200, "the pump never delivered up the riser (sink " + empty.amount + ")");
        for (int tick = 0; tick < 20; tick++) {
            world.tickSolved();
            for (Cell cell : riser) {
                int held = world.slots.get(cell).content.amount();
                if (held < TestWorld.CELL_CAPACITY - 10) {
                    fail("riser cell " + cell.toShortString() + " holds " + held + " of " + TestWorld.CELL_CAPACITY
                            + " mB while the pump lifts through it — a climbing pipe carries a full column");
                }
            }
        }
    }
}
