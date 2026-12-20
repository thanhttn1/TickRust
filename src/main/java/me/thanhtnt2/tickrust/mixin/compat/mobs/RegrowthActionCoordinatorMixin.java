package me.thanhtnt2.tickrust.mixin.compat.mobs;

import com.mactso.regrowth.actions.ActionCoordinator;
import me.thanhtnt2.tickrust.compat.mobs.RegrowthCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ActionCoordinator.class, remap = false)
public abstract class RegrowthActionCoordinatorMixin {
    @Inject(
            method = "coordinateLivingEntityActions(Lnet/minecraft/world/entity/LivingEntity;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$fastRejectUnconfiguredEntity(LivingEntity entity, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_REGROWTH)) {
            return;
        }
        if (entity == null
                || !entity.isAlive()
                || entity.isRemoved()
                || entity.level().isClientSide()
                || !RegrowthCache.hasRegrowthAction(entity)) {
            ci.cancel();
        }
    }
}
