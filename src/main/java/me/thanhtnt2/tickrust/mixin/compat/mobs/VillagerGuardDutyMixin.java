package me.thanhtnt2.tickrust.mixin.compat.mobs;

import com.gamergaming.villagerguardgunners.ai.GuardAutomaticDutyMovementGoal;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GuardAutomaticDutyMovementGoal.class, remap = false)
public abstract class VillagerGuardDutyMixin {
    @Shadow
    public abstract GuardAutomaticDutyMovementGoal.MovementOwner activeOwner();

    @Inject(method = "tick()V", at = @At("HEAD"), cancellable = true)
    private void tickrust$skipIdleGuardDutyTick(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_VILLAGER_GUARD_GUNNERS)) {
            return;
        }
        if (this.activeOwner() == null) {
            ci.cancel();
        }
    }
}
