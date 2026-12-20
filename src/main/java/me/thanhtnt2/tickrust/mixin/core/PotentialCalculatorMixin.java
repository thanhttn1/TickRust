package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CorePotentialEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.PotentialCalculator;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Arrays;
import java.util.List;

@Mixin(PotentialCalculator.class)
public abstract class PotentialCalculatorMixin {
    @Shadow
    @Final
    private List<?> charges;

    @Unique
    private double[] tickrust$xs;

    @Unique
    private double[] tickrust$ys;

    @Unique
    private double[] tickrust$zs;

    @Unique
    private double[] tickrust$charges;

    @Unique
    private int tickrust$chargeCount = 0;

    @Inject(method = "addCharge", at = @At("TAIL"), require = 1)
    private void tickrust$mirrorCharge(BlockPos pos, double charge, CallbackInfo ci) {
        if (charge == 0.0 || !RuntimeFlags.isEnabled(TickRustModuleId.CORE_POTENTIAL_SIMD)) {
            return;
        }
        int n = this.tickrust$chargeCount;
        if (this.tickrust$xs == null) {
            int initCap = 16;
            this.tickrust$xs = new double[initCap];
            this.tickrust$ys = new double[initCap];
            this.tickrust$zs = new double[initCap];
            this.tickrust$charges = new double[initCap];
        } else if (n >= this.tickrust$xs.length) {
            int nextCap = this.tickrust$xs.length * 2;
            this.tickrust$xs = Arrays.copyOf(this.tickrust$xs, nextCap);
            this.tickrust$ys = Arrays.copyOf(this.tickrust$ys, nextCap);
            this.tickrust$zs = Arrays.copyOf(this.tickrust$zs, nextCap);
            this.tickrust$charges = Arrays.copyOf(this.tickrust$charges, nextCap);
        }
        this.tickrust$xs[n] = pos.getX();
        this.tickrust$ys[n] = pos.getY();
        this.tickrust$zs[n] = pos.getZ();
        this.tickrust$charges[n] = charge;
        this.tickrust$chargeCount = n + 1;
    }

    @Inject(method = "getPotentialEnergyChange", at = @At("HEAD"), cancellable = true, require = 1)
    private void tickrust$fastEvalPotential(BlockPos pos, double charge, CallbackInfoReturnable<Double> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_POTENTIAL_SIMD)) {
            return;
        }
        if (charge == 0.0 || this.charges.isEmpty()) {
            cir.setReturnValue(0.0);
            return;
        }
        // Fallback if module was toggled ON mid-lifecycle after earlier charges were added.
        if (this.tickrust$xs == null || this.tickrust$chargeCount != this.charges.size()) {
            return;
        }
        double res = CorePotentialEngine.evaluateSoa(
                this,
                this.tickrust$chargeCount,
                this.tickrust$xs,
                this.tickrust$ys,
                this.tickrust$zs,
                this.tickrust$charges,
                pos.getX(),
                pos.getY(),
                pos.getZ(),
                charge
        );
        cir.setReturnValue(res);
    }
}
