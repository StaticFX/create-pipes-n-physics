package de.devin.pipesnphysics.engine.motion;

import de.devin.pipesnphysics.compat.SableCompat;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Shared effective-elevation frame for moving, accelerating, and spinning Sable contraptions.
 *
 * <p>Every hydraulic elevation — tank/basin/machine columns, open pipe mouths, hose pulleys,
 * relays, pipe opening lips, fluid windows, crests, and gauge-pressure probes — reads this ONE
 * frame ({@code worldY − centrifugeOffset + momentumOffset}). Shifting only vessels left pipe
 * openings unshifted, so a moving craft's surfaces dropped below their own pipe lips and pumps
 * stalled.
 *
 * <p>Inert (zero shift, zero allocations) off a Sable sub-level and on client levels (Ponder /
 * client-side particle rendering).
 */
public final class MotionHead {
    private MotionHead() {}

    /** Motion-induced head shift (blocks) at a block cell's center. */
    public static double offset(Level level, BlockPos pos) {
        if (level.isClientSide() || !SableCompat.isOnSubLevel(level, pos)) return 0;
        return offsetAt(level, pos, SableCompat.getWorldPos(level, pos));
    }

    /**
     * Motion-induced head shift (blocks) evaluated at a specific world-space point belonging to
     * the sub-level containing {@code subLevelPos} (e.g. a multiblock tank's geometric center).
     */
    public static double offsetAt(Level level, BlockPos subLevelPos, Vec3 worldPos) {
        if (level.isClientSide() || !SableCompat.isOnSubLevel(level, subLevelPos)) return 0;
        return -CentrifugeField.headOffset(level, subLevelPos, worldPos, level.getGameTime())
                + MomentumField.headOffset(level, subLevelPos, worldPos);
    }

    /** Effective hydraulic elevation of a block cell's center in blocks. */
    public static double effectiveY(Level level, BlockPos pos) {
        if (level.isClientSide() || !SableCompat.isOnSubLevel(level, pos)) {
            return SableCompat.getWorldY(level, pos);
        }
        Vec3 worldPos = SableCompat.getWorldPos(level, pos);
        return worldPos.y + offsetAt(level, pos, worldPos);
    }
}
