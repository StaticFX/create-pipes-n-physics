package de.devin.pipesnphysics.client.render;

import de.devin.pipesnphysics.guard.FeatureGuard;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/** Whether an Iris shader pack is in use, read through Iris's public API without depending on it. */
public final class ShaderPacks {
    private static final MethodHandle IN_USE = resolve("isShaderPackInUse");

    private ShaderPacks() {}

    public static boolean active() {
        return ask(IN_USE);
    }

    private static boolean ask(MethodHandle query) {
        if (query == null) return false;
        return FeatureGuard.call("shader pack detection", () -> {
            try {
                return (boolean) query.invoke();
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
        }, false);
    }

    private static MethodHandle resolve(String method) {
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            Object instance = lookup.findStatic(api, "getInstance", MethodType.methodType(api)).invoke();
            return lookup.findVirtual(api, method, MethodType.methodType(boolean.class)).bindTo(instance);
        } catch (Throwable e) {
            return null;
        }
    }
}
