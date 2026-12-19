package me.thanhtnt2.tickrust.mixin.compat.world;

import me.thanhtnt2.tickrust.compat.world.HydraKernelCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "me.thanhtnt2.hydrakernel.compat.modules.createfluid.CreateFluidCompatModule", remap = false)
public abstract class HydraCreateFluidCompatMixin {
    @Inject(method = "isActive()Z", at = @At("HEAD"), cancellable = true)
    private static void tickrust$cachedIsActive(CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_HYDRAKERNEL)) {
            return;
        }
        cir.setReturnValue(HydraKernelCache.isCreateFluidActiveCached());
    }

    @Inject(
            method = "onNeighborNotify(Lnet/neoforged/neoforge/event/level/BlockEvent$NeighborNotifyEvent;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$skipNonInteropNotify(BlockEvent.NeighborNotifyEvent event, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_HYDRAKERNEL)) {
            return;
        }
        if (HydraKernelCache.shouldSkipCreateFluidNotify(event)) {
            ci.cancel();
        }
    }
}
