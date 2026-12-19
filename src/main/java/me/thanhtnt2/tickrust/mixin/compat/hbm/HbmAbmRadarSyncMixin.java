package me.thanhtnt2.tickrust.mixin.compat.hbm;

import com.hbm.entity.missile.EntityMissileAntiBallistic;
import me.thanhtnt2.tickrust.compat.hbm.HbmFastCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EntityMissileAntiBallistic.class, remap = false)
public abstract class HbmAbmRadarSyncMixin {
    @Inject(method = "targetMissile()V", at = @At("HEAD"))
    private void tickrust$ensureRadarForAbm(CallbackInfo ci) {
        if (RuntimeFlags.isEnabled(TickRustModuleId.HBM_RBMK_AND_MACHINES)) {
            HbmFastCaches.ensureRadarPopulated(((Entity) (Object) this).level());
        }
    }
}
