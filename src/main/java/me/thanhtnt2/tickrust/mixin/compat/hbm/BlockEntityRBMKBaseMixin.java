package me.thanhtnt2.tickrust.mixin.compat.hbm;

import com.hbm.tileentity.machine.rbmk.BlockEntityRBMKBase;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = BlockEntityRBMKBase.class, remap = false)
public abstract class BlockEntityRBMKBaseMixin {
    @Shadow
    public double heat;

    @Shadow
    @Final
    protected BlockEntityRBMKBase[] neighborCache;

    @Unique
    private int tickrust$coldCheckTicker = 0;

    @Inject(method = "moveHeat()V", at = @At("HEAD"), cancellable = true)
    private void tickrust$sleepColdAmbientColumn(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_RBMK_AND_MACHINES)) {
            return;
        }
        if (Math.abs(this.heat - 20.0) > 1e-6) {
            return;
        }
        if ((++this.tickrust$coldCheckTicker % 20) == 0) {
            return;
        }
        if (this.neighborCache != null) {
            for (int i = 0; i < this.neighborCache.length; i++) {
                BlockEntityRBMKBase nb = this.neighborCache[i];
                if (nb != null && (!nb.isRemoved()) && Math.abs(nb.heat - 20.0) > 1e-6) {
                    return;
                }
            }
        }
        ci.cancel();
    }
}
