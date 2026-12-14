package de.devin.pipesnphysics.engine.boundary;

import com.simibubi.create.content.fluids.FluidPropagator;
import com.simibubi.create.content.fluids.OpenEndedPipe;
import de.devin.pipesnphysics.mixin.OpenEndedPipeAccessor;
import net.createmod.catnip.math.BlockFace;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Holds the live {@link OpenEndedPipe} behind each OPEN_END node, keyed by the
 * world-space block the pipe opens into. Create's open ends interact with the
 * world (placing and picking up fluid, filling cauldrons, watering farmland) and
 * buffer partial amounts while doing so, so the instances must survive across
 * ticks — a fresh instance each tick would forget the 999 mB it had collected
 * toward placing a source block.
 */
public final class OpenEndPipes {
    private static final Map<ResourceKey<Level>, Map<BlockPos, OpenEndedPipe>> PIPE_BY_SPACE = new HashMap<>();

    /**
     * Game-time of the last spill out of each open mouth (keyed by its space pos). Used to
     * keep a network from sucking a finite source straight back after spilling it — see
     * {@link #recentlySpilled}. In-memory (rebuilt as the world runs); a settled spill
     * sits at the mouth with no suction, so a cleared map never reclaims one on reload.
     */
    private static final Map<ResourceKey<Level>, Map<BlockPos, Long>> SPILL_TICKS = new HashMap<>();

    private OpenEndPipes() {}

    /** Record that an open mouth just spilled into the world (called when a spill executes). */
    public static void markSpilled(Level level, BlockPos spacePos) {
        if (level.isClientSide()) return; // ponder runs don't drive Create's spill/intake latches
        SPILL_TICKS.computeIfAbsent(level.dimension(), k -> new HashMap<>())
                .put(spacePos.immutable(), level.getGameTime());
    }

    /**
     * Whether this mouth spilled within the last {@code cooldown} ticks. Stale entries are
     * pruned on read so the map stays bounded to recently-active mouths.
     */
    public static boolean recentlySpilled(Level level, BlockPos spacePos, int cooldown) {
        if (level.isClientSide()) return false;
        Map<BlockPos, Long> ticks = SPILL_TICKS.get(level.dimension());
        if (ticks == null) return false;
        Long when = ticks.get(spacePos);
        if (when == null) return false;
        if (level.getGameTime() - when < cooldown) return true;
        ticks.remove(spacePos);
        return false;
    }

    /**
     * Pin a hose pulley into output mode (called when a deposit-out-to-world transfer executes).
     *
     * A pulley that pushes fluid into the world fills a body it then reads as drainable; under
     * drain-priority that would flip it back to a source and reclaim its output, so an output pulley
     * is pinned as a one-way sink instead — see {@code BoundaryColumn.resolve}. STICKY, not a short
     * cooldown: a supply pause longer than any timer must not turn an output pulley into a drainer
     * (the "stops filling after supply resumes" bug). Same anti-reclaim idea as
     * {@link #recentlySpilled}, one node down.
     *
     * The role is kept on the PULLEY'S OWN BLOCK ENTITY, so it is saved with the world. It used to
     * be an in-memory set, which meant every reload dropped it — and a reloaded pulley standing over
     * the water it had just deposited read that water as drainable, resolved as a one-way SOURCE,
     * and {@code Reservoir.fill} then refused every fill for good: the line backed up and the pulley
     * never placed another block (issue #58). Storing it on the block entity also gets the reset
     * right for free: break the pulley and the state dies with it, so a rebuilt one may drain again.
     */
    public static void markPulleyOutput(Level level, BlockPos pulleyPos) {
        if (level.isClientSide()) return;
        if (level.getBlockEntity(pulleyPos) instanceof PulleyOutputMode pulley) {
            pulley.pipesnphysics$setOutput(true);
        }
    }

    /** Whether this pulley is in output mode (has deposited and not since been removed). */
    public static boolean isPulleyOutput(Level level, BlockPos pulleyPos) {
        if (level.isClientSide()) return false;
        return level.getBlockEntity(pulleyPos) instanceof PulleyOutputMode pulley
                && pulley.pipesnphysics$isOutput();
    }

    /** Forget a pulley's output role (called when it is broken), so a rebuilt pulley may drain again. */
    public static void forgetPulley(Level level, BlockPos pulleyPos) {
        if (level.getBlockEntity(pulleyPos) instanceof PulleyOutputMode pulley) {
            pulley.pipesnphysics$setOutput(false);
        }
    }

