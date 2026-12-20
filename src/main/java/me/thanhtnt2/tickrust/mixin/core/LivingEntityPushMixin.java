package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LivingEntity.class, priority = 1100)
public abstract class LivingEntityPushMixin {
    @Inject(method = "pushEntities", at = @At("HEAD"), cancellable = true, require = 1)
    private void tickrust$applyPrecomputedPush(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH)) {
            return;
        }
        if (CoreEntitySpatialEngine.tryApplyPrecomputedPush((LivingEntity) (Object) this)) {
            ci.cancel();
        }
    }
}
