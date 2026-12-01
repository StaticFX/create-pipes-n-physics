package de.devin.pipesnphysics.api;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Decide from code what an open pipe mouth draws out of the world. Decorators run in registration
 * order, each seeing the previous one's result.
 *
 * Why this exists: on the main level the engine reads its intake through Create's own
 * {@code OpenEndedPipe.removeFluidFromSpace}, so a mixin there already decorates it. On a Sable
 * contraption, and across levels, the engine drains the world itself (Create's method cannot place or
 * remove blocks there), so such a mixin never runs — this hook does, everywhere the engine draws.
 */
public final class IntakeApi {
    private static final List<IntakeDecorator> DECORATORS = new CopyOnWriteArrayList<>();

    private IntakeApi() {}

    /** Add a decorator; register once, from your mod's setup. */
    public static void registerDecorator(IntakeDecorator decorator) {
        DECORATORS.add(decorator);
    }

    /** Remove a previously registered decorator, returning whether it was registered at all. */
    public static boolean removeDecorator(IntakeDecorator decorator) {
        return DECORATORS.remove(decorator);
    }

    /** The stack a mouth draws here, after every decorator — the engine calls this; addons need not. */
    public static FluidStack decorate(Level level, BlockPos source, BlockState state, FluidStack drawn) {
        if (drawn.isEmpty() || DECORATORS.isEmpty()) return drawn;
        FluidStack result = drawn;
        for (IntakeDecorator decorator : DECORATORS) {
            result = decorator.decorate(level, source, state, result);
            if (result == null || result.isEmpty()) return FluidStack.EMPTY;
        }
        return result;
    }
}
