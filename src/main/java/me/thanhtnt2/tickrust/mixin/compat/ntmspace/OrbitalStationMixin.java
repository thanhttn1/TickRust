package me.thanhtnt2.tickrust.mixin.compat.ntmspace;

import com.ntmspace.orbit.OrbitalStation;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(value = OrbitalStation.class, remap = false)
public abstract class OrbitalStationMixin {
    @Shadow
    public List<BlockPos> errorsAt;

    @Shadow
    public int errorTimer;

    @Inject(method = "update(Lnet/minecraft/world/level/Level;)V", at = @At("HEAD"))
    private void tickrust$reuseErrorsList(Level level, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_ORBITAL_AND_MACHINES)) {
            return;
        }
        if (level == null || level.isClientSide()) {
            return;
        }
        if (this.errorTimer <= 0 && this.errorsAt != null && !this.errorsAt.isEmpty()) {
            this.errorsAt.clear();
        }
    }
}
