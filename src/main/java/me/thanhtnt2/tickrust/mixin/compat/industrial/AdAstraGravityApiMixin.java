package me.thanhtnt2.tickrust.mixin.compat.industrial;

import earth.terrarium.adastra.common.systems.GravityApiImpl;
import me.thanhtnt2.tickrust.compat.industrial.AdAstraGravityCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = GravityApiImpl.class, remap = false)
public abstract class AdAstraGravityApiMixin {
    @Inject(
            method = "getGravity(Lnet/minecraft/resources/ResourceKey;)F",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$lookupCachedDimensionGravity(ResourceKey<Level> levelKey, CallbackInfoReturnable<Float> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_AD_ASTRA) || levelKey == null) {
            return;
        }
        Float cached = AdAstraGravityCache.get(levelKey);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(
            method = "getGravity(Lnet/minecraft/resources/ResourceKey;)F",
            at = @At("RETURN")
    )
    private void tickrust$storeCachedDimensionGravity(ResourceKey<Level> levelKey, CallbackInfoReturnable<Float> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_AD_ASTRA) || levelKey == null) {
            return;
        }
        Float res = cir.getReturnValue();
        if (res != null) {
            AdAstraGravityCache.put(levelKey, res.floatValue());
        }
    }
}
