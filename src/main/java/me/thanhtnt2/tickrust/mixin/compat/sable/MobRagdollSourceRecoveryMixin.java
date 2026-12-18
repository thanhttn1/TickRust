package me.thanhtnt2.tickrust.mixin.compat.sable;

import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "dev.leo.sableplayerragdoll.mob.MobRagdollSourceRecovery", remap = false)
public abstract class MobRagdollSourceRecoveryMixin {
    @Inject(method = "active(Lnet/minecraft/world/entity/LivingEntity;)Z", at = @At("HEAD"), cancellable = true)
    private static void tickrust$zeroAllocActive(LivingEntity entity, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE_AND_SABLE)) {
            return;
        }
        if (SableIdleCaches.isRagdollRecoveryAbsent(entity)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "hasRecord(Lnet/minecraft/world/entity/LivingEntity;)Z", at = @At("HEAD"), cancellable = true)
    private static void tickrust$zeroAllocHasRecord(LivingEntity entity, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE_AND_SABLE)) {
            return;
        }
        if (SableIdleCaches.isRagdollRecoveryAbsent(entity)) {
            cir.setReturnValue(false);
        }
    }
}
