package de.devin.pipesnphysics.client;

import de.devin.pipesnphysics.PipesNPhysics;
import net.createmod.catnip.lang.LangBuilder;
import net.createmod.catnip.lang.LangNumberFormat;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared {@link LangBuilder} shorthands for the goggle tooltip mixins, including
 * the Create-boiler-style colored bar run (green up to {@code filled} with a
 * bright tip, dark red for the rest) appended inline after a label and value so
 * the number and the bar read as one line instead of two.
 */
public final class GoggleText {
    private GoggleText() {}

    public static LangBuilder lang(String key) {
        return new LangBuilder(PipesNPhysics.ID).translate(key);
    }

    public static LangBuilder text(String text) {
        return new LangBuilder(PipesNPhysics.ID).text(text);
    }

    public static LangBuilder bars(int count, ChatFormatting format) {
        return new LangBuilder(PipesNPhysics.ID)
                .text("|".repeat(Math.max(0, count)))
                .style(format);
    }

    /**
     * Appends a boiler-style bar run to {@code line}: dark-green bars with a
     * bright-green tip up to {@code filled}, dark-red for the consumed remainder.
     */
    public static void appendBars(LangBuilder line, int filled, int segments) {
        line.add(bars(Math.max(0, filled - 1), ChatFormatting.DARK_GREEN))
                .add(bars(filled > 0 ? 1 : 0, ChatFormatting.GREEN))
                .add(bars(Math.max(0, segments - filled), ChatFormatting.DARK_RED));
    }

    /** A solid meter: filled blocks in the given colour, the rest hollow. */
    public static void appendMeter(LangBuilder line, int filled, int segments, ChatFormatting color) {
        filled = Math.clamp(filled, 0, segments);
        line.add(text("▮".repeat(filled)).style(color))
                .add(text("▯".repeat(segments - filled)).style(ChatFormatting.DARK_GRAY));
    }

    /** The fluid's name in its own colour, with the amount beside it when there is one. */
    public static LangBuilder fluid(FluidStack fluid, int mb) {
        LangBuilder line = text(fluid.getHoverName().getString()).color(GoggleClient.fluidColor(fluid));
        if (mb > 0) {
            line.add(text("  " + LangNumberFormat.format(mb)).style(ChatFormatting.WHITE))
                    .add(lang("gui.goggles.mb").style(ChatFormatting.DARK_GRAY));
        }
        return line;
    }

    public static Rows rows() {
        return new Rows();
    }

    /** Tooltip lines whose labelled rows share one value column. */
    public static final class Rows {
        private record Row(String labelKey, ChatFormatting labelStyle, LangBuilder value) {}

        private final List<Object> entries = new ArrayList<>();

        /** A line that spans the row, such as a status or the fluid. */
        public Rows line(LangBuilder line) {
            entries.add(line);
            return this;
        }

        public Rows row(String labelKey, LangBuilder value) {
            return row(labelKey, ChatFormatting.GRAY, value);
        }

        public Rows row(String labelKey, ChatFormatting labelStyle, LangBuilder value) {
            entries.add(new Row(labelKey, labelStyle, value));
            return this;
        }

        public void emit(List<Component> tooltip) {
            int column = 0;
            for (Object entry : entries) {
                if (entry instanceof Row row) column = Math.max(column, labelWidth(row));
            }
            int space = Math.max(1, GoggleClient.width(" "));
            column += 2 * space;
            for (Object entry : entries) {
                if (entry instanceof Row row) {
                    int pad = Math.max(1, Math.round((column - labelWidth(row)) / (float) space));
                    lang(row.labelKey()).style(row.labelStyle())
                            .add(text(" ".repeat(pad)))
                            .add(row.value())
                            .forGoggles(tooltip, 1);
                } else {
                    ((LangBuilder) entry).forGoggles(tooltip, 1);
                }
            }
        }

        private static int labelWidth(Row row) {
            return GoggleClient.width(lang(row.labelKey()).string());
        }
    }
}
