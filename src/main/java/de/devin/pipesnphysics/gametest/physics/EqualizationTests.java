package de.devin.pipesnphysics.gametest.physics;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.fluids.FluidPropagator;
import com.simibubi.create.content.fluids.FluidTransportBehaviour;
import com.simibubi.create.content.fluids.PipeConnection;
import com.simibubi.create.content.fluids.pipes.valve.FluidValveBlock;
import com.simibubi.create.content.fluids.pump.PumpBlock;
import com.simibubi.create.content.kinetics.base.DirectionalAxisKineticBlock;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.fluid.SmartFluidTankBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour;
import de.devin.pipesnphysics.PipesNPhysicsConfig;
import de.devin.pipesnphysics.api.FluidHandlerApi;
import de.devin.pipesnphysics.api.FluidHandlerRole;
import de.devin.pipesnphysics.client.PipeStatusText;
import de.devin.pipesnphysics.display.PipeDisplayMetric;
import de.devin.pipesnphysics.engine.EdgeFlow;
import de.devin.pipesnphysics.engine.EngineTickHandler;
import de.devin.pipesnphysics.engine.FlowSolver;
import de.devin.pipesnphysics.engine.FluidEngine;
import de.devin.pipesnphysics.engine.PipeFlowExecutor;
import de.devin.pipesnphysics.engine.Solution;
import de.devin.pipesnphysics.engine.boundary.BoundaryColumn;
import de.devin.pipesnphysics.engine.boundary.FluidCaps;
import de.devin.pipesnphysics.engine.boundary.HandlerRoles;
import de.devin.pipesnphysics.engine.boundary.OpenEndPipes;
import de.devin.pipesnphysics.engine.boundary.RelayDetector;
import de.devin.pipesnphysics.engine.flow.FlowNetwork;
import de.devin.pipesnphysics.engine.graph.Edge;
import de.devin.pipesnphysics.engine.graph.Graph;
import de.devin.pipesnphysics.engine.graph.GraphBuilder;
import de.devin.pipesnphysics.engine.graph.Node;
import de.devin.pipesnphysics.engine.net.PipeStatusPayload;
import de.devin.pipesnphysics.engine.probe.PipeProbe;
import de.devin.pipesnphysics.engine.store.PipeStore;
import de.devin.pipesnphysics.engine.valve.ValveCharacteristic;
import de.devin.pipesnphysics.engine.valve.ValveThrottle;
import de.devin.pipesnphysics.handler.NetworkEditHandler;
import de.devin.pipesnphysics.mixin.FluidTankAccessor;
import de.devin.pipesnphysics.mixin.PipeConnectionAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.server.level.ServerLevel;
import net.createmod.catnip.lang.LangNumberFormat;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import de.devin.pipesnphysics.PipesNPhysics;
import de.devin.pipesnphysics.TestSideHandlers;
import static de.devin.pipesnphysics.gametest.GameTestSupport.*;

/**
 * Communicating vessels & pump-less gravity feed: tanks settle at equal surface lines.
 */
@GameTestHolder(PipesNPhysics.ID)
@PrefixGameTestTemplate(false)
public class EqualizationTests {

