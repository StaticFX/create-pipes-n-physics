package de.devin.pipesnphysics.engine.core;

import java.util.function.Consumer;

/** Where the core reports what should never happen. The game installs its own logger; tests may collect. */
public final class CoreLog {
    private static volatile Consumer<String> sink = message -> System.err.println("[pipesnphysics core] " + message);

    private CoreLog() {}

    public static void install(Consumer<String> warnings) {
        sink = warnings;
    }

    public static void warn(String message) {
        sink.accept(message);
    }
}
