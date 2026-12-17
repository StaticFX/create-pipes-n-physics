package de.devin.pipesnphysics.engine.bridge;

import de.devin.pipesnphysics.api.EndpointApi;
import de.devin.pipesnphysics.engine.boundary.BoundaryColumn;
import de.devin.pipesnphysics.engine.boundary.HandlerRoles;
import de.devin.pipesnphysics.engine.boundary.OpenEndPipes;
import de.devin.pipesnphysics.engine.boundary.RelayDetector;
import de.devin.pipesnphysics.engine.boundary.RelayLedger;
import de.devin.pipesnphysics.engine.core.Cell;
import de.devin.pipesnphysics.engine.core.Face;
import de.devin.pipesnphysics.engine.core.FluidKind;
import de.devin.pipesnphysics.engine.core.Parcel;
import de.devin.pipesnphysics.engine.flow.Vessel;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;

import java.util.ArrayList;
import java.util.List;

/**
 * A resolved endpoint column as the executor's {@link Vessel}, for ONE execution: its handler is
 * resolved once, on first use, and held for the rest of that execution — nothing outside the
 * executor runs between its calls, and a fresh vessel is made every tick, so a handler is never
 * held across ticks (a Portable Fluid Interface swaps its handler between them).
 * Everything an exchange owes the rest of the game happens here: the relay detector hears about
 * every engine fill and drain (server side only), a delivery into an open mouth latches the
 * network's spill cooldown, one into a hose pulley pins it an output, and the {@link EndpointApi}
 * filters get their veto.
 */
public final class ColumnVessel implements Vessel {
    private final Level level;
    private final BoundaryColumn column;
    private final Parcel contents;
    private IFluidHandler handler;
    private boolean resolved;

    public ColumnVessel(Level level, BoundaryColumn column) {
        this.level = level;
        this.column = column;
        this.contents = FluidKinds.parcel(column.contents());
    }

    @Override
    public Parcel drain(Parcel wanted, boolean simulate) {
        IFluidHandler handler = handler();
        if (handler == null) return Parcel.EMPTY;
        return FluidKinds.parcel(BoundaryColumn.drainMatching(handler, FluidKinds.stack(wanted),
                simulate ? FluidAction.SIMULATE : FluidAction.EXECUTE));
    }

    @Override
    public int fill(Parcel offered, boolean simulate) {
        IFluidHandler handler = handler();
        if (handler == null) return 0;
        return handler.fill(FluidKinds.stack(offered), simulate ? FluidAction.SIMULATE : FluidAction.EXECUTE);
    }

    @Override
    public boolean holds(FluidKind kind) {
        IFluidHandler handler = handler();
        if (handler == null) return false;
        for (int tank = 0; tank < handler.getTanks(); tank++) {
            FluidStack held = handler.getFluidInTank(tank);
            if (!held.isEmpty() && FluidKinds.kind(held) == kind) return true;
        }
        return false;
    }

    @Override
    public boolean allows(Parcel fluid) {
        return EndpointApi.allows(level, column.identity(), FluidKinds.stack(fluid));
    }

    @Override
    public void recordMoved(int signedMb) {
        if (level.isClientSide()) return;
        RelayDetector.recordApplied(column.accessPos(), signedMb);
        if (column.isRelay()) RelayLedger.record(level, column.accessPos(), signedMb);
    }

    @Override
    public void recordRefunded(int mb) {
        if (level.isClientSide()) return;
        RelayDetector.recordApplied(column.accessPos(), mb);
    }

    @Override
    public void delivered() {
        if (column.isOpenEnd()) {
            OpenEndPipes.markSpilled(level, column.accessPos());
        } else if (column.isHosePulley()) {
            OpenEndPipes.markPulleyOutput(level, column.accessPos());
        }
    }

    @Override
    public boolean present() {
        return handler() != null;
    }

    private IFluidHandler handler() {
        if (!resolved) {
            handler = column.handler(level);
            resolved = true;
        }
        return handler;
    }

    @Override public boolean isOpenEnd() { return column.isOpenEnd(); }
    @Override public boolean isInfiniteSource() { return column.isInfiniteSource(); }
    @Override public boolean isFiniteReservoir() { return column.isFiniteReservoir(); }
    @Override public boolean isBottomlessSink() { return column.isBottomlessSink(); }
    @Override public boolean isEmpty() { return column.isEmpty(); }
    @Override public Parcel contents() { return contents; }
    @Override public int contentMb() { return column.contentMb(); }
    @Override public double capacitance() { return column.capacitance(); }
    @Override public double renderedSurface(int deltaMb) { return column.renderedSurface(deltaMb); }
    @Override public double drawSurface(int deltaMb) { return column.drawSurface(deltaMb); }
    @Override public double drawHead(boolean gas, int deltaMb) { return column.drawHead(gas, deltaMb); }
    @Override public double gasSurface(int deltaMb) { return column.gasSurface(deltaMb); }
    @Override public boolean holdsSeveralFluids() { return column.holdsSeveralFluids(); }
    @Override public double head(boolean gas) { return column.head(gas); }
    @Override public boolean givesFromAnyLevel() { return column.givesFromAnyLevel(); }
    @Override public double fullHead(boolean gas) { return column.fullHead(gas); }
    @Override public double baseY() { return column.baseY(); }
    @Override public double span() { return column.heightBlocks() * column.fillScale(); }
    @Override public double fillFraction() { return column.fillFraction(); }
    @Override public Cell accessPos() { return CoreGraphs.cell(column.accessPos()); }
    @Override public Face accessFace() { return CoreGraphs.face(column.accessFace()); }

    @Override
    public List<Parcel> heldFluids() {
        List<Parcel> held = new ArrayList<>(column.heldFluids().size());
        for (FluidStack stack : column.heldFluids()) {
            if (!stack.isEmpty()) held.add(FluidKinds.parcel(stack));
        }
        return held;
    }

    @Override
    public boolean receiveOnly() {
        return HandlerRoles.isReceiveOnly(level, column.accessPos());
    }

    /** The game column behind this vessel, for game-side code that needs more than the core sees. */
    public BoundaryColumn column() {
        return column;
    }
}