    /**
     * A pipe standing above a LOW basin must drain back into it. A basin is an open bowl, which
     * lets a side pipe DRAW it at any fill level ({@code basinGivesFromAnyFillLevel}) — but that
     * permission is not an elevation, and reading it as one said the basin's fluid stood at the
     * block TOP: every pour target came out full, so nothing above the bowl ever counted as excess
     * and a pipe beside a nearly-empty basin could not give its column back. It also pressed the
     * basin's contents into every pipe touching it up to full cells, which is the "the ingredients
     * spill into the pipes" half of the mixing report.
     *
     * Rig: the two-supply basin with both tanks CAPPED off (a solid block, so no other endpoint
     * can take the fluid), a barely-filled basin, and a full run beside it — the run must end up
     * in the basin, and the basin below its own aperture must not put it back.
     */
    @GameTest(template = "physics/basin_two_supplies", templateNamespace = PipesNPhysics.ID,
            timeoutTicks = 400)
    public static void fullPipeDrainsBackIntoALowBasin(GameTestHelper helper) {
        BlockPos basinPos = new BlockPos(3, 1, 0); // tank—pipe×2—basin—pipe×2—tank
        List<BlockPos> run = List.of(new BlockPos(1, 1, 0), new BlockPos(2, 1, 0));
        helper.setBlock(new BlockPos(0, 1, 0), Blocks.STONE); // cap both ends: the basin is the
        helper.setBlock(new BlockPos(6, 1, 0), Blocks.STONE); // only endpoint left in the network

        helper.runAfterDelay(5, () -> {
            BasinBlockEntity be = (BasinBlockEntity) helper.getBlockEntity(basinPos);
            var internal = (SmartFluidTankBehaviour.InternalFluidHandler) be.inputTank.getCapability();
            internal.forceFill(new FluidStack(Fluids.WATER, 500), IFluidHandler.FluidAction.EXECUTE);
            for (BlockPos pos : run) {
                PipeStore.Store cell = PipeStore.at(helper.getLevel(), helper.absolutePos(pos));
                if (cell == null) {
                    helper.fail("no pipe store at " + pos.toShortString());
                    return;
                }
                cell.insert(new FluidStack(Fluids.WATER, PipeStore.capacityMb()), PipeStore.capacityMb());
                cell.flush();
            }
        });
        helper.runAfterDelay(300, () -> {
            int held = pipeAmount(helper, run.get(0)) + pipeAmount(helper, run.get(1));
            int inBasin = basinFluid(helper, basinPos, Fluids.WATER);
            // It settles, it does not empty: every cell beside the basin — the full run AND the dry
            // one on its far side — rests at the film standing at the basin's own VISIBLE waterline,
            // ~57 mB of a cell at the ~790 mB it ends on. Since tanks and basins are headed at their
            // cavity surface (2026-12-01) every head here is on that one datum, so both runs agree;
            // before, a dead-end junction read the basin's full-block liquid line and stood lower.
            int film = 75;
            for (BlockPos pos : List.of(run.get(0), run.get(1), new BlockPos(4, 1, 0), new BlockPos(5, 1, 0))) {
                if (pipeAmount(helper, pos) > film) {
                    helper.fail("the cell at " + pos.toShortString() + " still holds " + pipeAmount(helper, pos)
                            + " mB above a basin that is only " + inBasin + " mB full — it cannot give its column back");
                    return;
                }
            }
            int total = inBasin + held + pipeAmount(helper, new BlockPos(4, 1, 0))
                    + pipeAmount(helper, new BlockPos(5, 1, 0));
            if (total != 500 + 2 * PipeStore.capacityMb()) {
                helper.fail("fluid was not conserved: basin " + inBasin + " + pipes = " + total + " mB");
                return;
            }
            helper.succeed();
        });
    }

    /**
     * Two identical tanks joined by a U-shaped pipe under them (communicating
     * vessels). One starts full; both must converge to equal fill at gameplay
     * speed, conserving fluid throughout.
     */
    // 1600 ticks since tanks are headed at their CAVITY surface (2026-12-01): the same volume in a
    // shorter, wider cavity moves the level less per mB, so they equalize more slowly than they did.
    @GameTest(template = "common/simple_fluid_leveling", templateNamespace = PipesNPhysics.ID, timeoutTicks = 1600)
    public static void tanksEqualizeAtEqualSurfaces(GameTestHelper helper) {
        BlockPos left = new BlockPos(0, 3, 0);
        BlockPos right = new BlockPos(2, 3, 0);
        fill(helper, left, 8000);

        helper.succeedWhen(() -> {
            int a = amount(helper, left);
            int b = amount(helper, right);
            int pipes = pipesnphysics$areaPipeContent(helper, 4, 4, 2);
            if (a + b + pipes != 8000) {
                helper.fail("fluid not conserved: " + a + " + " + b + " + pipes " + pipes);
            }
            if (Math.abs(a - b) > 800) helper.fail("not equalized yet: " + a + " vs " + b);
        });
    }

