package me.thanhtnt2.tickrust.mixin.compat.create;

import com.simibubi.create.content.kinetics.fan.AirCurrent;
import com.simibubi.create.content.kinetics.fan.IAirCurrentSource;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(value = AirCurrent.class, remap = false)
public abstract class AirCurrentMixin {
    @Shadow
    @Final
    public IAirCurrentSource source;

    @Shadow
    public float maxDistance;

    @Shadow
    protected List<Entity> caughtEntities;

    @Inject(method = "tickAffectedEntities(Lnet/minecraft/world/level/Level;)V", at = @At("HEAD"), cancellable = true)
    private void tickrust$skipEmptyAffectedEntities(Level world, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE)) {
            return;
        }
        if (this.caughtEntities == null || this.caughtEntities.isEmpty()) {
            ci.cancel();
            return;
        }
        if (this.source != null && this.source.getSpeed() == 0.0f) {
            this.caughtEntities.clear();
            ci.cancel();
        }
    }

    @Inject(method = "findEntities()V", at = @At("HEAD"), cancellable = true)
    private void tickrust$skipIdleFindEntities(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE)) {
            return;
        }
        if (this.maxDistance <= 0.0f || this.source == null || this.source.getSpeed() == 0.0f) {
            if (this.caughtEntities != null) {
                this.caughtEntities.clear();
            }
            ci.cancel();
        }
    }
}
