package de.devin.pipesnphysics.engine.flow;

/**
 * Which settle path examined an edge this tick — the difference between "the engine weighed
 * this run and decided nothing should move" and "no code looked at it at all".
 *
 * Quiescence is this engine's dominant failure mode AND its most common correct answer, so the
 * two are indistinguishable from the outside: a bail written for one reason silently swallows
 * every other state that reaches it, and an early return emits no flow, no stall reason and no
 * tag. Every such bail therefore names itself here, {@code /pipegraph} prints the ones that
 * mean a run was skipped rather than judged, and the next "why does this not flow" report
 * answers itself in the dump instead of in a code read.
 *
 * The values are in {@code SettlingRun.settle()}'s own order — each one is a return in that
 * method — so the set of settle bails is enumerable rather than something to go find.
 */
public enum SettleNote {
    /** The brigade owns this edge (it flowed): top-up and shed only, no resting profile. */
    FLOWING,
    /** Two fluids met at a boundary; the run stood down for the reaction. */
    COLLIDED,
    /** A fill-only GAS line: its packing target is a display field the mirrored frame cannot read. */
    HELD_GAS,
    /** Zero cells — a wire has no column to settle; only a pump can cross it. */
    WIRE,
    /** A sealed primed column: every cell full, both ends submerged, held by design. */
    SEALED,
    /** Neither end offered a resting line — plain gravity pooling, plus any pump pushing in. */
    NO_DATUM,
    /** Settled against the full hydrostatic profile: the ordinary path. */
    PROFILE
}