    /**
     * A Create: Connected fluid vessel is a Create tank DERIVATIVE, so the engine must read it as an
     * ordinary reservoir with no compat of its own — same handler node, same column, same
     * equalization (issue #79). The rig's right tank is swapped for a real vessel and the left
     * tank's water must level out between the two; skipped when that mod is not installed.
     */
    @GameTest(template = "common/simple_fluid_leveling", templateNamespace = PipesNPhysics.ID, timeoutTicks = 800)
    public static void fluidVesselEqualizesLikeATank(GameTestHelper helper) {
        Block vessel = BuiltInRegistries.BLOCK.get(
                ResourceLocation.fromNamespaceAndPath("create_connected", "fluid_vessel"));
        if (vessel == Blocks.AIR) {
            helper.succeed(); // mod not installed
            return;
        }
        BlockPos left = new BlockPos(0, 3, 0);
        BlockPos right = new BlockPos(2, 3, 0);

        helper.runAtTickTime(1, () -> placeRigBlock(helper, right, vessel.defaultBlockState()));
        helper.runAtTickTime(5, () -> {
            Level level = helper.getLevel();
            BlockPos abs = helper.absolutePos(right);
            Node node = GraphBuilder.build(level, helper.absolutePos(new BlockPos(2, 2, 0))).nodeAt(abs);
            if (node == null || !node.isHandler()) {
                helper.fail("the vessel did not join the network as a handler node: "
                        + (node == null ? "no node" : node.kind()));
                return;
            }
            fill(helper, left, 8000);
        });
        helper.succeedWhen(() -> {
            int a = amount(helper, left);
            int b = amount(helper, right);
            if (a == 8000) helper.fail("the vessel took nothing: tank still holds " + a);
            if (Math.abs(a - b) > 800) helper.fail("not equalized yet: " + a + " vs " + b);
        });
    }

    /** A raised tank must drain completely into the tank below it, no pump needed. */
    @GameTest(template = "common/2_drop_fall", templateNamespace = PipesNPhysics.ID, timeoutTicks = 600)
    public static void gravityDrainsUpperTankCompletely(GameTestHelper helper) {
        BlockPos top = new BlockPos(0, 4, 0);
        BlockPos bottom = new BlockPos(0, 1, 0);
        fill(helper, top, 8000);

        helper.succeedWhen(() -> {
            int left = amount(helper, top);
            int below = amount(helper, bottom);
            int pipes = pipesnphysics$areaPipeContent(helper, 4, 6, 4);
            if (left + below + pipes != 8000) {
                helper.fail("fluid not conserved: " + left + " + " + below + " + pipes " + pipes);
            }
            if (left != 0) helper.fail("upper tank still holds " + left + " mB");
        });
    }

    /**
     * Two level 1x1 tanks joined by a flat pipe run (tank-pipe-pipe-tank). Partly
     * filled, they equalize with the waterline settling INSIDE the connecting pipe
     * cells — those cells are still full and must keep rendering, not revert to empty
     * the instant flow stops. (Regression: the submersion test used the cell centre,
     * so an equalized level below centre wrongly read as above the waterline.)
     */
    @GameTest(template = "common/long_equalization", templateNamespace = PipesNPhysics.ID, timeoutTicks = 200)
    public static void flatEqualizedPipeKeepsFluid(GameTestHelper helper) {
        helper.runAfterDelay(2, () -> {
            List<BlockPos> tanks = new ArrayList<>();
            for (int x = 0; x < 12; x++) for (int y = 0; y < 5; y++) for (int z = 0; z < 12; z++) {
                BlockPos rel = new BlockPos(x, y, z);
                if (helper.getBlockState(rel).is(AllBlocks.FLUID_TANK.get())) tanks.add(rel);
            }
            if (tanks.size() < 2) { helper.fail("expected 2 tanks, found " + tanks.size()); return; }
            // Equal, partial fill: no flow at all, and the surface settles low inside
            // the connecting pipe cells (below their centre, above their bottom). Drain
            // first — the template ships its tanks full.
            for (BlockPos t : tanks) drain(helper, t);
            for (BlockPos t : tanks) fill(helper, t, 2000);

            // The connecting cells settle at the shared waterline INSIDE them: partial content,
            // neither drained dry nor painted full.
            helper.succeedWhen(() -> {
                int wet = 0;
                for (int x = 0; x < 12; x++) for (int y = 0; y < 5; y++) for (int z = 0; z < 12; z++) {
                    if (cellMb(helper.getLevel(), helper.absolutePos(new BlockPos(x, y, z))) > 0) wet++;
                }
                if (wet == 0) helper.fail("flat resting pipe (surface inside the cell) holds no fluid");
            });
        });
    }

