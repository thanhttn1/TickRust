package me.thanhtnt2.tickrust.mixin.compat.hbm;

import com.hbm.handler.EntityEffectHandler;
import me.thanhtnt2.tickrust.compat.hbm.HbmMixinCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EntityEffectHandler.class, remap = false)
public abstract class EntityEffectHandlerMixin {
    @Inject(method = "craterBiomeRadiation(Lnet/minecraft/world/entity/LivingEntity;)V",
            at = @At("HEAD"), cancellable = true)
    private static void tickrust$cacheCleanQuartBiome(LivingEntity entity, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_ENTITY_AND_HAZARD)) {
            return;
        }
        Level level = entity.level();
        if (level.isClientSide()) {
            return;
        }
        BlockPos pos = entity.blockPosition();
        long blockKey = pos.asLong();
        int dimIdentity = System.identityHashCode(level);
        long now = level.getGameTime();
        long[] state = HbmMixinCaches.getBiomeState(entity);
        if (state != null && state.length >= 4
                && state[2] == 1L
                && state[0] == blockKey
                && state[3] == dimIdentity) {
            long dt = now - state[1];
            if (dt >= 0L && dt < 40L) {
                ci.cancel();
                return;
            }
        }
        float rad = EntityEffectHandler.craterBiomeRad(level.getBiome(pos), false);
        boolean isClean = rad <= 0.0f;
        HbmMixinCaches.putBiomeState(entity, state, blockKey, dimIdentity, now, isClean);
        if (isClean) {
            ci.cancel();
        }
    }
}
