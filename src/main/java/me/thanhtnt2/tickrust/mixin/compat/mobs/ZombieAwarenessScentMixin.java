package me.thanhtnt2.tickrust.mixin.compat.mobs;

import com.corosus.zombieawareness.EntityScent;
import com.corosus.zombieawareness.ZAUtil;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ZAUtil.class, remap = false)
public abstract class ZombieAwarenessScentMixin {
    @Inject(method = "tickAI(Lnet/minecraft/world/entity/Mob;)V", at = @At("HEAD"), cancellable = true)
    private static void tickrust$fastRejectInactiveMobAi(Mob mob, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_ZOMBIE_AWARENESS)) {
            return;
        }
        if (mob == null || !mob.isAlive() || mob.isRemoved() || mob.isNoAi() || mob.level().isClientSide()) {
            ci.cancel();
        }
    }

    @Inject(
            method = "getSenseNearEntity(Lnet/minecraft/world/entity/Entity;)Lcom/corosus/zombieawareness/EntityScent;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$fastRejectClientOrDeadScentLookup(Entity entity, CallbackInfoReturnable<EntityScent> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_ZOMBIE_AWARENESS)) {
            return;
        }
        if (entity == null || !entity.isAlive() || entity.isRemoved() || entity.level().isClientSide()) {
            cir.setReturnValue(null);
        }
    }
}
