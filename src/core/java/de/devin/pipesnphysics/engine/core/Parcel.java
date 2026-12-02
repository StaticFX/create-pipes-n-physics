package de.devin.pipesnphysics.engine.core;

/**
 * An amount of one fluid — the core's stand-in for a fluid stack. Immutable; a parcel of nothing is
 * always {@link #EMPTY}, whatever kind it was made from, so emptiness never has two spellings.
 */
public final class Parcel {
    public static final Parcel EMPTY = new Parcel(null, 0);

    private final FluidKind kind;
    private final int amount;

    private Parcel(FluidKind kind, int amount) {
        this.kind = kind;
        this.amount = amount;
    }

    public static Parcel of(FluidKind kind, int amount) {
        return kind == null || amount <= 0 ? EMPTY : new Parcel(kind, amount);
    }

    public FluidKind kind() { return kind; }

    public int amount() { return amount; }

    public boolean isEmpty() { return amount <= 0; }

    public Parcel withAmount(int amount) {
        return of(kind, amount);
    }

    /** Whether a and b are the same fluid (amounts aside). Two empties count as the same. */
    public static boolean same(Parcel a, Parcel b) {
        return a.kind == b.kind;
    }

    public boolean lighterThanAir() {
        return kind != null && kind.lighterThanAir();
    }

    @Override
    public String toString() {
        return isEmpty() ? "empty" : amount + " mB " + kind;
    }
}
