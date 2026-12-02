package de.devin.pipesnphysics.api;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;

/**
 * Shapes the fluid an open pipe mouth draws out of the world — a source block, a waterlogged block,
 * a cauldron, a beehive — before the engine sees it: add a data component, swap the fluid for a
 * variant. Register with IntakeApi.registerDecorator.
 *
 * The engine asks twice for every draw: once to PROBE what the mouth would take, once as it DRAINS.
 * Both calls pass the block state as it stood BEFORE the drain, and the two stacks must come out
 * identical, or the drain no longer matches the probe and the mouth moves nothing. So keep it
 * deterministic in its arguments and side-effect free.
 */
@FunctionalInterface
public interface IntakeDecorator {
    /** The stack the mouth should take, given what it would take undecorated; return {@code drawn} to leave it alone. */
    FluidStack decorate(Level level, BlockPos source, BlockState state, FluidStack drawn);
}
