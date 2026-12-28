package de.devin.pipesnphysics.engine.flow;

import de.devin.pipesnphysics.engine.core.Parcel;

/**
 * One fluid endpoint for one executed tick: a tank/basin/machine, an open pipe mouth, or a hose
 * pulley, wrapped so the rest of the executor can just {@link #drain} and {@link #fill}.
 *
 * All the endpoint rules of the old transfer layer live HERE and nowhere else: the shared
 * per-tick {@code MAX_FLOW_PER_ENDPOINT} budgets (one give and one take budget per physical
 * reservoir — a multiblock tank reached from several nodes shares one {@code Reservoir}), the
 * lip drain cap a flowing pass installs ({@link #capDrawAtLip}), SIMULATE-then-EXECUTE on
 * every handler exchange (a stale plan degrades to a smaller move, never an error), the
 * open-end intake yield clamp, and the spill/pulley-output latches stamped on delivery.
 */
public final class Reservoir {
    /** The last few mB may leave in one go, so columns drain to genuinely empty (shared dregs rule). */
    static final int DREGS_MB = 4;

    private final Vessel column;
    private int giveRemaining;
    private int takeRemaining;
    /**
     * mB moved in (+) and out (−) of this vessel so far this tick. Its surfaces are read at this
     * offset, so the settle and the brigade see the level each exchange leaves (Gauss-Seidel), not
     * the tick's frozen start — the stale reading was a period-2 limit cycle on small vessels.
     */
    private int netMb;
    /** mB drawn out this tick, net of refunds: an open end's yield caps the TICK, not each call. */
    private int drawnMb;
    /** The lip cap per FRAME: a tank with a gas over its liquid gives each through its own surface. */
    private final Lip liquidLip = new Lip();
    private final Lip gasLip = new Lip();

    private static final class Lip {
        double capMb = Double.MAX_VALUE;
        double y = Double.NEGATIVE_INFINITY;
    }

    private Lip lipFor(boolean gas) {
        return gas ? gasLip : liquidLip;
    }

    Reservoir(Vessel column, int maxFlowPerEndpoint) {
        this.column = column;
        this.giveRemaining = maxFlowPerEndpoint;
        this.takeRemaining = maxFlowPerEndpoint;
    }

    /**
     * Draw up to {@code amount} of {@code fluid} out of this reservoir, returning what really
     * came out. A one-way SINK gives nothing. An open end gives only its own precomputed per-tick
     * yield (Create's drain would return the REQUESTED amount even when the body holds less —
     * fluid from nothing) and only its own fluid (a foreign-fluid probe corrupts the mouth buffer).
     */
    Parcel drain(Parcel fluid, int amount) {
        if (column.isBottomlessSink() || vetoed(fluid)) return Parcel.EMPTY;
        if (column.isOpenEnd()) {
            if (!Parcel.same(column.contents(), fluid)) return Parcel.EMPTY;
            amount = Math.min(amount, column.contentMb() - drawnMb);
        }
        Lip lip = lipFor(fluid.lighterThanAir());
        int budget = (int) Math.min(amount, Math.min(giveRemaining, lip.capMb));
        if (budget <= 0) return Parcel.EMPTY;
        if (!column.present()) return Parcel.EMPTY;
        Parcel probed = column.drain(fluid.withAmount(budget), true);
        int drainable = Math.min(budget, probed.amount());
        if (drainable <= 0) return Parcel.EMPTY;
        Parcel moved = column.drain(fluid.withAmount(drainable), false);
        if (moved.isEmpty()) return Parcel.EMPTY;
        giveRemaining -= moved.amount();
        netMb -= moved.amount();
        drawnMb += moved.amount();
        lip.capMb -= moved.amount(); // the lip cap is per TICK, however many draws share it
        column.recordMoved(-moved.amount());
        return moved;
    }

    /**
     * Pour up to {@code amount} of {@code fluid} into this reservoir, returning what it really
     * accepted. A one-way SOURCE takes nothing. A delivery into an open end is a spill (latches
     * the anti-reclaim cooldown); one into a hose pulley pins it as a one-way output sink.
     */
    int fill(Parcel fluid, int amount) {
        if (column.isInfiniteSource() || vetoed(fluid)) return 0;
        amount = Math.min(amount, takeRemaining);
        if (amount <= 0) return 0;
        if (!column.present()) return 0;
        int accept = column.fill(fluid.withAmount(amount), true);
        int want = Math.min(amount, accept);
        if (want <= 0) return 0;
        int filled = column.fill(fluid.withAmount(want), false);
        if (filled <= 0) return 0;
        takeRemaining -= filled;
        netMb += filled;
        column.recordMoved(filled);
        column.delivered();
        return filled;
    }

