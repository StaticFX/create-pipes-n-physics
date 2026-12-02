package de.devin.pipesnphysics.engine.bridge;

import de.devin.pipesnphysics.engine.core.FluidKind;
import de.devin.pipesnphysics.engine.core.Parcel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.neoforge.fluids.FluidStack;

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

    private FluidKinds() {}

    /** The interning key: a one-mB template, hashed and compared on fluid + components. */
    private record Key(FluidStack template) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && FluidStack.isSameFluidSameComponents(template, key.template);
        }

        @Override
        public int hashCode() {
            return FluidStack.hashFluidAndComponents(template);
        }
    }

    public static FluidKind kind(FluidStack stack) {
        if (stack.isEmpty()) return null;
        return KINDS.computeIfAbsent(new Key(stack.copyWithAmount(1)), key -> new FluidKind(
                BuiltInRegistries.FLUID.getKey(key.template().getFluid()).toString(),
                key.template().getFluid().getFluidType().isLighterThanAir(),
                key.template()));
    }

    public static Parcel parcel(FluidStack stack) {
        return stack.isEmpty() ? Parcel.EMPTY : Parcel.of(kind(stack), stack.getAmount());
    }

    public static FluidStack stack(Parcel parcel) {
        if (parcel.isEmpty()) return FluidStack.EMPTY;
        return ((FluidStack) parcel.kind().handle()).copyWithAmount(parcel.amount());
    }
}
