package de.devin.pipesnphysics.engine.store;

import com.simibubi.create.content.fluids.FluidPropagator;
import com.simibubi.create.content.fluids.FluidTransportBehaviour;
import de.devin.pipesnphysics.PipesNPhysicsConfig;
import de.devin.pipesnphysics.engine.bridge.CoreGraphs;
import de.devin.pipesnphysics.engine.bridge.FluidKinds;
import de.devin.pipesnphysics.engine.core.CellSlot;
import de.devin.pipesnphysics.engine.core.CellStore;
import de.devin.pipesnphysics.engine.core.FlowStamp;
import de.devin.pipesnphysics.engine.core.Parcel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.fluids.FluidStack;

/**
 * Access to a pipe cell's stored fluid ({@link PipeFluidCell}) from game code, plus the flow-stamp
 * decoding the client renderer reads.
 *
 * The cell RULES — capacity clamp, one fluid per cell, batched sync — live in the core's
 * {@link CellStore}; this class only adapts a pipe block entity onto it ({@link #slotAt}) and offers
 * a {@link FluidStack} face ({@link Store}) for game code that has stacks in hand. Capacity is the
 * {@code PIPE_VOLUME_PER_CELL} server config; {@code 0} turns every cell into a zero-volume wire,
 * degenerating the transfer layer to the old instant endpoint-to-endpoint behaviour.
 */
public final class PipeStore {
    private PipeStore() {}

    /** Per-cell fluid capacity in mB. 0 = pipes store nothing (instant transfers). */
    public static int capacityMb() {
        return PipesNPhysicsConfig.PIPE_VOLUME_PER_CELL.get();
    }

    /**
     * The store of the pipe cell at pos, or null when the block entity there does not hold pipe
     * fluid. Returns a fresh handle whose dirty flag batches only its own mutations — reuse one
     * handle per cell per tick.
     */
    public static Store at(Level level, BlockPos pos) {
        CellSlot slot = slotAt(level, pos);
        return slot == null ? null : new Store(new CellStore(slot, capacityMb()));
    }

    /** The raw state of the pipe cell at pos as the core reads it, or null where nothing can hold pipe fluid. */
    public static CellSlot slotAt(Level level, BlockPos pos) {
        FluidTransportBehaviour pipe = FluidPropagator.getPipe(level, pos);
        if (!(pipe instanceof PipeFluidCell cell)) return null;
        return new Slot(pipe, cell);
    }

    /** The downstream direction of a flow stamp, or null at rest / when unset. */
    public static Direction flowDirection(int data) {
        int face = FlowStamp.faceOrdinal(data);
        return face < 0 ? null : Direction.values()[face];
    }

    /** The advance rate of a flow stamp in cells/tick. */
    public static float flowRate(int data) {
        return FlowStamp.rate(data);
    }

    /**
     * A pipe block entity's cell, adapted for the core. The content is stored as a stack on the
     * block entity, so the parcel made from it is remembered against that exact stack object — the
     * core reads a cell's content far more often than it changes it.
     */
    private static final class Slot implements CellSlot {
        private final FluidTransportBehaviour pipe;
        private final PipeFluidCell cell;
        private FluidStack seen;
        private Parcel parcel = Parcel.EMPTY;

        Slot(FluidTransportBehaviour pipe, PipeFluidCell cell) {
            this.pipe = pipe;
            this.cell = cell;
        }

        @Override
        public Parcel content() {
            FluidStack now = cell.pipesnphysics$content();
            if (now != seen) {
                seen = now;
                parcel = FluidKinds.parcel(now);
            }
            return parcel;
        }

        @Override
        public void setContent(Parcel content) {
            FluidStack stack = FluidKinds.stack(content);
            cell.pipesnphysics$setContent(stack);
            seen = stack;
            parcel = content;
        }

        @Override
        public int flowData() {
            return cell.pipesnphysics$flowData();
        }

        @Override
        public void setFlowData(int data) {
            cell.pipesnphysics$setFlowData(data);
        }

        @Override
        public void sync() {
            pipe.blockEntity.notifyUpdate();
        }
    }

    /** One pipe cell's store with a {@link FluidStack} face, for game code; the rules are the core's {@link CellStore}. */
    public static final class Store {
        private final CellStore store;

        private Store(CellStore store) {
            this.store = store;
        }

        public FluidStack fluid() {
            return FluidKinds.stack(store.fluid());
        }

        public int amount() {
            return store.amount();
        }

        /** Free capacity for {@code fluid}: the rest of the cell if empty or same fluid, else 0. */
        public int room(FluidStack fluid) {
            return store.room(FluidKinds.parcel(fluid));
        }

        /** Add up to {@code amount} of {@code fluid}, returning what actually fit (never mixes). */
        public int insert(FluidStack fluid, int amount) {
            return store.insert(FluidKinds.parcel(fluid), amount);
        }

        /** Shift up to {@code amount} of this cell's fluid into {@code to}, returning the mB moved. */
        public int moveInto(Store to, int amount) {
            return store.moveInto(to.store, amount);
        }

        /** Remove up to {@code amount} of the stored fluid, returning what came out. */
        public FluidStack extract(int amount) {
            return FluidKinds.stack(store.extract(amount));
        }

        /** Stamp the cosmetic flow direction (null = rest) + rate, deadbanded so steady flow stays quiet. */
        public void setFlow(Direction dir, double cellsPerTick) {
            store.setFlow(CoreGraphs.face(dir), cellsPerTick);
        }

        /** The packed cosmetic flow stamp (0 = at rest). */
        public int flowData() {
            return store.flowData();
        }

        public void clearFlow() {
            store.clearFlow();
        }

        /** Send one sync/save for all changes since the last flush. */
        public void flush() {
            store.flush();
        }
    }
}
