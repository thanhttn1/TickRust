package me.thanhtnt2.tickrust.mixin.compat.adpother;

import me.thanhtnt2.tickrust.compat.adpother.AdChimneysCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "com.endertech.minecraft.mods.adchimneys.world.Events", remap = false)
public abstract class AdChimneysEventsMixin {
    @Inject(
            method = "onBlockChanged(Lnet/neoforged/neoforge/event/level/BlockEvent$NeighborNotifyEvent;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$skipNonEmitterBlockChanged(BlockEvent.NeighborNotifyEvent event, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG)) {
            return;
        }
        if (AdChimneysCache.shouldSkipBlockChanged(event)) {
            ci.cancel();
        }
    }
}
