package de.devin.pipesnphysics.engine;

import com.simibubi.create.content.fluids.FluidReactions;
import de.devin.pipesnphysics.PipesNPhysicsConfig;
import de.devin.pipesnphysics.engine.boundary.BoundaryColumn;
import de.devin.pipesnphysics.engine.bridge.ColumnVessel;
import de.devin.pipesnphysics.engine.bridge.CoreGraphs;
import de.devin.pipesnphysics.engine.bridge.FluidKinds;
import de.devin.pipesnphysics.engine.bridge.WorldSite;
import de.devin.pipesnphysics.engine.flow.EngineParams;
import de.devin.pipesnphysics.engine.flow.FlowExecution;
import de.devin.pipesnphysics.engine.flow.FlowNetwork;
import de.devin.pipesnphysics.engine.flow.Plan;
import de.devin.pipesnphysics.engine.flow.Vessel;
import de.devin.pipesnphysics.engine.graph.Graph;
import de.devin.pipesnphysics.engine.graph.Node;
import de.devin.pipesnphysics.engine.store.PipeStore;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Executes one solved tick as CONSERVED plug flow through the pipes' own stored volume
 * ({@link PipeFluidCell}) — the replacement for the old endpoint-to-endpoint transfers.
 *
 * The tick runs four phases (the objects are in {@code engine.flow}): first a {@link FlowNetwork}
 * resolves the network fresh — every pipe cell as a store, every endpoint as a {@code Reservoir}
 * carrying the per-tick give/take budgets and lip caps. Then one {@link BrigadePass} per solved
 * fluid pass — every flowing edge becomes a {@code FlowingRun} that advances its contents
 * downstream by at most the solved rate, consumers-first so a chain moves one step everywhere in
 * the same tick; sources drain into the pipes, sinks fill only from fluid that actually exits
 * them. The plug gates require the run's {@linkplain FlowNetwork#flowDepthMb flow depth}, not a
 * full cell, so a trickle streams shallow while pressure or back-up still packs full-bore. Then
 * one {@link SettlePass} over everything that did not flow — each idle edge is a
 * {@code SettlingRun} moving toward its hydrostatic resting profile (humps recede, submerged
 * cells fill, broken siphons hold barometric legs, held pump lines pack fill-only, headless runs
 * gravity-pool). Finally the flush: one sync per changed cell.
 *
 * Every move is integer mB and strictly paired (cell↔cell, or handler↔cell via
 * SIMULATE-then-EXECUTE), so fluid is neither minted nor lost — EXCEPT where two different fluids
 * are driven together in one pipe cell, which reacts like Create ({@code FluidNetwork} never mixes):
 * the pipe breaks and its contents are consumed, water+lava leaving cobblestone
 * ({@link FlowNetwork#reactToCollisions}). With {@code PIPE_VOLUME_PER_CELL = 0} every run
 * degenerates to a wire and this reproduces the old instant transfers.
 */
public final class PipeFlowExecutor {
    /**
     * What one apply actually did: the strongest per-edge boundary movement (the goggle/overlay
     * "actual mB/t", written into {@code Solution.actualFlow} in place), whether anything moved
     * at all, and {@code settling} — idle contents still moving toward rest, so the network must
     * stay awake even without solved flow.
     */
    public record Actuals(int[] edgeMovedMb, boolean movedAny, boolean settling) {}

    private PipeFlowExecutor() {}

    public static Actuals run(Level level, Graph graph, Solution solution) {
        FlowNetwork network = new FlowNetwork(CoreGraphs.of(graph), new WorldSite(level, graph),
                vessels(level, graph), params());
        FlowExecution.Outcome outcome = FlowExecution.run(network, Plan.of(solution, graph.edges().size()));
        // Any cell where two fluids were driven together this tick reacts LAST — Create's
        // crossing-the-streams (pipe breaks, water+lava leaves cobblestone). After the flush, so no
        // pipe is broken while the passes are still reading its stored volume; server-only (world
        // mutation, advancement, PipeCollisionEvent); each break wakes the network so its stale
        // cached graph is re-discovered next tick.
        if (!level.isClientSide()) {
            for (FlowNetwork.Collision collision : outcome.collisions()) {
                BlockPos pos = CoreGraphs.pos(collision.pos());
                FluidReactions.handlePipeFlowCollision(level, pos, FluidKinds.stack(collision.resident()),
                        FluidKinds.stack(collision.incoming()));
                EngineTickHandler.markChanged(level, pos);
            }
        }
        return new Actuals(outcome.edgeMovedMb(), outcome.movedAny(), outcome.settling());
    }

    /** The sim settings, read once per execution. */
    public static EngineParams params() {
        return new EngineParams(PipeStore.capacityMb(), PipesNPhysicsConfig.MAX_FLOW_PER_ENDPOINT.get(),
                PipesNPhysicsConfig.SUCTION_LIMIT.get(), PipesNPhysicsConfig.PUMP_DRAIN_ANY_LEVEL.get(),
                PipesNPhysicsConfig.ALLOW_MIXED_PIPE_FLUIDS.get(), PipesNPhysicsConfig.PIPE_CONDUCTANCE.get(),
                PipesNPhysicsConfig.PIPE_FITTING_LENGTH.get(), PipesNPhysicsConfig.PUMP_PULL_HEAD_FRACTION.get());
    }

    /**
     * Every endpoint node's vessel, resolved fresh (the world may have changed since the solve). A
     * multiblock tank reached from several nodes resolves to ONE column identity and so ONE vessel,
     * which is what makes its give/take budgets per tank rather than per pipe.
     */
    private static Map<Integer, Vessel> vessels(Level level, Graph graph) {
        // What this network's mouths may drink this tick — the same reading the solve took.
        MouthConditions mouths = MouthConditions.of(level, graph);
        Map<BlockPos, Vessel> byIdentity = new LinkedHashMap<>();
        Map<Integer, Vessel> vessels = new HashMap<>();
        for (Node node : graph.nodes()) {
            BoundaryColumn column = node.isHandler() ? BoundaryColumn.resolve(level, node)
                    : node.isOpenEnd() ? mouths.column(level, node)
                    : null;
            if (column == null) continue;
            vessels.put(node.index(), byIdentity.computeIfAbsent(column.identity(),
                    k -> new ColumnVessel(level, column)));
        }
        return vessels;
    }
}
