package de.devin.pipesnphysics.engine.core;

/**
 * One distinct fluid — its type AND whatever extra data rides on it — as the core sees it.
 *
 * Kinds are INTERNED by the adapter that makes them, one instance per distinct fluid, so two kinds
 * are the same fluid exactly when they are the same object: reference equality is the whole of
 * "same fluid, same components", and the core cannot get it subtly wrong the way a hand-built probe
 * stack once did (#90 — a probe missing a component another mod added never matched the real drain).
 * {@code handle} is the adapter's own representation, opaque here.
 */
public final class FluidKind {
    private final String name;
    private final boolean lighterThanAir;
    private final Object handle;

    public FluidKind(String name, boolean lighterThanAir, Object handle) {
        this.name = name;
        this.lighterThanAir = lighterThanAir;
        this.handle = handle;
    }

    public String name() { return name; }

    /** Whether it rises rather than falls — a gas, which settles in the mirrored frame. */
    public boolean lighterThanAir() { return lighterThanAir; }

    public Object handle() { return handle; }

    @Override
    public String toString() { return name; }
}
