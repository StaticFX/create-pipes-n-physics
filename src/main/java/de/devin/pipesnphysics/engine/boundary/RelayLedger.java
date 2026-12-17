package de.devin.pipesnphysics.engine.boundary;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.Map;

/**
 * How much of each relay's current contents the ENGINE itself delivered there.
 *
 * A relay holding fluid resolves as a source that is drained whatever the level of the tank beyond
 * it — right for fluid its far end sent, which has to move on. Fluid the engine poured in is
 * different: handed straight back, it poured in again the next tick, and a relay standing level with
 * a tank traded the same few millibuckets with it forever (issue #95). So a relay is a source only
 * for what it holds BEYOND this balance; while everything in it is the engine's own, it is the plain
 * vessel its handler describes and equalizes like one.
 *
 * Fills add and drains subtract, the engine's own share leaving first, and a balance never exceeds
 * what the relay holds — one that passes its fill on to a pair keeps none. Memory-only and
 * server-side: after a restart a relay's contents read as its far end's once, and are handed over.
 */
public final class RelayLedger {
    /** Ticks without a resolve or an exchange before a position's balance is dropped. */
    private static final int STALE_TICKS = 1200;

    private record Balance(int mb, long touchedAt) {}

    private record Spot(ResourceKey<Level> dimension, BlockPos pos) {
        static Spot of(Level level, BlockPos pos) {
            return new Spot(level.dimension(), pos.immutable());
        }
    }

    private static final Map<Spot, Balance> delivered = new HashMap<>();

    private RelayLedger() {}

    /** The engine's share of the {@code heldMb} a relay holds now; trims the balance to it. */
    public static int ownShare(Level level, BlockPos pos, int heldMb) {
        if (level.isClientSide()) return 0;
        Spot spot = Spot.of(level, pos);
        Balance balance = delivered.get(spot);
        if (balance == null) return 0;
        int own = Math.min(balance.mb(), Math.max(0, heldMb));
        if (own <= 0) {
            delivered.remove(spot);
            return 0;
        }
        delivered.put(spot, new Balance(own, level.getGameTime()));
        return own;
    }

    /** Record fluid the engine moved into (+) or out of (-) a relay. */
    public static void record(Level level, BlockPos pos, int signedMb) {
        if (level.isClientSide() || signedMb == 0) return;
        Spot spot = Spot.of(level, pos);
        Balance balance = delivered.get(spot);
        int own = Math.max(0, (balance == null ? 0 : balance.mb()) + signedMb);
        if (own <= 0) {
            delivered.remove(spot);
            return;
        }
        delivered.put(spot, new Balance(own, level.getGameTime()));
    }

    /** Drop a position's balance — its block was broken. */
    public static void forget(Level level, BlockPos pos) {
        delivered.remove(Spot.of(level, pos));
    }

    /** Drop balances nothing has resolved or exchanged with for a while (a relay that left its network). */
    public static void sweep(long now) {
        delivered.values().removeIf(balance -> now - balance.touchedAt() >= STALE_TICKS);
    }

    public static void clear() {
        delivered.clear();
    }
}
