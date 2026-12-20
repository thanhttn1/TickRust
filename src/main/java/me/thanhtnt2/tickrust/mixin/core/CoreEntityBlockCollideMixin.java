package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.core.CoreInlineBlockCollider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

// priority 1100: runs cleanly after Lithium's @Overwrite(priority = 1000)
@Mixin(value = Entity.class, priority = 1100)
public abstract class CoreEntityBlockCollideMixin {
    @Inject(
            method = "collideBoundingBox(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/world/level/Level;Ljava/util/List;)Lnet/minecraft/world/phys/Vec3;",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private static void tickrust$inlineSolidBlockCollide(
            Entity entity,
            Vec3 vec,
            AABB collisionBox,
            Level level,
            List<VoxelShape> potentialHits,
            CallbackInfoReturnable<Vec3> cir
    ) {
        Vec3 fast = CoreInlineBlockCollider.tryCollideBoundingBox(entity, vec, collisionBox, level, potentialHits);
        if (fast != null) {
            cir.setReturnValue(fast);
        }
    }
}
