package me.thanhtnt2.tickrust.mixin.compat.hbm;

import com.hbm.uninos.graph.Distribution;
import me.thanhtnt2.tickrust.compat.hbm.HbmFastCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Distribution.class, remap = false)
public abstract class DistributionMixin {
    @Inject(method = "weightedShare(JJJJ)J", at = @At("HEAD"), cancellable = true)
    private static void tickrust$zeroAllocWeightedShare(long amount, long share, long total, long cap, CallbackInfoReturnable<Long> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_NETWORKS_RUST)) {
            return;
        }
        cir.setReturnValue(HbmFastCaches.weightedShareExactJava(amount, share, total, cap));
    }
}
