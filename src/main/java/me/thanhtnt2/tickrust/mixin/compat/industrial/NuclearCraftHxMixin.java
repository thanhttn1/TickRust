package me.thanhtnt2.tickrust.mixin.compat.industrial;

import com.nred.nuclearcraft.multiblock.hx.HeatExchanger;
import com.nred.nuclearcraft.multiblock.hx.HeatExchangerLogic;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = HeatExchangerLogic.class, remap = false)
public abstract class NuclearCraftHxMixin {
    @Inject(method = "prepareTransferProposals()V", at = @At("HEAD"), cancellable = true)
    private void tickrust$skipEmptyHeatExchangerProposals(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_NUCLEARCRAFT)) {
            return;
        }
        HeatExchangerLogic self = (HeatExchangerLogic) (Object) this;
        HeatExchanger hx = self.multiblock;
        if (hx == null || (hx.masterShellInlet == null && (hx.networks == null || hx.networks.isEmpty()))) {
            ci.cancel();
        }
    }
}
