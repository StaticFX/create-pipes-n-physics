package de.devin.pipesnphysics.mixin;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.content.fluids.pipes.FluidPipeBlockEntity;
import com.simibubi.create.content.fluids.pipes.SmartFluidPipeBlockEntity;
import com.simibubi.create.content.fluids.pipes.StraightPipeBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import de.devin.pipesnphysics.PipesNPhysicsConfig;
import de.devin.pipesnphysics.client.GoggleText;
import de.devin.pipesnphysics.client.PipeStatusText;
import de.devin.pipesnphysics.engine.FlowSolver;
import de.devin.pipesnphysics.engine.Solution;
import de.devin.pipesnphysics.engine.flow.SettleNote;
import de.devin.pipesnphysics.engine.net.PipeExpert;
import de.devin.pipesnphysics.engine.net.PipeStatusClient;
import de.devin.pipesnphysics.engine.net.PipeStatusPayload;
import net.createmod.catnip.lang.LangBuilder;
import net.createmod.catnip.lang.LangNumberFormat;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.fluids.FluidType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Adds engine information to the Engineer's Goggles overlay when looking at a
 * pipe: status, fluid, flow rate and direction, and the lift left. Sneaking adds
 * the gauge pressure and the fluid's physical properties; expert mode shows those
 * always, plus the raw solve. Labelled rows share one value column.
 *
 * The simulation is server-authoritative, so the tooltip is fed by a throttled
 * request/answer packet pair ({@link PipeStatusClient}); the displayed data is
 * at most a few ticks old.
 */
@Mixin(value = {FluidPipeBlockEntity.class, StraightPipeBlockEntity.class,
        SmartFluidPipeBlockEntity.class}, remap = false)
public abstract class PipeGoggleInfoMixin extends SmartBlockEntity implements IHaveGoggleInformation {
    private PipeGoggleInfoMixin() {
        super(null, null, null);
    }

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        if (!PipesNPhysicsConfig.SHOW_PIPE_GOGGLE_INFO.get()) return false;
        if (!PipesNPhysicsConfig.ENABLE_ENGINE.get()) return false;
        Level level = getLevel();
        if (level == null || !level.isClientSide()) return false;

        long now = level.getGameTime();
        PipeStatusClient.requestIfStale(getBlockPos(), now);
        PipeStatusPayload data = PipeStatusClient.current(getBlockPos(), now);
        if (data == null) return false;

        pipesnphysics$lang("gui.goggles.pipe_stats")
                .style(ChatFormatting.WHITE)
                .forGoggles(tooltip);

        GoggleText.Rows rows = GoggleText.rows();
        boolean flowing = data.status() == PipeStatusPayload.STATUS_FLOWING;
        if (!flowing) {
            // Every non-flowing state reads as one consistent, always-visible line —
            // "No Flow: <reason>" — with the specific culprit folded straight in.
            rows.line(pipesnphysics$lang(PipeStatusText.reasonKey(data))
                    .style(PipeStatusText.color(data.status())));
            // An air break has already snapped the column over the crest, so there is no "margin
            // left" to report — name the concrete fix instead (the same shape as the "Reach limit"
            // action line). The suppressed suction-margin readout lives in the sneak block below.
            if (data.statusDetail() == PipeStatusPayload.DETAIL_CREST) {
                rows.line(pipesnphysics$lang("gui.goggles.air_break_fix").style(ChatFormatting.RED));
            } else if (data.statusDetail() == PipeStatusPayload.DETAIL_BELOW_OPENING) {
                // No climb involved — the honest fix is simply more fluid in the supply.
                rows.line(pipesnphysics$lang("gui.goggles.below_opening_fix").style(ChatFormatting.GOLD));
            } else if (data.statusDetail() == PipeStatusPayload.DETAIL_OTHER_FLUID) {
                // Nothing is broken — this fluid is queued behind another. Say what ends the wait.
                rows.line(pipesnphysics$lang("gui.goggles.other_fluid_fix").style(ChatFormatting.GOLD));
            }
        }

