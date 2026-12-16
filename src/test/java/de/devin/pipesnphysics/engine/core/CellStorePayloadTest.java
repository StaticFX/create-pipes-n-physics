package de.devin.pipesnphysics.engine.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** A cell keeps each parcel's payload and asks the kind to mix two of them (#96). */
class CellStorePayloadTest {
    private static final FluidKind WATER = new FluidKind("water", false, "plain",
            (resident, residentMb, incoming, incomingMb) -> resident + "+" + incoming + "@" + residentMb + ":" + incomingMb);

    @Test
    void payloadSurvivesAMoveBetweenCells() {
        CellStore from = cell();
        CellStore to = cell();
        from.insert(Parcel.of(WATER, 200, "hot"), 200);
        from.moveInto(to, 150);
        assertEquals("hot", to.fluid().payload());
        assertEquals("hot", from.fluid().payload());
    }

    @Test
    void differentPayloadsAreMixedByTheKind() {
        CellStore cell = cell();
        cell.insert(Parcel.of(WATER, 100, "cold"), 100);
        cell.insert(Parcel.of(WATER, 50, "hot"), 50);
        assertEquals(150, cell.amount());
        assertEquals("cold+hot@100:50", cell.fluid().payload());
    }

    @Test
    void aParcelWithoutPayloadReadsTheKindsHandle() {
        CellStore cell = cell();
        cell.insert(Parcel.of(WATER, 100), 100);
        cell.insert(Parcel.of(WATER, 100), 100);
        assertSame("plain", cell.fluid().payload());
    }

    private static CellStore cell() {
        return new CellStore(new CellSlot() {
            private Parcel content = Parcel.EMPTY;
            private int flow;

            @Override public Parcel content() { return content; }
            @Override public void setContent(Parcel content) { this.content = content; }
            @Override public int flowData() { return flow; }
            @Override public void setFlowData(int data) { flow = data; }
            @Override public void sync() {}
        }, 250);
    }
}
