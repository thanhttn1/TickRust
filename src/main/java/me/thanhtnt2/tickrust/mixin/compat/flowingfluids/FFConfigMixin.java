package me.thanhtnt2.tickrust.mixin.compat.flowingfluids;

import me.thanhtnt2.tickrust.compat.flowingfluids.FFFluidCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import traben.flowing_fluids.config.FFConfig;

@Mixin(value = FFConfig.class, remap = false)
public abstract class FFConfigMixin {
    @Inject(
            method = "isFluidAllowed(Lnet/minecraft/world/level/material/Fluid;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$lookupFluidAllowed(Fluid fluid, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || fluid == null) {
            return;
        }
        Boolean cached = FFFluidCaches.getFluidAllowed(this, fluid);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(
            method = "isFluidAllowed(Lnet/minecraft/world/level/material/Fluid;)Z",
            at = @At("RETURN")
    )
    private void tickrust$storeFluidAllowed(Fluid fluid, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || fluid == null) {
            return;
        }
        Boolean res = cir.getReturnValue();
        if (res != null) {
            FFFluidCaches.putFluidAllowed(this, fluid, res.booleanValue());
        }
    }

    @Inject(
            method = "validate()Ltraben/flowing_fluids/config/FFConfig;",
            at = @At("RETURN")
    )
    private void tickrust$invalidateOnValidate(CallbackInfoReturnable<FFConfig> cir) {
        FFFluidCaches.invalidateFluidAllowed();
    }

    @Inject(
            method = "setFromBuff(Lnet/minecraft/network/FriendlyByteBuf;)V",
            at = @At("RETURN")
    )
    private void tickrust$invalidateOnSetFromBuff(FriendlyByteBuf buf, CallbackInfo ci) {
        FFFluidCaches.invalidateFluidAllowed();
    }
}