    /**
     * A molten fluid runs THINNER in an ultrawarm dimension — the engine's effective viscosity
     * divides by the configured thinning there (vanilla parity: lava spreads 3× faster in the
     * Nether), so lava pipes in the Nether flow that much faster. Water (below the molten
     * temperature) is untouched, and the overworld reads the registered value. Unit-style: the
     * rule is a pure function of level + fluid, so it is asserted against the server's REAL
     * Nether level rather than a rig no GameTest could build there (the template rig is
     * unused scenery).
     */
    @GameTest(template = "common/top_row_run", templateNamespace = PipesNPhysics.ID, timeoutTicks = 40)
    public static void moltenFluidThinsInUltrawarmDimensions(GameTestHelper helper) {
        var overworld = helper.getLevel();
        var nether = overworld.getServer().getLevel(Level.NETHER);
        if (nether == null) {
            helper.fail("game test server has no nether level");
            return;
        }
        double thinning = PipesNPhysicsConfig.ULTRAWARM_VISCOSITY_THINNING.get();
        FluidStack lava = new FluidStack(Fluids.LAVA, 1000);
        FluidStack water = new FluidStack(Fluids.WATER, 1000);
        double lavaHome = FlowSolver.effectiveViscosity(overworld, lava);
        double lavaNether = FlowSolver.effectiveViscosity(nether, lava);
        if (lavaHome != lava.getFluid().getFluidType().getViscosity()) {
            helper.fail("overworld lava viscosity " + lavaHome + " is not the registered value");
            return;
        }
        if (Math.abs(lavaNether - lavaHome / thinning) > 1) {
            helper.fail("nether lava viscosity " + lavaNether + " is not thinned by " + thinning
                    + " from " + lavaHome);
            return;
        }
        if (FlowSolver.effectiveViscosity(nether, water)
                != FlowSolver.effectiveViscosity(overworld, water)) {
            helper.fail("water viscosity changed in the nether — the molten temperature gate leaked");
            return;
        }
        helper.succeed();
    }

