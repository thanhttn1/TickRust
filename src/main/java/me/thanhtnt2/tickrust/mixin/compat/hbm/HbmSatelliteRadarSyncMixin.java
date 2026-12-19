package me.thanhtnt2.tickrust.mixin.compat.hbm;

import com.hbm.saveddata.satellites.SatelliteRadar;
import me.thanhtnt2.tickrust.compat.hbm.HbmFastCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SatelliteRadar.class, remap = false)
public abstract class HbmSatelliteRadarSyncMixin {
    @Inject(
            method = "onCommandImpl(Lnet/minecraft/world/level/Level;[Ljava/lang/String;)V",
            at = @At("HEAD")
    )
    private void tickrust$ensureRadarForSatellite(Level level, String[] args, CallbackInfo ci) {
        if (RuntimeFlags.isEnabled(TickRustModuleId.HBM_RBMK_AND_MACHINES)
                && args != null
                && args.length > 0
                && "survey".equals(args[0])) {
            HbmFastCaches.ensureRadarPopulated(level);
        }
    }
}
