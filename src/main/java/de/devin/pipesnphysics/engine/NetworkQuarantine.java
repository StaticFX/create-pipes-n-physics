package de.devin.pipesnphysics.engine;

import de.devin.pipesnphysics.PipesNPhysics;
import de.devin.pipesnphysics.engine.graph.Graph;
import de.devin.pipesnphysics.engine.graph.Node;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * A network whose tick THREW is set aside instead of crashing the server.
 *
 * The engine ticks inside the server tick, where any exception is a crash — and on world load a
 * crash LOOP, since the same network throws again the moment the world comes back. The throws worth
 * planning for are rarely engine bugs alone: a foreign capability provider dereferencing null, an
 * addon mixin into our internals that a release moved (#80), a machine in a state its own mod never
 * expected. One such network must cost the player that network, not the world.
 *
 * A quarantined network is simply not simulated: its fluid stays exactly where it is (frozen, never
 * voided), and every other network keeps running. It is retried on a doubling backoff — a transient
 * state may clear on its own — and IMMEDIATELY after an edit touching it ({@link #release}, from
 * {@code markChanged}), since breaking or replacing the offending block is the player's fix. The
 * first failure logs the full stack plus the blocks on the network, which is what names the mod
 * involved; repeats log one line.
 *
 * Entries are shared by every coverage cell of the network, so a mark on ANY of its pipes is turned
 * away in one lookup, and memory-only: a restart retries everything.
 */
public final class NetworkQuarantine {
    static final int FIRST_BACKOFF_TICKS = 100;
    static final int MAX_BACKOFF_TICKS = 6000;
    /** How long a released or expired entry's strike count is remembered, to keep the backoff growing. */
    private static final int FORGET_AFTER_TICKS = 12000;

    private static final class Entry {
        final Set<BlockPos> cells;
        final int strikes;
        final long until;
        final String cause;

        Entry(Set<BlockPos> cells, int strikes, long until, String cause) {
            this.cells = cells;
            this.strikes = strikes;
            this.until = until;
            this.cause = cause;
        }
    }

    private static final Map<ResourceKey<Level>, Map<BlockPos, Entry>> BY_CELL = new HashMap<>();

    private NetworkQuarantine() {}

    /** Whether pos belongs to a network that is sitting out its quarantine. */
    public static boolean holds(Level level, BlockPos pos, long now) {
        Entry entry = entryAt(level, pos);
        return entry != null && entry.until > now;
    }

    /** Whether any of these cells belongs to a quarantined network — a seed resolved into one. */
    static boolean holdsAny(Level level, Set<BlockPos> cells, long now) {
        Map<BlockPos, Entry> byCell = BY_CELL.get(level.dimension());
        if (byCell == null || byCell.isEmpty()) return false;
        for (BlockPos cell : cells) {
            Entry entry = byCell.get(cell);
            if (entry != null && entry.until > now) return true;
        }
        return false;
    }

    /** The recorded failure pausing any of these cells' network, or null — for {@code /pipegraph}. */
    public static String describe(Level level, Set<BlockPos> cells, long now) {
        Map<BlockPos, Entry> byCell = BY_CELL.get(level.dimension());
        if (byCell == null || byCell.isEmpty()) return null;
        for (BlockPos cell : cells) {
            Entry entry = byCell.get(cell);
            if (entry != null && entry.until > now) {
                return entry.cause + " (strike " + entry.strikes + ", retry in " + (entry.until - now) + " ticks)";
            }
        }
        return null;
    }

    /**
     * Sets the network aside after its tick threw. graph is null when building it was what failed;
     * the seed position alone is quarantined then.
     */
    static void imprison(Level level, BlockPos seed, Graph graph, Throwable failure, long now) {
        Set<BlockPos> cells = new LinkedHashSet<>();
        cells.add(seed.immutable());
        if (graph != null) cells.addAll(graph.coverage());

        int strikes = 1;
        for (BlockPos cell : cells) {
            Entry previous = entryAt(level, cell);
            if (previous != null) strikes = Math.max(strikes, previous.strikes + 1);
        }
        long backoff = Math.min((long) FIRST_BACKOFF_TICKS << Math.min(strikes - 1, 16), MAX_BACKOFF_TICKS);
        String cause = failure.getClass().getSimpleName()
                + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
        Entry entry = new Entry(cells, strikes, now + backoff, cause);
        Map<BlockPos, Entry> byCell = BY_CELL.computeIfAbsent(level.dimension(), k -> new HashMap<>());
        for (BlockPos cell : cells) byCell.put(cell, entry);

        if (strikes == 1) {
            PipesNPhysics.LOGGER.error("[Pipes n Physics] The pipe network at {} in {} failed to tick and is "
                            + "paused for {} ticks; its fluid stays where it is and every other network keeps "
                            + "running. Breaking or replacing a block on it retries at once. Blocks on this "
                            + "network: {}. Please report this with the log: "
                            + "https://github.com/StaticFX/create-pipes-n-physics/issues",
                    seed.toShortString(), level.dimension().location(), backoff, blocksOn(level, graph),
                    failure);
        } else {
            PipesNPhysics.LOGGER.warn("[Pipes n Physics] The pipe network at {} failed again (strike {}): {}. "
                    + "Paused for {} ticks.", seed.toShortString(), strikes, cause, backoff);
        }
    }

    /** An edit at pos: lift the quarantine of every network touching it, so the fix is tried at once. */
    static void release(Level level, BlockPos pos) {
        Map<BlockPos, Entry> byCell = BY_CELL.get(level.dimension());
        if (byCell == null || byCell.isEmpty()) return;
        releaseAt(level, byCell, pos);
        for (Direction dir : Direction.values()) releaseAt(level, byCell, pos.relative(dir));
    }

    private static void releaseAt(Level level, Map<BlockPos, Entry> byCell, BlockPos pos) {
        Entry entry = byCell.get(pos);
        long now = level.getGameTime();
        if (entry == null || entry.until <= now) return;
        // Keep the strike count (a fix that did not fix it should still back off further), lift the pause.
        Entry released = new Entry(entry.cells, entry.strikes, now, entry.cause);
        for (BlockPos cell : entry.cells) byCell.put(cell, released);
    }

    /** Forgets entries long past their pause. Called on the tick handler's slow cadence. */
    static void sweep(Level level, long now) {
        Map<BlockPos, Entry> byCell = BY_CELL.get(level.dimension());
        if (byCell == null) return;
        byCell.values().removeIf(entry -> entry.until + FORGET_AFTER_TICKS < now);
    }

    static void clear() {
        BY_CELL.clear();
    }

    private static Entry entryAt(Level level, BlockPos pos) {
        Map<BlockPos, Entry> byCell = BY_CELL.get(level.dimension());
        return byCell == null ? null : byCell.get(pos);
    }

    /** The distinct block ids on the network's nodes — the clue to which mod is involved. */
    private static String blocksOn(Level level, Graph graph) {
        if (graph == null) return "(the network could not be built)";
        Set<String> ids = new TreeSet<>();
        for (Node node : graph.nodes()) {
            if (!level.isLoaded(node.pos())) continue;
            ids.add(BuiltInRegistries.BLOCK.getKey(level.getBlockState(node.pos()).getBlock()).toString());
        }
        return String.join(", ", ids);
    }
}
