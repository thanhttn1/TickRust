package me.thanhtnt2.tickrust.mixin.compat.flowingfluids;

import me.thanhtnt2.tickrust.compat.flowingfluids.FFFluidCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import traben.flowing_fluids.FFWaterlogging;

@Mixin(value = FFWaterlogging.class, remap = false)
public abstract class FFWaterloggingMixin {
    @Inject(
            method = "isLeveled(Lnet/minecraft/world/level/block/state/BlockState;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$fastIsLeveled(BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || state == null) {
            return;
        }
        cir.setReturnValue(FFFluidCaches.isLeveledFast(state));
    }

    @Inject(
            method = "isLegacyWaterloggable(Lnet/minecraft/world/level/block/state/BlockState;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$fastIsLegacyWaterloggable(BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || state == null) {
            return;
        }
        cir.setReturnValue(FFFluidCaches.isLegacyWaterloggableFast(state));
    }
}