    /**
     * Get or create the handler for an open end discovered by the graph builder. Calls
     * {@code manageSource} each tick as a deliberate side effect — it drives Create's world
     * interaction (spill placement, intake pickup), and {@code FluidEngine.apply} depends on it
     * having run. A cached instance whose pipe orientation changed is rebuilt for the current mouth.
     */
    public static IFluidHandler handler(Level level, BlockPos spacePos, Direction faceTowardPipe) {
        if (level.isClientSide()) return null; // no Create world interaction (spill/intake) on a ponder run
        Map<BlockPos, OpenEndedPipe> map = PIPE_BY_SPACE.computeIfAbsent(level.dimension(), k -> new HashMap<>());
        BlockPos expectedPipe = spacePos.relative(faceTowardPipe);
        OpenEndedPipe pipe = map.get(spacePos);
        // A cached instance bakes its BlockFace at creation. If a differently-oriented pipe now faces
        // this space (the old mouth was broken and rebuilt from another side), that geometry is stale,
        // so discard the instance and rebuild it for the current mouth.
        if (pipe != null && !pipe.getPos().equals(expectedPipe)) {
            flush(level, pipe);
            pipe = null;
        }
        if (pipe == null) {
            pipe = build(spacePos, faceTowardPipe);
            map.put(spacePos.immutable(), pipe);
        }
        pipe.manageSource(level, null);
        return new Mouth(pipe, pipe.provideHandler().getCapability());
    }

    /**
     * An open mouth's handler with its buffer and the body behind it as ONE supply.
     *
     * Create drinks a whole block and buffers what the caller did not ask for, and while that buffer
     * holds anything its drain answers from the buffer alone. So the tick that finished the buffer
     * came up short, once per block drunk: a 175 mB/t line ran 175, 175, 175, 175, 175, 124, 1. A
     * drain the buffer cannot cover goes on into the world in the same call. The caller caps its ask
     * at the column's yield ({@code BoundaryColumn.intakeFluid}), which is where the intake gates
     * live, so this never drinks a body the mouth may not draw on. Fills pass straight through.
     */
    private record Mouth(OpenEndedPipe pipe, IFluidHandler buffer) implements IFluidHandler {
        @Override
        public FluidStack drain(FluidStack wanted, FluidAction action) {
            return pastBuffer(buffer.drain(wanted, action), wanted.getAmount(), action);
        }

        @Override
        public FluidStack drain(int amount, FluidAction action) {
            return pastBuffer(buffer.drain(amount, action), amount, action);
        }

        /** {@code given} is what Create's drain answered; anything short of {@code wanted} was the buffer's last. */
        private FluidStack pastBuffer(FluidStack given, int wanted, FluidAction action) {
            int missing = wanted - given.getAmount();
            if (given.isEmpty() || missing <= 0) return given;
            FluidStack drunk = action.execute()
                    ? buffer.drain(given.copyWithAmount(missing), action)
                    : nextDrink(missing);
            if (!FluidStack.isSameFluidSameComponents(given, drunk)) return given;
            return given.copyWithAmount(given.getAmount() + drunk.getAmount());
        }

        /** What Create's world drain would bring in, up to {@code amount}, without drinking it. */
        private FluidStack nextDrink(int amount) {
            FluidStack body = ((OpenEndedPipeAccessor) pipe).pipesnphysics$removeFluidFromSpace(true);
            return body.isEmpty() ? body : body.copyWithAmount(Math.min(amount, body.getAmount()));
        }

        @Override public int fill(FluidStack resource, FluidAction action) { return buffer.fill(resource, action); }
        @Override public int getTanks() { return buffer.getTanks(); }
        @Override public FluidStack getFluidInTank(int tank) { return buffer.getFluidInTank(tank); }
        @Override public int getTankCapacity(int tank) { return buffer.getTankCapacity(tank); }
        @Override public boolean isFluidValid(int tank, FluidStack stack) { return buffer.isFluidValid(tank, stack); }
    }

    /**
     * Fluid a prior INTAKE left buffered in this mouth and still owes the network, or
     * EMPTY. Create drains a source atomically (a whole 1000 mB cauldron) but the engine
     * delivers at most {@code MAX_FLOW_PER_ENDPOINT} per tick, so the surplus sits in the
     * pipe's internal tank until later ticks flush it. Gated on {@code wasPulling} so the
     * SAME internal tank used for spill accumulation (toward placing a block) is never
     * mistaken for intake residual — that would flip a spilling mouth into a source and
     * break spill entirely.
     */
    public static FluidStack bufferedIntake(Level level, BlockPos spacePos) {
        if (level.isClientSide()) return FluidStack.EMPTY;
        Map<BlockPos, OpenEndedPipe> pipes = PIPE_BY_SPACE.get(level.dimension());
        if (pipes == null) return FluidStack.EMPTY;
        OpenEndedPipe pipe = pipes.get(spacePos);
        if (pipe == null || !((OpenEndedPipeAccessor) pipe).pipesnphysics$wasPulling()) {
            return FluidStack.EMPTY;
        }
        pipe.manageSource(level, null);
        return pipe.provideHandler().getCapability().getFluidInTank(0);
    }

