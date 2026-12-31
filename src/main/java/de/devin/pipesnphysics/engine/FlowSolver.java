package de.devin.pipesnphysics.engine;

import de.devin.pipesnphysics.engine.flow.SettleNote;
import de.devin.pipesnphysics.PipesNPhysicsConfig;
import de.devin.pipesnphysics.engine.boundary.BoundaryColumn;
import de.devin.pipesnphysics.engine.boundary.RelayDetector;
import de.devin.pipesnphysics.engine.bridge.ColumnVessel;
import de.devin.pipesnphysics.engine.bridge.CoreGraphs;
import de.devin.pipesnphysics.engine.bridge.FluidKinds;
import de.devin.pipesnphysics.engine.bridge.WorldSite;
import de.devin.pipesnphysics.engine.core.Parcel;
import de.devin.pipesnphysics.engine.graph.Edge;
import de.devin.pipesnphysics.engine.graph.Graph;
import de.devin.pipesnphysics.engine.graph.Node;
import de.devin.pipesnphysics.engine.motion.MotionHead;
import de.devin.pipesnphysics.engine.pump.Pumps;
import de.devin.pipesnphysics.engine.solve.NetworkSolver;
import de.devin.pipesnphysics.engine.store.PipeStore;
import de.devin.pipesnphysics.engine.store.PipeWindow;
import de.devin.pipesnphysics.engine.turbine.Turbines;
import de.devin.pipesnphysics.engine.valve.ValveThrottle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Translates one tick of a pipe network into {@link NetworkSolver} terms and back.
 *
 * Model summary (see NetworkSolver for the math):
 *   - every fluid endpoint becomes a reservoir whose head is its fluid surface height,
 *   - every pipe run becomes a conductance scaled by 1/length and the fluid's viscosity,
 *   - every pump becomes an EMF of |RPM| · head-per-RPM pushing out of its FACING side,
 *     with check valves on both flanks (Create pumps block reverse flow and act as
 *     closed valves when unpowered),
 *   - a connection whose opening sits above the tank's surface cannot draw fluid out
 *     (it would pull air), only push in,
 *   - a run whose highest cell sits more than the suction limit above the local head
 *     cannot hold a liquid column and carries nothing (the siphon rule).
 *
 * The solve reads top to bottom: {@link Columns} resolves every endpoint into a
 * {@link BoundaryColumn}, present fluids are ordered by total volume, and one
 * {@link FluidPass} per fluid solves the shared topology and records its flows, display
 * fields ({@link DisplayFields}), and endpoint transfers ({@link TransferPlanner}) into
 * the shared accumulators. Empty endpoints are claimed by the most plentiful fluid first;
 * fluids never mix inside a tick.
 *
 * The solver is read-only: it SIMULATE-probes capabilities but never moves fluid.
 * {@link FluidEngine#apply} executes the returned transfers.
 */
public final class FlowSolver {
    private static final double MIN_PUMP_SPEED = 0.01;

    private FlowSolver() {}

    public static Solution solve(Level level, Graph graph) {
        if (graph.isEmpty() || graph.edges().isEmpty()) return Solution.idle(CoreGraphs.of(graph));
        return FluidSolve.solve(input(level, graph));
    }

    /** Everything the core solve reads of the world, gathered once for this tick. */
    static FluidSolve.Input input(Level level, Graph graph) {
        return new FluidSolve.Input(CoreGraphs.of(graph), columns(level, graph), collectPumps(level, graph),
                computeEdgeStatics(level, graph), new WorldSite(level, graph), PipeFlowExecutor.params(),
                kind -> effectiveViscosity(level, FluidKinds.stack(Parcel.of(kind, 1))));
    }

    /**
     * The network's fluid endpoints, one vessel per {@link BoundaryColumn#identity()} so a multiblock
     * tank with several pipe connections is ONE column. Every finite reservoir is shown to the relay
     * detector as it is read, which is how a handler that gains fluid by itself is learned.
     */
    private static FluidSolve.Columns columns(Level level, Graph graph) {
        FluidSolve.Columns columns = new FluidSolve.Columns();
        MouthConditions mouths = MouthConditions.of(level, graph);
        Map<BlockPos, ColumnVessel> byIdentity = new LinkedHashMap<>();
        for (Node node : graph.nodes()) {
            BoundaryColumn resolved;
            if (node.isHandler()) {
                resolved = mouths.handlerColumn(level, node);
                if (resolved != null && resolved.isFiniteReservoir()) {
                    RelayDetector.observe(level, resolved.accessPos(),
                            resolved.contents().getFluid(), resolved.contentMb());
                }
            } else if (node.isOpenEnd()) {
                resolved = mouths.column(level, node);
            } else {
                continue;
            }
            if (resolved == null) continue;
            columns.add(node.index(), byIdentity.computeIfAbsent(resolved.identity(),
                    k -> new ColumnVessel(level, resolved)));
        }
        return columns;
    }


    
    
    
    
    // ------------------------------------------------------------------ columns

    
    

    // ------------------------------------------------------------------ pumps

    
    private static Map<Integer, PumpState> collectPumps(Level level, Graph graph) {
        double headPerRpm = PipesNPhysicsConfig.PUMP_HEAD_PER_RPM.get();
        double flowPerRpm = PipesNPhysicsConfig.PUMP_FLOW_PER_RPM.get();
        Map<Integer, PumpState> pumps = new HashMap<>();
        for (Node pump : graph.pumps()) {
            if (isTurbine(level, pump)) {
                pumps.put(pump.index(), new PumpState(pump.pumpFacing() != null,
                        -Turbines.ratedHead(level, pump.pos()), CoreGraphs.face(pump.pumpFacing()),
                        Turbines.internalConductance(level, pump.pos()), false));
                continue;
            }
            double head = Pumps.strength(level, pump.pos()) * headPerRpm;
            pumps.put(pump.index(), new PumpState(isPumpRunning(level, pump), head, CoreGraphs.face(pump.pumpFacing()),
                    flowPerRpm / headPerRpm, true));
        }
        return pumps;
    }

    /**
     * Whether this pump is dialed to run backwards as a turbine. Such a pump is never "running"
     * (below) however fast the falling water spins it: the fluid drives IT, not the other way
     * round, so none of the pump-driven machinery — priming its outlet, delivering through it,
     * lifting an open mouth into suction — applies.
     */
    public static boolean isTurbine(Level level, Node pump) {
        return Turbines.isTurbine(level, pump.pos());
    }

    /**
     * Whether a pump is spun up enough to develop head and behave as an OPEN check valve.
     * A pump below this speed (or whose facing has not resolved) is a closed valve: it
     * neither drives flow nor lets fluid pass. Shared with {@link EngineTickHandler}, which
     * keeps a network holding a running pump on the fast re-check heartbeat even while it
     * sits idle — the pump is ARMED, momentarily blocked by a full sink or a source below
     * its draw lip, and must resume the instant either changes (neither fires a block event).
     */
    public static boolean isPumpRunning(Level level, Node pump) {
        if (pump.pumpFacing() == null) return false;
        if (isTurbine(level, pump)) return false;
        return Pumps.strength(level, pump.pos()) > MIN_PUMP_SPEED;
    }

    /**
     * How much this pump can move per tick: {@code |RPM| · flowPerRpm} — the same throughput the
     * solver imposes as its internal conductance and the goggle prints as the "Output: … / cap"
     * denominator. Zero for a pump that is not spun up. The executor bounds a pump-driven settle
     * step with it, so a step the solve never sized still moves at the pump's real rating.
     */
    public static int pumpFlowCapMb(Level level, Node pump) {
        if (!isPumpRunning(level, pump)) return 0;
        return (int) Math.floor(Pumps.strength(level, pump.pos())
                * PipesNPhysicsConfig.PUMP_FLOW_PER_RPM.get());
    }

    /**
     * The viscosity the engine flows {@code fluid} at in {@code level}: the registered viscosity,
     * THINNED for a molten fluid in an ultrawarm dimension — vanilla parity, generalized. Vanilla
     * spreads lava 3× faster in the Nether (block tick delay 10 vs 30) but NeoForge's
     * {@code FluidType} carries one flat viscosity, so the dimension rule lives here: any fluid
     * at/above {@code MOLTEN_TEMPERATURE_K} (lava 1300, modded melts ≥1000; water 300 stays
     * water) divides its viscosity by {@code ULTRAWARM_VISCOSITY_THINNING} (default the vanilla
     * 3). Every display that prints viscosity (goggle, /pipegraph) reads THIS number, so what
     * the player sees matches how the pipe flows. Floor 1: some modded fluids register 0.
     */
    public static double effectiveViscosity(Level level, FluidStack fluid) {
        var type = fluid.getFluid().getFluidType();
        double viscosity = Math.max(1, type.getViscosity(fluid));
        double thinning = PipesNPhysicsConfig.ULTRAWARM_VISCOSITY_THINNING.get();
        if (thinning > 1 && level.dimensionType().ultraWarm()
                && type.getTemperature(fluid) >= PipesNPhysicsConfig.MOLTEN_TEMPERATURE_K.get()) {
            viscosity /= thinning;
        }
        return Math.max(1, viscosity);
    }

    // ------------------------------------------------------------------ edge statics

    
    /** Resolve every edge's fluid-independent {@link EdgeStatics} once, before the per-fluid passes. */
    private static Map<Integer, EdgeStatics> computeEdgeStatics(Level level, Graph graph) {
        Map<Integer, EdgeStatics> statics = new HashMap<>(graph.edges().size() * 2);
        for (Edge edge : graph.edges()) {
            statics.put(edge.index(), edgeStatics(level, graph, edge));
        }
        return statics;
    }


    /**
     * The deepest elevation a supply may sit at for a pump drawing through ONE pipe cell: a WET
     * cell already holds a column and sustains a full suction limit below it, a DRY one has to be
     * ESTABLISHED, which a pump manages only on its pulling share and only below the cell's own
     * weir LIP. This is the rule the solve's own crest gate applies ({@code NetworkSolver.crestFactor}),
     * read one CELL at a time: a walk takes the running maximum over the cells it crosses, which for
     * a single run is that run's crest and for a path across several is the worst of them.
     *
     * A JUNCTION is such a cell: it is a real pipe block holding a real slot, but the graph
     * contracts runs BETWEEN junctions, so a hop from one junction to the next is an edge with no
     * cells at all and no crest of its own. In a lattice — where every pipe has three or more
     * connections, so nearly every edge is zero-length — reading the crest per edge therefore
     * reported almost no gate at all (the bare {@code pumpY − SUCTION_LIMIT} fallback), while the
     * few real runs beside them reported the true half-block. Adjacent pipes then came out red
     * next to green with nothing to explain it (reported 2026-08-26; the tell is a `/pipegraph`
     * pump reading `pull 8.00 ↓` on a bone-dry network).
     */
    public static double drawableFloorAt(Level level, BlockPos cell, double primeAllowance) {
        double suction = PipesNPhysicsConfig.SUCTION_LIMIT.get();
        boolean wet = true;
        if (PipeStore.capacityMb() > 0) {
            PipeStore.Store store = PipeStore.at(level, cell);
            wet = store != null && store.amount() > 0;
        }
        return wet ? MotionHead.effectiveY(level, cell) - suction
                : PipeWindow.lipY(level, cell) - Math.min(primeAllowance, suction);
    }

    /**
     * How far a pump developing {@code pumpHead} blocks of push may establish DOWN through its own
     * dry suction line: a pump sucks far more weakly than it pushes, so it spends only
     * {@code pumpPullHeadFraction} of its head doing it (0.1 by default — a 16 RPM pump lifts 4
     * blocks and starts a dry line 0.4 below the pipe). Clamped to the suction limit, which is
     * cavitation and belongs to the fluid rather than to the pump: no RPM buys a column past it.
     *
     * Establishment ONLY. Once the line holds fluid the crest is wet and the column sustains down
     * to the full suction limit like any siphon — the fraction never shrinks a working line.
     */
    public static double pumpPrimeAllowance(double pumpHead) {
        return PipeFlowExecutor.params().pumpPrimeAllowance(pumpHead);
    }

    /** One edge's fluid-independent statics: its valve throttle and its crest geometry. */
    static EdgeStatics edgeStatics(Level level, Graph graph, Edge edge) {
        double crestHeight = Double.NaN;
        double crestPos = 0;
        BlockPos crestCell = null;
        boolean crestWet = true;
        FluidStack carrying = FluidStack.EMPTY;
        boolean split = false;
        boolean stores = PipeStore.capacityMb() > 0;
        // One walk, one block-entity lookup per cell: the crest geometry and what the run is
        // carrying are both read off the same pass over its cells.
        for (int i = 0; i < edge.pipes().size(); i++) {
            BlockPos pos = edge.pipes().get(i);
            double cellY = MotionHead.effectiveY(level, pos);
            PipeStore.Store cell = stores ? PipeStore.at(level, pos) : null;
            int held = cell == null ? 0 : cell.amount();
            if (Double.isNaN(crestHeight) || cellY > crestHeight) {
                crestHeight = cellY;
                crestPos = (i + 1.0) / (edge.length() + 1);
                crestCell = pos;
                crestWet = !stores || held > 0;
            }
            if (held <= 0) continue;
            if (carrying.isEmpty()) carrying = cell.fluid().copyWithAmount(1);
            else split |= !FluidStack.isSameFluidSameComponents(carrying, cell.fluid());
        }
        // The crest cell's LIP (its outer shell bottom, the draw-lip datum) is the WEIR
        // threshold: a supply reaching it pours into the cell and over by plain gravity, so
        // a dry crest only gates below it. Same datum as the draw lip, so a tank resting AT
        // its lip sits exactly at the gate boundary, never walled a hair above it.
        double crestFloor = crestCell != null ? PipeWindow.lipY(level, crestCell) : Double.NaN;
        return new EdgeStatics(runThrottle(level, graph, edge),
                crestHeight, crestFloor, crestPos, crestWet, FluidKinds.parcel(carrying), split);
    }

    /**
     * The tightest valve throttle along a run, as a 0..1 conductance factor (1 when no
     * valve restricts it). A valve the shaft has shut is already rejected by
     * {@code FluidPass.runAcceptsFluid}, so only opened valves reach here; the most-closed
     * one sets the rate. A ONE-WAY valve is a graph NODE (its run splits there), so its
     * throttle no longer sits on either edge's cell list — fold it into both incident
     * edges; in series the tightest cap still governs.
     */
    private static double runThrottle(Level level, Graph graph, Edge edge) {
        if (!PipesNPhysicsConfig.ENABLE_VALVE_THROTTLE.get()) return 1;
        double factor = 1;
        for (BlockPos cell : edge.pipes()) {
            if (level.getBlockEntity(cell) instanceof ValveThrottle valve) {
                factor = Math.min(factor, valve.pipesnphysics$valveThrottle());
            }
        }
        factor = Math.min(factor, gateThrottle(level, graph.node(edge.a())));
        factor = Math.min(factor, gateThrottle(level, graph.node(edge.b())));
        return factor;
    }

    /** An end node's throttle — only a one-way gate carries one (a CLOSED gate must stay a
     *  held-column wall, never a 0-throttle VALVE block). */
    private static double gateThrottle(Level level, Node node) {
        if (!node.isOneWayGate()) return 1;
        return level.getBlockEntity(node.pos()) instanceof ValveThrottle valve
                ? valve.pipesnphysics$valveThrottle() : 1;
    }

    // ------------------------------------------------------------------ output

}
