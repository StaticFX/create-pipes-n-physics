package de.devin.pipesnphysics.engine.core;

/**
 * The packed cosmetic flow stamp a pipe cell syncs to the client: which way its fluid advances and
 * how fast. This class is the ONLY place that knows the bits — bits 0-2 hold the face ordinal + 1
 * (0 reserved for "at rest"), bits 3-10 the rate in 1/{@link #RATE_SCALE} cells/tick, and the whole
 * value is offset +1 so a zeroed field means "no stamp". The face ordinal matches the game's own
 * direction numbering, so the client decodes it straight into a direction.
 */
public final class FlowStamp {
    /** Rate jitter the stamp ignores, so a steady flow's wobbling rate does not re-sync every tick. */
    private static final int RATE_EPS = 4;
    public static final int RATE_SCALE = 256;

    private FlowStamp() {}

    public static int encode(Face face, double cellsPerTick) {
        int rate = Math.clamp(Math.round(cellsPerTick * RATE_SCALE), 0, 255);
        return (rate << 3 | ((face == null ? -1 : face.ordinal()) + 1)) + 1;
    }

    /** The downstream face's ordinal, or -1 at rest / when unset. */
    public static int faceOrdinal(int data) {
        return data == 0 ? -1 : ((data - 1) & 7) - 1;
    }

    public static float rate(int data) {
        return rawRate(data) / (float) RATE_SCALE;
    }

    private static int rawRate(int data) {
        return data == 0 ? 0 : (data - 1) >>> 3;
    }

    /** Whether two stamps differ only by rate jitter (same direction, rate within the deadband). */
    public static boolean onlyRateJitter(int stored, int fresh) {
        if (stored == 0 || fresh == 0) return stored == fresh;
        if (((stored - 1) & 7) != ((fresh - 1) & 7)) return false;
        return Math.abs(rawRate(stored) - rawRate(fresh)) <= RATE_EPS;
    }
}
