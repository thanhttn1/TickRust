package me.thanhtnt2.tickrust.mixin.compat.world;

import me.thanhtnt2.tickrust.compat.world.LeafEventsCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.olafski.fastleafdecay.FastLeafDecay", remap = false)
public abstract class FastLeafDecayMixin {
    @Inject(
            method = "notifyNeighbors(Lnet/neoforged/neoforge/event/level/BlockEvent$NeighborNotifyEvent;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$skipLeaflessNotify(BlockEvent.NeighborNotifyEvent event, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_LEAF_EVENTS) || event == null) {
            return;
        }
        BlockState state = event.getState();
        if (state == null || !state.isAir()) {
            ci.cancel();
            return;
        }
        if (event.getLevel() instanceof ServerLevel serverLevel
                && !LeafEventsCache.hasNearbyTagLeaves(serverLevel, event.getPos())) {
            ci.cancel();
        }
    }
}
