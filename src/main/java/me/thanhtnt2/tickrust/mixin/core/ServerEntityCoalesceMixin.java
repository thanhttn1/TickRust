package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreTrackerDiffEngine;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(ServerEntity.class)
public abstract class ServerEntityCoalesceMixin {
    @Shadow
    @Final
    private ServerLevel level;

    @Shadow
    @Final
    private Entity entity;

    @Shadow
    @Final
    private int updateInterval;

    @Shadow
    private int tickCount;

    @Shadow
    private List<Entity> lastPassengers;

    @Inject(method = "sendChanges()V", at = @At("HEAD"), cancellable = true)
    private void tickrust$coalesceFarSlowEntityChanges(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_TRACKER_DIFF)) {
            return;
        }
        if (this.entity instanceof Player
                || this.entity.hasImpulse
                || this.entity.hurtMarked
                || this.entity.getEntityData().isDirty()
                || !this.entity.getPassengers().equals(this.lastPassengers)
                || (this.entity instanceof LivingEntity living && !living.getAttributes().getAttributesToSync().isEmpty())) {
            return;
        }
        if (CoreTrackerDiffEngine.shouldCoalesceServerEntity(this.level, this.entity, this.tickCount, this.updateInterval)) {
            this.tickCount++;
            ci.cancel();
        }
    }
}