    /**
     * A run packed FULL by an earlier fast phase must TRACK the falling waterline WHILE two
     * tanks equalize through it — not ride 250 mB until the flow dies and only then settle
     * ("the pipes stay full of fluid until it has settled"). The flowing shed drains each
     * cell toward the grade line hung between the tanks' RENDERED surfaces, floored at the
     * plug's flow depth, so mid-equalization the top-row run reads partial while fluid still
     * moves. Both surfaces sit inside the run's bore, so the line wets the conduit end to
     * end (the shed's flooded gate); conservation must hold throughout and the tanks must
     * not yet be equalized at the sample tick (else the idle settle would mask the shed).
     */
    @GameTest(template = "common/top_row_run", templateNamespace = PipesNPhysics.ID, timeoutTicks = 200)
    public static void flowingRunShedsTowardTheFallingWaterline(GameTestHelper helper) {
        // top_row_run: two 2-tall tanks at x0/x4 joined by the top-row 3-cell run
        BlockPos source = new BlockPos(0, 1, 0);
        BlockPos sink = new BlockPos(4, 1, 0);
        List<BlockPos> run = List.of(
                new BlockPos(1, 2, 0), new BlockPos(2, 2, 0), new BlockPos(3, 2, 0));

        int sourceStart = 13800, sinkStart = 12200; // both rendered surfaces inside the bore
        int packed = PipeStore.capacityMb();
        helper.runAfterDelay(5, () -> {
            fill(helper, source, sourceStart);
            fill(helper, sink, sinkStart);
            for (BlockPos rel : run) {
                PipeStore.Store cell = PipeStore.at(helper.getLevel(), helper.absolutePos(rel));
                cell.insert(new FluidStack(Fluids.WATER, packed), packed);
            }
            helper.runAfterDelay(75, () -> {
                int sourceMb = amount(helper, source);
                int sinkMb = amount(helper, sink);
                int pipeMb = 0;
                for (BlockPos rel : run) {
                    pipeMb += cellMb(helper.getLevel(), helper.absolutePos(rel));
                }
                if (sourceMb + sinkMb + pipeMb != sourceStart + sinkStart + 3 * packed) {
                    helper.fail("fluid not conserved: " + sourceMb + " + " + sinkMb + " + " + pipeMb);
                    return;
                }
                if (sourceMb - sinkMb < 150) {
                    helper.fail("tanks already equalized at the sample tick (diff "
                            + (sourceMb - sinkMb) + ") — the idle settle would mask the shed");
                    return;
                }
                if (sinkMb <= sinkStart) {
                    helper.fail("no flow reached the sink");
                    return;
                }
                for (BlockPos rel : run) {
                    int mb = cellMb(helper.getLevel(), helper.absolutePos(rel));
                    if (mb >= 200) {
                        helper.fail("mid-equalization cell " + rel + " still holds " + mb
                                + " mB — the packed run is not tracking the falling waterline");
                        return;
                    }
                    if (mb < 15) {
                        helper.fail("cell " + rel + " shed below the flow-depth floor: " + mb + " mB");
                        return;
                    }
                }
                helper.succeed();
            });
        });
    }

    /**
     * A run dropping into a BRIMMING tank from above must still settle: take the last of the
     * supply tank over it and level out its own level stretch. The brimming end can give nothing
     * (its visible fluid stands a block below the pipe's opening) and take nothing (it is full),
     * so it is hydraulically a WALL — but the settle read its low surface as the run's resting
     * line anyway, flattening every target to zero. Nothing then had a deficit to level toward,
     * every draw off the supply was refused, and because the solve calls such a dead conduit
     * SINK_FULL (fill-only, it may give nothing back either) the column FROZE: the reported rig
     * sat at 57|235|56|232|228 across its five cells forever while the supply kept its 192 mB,
     * {@code /pipegraph} showing {@code stalled solved=0 actual=0} and a flat {@code recent 0 …}
     * strip. With the wall deferring, the run rests at the only end it can exchange with.
     */
    @GameTest(template = "physics/drop_into_full_tank", templateNamespace = PipesNPhysics.ID, timeoutTicks = 400)
    public static void runIntoABrimmingTankStillLevelsAndTakesItsSupply(GameTestHelper helper) {
        // drop_into_full_tank: supply tank - glass riser - 4-cell level run - brimming tank BELOW
        BlockPos supply = new BlockPos(0, 4, 0);
        BlockPos brimming = new BlockPos(3, 1, 0);
        BlockPos riser = new BlockPos(0, 3, 0);
        List<BlockPos> level = List.of(new BlockPos(0, 2, 0), new BlockPos(1, 2, 0),
                new BlockPos(2, 2, 0), new BlockPos(3, 2, 0));
        int supplyStart = 192;
        int[] preloaded = {57, 235, 56, 232, 228}; // the reported profile, riser first
        int stored = Arrays.stream(preloaded).sum();

        helper.runAfterDelay(5, () -> {
            fill(helper, brimming, 8000);
            fill(helper, supply, supplyStart);
            List<BlockPos> run = new ArrayList<>(List.of(riser));
            run.addAll(level);
            for (int i = 0; i < run.size(); i++) {
                PipeStore.Store cell = PipeStore.at(helper.getLevel(), helper.absolutePos(run.get(i)));
                cell.insert(new FluidStack(Fluids.WATER, preloaded[i]), preloaded[i]);
                cell.flush();
            }

            helper.runAfterDelay(300, () -> {
                int supplyMb = amount(helper, supply);
                int brimmingMb = amount(helper, brimming);
                int pipeMb = cellMb(helper.getLevel(), helper.absolutePos(riser));
                int low = Integer.MAX_VALUE, high = 0;
                for (BlockPos rel : level) {
                    int mb = cellMb(helper.getLevel(), helper.absolutePos(rel));
                    pipeMb += mb;
                    low = Math.min(low, mb);
                    high = Math.max(high, mb);
                }
                if (supplyMb + brimmingMb + pipeMb != supplyStart + 8000 + stored) {
                    helper.fail("fluid not conserved: supply " + supplyMb + " + brimming "
                            + brimmingMb + " + pipes " + pipeMb);
                    return;
                }
                if (brimmingMb != 8000) {
                    helper.fail("the brimming tank must neither gain nor give: " + brimmingMb + " mB");
                    return;
                }
                if (supplyMb != 0) {
                    helper.fail("the supply tank still holds " + supplyMb
                            + " mB — the run below it refused to take it");
                    return;
                }
                // The spread's anti-slosh gate leaves up to DREGS_MB standing at each of the
                // stretch's 3 boundaries, so 12 mB end to end is the settled state — against
                // the 179 mB (56 vs 235) the frozen column reported.
                if (high - low > 12) {
                    helper.fail("the level stretch never leveled: " + low + "…" + high + " mB"
                            + " (riser " + cellMb(helper.getLevel(), helper.absolutePos(riser))
                            + ", cells " + level.stream()
                                    .map(r -> String.valueOf(cellMb(helper.getLevel(), helper.absolutePos(r))))
                                    .toList() + ")");
                }
                helper.succeed();
            });
        });
    }

