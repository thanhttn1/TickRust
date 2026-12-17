package me.thanhtnt2.tickrust.mixin.compat.flowingfluids;

import me.thanhtnt2.tickrust.compat.flowingfluids.FFFluidCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import traben.flowing_fluids.FFFluidUtils;

@Mixin(value = FFFluidUtils.class, remap = false)
public abstract class FFFluidUtilsMixin {
    @Inject(method = "matchInfiniteBiomes(Lnet/minecraft/core/Holder;)Z", at = @At("HEAD"), cancellable = true)
    private static void tickrust$lookupInfiniteBiome(Holder<Biome> biome, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || biome == null) {
            return;
        }
        Boolean cached = FFFluidCaches.getInfiniteBiome(biome);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(method = "matchInfiniteBiomes(Lnet/minecraft/core/Holder;)Z", at = @At("RETURN"))
    private static void tickrust$storeInfiniteBiome(Holder<Biome> biome, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || biome == null) {
            return;
        }
        Boolean res = cir.getReturnValue();
        if (res != null) {
            FFFluidCaches.putInfiniteBiome(biome, res.booleanValue());
        }
    }

    @Inject(
            method = "checkBlockIsNonDisplacer(Lnet/minecraft/world/level/material/Fluid;Lnet/minecraft/world/level/block/state/BlockState;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$lookupNonDisplacer(Fluid fluid, BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || fluid == null || state == null) {
            return;
        }
        Boolean cached = FFFluidCaches.getNonDisplacer(fluid, state);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(
            method = "checkBlockIsNonDisplacer(Lnet/minecraft/world/level/material/Fluid;Lnet/minecraft/world/level/block/state/BlockState;)Z",
            at = @At("RETURN")
    )
    private static void tickrust$storeNonDisplacer(Fluid fluid, BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || fluid == null || state == null) {
            return;
        }
        Boolean res = cir.getReturnValue();
        if (res != null) {
            FFFluidCaches.putNonDisplacer(fluid, state, res.booleanValue());
        }
    }
}
