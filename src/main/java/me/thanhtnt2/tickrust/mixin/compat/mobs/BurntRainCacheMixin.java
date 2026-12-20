package me.thanhtnt2.tickrust.mixin.compat.mobs;

import me.thanhtnt2.tickrust.compat.mobs.MobCompatCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.pixelbank.burnt.procedures.IsRainingProcedure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = IsRainingProcedure.class, remap = false)
public abstract class BurntRainCacheMixin {
    @Inject(method = "isGloballyRaining(Lnet/minecraft/world/level/LevelAccessor;)Z", at = @At("HEAD"), cancellable = true)
    private static void tickrust$lookupCachedGlobalRain(LevelAccessor world, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_BURNT)) {
            return;
        }
        if (world instanceof Level level) {
            Boolean cached = MobCompatCaches.getGloballyRainingCached(level);
            if (cached != null) {
                cir.setReturnValue(cached);
            }
        }
    }

    @Inject(method = "isGloballyRaining(Lnet/minecraft/world/level/LevelAccessor;)Z", at = @At("RETURN"))
    private static void tickrust$storeCachedGlobalRain(LevelAccessor world, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_BURNT)) {
            return;
        }
        if (world instanceof Level level) {
            Boolean res = cir.getReturnValue();
            if (res != null) {
                MobCompatCaches.putGloballyRainingCached(level, res.booleanValue());
            }
        }
    }
}
