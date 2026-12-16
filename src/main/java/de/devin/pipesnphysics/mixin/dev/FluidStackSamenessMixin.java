package de.devin.pipesnphysics.mixin.dev;

import de.devin.pipesnphysics.TestFluidVariants;
import net.neoforged.neoforge.fluids.FluidStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** DEV/TEST-ONLY: ignores TestFluidVariants temperatures in fluid sameness, like CROWNS (#96). */
@Mixin(value = FluidStack.class, remap = false)
public abstract class FluidStackSamenessMixin {
    @Inject(method = "isSameFluidSameComponents", at = @At("RETURN"), cancellable = true)
    private static void pipesnphysics$ignoreTestTemperature(FluidStack a, FluidStack b,
                                                           CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue() && TestFluidVariants.sameIgnoringTemperature(a, b)) {
            cir.setReturnValue(true);
        }
    }
}
