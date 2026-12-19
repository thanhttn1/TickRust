package me.thanhtnt2.tickrust.mixin.compat.adpother;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "com.endertech.minecraft.mods.adpother.events.WorldEvents", remap = false)
public abstract class AdPotherWorldEventsMixin {
    @Inject(
            method = "onBlockChange(Lnet/neoforged/neoforge/event/level/BlockEvent$NeighborNotifyEvent;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$skipNonBlockEntityChange(BlockEvent.NeighborNotifyEvent event, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG) || event == null) {
            return;
        }
        BlockState state = event.getState();
        if (state != null && !state.hasBlockEntity()) {
            ci.cancel();
        }
    }
}
