package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreTrackerDiffEngine;
import net.minecraft.network.protocol.game.VecDeltaCodec;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(ServerEntity.class)
public abstract class ServerEntityCoalesceMixin {
    @Unique
    private static final double TICKRUST$VELOCITY_EPSILON_SQ = 1.0E-7;
    @Unique
    private static final double TICKRUST$POSITION_DELTA_EPSILON_SQ = 7.6293945E-6;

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
    @Final
    private VecDeltaCodec positionCodec;

    @Shadow
    private Vec3 lastSentMovement;

    @Shadow
    private int tickCount;

    @Shadow
    private int teleportDelay;

    @Shadow
    private boolean wasOnGround;

    @Shadow
    private List<Entity> lastPassengers;

    @Inject(method = "sendChanges()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void tickrust$coalesceFarSlowEntityChanges(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_TRACKER_DIFF)) {
            return;
        }
        // Read-only check; never mutate teleportDelay before deciding to cancel.
        if (this.teleportDelay >= 399) {
            return;
        }
        if (this.entity instanceof Player
                || this.entity.hasImpulse
                || this.entity.hurtMarked
                || this.entity.onGround() != this.wasOnGround
                || this.entity.getEntityData().isDirty()
                || !this.entity.getPassengers().equals(this.lastPassengers)
                || (this.entity instanceof LivingEntity living && !living.getAttributes().getAttributesToSync().isEmpty())) {
            return;
        }
        if (this.entity.getDeltaMovement().distanceToSqr(this.lastSentMovement) > TICKRUST$VELOCITY_EPSILON_SQ) {
            return;
        }
        if (this.positionCodec.delta(this.entity.trackingPosition()).lengthSqr() >= TICKRUST$POSITION_DELTA_EPSILON_SQ) {
            return;
        }
        if (CoreTrackerDiffEngine.shouldCoalesceServerEntity(this.level, this.entity, this.tickCount, this.updateInterval)) {
            if (this.tickCount % Math.max(1, this.updateInterval) == 0) {
                this.teleportDelay++;
            }
            this.tickCount++;
            ci.cancel();
        }
    }
}
