package me.thanhtnt2.tickrust.mixin.compat.nr;

import me.thanhtnt2.tickrust.compat.nr.NrRadiationCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "igentuman.nr.radiation.source.BlockSourceChangeProcessor", remap = false)
public abstract class NrBlockSourceMixin {
    @Inject(
            method = "markChanged(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$skipNonRadioactiveBlockChange(ServerLevel level, BlockPos pos, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_NUCLEAR_RADIATION_RUST)) {
            return;
        }
        if (NrRadiationCaches.shouldSkipMarkChanged(level, pos)) {
            ci.cancel();
        }
    }
}
