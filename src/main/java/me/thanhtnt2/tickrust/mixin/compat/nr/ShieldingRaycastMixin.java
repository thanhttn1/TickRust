package me.thanhtnt2.tickrust.mixin.compat.nr;

import igentuman.nr.radiation.shielding.world.AttenuationResult;
import igentuman.nr.radiation.shielding.world.ShieldingRaycast;
import me.thanhtnt2.tickrust.compat.nr.NrRaycastCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ShieldingRaycast.class, remap = false)
public abstract class ShieldingRaycastMixin {
    @Inject(
            method = "cast(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;)Ligentuman/nr/radiation/shielding/world/AttenuationResult;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$lookupCachedRay(ServerLevel level, Vec3 from, Vec3 to, CallbackInfoReturnable<AttenuationResult> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_NUCLEAR_RADIATION_RUST) || level == null || from == null || to == null) {
            return;
        }
        AttenuationResult hit = NrRaycastCache.lookup(level, from, to);
        if (hit != null) {
            cir.setReturnValue(hit);
        }
    }

    @Inject(
            method = "cast(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;)Ligentuman/nr/radiation/shielding/world/AttenuationResult;",
            at = @At("RETURN")
    )
    private static void tickrust$storeCachedRay(ServerLevel level, Vec3 from, Vec3 to, CallbackInfoReturnable<AttenuationResult> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_NUCLEAR_RADIATION_RUST) || level == null || from == null || to == null) {
            return;
        }
        AttenuationResult res = cir.getReturnValue();
        if (res != null) {
            NrRaycastCache.store(level, from, to, res);
        }
    }
}
