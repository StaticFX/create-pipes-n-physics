package de.devin.pipesnphysics.engine.bridge;

import de.devin.pipesnphysics.compat.SableCompat;
import de.devin.pipesnphysics.engine.FlowSolver;
import de.devin.pipesnphysics.engine.core.Cell;
import de.devin.pipesnphysics.engine.core.CellSlot;
import de.devin.pipesnphysics.engine.core.Node;
import de.devin.pipesnphysics.engine.core.Parcel;
import de.devin.pipesnphysics.engine.flow.FlowSite;
import de.devin.pipesnphysics.engine.graph.Graph;
import de.devin.pipesnphysics.engine.motion.MotionHead;
import de.devin.pipesnphysics.engine.store.PipeGates;
import de.devin.pipesnphysics.engine.store.PipeStore;
import de.devin.pipesnphysics.engine.store.PipeWindow;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

/** The executor's view of one network's surroundings, read from the live world. */
public final class WorldSite implements FlowSite {
    private final Level level;
    private final Graph graph;

    public WorldSite(Level level, Graph graph) {
        this.level = level;
        this.graph = graph;
    }

    @Override
    public CellSlot slotAt(Cell pos) {
        return PipeStore.slotAt(level, CoreGraphs.pos(pos));
    }

    @Override
    public double centerY(Cell pos) {
        return MotionHead.effectiveY(level, CoreGraphs.pos(pos));
    }

    @Override
    public double windowBottomY(Cell pos) {
        return PipeWindow.bottomY(level, CoreGraphs.pos(pos));
    }

    @Override
    public double windowHeight(Cell pos) {
        return PipeWindow.height(level, CoreGraphs.pos(pos));
    }

    @Override
    public double windowFill(Cell pos, double line) {
        return PipeWindow.fill(level, CoreGraphs.pos(pos), line);
    }

    @Override
    public double lipY(Cell pos) {
        return PipeWindow.lipY(level, CoreGraphs.pos(pos));
    }

    @Override
    public double drawLipY(Cell opening, boolean pumpPulls, boolean gas) {
        return PipeWindow.drawLipY(level, CoreGraphs.pos(opening), pumpPulls, gas);
    }

    @Override
    public boolean admits(Cell runCell, Cell node, Parcel fluid) {
        return PipeGates.admits(level, CoreGraphs.pos(runCell), CoreGraphs.pos(node), FluidKinds.stack(fluid));
    }

    @Override
    public boolean conducts(Cell from, Cell to, Parcel fluid) {
        return PipeGates.conducts(level, CoreGraphs.pos(from), CoreGraphs.pos(to), FluidKinds.stack(fluid));
    }

    @Override
    public boolean conductsAlong(List<Cell> path, Parcel fluid) {
        List<BlockPos> positions = new ArrayList<>(path.size());
        for (Cell cell : path) positions.add(CoreGraphs.pos(cell));
        return PipeGates.conductsAlong(level, positions, FluidKinds.stack(fluid));
    }

    @Override
    public boolean fluidReachesPipe(Cell vessel, Cell opening, double fillFraction) {
        return SableCompat.canFluidReachPipe(level, CoreGraphs.pos(vessel), CoreGraphs.pos(opening), fillFraction);
    }

    @Override
    public boolean pumpRunning(Node pump) {
        return FlowSolver.isPumpRunning(level, graph.node(pump.index()));
    }

    @Override
    public int pumpFlowCapMb(Node pump) {
        return FlowSolver.pumpFlowCapMb(level, graph.node(pump.index()));
    }
}
