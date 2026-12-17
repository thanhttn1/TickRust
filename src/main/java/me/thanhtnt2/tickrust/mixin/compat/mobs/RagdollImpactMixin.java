package me.thanhtnt2.tickrust.mixin.compat.mobs;

import dev.leo.ragdollreactions.physics.MobImpactReactionHandler;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MobImpactReactionHandler.class, remap = false)
public abstract class RagdollImpactMixin {
    @Inject(method = "onMobTick(Lnet/minecraft/world/entity/Mob;)V", at = @At("HEAD"), cancellable = true)
    private static void tickrust$fastRejectInactiveRagdollMob(Mob mob, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_MISC_IDLE_GUARDS)) {
            return;
        }
        if (mob == null || !mob.isAlive() || mob.isRemoved() || mob.level().isClientSide()) {
            ci.cancel();
        }
    }
}
