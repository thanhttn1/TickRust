package me.thanhtnt2.tickrust.mixin.compat.industrial;

import aztech.modern_industrialization.pipes.api.PipeNetwork;
import aztech.modern_industrialization.pipes.item.ItemNetwork;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ItemNetwork.class, remap = false)
public abstract class MiItemNetworkMixin {
    @Shadow
    long lastMovedItems;

    @Inject(method = "doNetworkTransfer(Lnet/minecraft/server/level/ServerLevel;)V", at = @At("HEAD"), cancellable = true)
    private void tickrust$skipEmptyItemPipeNetwork(ServerLevel world, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_MODERN_INDUSTRIALIZATION)) {
            return;
        }
        PipeNetwork self = (PipeNetwork) (Object) this;
        if (world == null || self.iterateTickingNodes().isEmpty()) {
            this.lastMovedItems = 0L;
            ci.cancel();
        }
    }
}
