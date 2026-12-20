package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreSymmetricLosCache;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LivingEntity.class, priority = 1100)
public abstract class LivingEntityLosMixin {
    @Inject(
            method = "hasLineOfSight(Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private void tickrust$fastVoxelLineOfSight(Entity target, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS)) {
            return;
        }
        byte fast = CoreSymmetricLosCache.tryFastLineOfSight((LivingEntity) (Object) this, target);
        if (fast == 1) {
            cir.setReturnValue(true);
        } else if (fast == 0) {
            cir.setReturnValue(false);
        }
    }
}
