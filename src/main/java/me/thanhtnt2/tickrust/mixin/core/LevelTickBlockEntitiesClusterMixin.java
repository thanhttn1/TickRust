package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(Level.class)
public abstract class LevelTickBlockEntitiesClusterMixin {
    @Unique
    private static final long TICKRUST$CLUSTER_SORT_MIN_INTERVAL_TICKS = 200L;

    @Shadow
    @Final
    protected List<TickingBlockEntity> blockEntityTickers;

    @Shadow
    @Final
    private List<TickingBlockEntity> pendingBlockEntityTickers;

    @Shadow
    public abstract boolean isClientSide();

    @Shadow
    public abstract long getGameTime();

    @Unique
    private boolean tickrust$clusterPending;

    @Unique
    private long tickrust$lastClusterTick = Long.MIN_VALUE;

    @Unique
    private long tickrust$tickStartNs;

    @Inject(method = "tickBlockEntities", at = @At("HEAD"), require = 1)
    private void tickrust$onTickBlockEntitiesHead(CallbackInfo ci) {
        if (this.isClientSide() || !RuntimeFlags.isEnabled(TickRustModuleId.CORE_CHUNK_CLUSTER_BE)) {
            this.tickrust$clusterPending = false;
            this.tickrust$tickStartNs = 0L;
            return;
        }
        if (!this.pendingBlockEntityTickers.isEmpty()) {
            this.tickrust$clusterPending = true;
        }
        if (RuntimeFlags.isTelemetryEnabled()) {
            this.tickrust$tickStartNs = System.nanoTime();
        } else {
            this.tickrust$tickStartNs = 0L;
        }
    }

    @Inject(method = "tickBlockEntities", at = @At("TAIL"), require = 1)
    private void tickrust$onTickBlockEntitiesTail(CallbackInfo ci) {
        if (this.isClientSide()) {
            return;
        }
        if (this.tickrust$clusterPending && RuntimeFlags.isEnabled(TickRustModuleId.CORE_CHUNK_CLUSTER_BE)) {
            long now = this.getGameTime();
            if (this.tickrust$lastClusterTick == Long.MIN_VALUE
                    || now - this.tickrust$lastClusterTick >= TICKRUST$CLUSTER_SORT_MIN_INTERVAL_TICKS
                    || now < this.tickrust$lastClusterTick) {
                this.tickrust$clusterPending = false;
                this.tickrust$lastClusterTick = now;
                CoreBlockEntityClusterEngine.clusterIfWorthwhile(this.blockEntityTickers);
            }
        }
        long startNs = this.tickrust$tickStartNs;
        if (startNs != 0L) {
            this.tickrust$tickStartNs = 0L;
            long elapsed = System.nanoTime() - startNs;
            CoreBlockEntityClusterEngine.recordTiming("level.tickBlockEntities", elapsed);
        }
    }
}
