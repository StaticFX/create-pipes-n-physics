package de.devin.pipesnphysics.engine.flow;

import de.devin.pipesnphysics.engine.Solution;
import de.devin.pipesnphysics.engine.core.Cell;
import de.devin.pipesnphysics.engine.core.Edge;
import de.devin.pipesnphysics.engine.core.Graph;
import de.devin.pipesnphysics.engine.core.Node;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #86: a pipe discharging into a vessel whose surface stands below the opening pours out AT the
 * opening, so how deep the empty vessel goes beneath it must not change the flow. The same source,
 * the same inlet, a 1-tall and a 5-tall empty sink: the solved flow is the same.
 */
class FreeOutfallTest {
    /** A full 1-tall source at y=5, one pipe cell, and an empty sink entered through its block at y=5. */
    private static double flowInto(int sinkBlocksBelowInlet) {
        Node source = new Node(0, new Cell(0, 5, 0), Node.Kind.HANDLER, 5, null, null, null, null);
        Node sink = new Node(1, new Cell(2, 5, 0), Node.Kind.HANDLER, 5, null, null, null, null);
        Edge run = new Edge(0, 0, 1, List.of(new Cell(1, 5, 0)));
        TestWorld world = new TestWorld(new Graph(List.of(source, sink), List.of(run)));
        TestWorld.Tank full = new TestWorld.Tank(4.5, 1, 8000, 8000);
        full.pos = source.pos();
        int height = 1 + sinkBlocksBelowInlet;
        TestWorld.Tank empty = new TestWorld.Tank(4.5 - sinkBlocksBelowInlet, height, 8000 * height, 0);
        empty.pos = sink.pos();
        world.tanks.put(0, full);
        world.tanks.put(1, empty);
        Solution solution = world.solve();
        assertTrue(!solution.passes().isEmpty(), "nothing flowed into an empty sink");
        return solution.passes().getFirst().edgeFlow()[0];
    }

    @Test
    void anEmptySinksDepthBelowTheInletDoesNotPullHarder() {
        double shallow = flowInto(0);
        double deep = flowInto(4);
        assertTrue(shallow > 0, "the source must drain into the sink");
        // Within 1%: the implicit step still lets a smaller sink's level rise more within the tick.
        assertEquals(shallow, deep, shallow * 0.01, "a 5-tall sink drew " + deep + " mB/t where a 1-tall one drew "
                + shallow + " through the same inlet — the depth below the opening must not matter");
    }
}