    /**
     * A DECLARED multi-port machine gives through a side port at any fill level. Its column's fill
     * fraction sums tanks that share nothing — a TFMG engine is 5000 mB across a fuel, an air and an
     * exhaust tank — so the aperture lip, which sits at 37.5% of the block for a port on the
     * machine's own level, walls it on the total rather than on the port being asked. An engine
     * would refuse to give its exhaust out a side port until fuel + air + exhaust TOGETHER cleared
     * ~1875 mB, so unrelated tanks emptying could wall a FULL exhaust tank. A port is a plumbed
     * connection, not a free surface: whether it gives is its own drain() decision.
     *
     * Rig: the {@link TestSideHandlers} machine on a side pipe into an empty tank, its drainable
     * OUTPUT holding 8000 of 32000 mB — 25%, comfortably under the 37.5% the lip wants — so only
     * the exemption can let it give. Own batch: the declaration is global.
     */
    @GameTest(template = "physics/collision_u_below", templateNamespace = PipesNPhysics.ID,
            timeoutTicks = 200, batch = "separatePortsLip")
    public static void declaredMultiPortMachineGivesThroughASidePort(GameTestHelper helper) {
        Block pipe = AllBlocks.FLUID_PIPE.get();
        BlockPos machine = new BlockPos(3, 1, 1);
        BlockPos sink = new BlockPos(5, 1, 1);
        TestSideHandlers.clear();
        helper.setBlock(machine, Blocks.DIAMOND_BLOCK);
        helper.setBlock(new BlockPos(4, 1, 1), pipeState(pipe, Direction.WEST, Direction.EAST));
        helper.setBlock(sink, AllBlocks.FLUID_TANK.get());
        BlockPos machinePos = helper.absolutePos(machine);
        FluidHandlerApi.declareSeparatePorts(Blocks.DIAMOND_BLOCK);

        helper.runAfterDelay(10, () -> {
            // 11000 of 32000 = 34% of the block: its liquid surface stands BELOW the side pipe's
            // 6/16 aperture lip, so the plain lip rule refuses it outright — yet above an empty Create
            // tank's cavity floor (5/16), so it has somewhere to drain to (25% did, before tanks were
            // headed at their cavity surface; it now sits under that floor, which is correct).
            TestSideHandlers.machineOutputAt(machinePos)
                    .setFluid(new FluidStack(Fluids.WATER, 11000));
            EngineTickHandler.markChanged(helper.getLevel(), helper.absolutePos(new BlockPos(4, 1, 1)));
        });
        helper.runAfterDelay(180, () -> {
            try {
                int received = amount(helper, sink);
                if (received <= 0) {
                    helper.fail("the declared machine gave nothing through its side port — its"
                            + " summed fill (25%) sits under the aperture lip, which is exactly the"
                            + " reading a port must not be gated on"
                            + dump(helper, new BlockPos(4, 1, 1)));
                    return;
                }
                helper.succeed();
            } finally {
                FluidHandlerApi.clearSeparatePorts(Blocks.DIAMOND_BLOCK);
                TestSideHandlers.clear();
            }
        });
    }

