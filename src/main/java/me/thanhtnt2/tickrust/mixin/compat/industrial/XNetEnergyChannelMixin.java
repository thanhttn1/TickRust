package me.thanhtnt2.tickrust.mixin.compat.industrial;

import mcjty.rftoolsbase.api.xnet.channels.IControllerContext;
import mcjty.xnet.apiimpl.energy.EnergyChannelSettings;
import mcjty.xnet.apiimpl.energy.EnergyConnectedEntity;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(value = EnergyChannelSettings.class, remap = false)
public abstract class XNetEnergyChannelMixin {
    @Shadow
    private List<EnergyConnectedEntity> energyExtractors;

    @Shadow
    private List<EnergyConnectedEntity> energyConsumers;

    @Inject(
            method = "tick(ILmcjty/rftoolsbase/api/xnet/channels/IControllerContext;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lmcjty/xnet/apiimpl/energy/EnergyChannelSettings;updateCache(ILmcjty/rftoolsbase/api/xnet/channels/IControllerContext;)V",
                    shift = At.Shift.AFTER
            ),
            cancellable = true
    )
    private void tickrust$skipUnpairedEnergyChannel(int channel, IControllerContext context, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_XNET)) {
            return;
        }
        if (this.energyExtractors != null && this.energyConsumers != null
                && (this.energyExtractors.isEmpty() || this.energyConsumers.isEmpty())) {
            ci.cancel();
        }
    }
}
