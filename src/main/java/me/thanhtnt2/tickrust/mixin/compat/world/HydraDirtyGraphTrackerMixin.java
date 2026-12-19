package me.thanhtnt2.tickrust.mixin.compat.world;

import me.thanhtnt2.tickrust.compat.world.HydraKernelCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "me.thanhtnt2.hydrakernel.kernel.graph.DirtyGraphTracker", remap = false)
public abstract class HydraDirtyGraphTrackerMixin {
    @Inject(
            method = "onNeighborNotify(Lnet/neoforged/neoforge/event/level/BlockEvent$NeighborNotifyEvent;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$skipEmptyChunkDirtyNotify(BlockEvent.NeighborNotifyEvent event, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_HYDRAKERNEL)) {
            return;
        }
        if (HydraKernelCache.shouldSkipNeighborNotify(event)) {
            ci.cancel();
        }
    }
}
