package me.thanhtnt2.tickrust.mixin.compat.create;

import com.simibubi.create.foundation.collision.CollisionList;
import com.simibubi.create.foundation.collision.ContinuousOBBCollider;
import com.simibubi.create.foundation.collision.OrientedBB;
import me.thanhtnt2.tickrust.compat.create.CreateObbBridge;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ContinuousOBBCollider.class, remap = false)
public abstract class ContinuousObbColliderMixin {
    @Inject(
            method = "collideMany(Lcom/simibubi/create/foundation/collision/CollisionList;Lcom/simibubi/create/foundation/collision/CollisionList;Lcom/simibubi/create/foundation/collision/OrientedBB;Lnet/minecraft/world/phys/Vec3;FZ)Lcom/simibubi/create/foundation/collision/ContinuousOBBCollider$CollisionResponse;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$collideManyRust(
            CollisionList inList,
            CollisionList outList,
            OrientedBB obb,
            Vec3 motion,
            float maxUpStep,
            boolean checkSurface,
            CallbackInfoReturnable<ContinuousOBBCollider.CollisionResponse> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE_AND_SABLE)) {
            return;
        }
        ContinuousOBBCollider.CollisionResponse resp = CreateObbBridge.tryCollideManyRust(
                inList, outList, obb, motion, maxUpStep, checkSurface
        );
        if (resp != null) {
            cir.setReturnValue(resp);
        }
    }
}
