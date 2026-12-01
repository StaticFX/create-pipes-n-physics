package de.devin.pipesnphysics.engine.pump;

import de.devin.pipesnphysics.engine.core.Parcel;
import com.simibubi.create.content.fluids.FluidTransportBehaviour;
import com.simibubi.create.content.fluids.PipeConnection;
import com.simibubi.create.content.fluids.pump.PumpBlockEntity;
import de.devin.pipesnphysics.PipesNPhysicsConfig;
import de.devin.pipesnphysics.engine.FlowSolver;
import de.devin.pipesnphysics.engine.Solution;
import de.devin.pipesnphysics.engine.boundary.FluidCaps;
import de.devin.pipesnphysics.engine.graph.Edge;
import de.devin.pipesnphysics.engine.graph.Graph;
import de.devin.pipesnphysics.engine.graph.Node;
import de.devin.pipesnphysics.engine.graph.PipeGeometry;
import de.devin.pipesnphysics.engine.net.PumpRangePayload;
import de.devin.pipesnphysics.engine.probe.PumpRangeProbe;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Create-format pipe pressure, published ONLY where a pipe opens onto something that is not a pipe.
 *
 * The engine owns transport, so it keeps every pipe free of Create pressure (see
 * {@code PipeHeartbeatMixin}): pressure is the one ingredient a mod that reimplements the pipe tick
 * needs to run a second transport beside ours. But some mods READ it at their own block to ask "is a
 * pump driving me, and how hard" — Loconautics' hose winch refuses every fill without it. This
 * restores that answer on exactly those faces: the face of the last pipe that opens onto a handler
 * or a mouth, and a stock pump's own flank where it opens straight onto one. Interior faces stay
 * clear, so a Create flow could start in at most that one cell and never find a target.
 *
 * The value is the pump's RPM, Create's own scale, on the face's suction slot (inbound) or push slot
 * (outbound) by which flank of the pump the endpoint is on. Unlike Create's 16-pipe range, it is
 * gated by the engine's real reach: an endpoint the pump cannot lift to or draw from gets none.
 */
public final class EndpointPressure {
    /** How often a pump re-walks its range — the cadence Loconautics' own probe re-reads at. */
    private static final int REFRESH_TICKS = 10;
    /** A face nothing republished for this long reads as unpressurized (its pump stopped or left). */
    private static final int LIFETIME_TICKS = 40;
    private static final double REACH_TOLERANCE = 0.25;

    private static final Map<ResourceKey<Level>, Map<BlockPos, Map<Direction, Couple>>> FACES = new HashMap<>();
    private static final Map<ResourceKey<Level>, Map<BlockPos, Long>> LAST_WALK = new HashMap<>();

    private EndpointPressure() {}

    /** One face's Create couple — first = inbound (suction), second = outbound (push) — and when it was last confirmed. */
    private static final class Couple {
        float inbound;
        float outbound;
        long stamp;
    }

    /** Re-walks each running pump of a solved network, at most every {@link #REFRESH_TICKS}. */
    public static void publish(ServerLevel level, Graph graph, Solution solution, long now) {
        if (!PipesNPhysicsConfig.PUBLISH_ENDPOINT_PRESSURE.get()) return;
        Map<BlockPos, Long> walked = LAST_WALK.computeIfAbsent(level.dimension(), k -> new HashMap<>());
        for (Node pump : graph.pumps()) {
            if (!FlowSolver.isPumpRunning(level, pump)) continue;
            Long last = walked.get(pump.pos());
            if (last != null && now - last < REFRESH_TICKS) continue;
            walked.put(pump.pos(), now);
            float rpm = (float) Pumps.strength(level, pump.pos());
            if (carriesGas(level, graph, solution)) {
                publishByTopology(level, graph, pump, rpm, now);
                continue;
            }
            for (PumpRangePayload.RangePath path : PumpRangeProbe.paths(level, graph, solution, pump)) {
                publishEnd(level, graph, path, rpm, now);
            }
        }
        if (walked.size() > 1024) walked.values().removeIf(t -> now - t > LIFETIME_TICKS);
    }

    /**
     * Whether this network moves a lighter-than-air gas: flowing or resting in any run, or held by any
     * endpoint (a gas network whose pipes are still dry — the usual state before a hose first opens).
     */
    private static boolean carriesGas(ServerLevel level, Graph graph, Solution solution) {
        for (Parcel fluid : solution.edgeFluids().values()) if (fluid.lighterThanAir()) return true;
        for (Parcel fluid : solution.restFluids().values()) if (fluid.lighterThanAir()) return true;
        for (Node handler : graph.handlers()) {
            IFluidHandler cap = FluidCaps.at(level, handler.pos(), handler.accessFace());
            if (cap == null) continue;
            for (int tank = 0; tank < cap.getTanks(); tank++) {
                if (isGas(cap.getFluidInTank(tank))) return true;
            }
        }
        return false;
    }

    private static boolean isGas(FluidStack fluid) {
        return !fluid.isEmpty() && fluid.getFluid().getFluidType().isLighterThanAir();
    }

