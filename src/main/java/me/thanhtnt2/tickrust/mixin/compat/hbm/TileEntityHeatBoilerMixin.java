package me.thanhtnt2.tickrust.mixin.compat.hbm;

import com.hbm.inventory.fluid.tank.FluidTankNTM;
import com.hbm.tileentity.machine.TileEntityHeatBoiler;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = TileEntityHeatBoiler.class, remap = false)
public abstract class TileEntityHeatBoilerMixin {
    @Shadow
    public FluidTankNTM[] tanks;

    @Unique
    private FluidTankNTM[] tickrust$sendingCache;

    @Unique
    private FluidTankNTM[] tickrust$receivingCache;

    @Inject(method = "getSendingTanks()[Lcom/hbm/inventory/fluid/tank/FluidTankNTM;", at = @At("HEAD"), cancellable = true)
    private void tickrust$cachedSending(CallbackInfoReturnable<FluidTankNTM[]> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_RBMK_AND_MACHINES) || this.tanks == null || this.tanks.length < 2) {
            return;
        }
        FluidTankNTM[] c = this.tickrust$sendingCache;
        if (c == null || c[0] != this.tanks[1]) {
            c = new FluidTankNTM[]{this.tanks[1]};
            this.tickrust$sendingCache = c;
        }
        cir.setReturnValue(c);
    }

    @Inject(method = "getReceivingTanks()[Lcom/hbm/inventory/fluid/tank/FluidTankNTM;", at = @At("HEAD"), cancellable = true)
    private void tickrust$cachedReceiving(CallbackInfoReturnable<FluidTankNTM[]> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_RBMK_AND_MACHINES) || this.tanks == null || this.tanks.length < 1) {
            return;
        }
        FluidTankNTM[] c = this.tickrust$receivingCache;
        if (c == null || c[0] != this.tanks[0]) {
            c = new FluidTankNTM[]{this.tanks[0]};
            this.tickrust$receivingCache = c;
        }
        cir.setReturnValue(c);
    }
}