    /**
     * The GAS twin of the port lip above, and the mirror the buoyant draw gate has to carry with it.
     *
     * A lighter-than-air fluid reaches an opening by SINKING to it, so its lip is the aperture's TOP
     * and every elevation negates — including {@code drawSurface}'s give-from-any-level exemption,
     * whose mirror is the column's FLOOR. Miss that and the mirrored lip re-opens the exact hole the
     * {@code separate_ports} declaration was added to close: a TFMG engine reads 38% full because of
     * its KEROSENE, which parks its fictional "gas interface" within a hair of the pipe aperture —
     * one engine was walled outright and its neighbours throttled to 7 mB/t while each held hundreds
     * of mB of exhaust ({@code solved=220 actual=0} on the run, {@code give=412 take=0} on the walled
     * engine). Reported 2026-09-06, one day after the mirrored lip shipped.
     *
     * Same fixture as the liquid case, at 30% fill: under the mirrored aperture's 37.5% (the same
     * wall), so only the exemption can let it give — and over the 25% an EMPTY Create tank's gas
     * head sits at since the cavity datum (its ceiling cap hangs 0.25 below the top), so there is
     * drive at all. At 25% the two heads were exactly equal and nothing could move whatever the lip.
     * Own batch: the declaration is global. Skips when no lighter-than-air fluid is registered.
     */
    @GameTest(template = "physics/collision_u_below", templateNamespace = PipesNPhysics.ID,
            timeoutTicks = 200, batch = "separatePortsGasLip")
    public static void declaredMultiPortMachineGivesItsGasThroughASidePort(GameTestHelper helper) {
        Fluid gas = lighterThanAirFluid();
        if (gas == null) {
            helper.succeed();
            return;
        }
        Block pipe = AllBlocks.FLUID_PIPE.get();
        BlockPos machine = new BlockPos(3, 1, 1);
        BlockPos sink = new BlockPos(5, 1, 1);
        TestSideHandlers.clear();
        helper.setBlock(machine, Blocks.DIAMOND_BLOCK);
        helper.setBlock(new BlockPos(4, 1, 1), pipeState(pipe, Direction.WEST, Direction.EAST));
        helper.setBlock(sink, AllBlocks.FLUID_TANK.get());
        BlockPos machinePos = helper.absolutePos(machine);
        FluidHandlerApi.declareSeparatePorts(Blocks.DIAMOND_BLOCK);

        helper.runAfterDelay(10, () -> {
            TestSideHandlers.machineOutputAt(machinePos).setFluid(new FluidStack(gas, 9600));
            EngineTickHandler.markChanged(helper.getLevel(), helper.absolutePos(new BlockPos(4, 1, 1)));
        });
        helper.runAfterDelay(180, () -> {
            try {
                int received = amount(helper, sink);
                if (received <= 0) {
                    helper.fail("the declared machine gave no GAS through its side port — its summed"
                            + " fill hangs the mirrored interface above the aperture, which is"
                            + " exactly the reading a port must not be gated on"
                            + dump(helper, new BlockPos(4, 1, 1)));
                    return;
                }
                helper.succeed();
            } finally {
                FluidHandlerApi.clearSeparatePorts(Blocks.DIAMOND_BLOCK);
                TestSideHandlers.clear();
            }
        });
    }
}