    /**
     * The gas twin of the range walk. A gas head is buoyancy, not elevation (§4), so there is no reach
     * margin to gate on — instead every endpoint the pump's flanks lead to is pressurized, through
     * pipe runs and junctions, stopping at another pump or a shut valve. That is Create's own rule
     * (pressure spreads down every open branch), minus its 16-pipe range, which is a distance and
     * means nothing to the engine.
     */
    private static void publishByTopology(ServerLevel level, Graph graph, Node pump, float rpm, long now) {
        Direction push = pump.pumpFacing();
        if (push == null) return;
        for (Edge edge : graph.edgesOf(pump.index())) {
            BlockPos toward = PipeGeometry.adjacentCell(graph, edge, pump.index());
            boolean pull;
            if (toward.equals(pump.pos().relative(push))) pull = false;
            else if (toward.equals(pump.pos().relative(push.getOpposite()))) pull = true;
            else continue;
            walk(level, graph, edge, pump.index(), pull, rpm, now, new HashSet<>());
        }
    }

    private static void walk(ServerLevel level, Graph graph, Edge edge, int fromNode, boolean pull, float rpm,
                             long now, Set<Integer> visited) {
        if (!visited.add(edge.index())) return;
        int farIndex = edge.other(fromNode);
        Node far = graph.node(farIndex);
        if (far.isJunction()) {
            for (Edge next : graph.edgesOf(farIndex)) {
                if (next.index() != edge.index()) walk(level, graph, next, farIndex, pull, rpm, now, visited);
            }
            return;
        }
        if (!far.isHandler() && !far.isOpenEnd()) return; // a pump or a shut valve stops the pressure
        List<BlockPos> pipes = edge.pipes();
        BlockPos last = pipes.isEmpty() ? graph.node(fromNode).pos()
                : fromNode == edge.a() ? pipes.getLast() : pipes.getFirst();
        record(level, last, far.pos(), pull, rpm, now);
    }

    private static void publishEnd(ServerLevel level, Graph graph, PumpRangePayload.RangePath path, float rpm,
                                   long now) {
        List<PumpRangePayload.RangeCell> cells = path.cells();
        if (cells.size() < 2) return;
        PumpRangePayload.RangeCell end = cells.getLast();
        if (end.pipe() || end.margin() < -REACH_TOLERANCE) return;
        BlockPos endPos = BlockPos.of(end.pos());
        Node node = graph.nodeAt(endPos);
        if (node == null || !(node.isHandler() || node.isOpenEnd())) return;
        record(level, BlockPos.of(cells.get(cells.size() - 2).pos()), endPos, path.pull(), rpm, now);
    }

    /** Records {@code rpm} on the face of {@code from} that opens onto the endpoint at {@code endPos}. */
    private static void record(ServerLevel level, BlockPos from, BlockPos endPos, boolean pull, float rpm,
                               long now) {
        Direction face = Direction.fromDelta(endPos.getX() - from.getX(), endPos.getY() - from.getY(),
                endPos.getZ() - from.getZ());
        if (face == null) return;
        // A foreign pump states its own strength on its flanks; only a stock pump has nothing there.
        if (Pumps.isPump(level, from, level.getBlockState(from))
                && level.getBlockEntity(from) != null
                && level.getBlockEntity(from).getClass() != PumpBlockEntity.class) {
            return;
        }
        Couple couple = FACES.computeIfAbsent(level.dimension(), k -> new HashMap<>())
                .computeIfAbsent(from.immutable(), k -> new EnumMap<>(Direction.class))
                .computeIfAbsent(face, k -> new Couple());
        if (couple.stamp != now) {
            couple.inbound = 0;
            couple.outbound = 0;
            couple.stamp = now;
        }
        if (pull) couple.inbound = Math.max(couple.inbound, rpm);
        else couple.outbound = Math.max(couple.outbound, rpm);
    }

    /**
     * Writes the published couples onto this cell's connections (a pipe the caller has just cleared, or
     * a stock pump). Faces whose pump has gone quiet are zeroed and dropped here, lazily.
     */
    public static void apply(Level level, BlockPos pos, FluidTransportBehaviour pipe, long now) {
        Map<BlockPos, Map<Direction, Couple>> byPos = FACES.get(level.dimension());
        if (byPos == null) return;
        Map<Direction, Couple> faces = byPos.get(pos);
        if (faces == null) return;
        var it = faces.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            boolean expired = now - entry.getValue().stamp > LIFETIME_TICKS;
            PipeConnection connection = pipe.interfaces.get(entry.getKey());
            if (connection != null) {
                // An expired face is zeroed explicitly: a pump cell is never wiped by the caller.
                connection.getPressure().set(true, expired ? 0f : entry.getValue().inbound);
                connection.getPressure().set(false, expired ? 0f : entry.getValue().outbound);
            }
            if (expired) it.remove();
        }
        if (faces.isEmpty()) byPos.remove(pos);
    }

    public static void clear() {
        FACES.clear();
        LAST_WALK.clear();
    }
}
