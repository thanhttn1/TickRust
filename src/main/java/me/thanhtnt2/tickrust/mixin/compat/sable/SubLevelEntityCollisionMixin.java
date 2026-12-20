package me.thanhtnt2.tickrust.mixin.compat.sable;

import dev.ryanhcode.sable.api.math.LevelReusedVectors;
import dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision;
import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SubLevelEntityCollision.class, remap = false)
public abstract class SubLevelEntityCollisionMixin {
    @Inject(
            method = "collide(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Ldev/ryanhcode/sable/api/math/LevelReusedVectors;)Ldev/ryanhcode/sable/sublevel/entity_collision/SubLevelEntityCollision$CollisionInfo;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$skipNoPhysicsCollision(
            Entity entity,
            Vec3 motion,
            Vec3 worldMotion,
            LevelReusedVectors reused,
            CallbackInfoReturnable<SubLevelEntityCollision.CollisionInfo> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_SABLE) || entity == null) {
            return;
        }
        boolean canFastSkip = entity.isRemoved()
                || SableIdleCaches.hasNoSubLevelsAndNotTracking(entity)
                || ((entity.isSpectator() || entity.noPhysics) && SableIdleCaches.isNotTrackingSubLevel(entity));
        if (canFastSkip) {
            SubLevelEntityCollision.CollisionInfo info = new SubLevelEntityCollision.CollisionInfo();
            info.motion = (entity instanceof ServerPlayer || worldMotion == null || motion == null)
                    ? motion
                    : motion.add(worldMotion);
            cir.setReturnValue(info);
        }
    }
}
