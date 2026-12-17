package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CorePotentialEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.PotentialCalculator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Arrays;

@Mixin(PotentialCalculator.class)
public abstract class PotentialCalculatorMixin {
    @Unique
    private double[] tickrust$flatCharges = new double[32];

    @Unique
    private int tickrust$chargeCount = 0;

    @Inject(method = "addCharge", at = @At("TAIL"))
    private void tickrust$mirrorCharge(BlockPos pos, double charge, CallbackInfo ci) {
        if (charge == 0.0) {
            return;
        }
        int needed = (this.tickrust$chargeCount + 1) * 4;
        if (needed > this.tickrust$flatCharges.length) {
            this.tickrust$flatCharges = Arrays.copyOf(this.tickrust$flatCharges, Math.max(needed, this.tickrust$flatCharges.length * 2));
        }
        int base = this.tickrust$chargeCount * 4;
        this.tickrust$flatCharges[base] = pos.getX();
        this.tickrust$flatCharges[base + 1] = pos.getY();
        this.tickrust$flatCharges[base + 2] = pos.getZ();
        this.tickrust$flatCharges[base + 3] = charge;
        this.tickrust$chargeCount++;
    }

    @Inject(method = "getPotentialEnergyChange", at = @At("HEAD"), cancellable = true)
    private void tickrust$fastEvalPotential(BlockPos pos, double charge, CallbackInfoReturnable<Double> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_POTENTIAL_SIMD)) {
            return;
        }
        if (this.tickrust$chargeCount == 0 || charge == 0.0) {
            cir.setReturnValue(0.0);
            return;
        }
        double res = CorePotentialEngine.evaluate(
                this.tickrust$chargeCount,
                this.tickrust$flatCharges,
                pos.getX(),
                pos.getY(),
                pos.getZ(),
                charge
        );
        cir.setReturnValue(res);
    }
}
