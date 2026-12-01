package de.devin.pipesnphysics.engine.flow;

/**
 * The sim settings one solve and execution run under, read once per tick by the game.
 *
 * @param cellCapacity       mB one pipe cell holds; 0 = pipes store nothing and every run is a wire
 * @param maxFlowPerEndpoint the most any endpoint gives or takes in one tick
 * @param suctionLimit       how far a column may hang above its supply before it breaks
 * @param pumpDrainAnyLevel  whether a pump may draw a tank below its opening's lip
 * @param allowMixedFluids   whether two fluids pressed together stop where they meet instead of breaking the pipe
 * @param pipeConductance    mB/t per block of head through a run, before viscosity and length
 * @param fittingLength      the equivalent length in blocks a run's fittings cost
 * @param pumpPullFraction   the share of its head a pump may spend establishing through its own dry suction line
 */
public record EngineParams(int cellCapacity, int maxFlowPerEndpoint, double suctionLimit,
                           boolean pumpDrainAnyLevel, boolean allowMixedFluids,
                           double pipeConductance, double fittingLength, double pumpPullFraction) {
    /**
     * How far a pump developing {@code pumpHead} blocks of push may establish DOWN through its own
     * dry suction line: a pump sucks far more weakly than it pushes, so it spends only
     * {@code pumpPullFraction} of its head doing it. Clamped to the suction limit, which is cavitation
     * and belongs to the fluid rather than to the pump: no RPM buys a column past it.
     *
     * Establishment ONLY. Once the line holds fluid the crest is wet and the column sustains down to
     * the full suction limit like any siphon — the fraction never shrinks a working line.
     */
    public double pumpPrimeAllowance(double pumpHead) {
        if (pumpHead <= 0) return 0;
        return Math.min(pumpHead * pumpPullFraction, suctionLimit);
    }
}