    /**
     * How much of this fluid the column could still give, ignoring the per-tick budgets — a
     * budget-free SIMULATE probe (like {@link #rejects}) for "will more ever come" questions.
     * A self-refilling source (intake mouth, pulley, relay) always answers in full; a plain
     * outlet mouth never supplies. A LIP-gated column answers only the volume above its draw
     * lip — the raw handler knows nothing of the lip, so a tank resting at its aperture read
     * as a bottomless supply and {@code columnFullyArrived} never fired: the depth gate then
     * parked the lip-cap dribble in the head cell forever while the sink starved (the
     * "flows shortly, stops" limit cycle at the lip equilibrium).
     */
    int probeSupply(Parcel fluid, int amount) {
        if (vetoed(fluid)) return 0;
        if (column.isInfiniteSource()) return amount;
        if (column.isBottomlessSink()) return 0;
        if (!column.present()) return 0;
        int supply = column.drain(fluid.withAmount(amount), true).amount();
        boolean gas = fluid.lighterThanAir();
        double lipY = lipFor(gas).y;
        if (lipY == Double.NEGATIVE_INFINITY) return supply;
        int aboveLip = (int) Math.max(0, column.capacitance() * (column.drawHead(gas, netMb) - lipY));
        return Math.min(supply, aboveLip);
    }

    /** How much the sink side would still accept this tick (probe, no fluid moves). */
    int probeFill(Parcel fluid, int amount) {
        if (column.isInfiniteSource() || vetoed(fluid)) return 0; // kept in step with fill
        amount = Math.min(amount, takeRemaining);
        if (amount <= 0) return 0;
        if (!column.present()) return 0;
        return Math.min(amount, column.fill(fluid.withAmount(amount), true));
    }

    /**
     * Refund fluid a two-phase move could not place after all (never void silently). This
     * deliberately bypasses the take budget and the spill/pulley latches — the fluid never
     * really left — and it must UNDO the drain's bookkeeping: the give budget comes back, and
     * the relay detector is told, or the refund would read as a spontaneous gain and demote an
     * innocent block to a relay endpoint.
     */
    int refund(Parcel fluid, int amount) {
        if (!column.present()) return 0;
        int filled = column.fill(fluid.withAmount(amount), false);
        if (filled > 0) {
            giveRemaining += filled;
            netMb += filled;
            drawnMb -= filled;
            column.recordRefunded(filled);
        }
        return filled;
    }

    /**
     * Whether an addon's {@link EndpointApi} filter vetoes this fluid at this endpoint. Enforced
     * HERE, where fluid crosses the boundary, and not only in the solve's participation test: the
     * settle phases move fluid the solve never planned by design (a pump packing a dead-headed
     * line, a run pouring back into its tank), so a solve-only veto would leak through them —
     * the same lesson as the one-way columns and the pipe gates. A refund is exempt on purpose:
     * it puts back fluid that never really left.
     */
    private boolean vetoed(Parcel fluid) {
        return !column.allows(fluid);
    }

    /**
     * Cap how fast this reservoir may be drawn down this tick — the lip rule: at most half the
     * volume above the lowest out-flowing opening at {@code lipY} (last {@link #DREGS_MB} at
     * once), reaching zero exactly at the lip, so a tank settles at the opening instead of
     * flapping across it. {@code gas} picks the frame, of the fluid LEAVING rather than of whatever
     * the vessel represents: a gas's {@code lipY} is mirrored (see {@link Vessel#drawHead}), so it
     * can only be measured against the gas interface. Installed by the flowing pass (which knows the openings) and consumed
     * by every drain this tick, the settle phase included — same physical opening, same rule.
     */
    void capDrawAtLip(boolean gas, double lipY) {
        double aboveLip = column.capacitance() * (column.drawHead(gas, netMb) - lipY);
        double cap = aboveLip <= 0 ? 0 : Math.max(Math.min(aboveLip, DREGS_MB), 0.5 * aboveLip);
        Lip lip = lipFor(gas);
        lip.capMb = Math.min(lip.capMb, cap);
        lip.y = lipY; // remembered for probeSupply — callers pre-merge to the lowest opening
    }

