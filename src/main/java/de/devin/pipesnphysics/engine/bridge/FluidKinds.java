package de.devin.pipesnphysics.engine.bridge;

import de.devin.pipesnphysics.engine.core.FluidKind;
import de.devin.pipesnphysics.engine.core.Parcel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The one place a game fluid stack becomes a core {@link FluidKind} and back.
 *
 * Kinds are INTERNED — one per distinct fluid AND component set — so the core compares fluids by
 * reference and gets exactly {@code FluidStack.isSameFluidSameComponents}, with no way for a
 * hand-built probe to drop a component another mod added (#90). Concurrent because the ponder
 * engine runs on the client thread beside the integrated server's.
 */
public final class FluidKinds {
    private static final Map<Key, FluidKind> KINDS = new ConcurrentHashMap<>();
    private static final int EXACT_LIMIT = 1024;
    /** Recent exact stacks to their kind, so a fluid with many variants is not scanned on every lookup. */
    private static final Map<Exact, FluidKind> EXACT = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Exact, FluidKind> eldest) {
            return size() > EXACT_LIMIT;
        }
    });

    private FluidKinds() {}

    /** The interning key. Hashed on the fluid only: mods redefine sameness, e.g. CROWNS ignores temperature (#96). */
    private record Key(FluidStack template) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && FluidStack.isSameFluidSameComponents(template, key.template);
        }

        @Override
        public int hashCode() {
            return template.getFluid().hashCode();
        }
    }

    /** A lookup key compared on fluid and exact components. */
    private record Exact(FluidStack template) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Exact exact && template.getFluid() == exact.template.getFluid()
                    && sameComponents(template, exact.template);
        }

        @Override
        public int hashCode() {
            return FluidStack.hashFluidAndComponents(template);
        }
    }

    public static FluidKind kind(FluidStack stack) {
        if (stack.isEmpty()) return null;
        Exact exact = new Exact(stack.copyWithAmount(1));
        FluidKind known = EXACT.get(exact);
        if (known != null) return known;
        FluidKind kind = intern(exact.template());
        EXACT.put(exact, kind);
        return kind;
    }

    private static FluidKind intern(FluidStack template) {
        return KINDS.computeIfAbsent(new Key(template), key -> new FluidKind(
                BuiltInRegistries.FLUID.getKey(key.template().getFluid()).toString(),
                key.template().getFluid().getFluidType().isLighterThanAir(),
                key.template(),
                FluidKinds::mix));
    }

    /** A parcel of the stack, carrying the stack's own components when they differ from its kind's. */
    public static Parcel parcel(FluidStack stack) {
        if (stack.isEmpty()) return Parcel.EMPTY;
        FluidKind kind = kind(stack);
        FluidStack template = (FluidStack) kind.handle();
        Object payload = sameComponents(stack, template) ? null : stack.copyWithAmount(1);
        return Parcel.of(kind, stack.getAmount(), payload);
    }

    public static FluidStack stack(Parcel parcel) {
        if (parcel.isEmpty()) return FluidStack.EMPTY;
        return ((FluidStack) parcel.payload()).copyWithAmount(parcel.amount());
    }

    /** Mixes two payloads the way a tank would, so a mod that blends on fill blends in pipes too. */
    private static Object mix(Object resident, int residentMb, Object incoming, int incomingMb) {
        FluidStack a = (FluidStack) resident;
        FluidStack b = (FluidStack) incoming;
        if (sameComponents(a, b)) return resident;
        FluidTank tank = new FluidTank(residentMb + incomingMb);
        tank.fill(a.copyWithAmount(residentMb), IFluidHandler.FluidAction.EXECUTE);
        tank.fill(b.copyWithAmount(incomingMb), IFluidHandler.FluidAction.EXECUTE);
        return tank.isEmpty() ? resident : tank.getFluid().copyWithAmount(1);
    }

    private static boolean sameComponents(FluidStack a, FluidStack b) {
        return a.getComponentsPatch().equals(b.getComponentsPatch());
    }
}
