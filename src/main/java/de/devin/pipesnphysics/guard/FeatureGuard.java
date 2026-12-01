package de.devin.pipesnphysics.guard;

import de.devin.pipesnphysics.PipesNPhysics;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Keeps one broken feature from taking the whole game down with it.
 *
 * Every hook this mod hangs on someone else's loop — a render stage, a block-entity renderer, a
 * Flywheel visual, the server tick — runs inside code that treats any throw as fatal: a client
 * crash to desktop, a server crash LOOP on world load. And the throws are rarely ours alone: an
 * optional dependency missing at classload (#89), a config read before it was loaded (#82), another
 * mod's capability provider dereferencing null, an addon mixin into our internals that a release
 * moved (#80). Guarding a feature turns any of those into ONE logged error and that feature switched
 * off for the session, while the rest of the mod — and the game — carries on.
 *
 * Tripping is per FEATURE NAME and sticky until {@link #reset} (logout / server stop): a renderer
 * that threw once will throw every frame, so retrying would only flood the log. The server's
 * per-network failures are a different shape (one bad network among many, worth retrying after an
 * edit) and go through {@code NetworkQuarantine} instead.
 *
 * Catches {@link RuntimeException} and {@link LinkageError} (a missing optional class, an addon
 * mixin whose target moved) and {@link StackOverflowError}; any other {@code Error} — out of memory —
 * is not ours to swallow.
 */
public final class FeatureGuard {
    private static final Set<String> TRIPPED = ConcurrentHashMap.newKeySet();
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    private FeatureGuard() {}

    /** Runs body unless the feature already tripped; a failure trips it. */
    public static void run(String feature, Runnable body) {
        if (TRIPPED.contains(feature)) return;
        try {
            body.run();
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            trip(feature, failure);
        }
    }

    /**
     * Runs body, swallowing a failure WITHOUT switching the feature off — for rare, one-shot events
     * (a block broken, a chunk loaded) where losing one occurrence is cheap and losing the feature for
     * the session is not. Logs the first failure per feature with its stack; repeats go to DEBUG, since
     * some callers (a goggle probe every few ticks) would otherwise flood the log.
     */
    public static void attempt(String feature, Runnable body) {
        try {
            body.run();
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            if (REPORTED.add(feature)) {
                PipesNPhysics.LOGGER.error("[Pipes n Physics] '{}' failed; skipped this once. Please report "
                        + "this with the log: https://github.com/StaticFX/create-pipes-n-physics/issues",
                        feature, failure);
            } else {
                PipesNPhysics.LOGGER.debug("[Pipes n Physics] '{}' failed again: {}", feature, failure.toString());
            }
        }
    }

    /** Returns body's answer, or fallback once the feature has tripped (including on this call). */
    public static <T> T call(String feature, Supplier<T> body, T fallback) {
        if (TRIPPED.contains(feature)) return fallback;
        try {
            return body.get();
        } catch (RuntimeException | LinkageError | StackOverflowError failure) {
            trip(feature, failure);
            return fallback;
        }
    }

    /** Switches the feature off for the session, logging the cause once. */
    public static void trip(String feature, Throwable failure) {
        if (!TRIPPED.add(feature)) return;
        PipesNPhysics.LOGGER.error("[Pipes n Physics] '{}' failed and is switched off until you rejoin "
                + "the world. The rest of the mod keeps running. Please report this with the log: "
                + "https://github.com/StaticFX/create-pipes-n-physics/issues", feature, failure);
    }

    public static boolean tripped(String feature) {
        return TRIPPED.contains(feature);
    }

    /** Re-arms every feature — a fresh session gets a fresh chance. */
    public static void reset() {
        TRIPPED.clear();
        REPORTED.clear();
    }
}
