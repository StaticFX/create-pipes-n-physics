package de.devin.pipesnphysics;

import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.fluids.FluidStack;

/** DEV/TEST-ONLY: fluids with a temperature marker that the dev sameness mixin ignores, like CROWNS (#96). */
public final class TestFluidVariants {
    public static final String TEMPERATURE = "pnpTestTemperature";

    private TestFluidVariants() {}

    /** mb of fluid carrying a temperature marker. */
    public static FluidStack warm(Fluid fluid, int mb, float kelvin) {
        CompoundTag tag = new CompoundTag();
        tag.putFloat(TEMPERATURE, kelvin);
        FluidStack stack = new FluidStack(fluid, mb);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    /** The marked temperature, or NaN when the stack carries none. */
    public static float temperature(FluidStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.contains(TEMPERATURE) ? data.copyTag().getFloat(TEMPERATURE) : Float.NaN;
    }

    /** Whether a and b differ only in a temperature marker. */
    public static boolean sameIgnoringTemperature(FluidStack a, FluidStack b) {
        if (!hasTemperature(a) && !hasTemperature(b)) return false;
        if (a.getFluid() != b.getFluid()) return false;
        return withoutCustomData(a).equals(withoutCustomData(b));
    }

    private static boolean hasTemperature(FluidStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.contains(TEMPERATURE);
    }

    private static DataComponentPatch withoutCustomData(FluidStack stack) {
        return stack.getComponentsPatch().forget(type -> type == DataComponents.CUSTOM_DATA);
    }
}
