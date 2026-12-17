package de.devin.pipesnphysics.engine.flow;

import de.devin.pipesnphysics.engine.core.Cell;
import de.devin.pipesnphysics.engine.core.Face;
import de.devin.pipesnphysics.engine.core.FluidKind;
import de.devin.pipesnphysics.engine.core.Parcel;

import java.util.List;

/**
 * One endpoint of a network — a tank, a machine, an open mouth, a hose pulley — as the solve and
 * the executor need it: what fluid it can hand over or take, and where its surface stands. The game
 * adapts its own handlers onto this; the executor's {@link Reservoir} adds the per-tick budgets and
 * lip caps. ONE vessel per physical endpoint per tick: a multiblock tank reached from several nodes
 * is the same object at each, and the engine keys endpoint identity on that object.
 *
 * Every fluid exchange goes through {@link #drain}/{@link #fill} with a SIMULATE flag and is
 * matched on {@link FluidKind} identity; whatever bookkeeping an exchange owes the game world
 * (learning relays, latching a spilled mouth or an output pulley) is the adapter's business.
 */
public interface Vessel {
    /** Draw up to {@code wanted} out, returning what came (or would come) out — only that fluid, never another. */
    Parcel drain(Parcel wanted, boolean simulate);

    /** Offer {@code offered}, returning the mB accepted (or that would be). */
    int fill(Parcel offered, boolean simulate);

    /** Whether any of its tanks currently holds this fluid — asked of the tanks, never of a drain. */
    boolean holds(FluidKind kind);

    /** Whether every registered veto lets this endpoint take part in moving this fluid. */
    boolean allows(Parcel fluid);

    /** Report fluid the executor moved in (+) or out (−) of it. */
    void recordMoved(int signedMb);

    /** Report fluid a refund put back after a drain; it never really left, so no relay ledger credit. */
    void recordRefunded(int mb);

    /**
     * The network really DELIVERED into it (not a refund of what it just gave): an open mouth latches
     * as having spilled, a hose pulley pins itself an output.
     */
    void delivered();

    /** Whether the handler behind it is reachable at all this tick. */
    boolean present();

    // ---------------------------------------------------------------- the column

    boolean isOpenEnd();

    boolean isInfiniteSource();

    boolean isFiniteReservoir();

    /** Receive-only with no bottom: an output pulley or relay, or an outlet mouth. */
    boolean isBottomlessSink();

    boolean isEmpty();

    Parcel contents();

    int contentMb();

    double capacitance();

    // Surfaces are read as if the vessel held deltaMb more (negative: less) than when the tick
    // began — what the executor has moved in and out of it since. Every exchange then sees the
    // level the previous one left; reading the tick's frozen start instead let two pipes at one
    // small vessel's waterline both draw toward the old level, overshoot, and pour back the next
    // tick, forever (found by SettlePropertyTest).

    double renderedSurface(int deltaMb);

    double drawSurface(int deltaMb);

    double drawHead(boolean gas, int deltaMb);

    double gasSurface(int deltaMb);

    /** Whether more than one fluid sits in it (counted over every tank, drainable or not). */
    boolean holdsSeveralFluids();

    /** Every distinct fluid it would hand over. */
    List<Parcel> heldFluids();

    /** The solver head: the surface the player sees (mirrored for a gas) — the settle's own datum. */
    double head(boolean gas);

    /** The head it would have full — the solver's capacity ceiling, on the same datum. */
    double fullHead(boolean gas);

    /** The column's bottom elevation. */
    double baseY();

    /** The column's height in world blocks. */
    double span();

    double fillFraction();

    /**
     * Whether it may give through any opening at any fill — a basin is an open bowl, a declared
     * multi-port machine's summed fill says nothing about its ports. Owner rule: such a vessel is
     * never walled by an opening, and the free-outfall correction does not apply to its flow either.
     */
    boolean givesFromAnyLevel();

    /** A role declared receive-only: it takes fluid and never gives it back. */
    boolean receiveOnly();

    /** The block a pipe reaches it through, and the face it is reached on (null = any side). */
    Cell accessPos();

    Face accessFace();
}
