package me.thanhtnt2.tickrust.mixin.compat.industrial;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import mekanism.common.content.network.HeatNetwork;
import mekanism.common.lib.transmitter.DynamicNetwork;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = HeatNetwork.class, remap = false)
public abstract class MekanismHeatNetworkMixin {
    @Shadow
    private double heatLost;

    @Shadow
    private double heatTransferred;

    @Inject(
            method = "onUpdate()V",
            at = @At(
                    value = "INVOKE",
                    target = "Lmekanism/common/lib/transmitter/DynamicNetwork;onUpdate()V",
                    shift = At.Shift.AFTER
            ),
            cancellable = true
    )
    private void tickrust$skipEmptyHeatNetworkUpdate(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_MEKANISM)) {
            return;
        }
        DynamicNetwork<?, ?, ?> self = (DynamicNetwork<?, ?, ?>) (Object) this;
        if (self.getTransmitters().isEmpty()) {
            this.heatLost = 0.0;
            this.heatTransferred = 0.0;
            ci.cancel();
        }
    }
}
