package de.devin.pipesnphysics.engine.core;

/**
 * An amount of one fluid — the core's stand-in for a fluid stack. Immutable; a parcel of nothing is
 * always {@link #EMPTY}, whatever kind it was made from, so emptiness never has two spellings.
 *
 * The payload is this parcel's own copy of the fluid's extra data (a temperature, say), opaque to the
 * core. It rides along with the amount; null means the kind's own handle (#96).
 */
public final class Parcel {
    public static final Parcel EMPTY = new Parcel(null, 0, null);

    private final FluidKind kind;
    private final int amount;
    private final Object payload;

    private Parcel(FluidKind kind, int amount, Object payload) {
        this.kind = kind;
        this.amount = amount;
        this.payload = payload;
    }

    public static Parcel of(FluidKind kind, int amount) {
        return of(kind, amount, null);
    }

    public static Parcel of(FluidKind kind, int amount, Object payload) {
        return kind == null || amount <= 0 ? EMPTY : new Parcel(kind, amount, payload);
    }

    public FluidKind kind() { return kind; }

    public int amount() { return amount; }

    /** The parcel's own payload, or the kind's handle when it carries none. */
    public Object payload() {
        return payload != null ? payload : kind == null ? null : kind.handle();
    }

    public boolean isEmpty() { return amount <= 0; }

    public Parcel withAmount(int amount) {
        return of(kind, amount, payload);
    }

    /** Whether a and b are the same fluid (amounts aside). Two empties count as the same. */
    public static boolean same(Parcel a, Parcel b) {
        return a.kind == b.kind;
    }

    /** {@code resident} and {@code incoming} (the same kind) poured together, payloads mixed by the kind. */
    public static Parcel merge(Parcel resident, Parcel incoming) {
        if (resident.isEmpty()) return incoming;
        if (incoming.isEmpty()) return resident;
        int total = resident.amount + incoming.amount;
        if (resident.payload == incoming.payload) return resident.withAmount(total);
        Object mixed = resident.kind.mix(resident.payload(), resident.amount, incoming.payload(), incoming.amount);
        return of(resident.kind, total, mixed);
    }

    public boolean lighterThanAir() {
        return kind != null && kind.lighterThanAir();
    }

    @Override
    public String toString() {
        return isEmpty() ? "empty" : amount + " mB " + kind;
    }
}
