package de.devin.pipesnphysics.engine.flow;

import de.devin.pipesnphysics.engine.core.Cell;
import de.devin.pipesnphysics.engine.core.Face;
import de.devin.pipesnphysics.engine.core.FluidKind;
import de.devin.pipesnphysics.engine.core.Parcel;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Per-tick endpoint rules of Reservoir that no rig can pin down cheaply. */
class ReservoirTest {
    private static final FluidKind WATER = TestWorld.WATER;

    @Test
    void openEndYieldCapsTheTickNotEachDraw() {
        Fake mouth = new Fake(true, 600, 5000);
        Reservoir reservoir = new Reservoir(mouth, 1000);
        assertEquals(400, reservoir.drain(Parcel.of(WATER, 1), 400).amount());
        assertEquals(200, reservoir.drain(Parcel.of(WATER, 1), 600).amount());
        assertEquals(0, reservoir.drain(Parcel.of(WATER, 1), 600).amount());
    }

    @Test
    void refundUndoesTheDetectorButNeverCreditsTheLedger() {
        Fake tank = new Fake(false, 1000, 1000);
        Reservoir reservoir = new Reservoir(tank, 1000);
        Parcel got = reservoir.drain(Parcel.of(WATER, 1), 300);
        reservoir.refund(got, 100);
        assertEquals(-300, tank.moved);
        assertEquals(100, tank.refunded);
    }

    /** A plain water vessel; an open end gives up to its body, like a mouth over a lake. */
    private static final class Fake implements Vessel {
        private final boolean openEnd;
        private final int yield;
        private int amount;
        int moved;
        int refunded;

        Fake(boolean openEnd, int yield, int amount) {
            this.openEnd = openEnd;
            this.yield = yield;
            this.amount = amount;
        }

        @Override public Parcel drain(Parcel wanted, boolean simulate) {
            int n = Math.min(wanted.amount(), amount);
            if (!simulate) amount -= n;
            return Parcel.of(WATER, n);
        }
        @Override public int fill(Parcel offered, boolean simulate) {
            if (!simulate) amount += offered.amount();
            return offered.amount();
        }
        @Override public boolean holds(FluidKind kind) { return kind == WATER && amount > 0; }
        @Override public boolean allows(Parcel fluid) { return true; }
        @Override public void recordMoved(int signedMb) { moved += signedMb; }
        @Override public void recordRefunded(int mb) { refunded += mb; }
        @Override public void delivered() {}
        @Override public boolean present() { return true; }
        @Override public boolean isOpenEnd() { return openEnd; }
        @Override public boolean isInfiniteSource() { return false; }
        @Override public boolean isFiniteReservoir() { return !openEnd; }
        @Override public boolean isBottomlessSink() { return false; }
        @Override public boolean isEmpty() { return yield <= 0; }
        @Override public Parcel contents() { return Parcel.of(WATER, yield); }
        @Override public int contentMb() { return yield; }
        @Override public double capacitance() { return 1000; }
        @Override public double renderedSurface(int deltaMb) { return 0; }
        @Override public double drawSurface(int deltaMb) { return 0; }
        @Override public double drawHead(boolean gas, int deltaMb) { return 0; }
        @Override public double gasSurface(int deltaMb) { return 0; }
        @Override public boolean holdsSeveralFluids() { return false; }
        @Override public List<Parcel> heldFluids() { return List.of(Parcel.of(WATER, yield)); }
        @Override public double head(boolean gas) { return 0; }
        @Override public double fullHead(boolean gas) { return 0; }
        @Override public double baseY() { return 0; }
        @Override public double span() { return 1; }
        @Override public double fillFraction() { return 0.5; }
        @Override public boolean givesFromAnyLevel() { return true; }
        @Override public boolean receiveOnly() { return false; }
        @Override public Cell accessPos() { return null; }
        @Override public Face accessFace() { return null; }
    }
}