    /**
     * The fluid surface elevation — this reservoir's own contents as world-read when the
     * {@code FlowNetwork} was built, constant within the tick (which is why the settle pass
     * needs its hysteresis band) and never a solved head. This is the RENDERED surface (a
     * Create tank draws its fluid inset), so a settled pipe's waterline meets the tank's
     * VISIBLE fluid rather than the full-block {@code baseY + fill} the solver equalizes.
     */
    double surface() {
        return column.renderedSurface(netMb);
    }

    /**
     * The elevation this reservoir may be DRAWN through — the give-side twin of {@link #surface()},
     * which an open bowl reads at its top ({@link BoundaryColumn#drawSurface()}). Only the lip cap
     * and the pump's draw wall ask it: what a basin may GIVE is not where its fluid stands.
     */
    double drawSurface() {
        return column.drawSurface(netMb);
    }

    /** The GAS interface elevation — where a lighter-than-air content ends, hanging from the top. */
    double gasSurface() {
        return column.gasSurface(netMb);
    }

    /** A real finite tank/basin (equalized, lip-gated), as opposed to an open mouth or pulley. */
    boolean isFiniteReservoir() {
        return column.isFiniteReservoir();
    }

    /** An open pipe mouth — a spill outlet, or a one-way intake when it faces a drinkable body. */
    boolean isOpenMouth() {
        return column.isOpenEnd();
    }

    /** A one-way bottomless supplier (intake mouth, drainable hose pulley, giving relay). */
    boolean isInfiniteSource() {
        return column.isInfiniteSource();
    }

    /** Whether the column held any fluid when this tick's world read was taken. */
    boolean holdsFluid() {
        return !column.isEmpty();
    }

    /** The column's representative contents — the fluid a settle step asks it for. */
    Parcel contents() {
        return column.contents();
    }

    /**
     * Whether {@link #contents()} is the WHOLE story — this reservoir holds at most one fluid, so
     * its representative really is what it would press into a pipe. A multi-fluid vessel (a basin
     * mid-recipe, a machine whose ports are separate tanks) has no single answer, and the
     * representative is an arbitrary pick. Asked of what STANDS in the vessel, not of what it will
     * hand back: a machine gives only its OUTPUT, so a drainable-only count reads a fuelled engine
     * as a single-fluid vessel of exhaust and offers that exhaust to its own fuel line.
     */
    boolean holdsOneFluid() {
        return !column.holdsSeveralFluids() && column.heldFluids().size() <= 1;
    }

    /**
     * Whether this reservoir can take NO more of {@code fluid} — a brimming tank, a one-way
     * source, an endpoint an addon filter vetoes. Budget-free like {@link #rejects}: it asks the
     * live handler, so an endpoint whose per-tick take budget is already spent still answers for
     * what it physically IS rather than for what is left of this tick.
     */
    boolean takesNothing(Parcel fluid) {
        if (fluid.isEmpty()) return false;
        if (column.isInfiniteSource() || vetoed(fluid)) return true;
        return column.present() && column.fill(fluid.withAmount(1), true) <= 0;
    }

    /**
     * Whether this reservoir is HARD-incompatible with {@code fluid} — its handler can NEITHER
     * accept it (a lava tank refusing water) NOR already hold it (so a tank OF that fluid, or a
     * multi-fluid basin carrying it, is not a collision). This is the crossing-the-streams test at
     * a tank↔pipe boundary; like Create it checks no fill level, only compatibility. Budget-free:
     * it probes the live handler, so a reservoir whose per-tick budgets are spent still reads true.
     *
     * HOLDING the fluid is asked of the TANKS, not of a drain probe: a machine's INPUT tank is
     * fill-only — it consumes what it takes and never hands it back — so a drain probe reads a
     * brimming one as refusing the very fluid standing in it, and the boundary then condemned the
     * line that had just filled it. That is every TFMG engine: a combined capability over a
     * fill-only fuel tank, a fill-only air tank and a drain-only exhaust tank, so a running engine
     * presses its exhaust at each port, finds its full fuel tank "incompatible" with the diesel in
     * the supply pipe, and turns that pipe to cobblestone ("pipes still break because of fluid
     * mixing"). Whether a vessel gives a fluid back is a question about its PORTS; whether it can
     * be in contact with it is a question about what it holds.
     */
    boolean rejects(Parcel fluid) {
        if (fluid.isEmpty()) return false;
        if (!column.present()) return false; // can't tell → never break a pipe on a hunch
        if (column.fill(fluid.withAmount(1), true) > 0) return false;
        return !column.holds(fluid.kind());
    }
}
