package de.devin.pipesnphysics.engine.core;

/**
 * One pipe cell's fluid store: it holds ONE fluid up to its capacity and never mixes, and its
 * mutations batch into a single {@link #flush} sync. Every move the executor makes between cells
 * goes through {@link #moveInto}, the one place the extract/insert pair is clamped and executed.
 */
public final class CellStore {
    private final CellSlot slot;
    private final int capacity;
    private boolean dirty;

    public CellStore(CellSlot slot, int capacity) {
        this.slot = slot;
        this.capacity = capacity;
    }

    public Parcel fluid() {
        return slot.content();
    }

    public int amount() {
        return slot.content().amount();
    }

    public int capacity() {
        return capacity;
    }

    /** Free capacity for {@code fluid}: the rest of the cell if empty or same fluid, else 0. */
    public int room(Parcel fluid) {
        Parcel current = slot.content();
        if (current.isEmpty()) return capacity;
        if (!Parcel.same(current, fluid)) return 0;
        return Math.max(0, capacity - current.amount());
    }

    /** Add up to {@code amount} of {@code fluid}, returning what actually fit (never mixes). */
    public int insert(Parcel fluid, int amount) {
        int fit = Math.min(amount, room(fluid));
        if (fit <= 0) return 0;
        Parcel current = slot.content();
        slot.setContent(current.isEmpty()
                ? fluid.withAmount(fit)
                : current.withAmount(current.amount() + fit));
        dirty = true;
        return fit;
    }

    /** Shift up to {@code amount} of this cell's fluid into {@code to}, returning the mB moved. */
    public int moveInto(CellStore to, int amount) {
        if (amount() <= 0) return 0;
        int move = Math.min(amount, Math.min(amount(), to.room(fluid())));
        if (move <= 0) return 0;
        int inserted = to.insert(extract(move), move);
        if (inserted != move) {
            CoreLog.warn("Pipe cell move mismatch: extracted " + move + " but inserted " + inserted);
        }
        return move;
    }

    /** Remove up to {@code amount} of the stored fluid, returning what came out. */
    public Parcel extract(int amount) {
        Parcel current = slot.content();
        int take = Math.min(amount, current.amount());
        if (take <= 0) return Parcel.EMPTY;
        Parcel out = current.withAmount(take);
        slot.setContent(current.withAmount(current.amount() - take));
        dirty = true;
        return out;
    }

    /** Stamp the cosmetic flow direction (null = rest) + rate, deadbanded so steady flow stays quiet. */
    public void setFlow(Face face, double cellsPerTick) {
        int fresh = face == null && cellsPerTick <= 0 ? 0 : FlowStamp.encode(face, cellsPerTick);
        int stored = slot.flowData();
        if (stored == fresh || FlowStamp.onlyRateJitter(stored, fresh)) return;
        slot.setFlowData(fresh);
        dirty = true;
    }

    public int flowData() {
        return slot.flowData();
    }

    public void clearFlow() {
        if (slot.flowData() == 0) return;
        slot.setFlowData(0);
        dirty = true;
    }

    /** Send one sync/save for all changes since the last flush. */
    public void flush() {
        if (!dirty) return;
        dirty = false;
        slot.sync();
    }
}