    /**
     * The intake {@code probe} as Create's own world drain would actually hand it over, or the probe
     * unchanged. Another mod may decorate what {@code removeFluidFromSpace} returns — Thirst Was Taken
     * adds a water-grade component — and every drain later matches on fluid AND components, so a
     * probe minted as a bare {@code new FluidStack(type, 1000)} never matched the drained stack and the
     * mouth moved nothing. Asking Create's method in SIMULATE (it only reads) gets the same stack the
     * drain will return. Only the components are taken from it; the amount stays the probe's.
     */
    public static FluidStack asCreateDrains(Level level, BlockPos spacePos, Direction faceTowardPipe,
                                            FluidStack probe) {
        if (probe.isEmpty() || faceTowardPipe == null || level.isClientSide()) return probe;
        Map<BlockPos, OpenEndedPipe> map = PIPE_BY_SPACE.computeIfAbsent(level.dimension(), k -> new HashMap<>());
        OpenEndedPipe pipe = map.get(spacePos);
        if (pipe == null || !pipe.getPos().equals(spacePos.relative(faceTowardPipe))) {
            pipe = build(spacePos, faceTowardPipe);
        }
        pipe.manageSource(level, null);
        FluidStack drained = ((OpenEndedPipeAccessor) pipe).pipesnphysics$removeFluidFromSpace(true);
        return FluidStack.isSameFluid(drained, probe) ? drained.copyWithAmount(probe.getAmount()) : probe;
    }

    /** The handler for an already-discovered open end, or null — transfer time never mints a new mouth. */
    public static IFluidHandler existing(Level level, BlockPos spacePos) {
        Map<BlockPos, OpenEndedPipe> pipes = PIPE_BY_SPACE.get(level.dimension());
        if (pipes == null) return null;
        OpenEndedPipe pipe = pipes.get(spacePos);
        if (pipe == null) return null;
        // Transfer time has no face argument, so recover the current mouth by scanning the space's
        // neighbours; a mouth rebuilt facing a new direction must not be served through the stale face.
        Direction currentFace = currentMouthFace(level, spacePos);
        if (currentFace != null && !pipe.getPos().equals(spacePos.relative(currentFace))) {
            flush(level, pipe);
            pipe = build(spacePos, currentFace);
            pipes.put(spacePos.immutable(), pipe);
        }
        pipe.manageSource(level, null);
        return pipe.provideHandler().getCapability();
    }

    /**
     * A pipe cell was removed; drop any cached mouth whose pipe was there so its buffer is not
     * leaked and a rebuilt mouth starts clean. A completed source unit (≥ 1000 mB) is flushed first
     * so it is not silently voided; the sub-1000 transient buffer has no vanilla-granular destination
     * on a severed network and is lost, matching Create's own open-end buffer semantics. A no-op for a
     * break that is not a cached mouth's pipe (a tank, or the block the mouth opens into).
     */
    public static void onPipeRemoved(Level level, BlockPos brokenPipePos) {
        Map<BlockPos, OpenEndedPipe> pipes = PIPE_BY_SPACE.get(level.dimension());
        if (pipes == null) return;
        for (Direction d : Direction.values()) {
            BlockPos space = brokenPipePos.relative(d);
            OpenEndedPipe pipe = pipes.get(space);
            if (pipe == null || !pipe.getPos().equals(brokenPipePos)) continue;
            flush(level, pipe);
            pipes.remove(space);
        }
    }

    /** Create's {@link BlockFace} names the PIPE block plus its face pointing OUT into the space — the opposite of faceTowardPipe. */
    private static OpenEndedPipe build(BlockPos spacePos, Direction faceTowardPipe) {
        return new OpenEndedPipe(
                new BlockFace(spacePos.relative(faceTowardPipe), faceTowardPipe.getOpposite()));
    }

    /** The face from this space toward the pipe whose open mouth currently opens into it, or null. */
    private static Direction currentMouthFace(Level level, BlockPos spacePos) {
        for (Direction d : Direction.values()) {
            BlockPos neighbor = spacePos.relative(d);
            if (FluidPropagator.getPipe(level, neighbor) != null
                    && FluidPropagator.isOpenEnd(level, neighbor, d.getOpposite())) {
                return d;
            }
        }
        return null;
    }

    /** Best-effort: let Create place a completed source unit rather than void it on prune/rebuild. */
    private static void flush(Level level, OpenEndedPipe pipe) {
        if (pipe.provideHandler().getCapability().getFluidInTank(0).getAmount() >= 1000) {
            pipe.manageSource(level, null);
        }
    }

    /** Discard everything — called on server stop. Pulley output roles are SAVED, so none are lost here. */
    public static void clear() {
        PIPE_BY_SPACE.clear();
        SPILL_TICKS.clear();
    }
}