        // The cell's real stored volume rides on the fluid line: pipes HOLD fluid, so it is a
        // first-class fact about the block being looked at (owner call, 2026-08-26).
        if (!data.fluid().isEmpty()) rows.line(GoggleText.fluid(data.fluid(), data.holdsMb()));
        if (flowing) rows.row("gui.goggles.label.flow", pipesnphysics$flowValue(data));

        // The "Lift left / Reach limit" reach readout is suppressed on ANY idle NO_FLOW run — dry OR
        // settled. A balanced pipe a hair above a low waterline would otherwise read a false "Reach
        // limit" though nothing is trying to deliver; the reason line above already explains the stop.
        // It stays for FLOWING (spare reach) and for a pump being asked to lift (NO_HEAD/BLOCKED/STALLED).
        boolean expert = PipesNPhysicsConfig.GOGGLE_EXPERT_MODE.get();
        boolean detailed = isPlayerSneaking || expert;
        if (PipeStatusText.showsReach(data)) pipesnphysics$addLift(rows, data, detailed);
        if (detailed) {
            pipesnphysics$addPressure(rows, data);
            if (!data.fluid().isEmpty()) pipesnphysics$addFluidProperties(rows, data);
        }
        rows.emit(tooltip);
        if (expert && data.expert() != null) pipesnphysics$addExpert(tooltip, data, data.expert());
        return true;
    }

    /** Icon of the block itself; encased and glass pipes have no item, so they show a plain pipe. */
    @Override
    public ItemStack getIcon(boolean isPlayerSneaking) {
        ItemStack own = new ItemStack(getBlockState().getBlock());
        return own.isEmpty() ? AllBlocks.FLUID_PIPE.asStack() : own;
    }

    /**
     * Gauge pressure in plain speech, each number carrying the words that say what it measures:
     * a positive gauge is the fluid standing OVER this cell ("3.2 blocks of fluid overhead"), a
     * negative one is how far the cell hangs ABOVE the waterline, held by suction ("2.1 blocks
     * above the waterline") — never one shared unit for the two opposite ideas, and no minus
     * signs. The air-break margin is anchored to its real reference ("of climb left on this
     * run"): it is measured at the run's WORST point (the crest), so it deliberately does not do
     * arithmetic with the local suction number, and a comfortable margin renders CALM (green)
     * rather than reading as a standing warning — gold only under 2, red under 1.
     */
    @Unique
    private void pipesnphysics$addPressure(GoggleText.Rows rows, PipeStatusPayload data) {
        if (data.hasPressure()) {
            float pressure = data.pressureBlocks();
            boolean push = pressure >= 0;
            rows.row(push ? "gui.goggles.label.pressure" : "gui.goggles.label.suction",
                    pipesnphysics$text(LangNumberFormat.format(Math.abs(pressure)))
                            .style(push ? ChatFormatting.AQUA : ChatFormatting.GOLD)
                            .add(pipesnphysics$lang(push ? "gui.goggles.pressure_unit" : "gui.goggles.suction_unit")
                                    .style(ChatFormatting.DARK_GRAY)));
        }
        if (data.hasSuctionMargin()) {
            float margin = data.suctionMarginBlocks();
            ChatFormatting color = margin < 1 ? ChatFormatting.RED
                    : margin < 2 ? ChatFormatting.GOLD : ChatFormatting.GREEN;
            rows.row("gui.goggles.label.air_break",
                    pipesnphysics$text(LangNumberFormat.format(margin)).style(color)
                            .add(pipesnphysics$lang("gui.goggles.suction_margin_unit").style(ChatFormatting.DARK_GRAY)));
        }
    }

    /**
     * The one number a builder reads first: how many blocks higher fluid can still
     * climb from this point (reservoir surfaces plus pump lift, minus elevation).
     * The meter rides on the same line, one block of lift per segment, compressed
     * past 18. When the pipe sits beyond reach the number would go negative, so a
     * self-explaining line replaces it instead. Sneaking reveals the exact
     * remaining/total budget. Gold warns when little lift is left.
     */
    @Unique
    private void pipesnphysics$addLift(GoggleText.Rows rows, PipeStatusPayload data, boolean sneaking) {
        if (!data.hasHeadroom()) return;
        float left = data.headroomBlocks();
        float total = data.headTotalBlocks();
        boolean hasBudget = total > 0.05f;
        if (left < 0) {
            // A run that is actually MOVING fluid has obviously reached — flag "Reach limit" only
            // when nothing is flowing. A downhill equalization between two tanks solves a small
            // positive flow while its friction-free ceiling sits below the probed cell (negative
            // left), and warning "raise the supply or add a pump" there flatly contradicts the
            // flow line right above it.
            if (data.status() != PipeStatusPayload.STATUS_FLOWING) {
                rows.line(pipesnphysics$lang("gui.goggles.reach_limit").style(ChatFormatting.RED));
            }
            return;
        }
        ChatFormatting color = left < 2 ? ChatFormatting.GOLD : ChatFormatting.GREEN;
        LangBuilder value = pipesnphysics$text(LangNumberFormat.format(left)).style(color);
        if (sneaking && hasBudget) {
            value.add(pipesnphysics$text(" / ").style(ChatFormatting.DARK_GRAY))
                    .add(pipesnphysics$text(LangNumberFormat.format(total)).style(ChatFormatting.GRAY));
        }
        value.add(pipesnphysics$lang("gui.goggles.blocks").style(ChatFormatting.DARK_GRAY));
        if (hasBudget) {
            int segments = Math.clamp(Math.round(total), 1, 18);
            value.add(pipesnphysics$text("  "));
            GoggleText.appendMeter(value, Math.round(segments * left / total), segments, color);
        }
        rows.row("gui.goggles.label.lift", value);
    }

    @Unique
    private static LangBuilder pipesnphysics$flowValue(PipeStatusPayload data) {
        LangBuilder value = pipesnphysics$text(LangNumberFormat.format(data.mbPerTick()))
                .style(ChatFormatting.WHITE)
                .add(pipesnphysics$lang("gui.goggles.mb_per_tick").style(ChatFormatting.DARK_GRAY));
        if (data.flowDirection() != null) {
            value.add(pipesnphysics$lang("direction." + data.flowDirection().getName())
                    .style(ChatFormatting.WHITE));
        }
        return value;
    }

    @Unique
    private void pipesnphysics$addFluidProperties(GoggleText.Rows rows, PipeStatusPayload data) {
        FluidType type = data.fluid().getFluid().getFluidType();
        rows.row("gui.goggles.label.density", ChatFormatting.DARK_GRAY,
                pipesnphysics$text(LangNumberFormat.format(type.getDensity())).style(ChatFormatting.GRAY)
                        .add(pipesnphysics$lang("gui.goggles.density_unit").style(ChatFormatting.DARK_GRAY)));
        // The EFFECTIVE viscosity the engine flows this fluid at HERE — a molten fluid reads
        // thinner in an ultrawarm dimension, so the number matches how the pipe behaves.
        Integer viscosity = (int) Math.round(FlowSolver.effectiveViscosity(getLevel(), data.fluid()));

        String tag = switch (viscosity) {
            case Integer v when v <= 1000 ->   "thin";
            case Integer v when v <= 3000 ->   "syrupy";
            case Integer v when v <= 15000 ->  "thick";
            default ->                         "sluggish";
        };

        rows.row("gui.goggles.label.viscosity", ChatFormatting.DARK_GRAY,
                pipesnphysics$text(LangNumberFormat.format(viscosity)).style(ChatFormatting.GRAY)
                        .add(pipesnphysics$lang("gui.goggles.viscosity_unit").style(ChatFormatting.DARK_GRAY))
                        .add(pipesnphysics$text(" (").style(ChatFormatting.DARK_GRAY))
                        .add(pipesnphysics$lang("gui.goggles.visc_" + tag).style(ChatFormatting.GRAY))
                        .add(pipesnphysics$text(")").style(ChatFormatting.DARK_GRAY)));
    }

    /** Expert mode: the raw solve for this cell, in its own column under an "Engine" header. */
    @Unique
    private static void pipesnphysics$addExpert(List<Component> tooltip, PipeStatusPayload data, PipeExpert e) {
        pipesnphysics$lang("gui.goggles.engine").style(ChatFormatting.WHITE).forGoggles(tooltip);
        GoggleText.Rows rows = GoggleText.rows();
        rows.row("gui.goggles.label.solved", pipesnphysics$number(e.solvedMb())
                .add(pipesnphysics$text(" / ").style(ChatFormatting.DARK_GRAY))
                .add(pipesnphysics$number(data.mbPerTick()))
                .add(pipesnphysics$lang("gui.goggles.mb_per_tick").style(ChatFormatting.DARK_GRAY)));
        if (!Float.isNaN(e.head())) {
            rows.row("gui.goggles.label.head", pipesnphysics$number(e.head())
                    .add(pipesnphysics$text(" / ").style(ChatFormatting.DARK_GRAY))
                    .add(pipesnphysics$number(e.cellY())));
        }
        if (e.cell() >= 0) {
            if (!Float.isNaN(e.headA()) && !Float.isNaN(e.headB())) {
                rows.row("gui.goggles.label.run_ends", pipesnphysics$text("a ").style(ChatFormatting.DARK_GRAY)
                        .add(pipesnphysics$number(e.headA()))
                        .add(pipesnphysics$text("  b ").style(ChatFormatting.DARK_GRAY))
                        .add(pipesnphysics$number(e.headB())));
            }
            rows.row("gui.goggles.label.run_cell", pipesnphysics$number(e.cell() + 1)
                    .add(pipesnphysics$text(" / ").style(ChatFormatting.DARK_GRAY))
                    .add(pipesnphysics$number(e.runLength())));
        }
        rows.row("gui.goggles.label.holds", pipesnphysics$number(data.holdsMb())
                .add(pipesnphysics$text(" / ").style(ChatFormatting.DARK_GRAY))
                .add(pipesnphysics$number(e.capacityMb()))
                .add(pipesnphysics$lang("gui.goggles.mb").style(ChatFormatting.DARK_GRAY)));
        if (e.reason() >= 0) {
            rows.row("gui.goggles.label.solver",
                    pipesnphysics$text(Solution.Reason.values()[e.reason()].name()).style(ChatFormatting.GOLD));
        }
        if (e.settle() >= 0) {
            rows.row("gui.goggles.label.settle",
                    pipesnphysics$text(SettleNote.values()[e.settle()].name()).style(ChatFormatting.WHITE));
        }
        if (e.recent().length > 1) {
            rows.row("gui.goggles.label.recent", pipesnphysics$text(Arrays.stream(e.recent())
                    .mapToObj(String::valueOf).collect(Collectors.joining(" "))).style(ChatFormatting.WHITE));
        }
        rows.row("gui.goggles.label.network", pipesnphysics$number(e.nodes())
                .add(pipesnphysics$lang("gui.goggles.expert.nodes").style(ChatFormatting.DARK_GRAY))
                .add(pipesnphysics$number(e.runs()))
                .add(pipesnphysics$lang("gui.goggles.expert.runs").style(ChatFormatting.DARK_GRAY)));
        rows.row("gui.goggles.label.last_solve", e.solveAge() < 0
                ? pipesnphysics$lang("gui.goggles.expert.never").style(ChatFormatting.RED)
                : pipesnphysics$number(e.solveAge())
                        .add(pipesnphysics$lang("gui.goggles.expert.ticks_ago").style(ChatFormatting.DARK_GRAY)));
        rows.emit(tooltip);
    }

    @Unique
    private static LangBuilder pipesnphysics$number(double value) {
        return pipesnphysics$text(LangNumberFormat.format(value)).style(ChatFormatting.WHITE);
    }

    @Unique
    private static LangBuilder pipesnphysics$lang(String key) {
        return GoggleText.lang(key);
    }

    @Unique
    private static LangBuilder pipesnphysics$text(String text) {
        return GoggleText.text(text);
    }
}
