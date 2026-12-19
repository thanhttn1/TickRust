package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreTrackerDiffEngine;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class ChunkMapTrackerMixin {
    @Shadow
    @Final
    Entity entity;

    @Shadow
    @Final
    private int range;

    @Unique
    private long tickrust$lastEntityBlockKey = Long.MIN_VALUE;

    @Unique
    private int tickrust$lastPlayerCount = -1;

    @Unique
    private long tickrust$lastPlayerPosHash = 0L;

    @Unique
    private long tickrust$lastFullTick = Long.MIN_VALUE;

    @Inject(method = "updatePlayers", at = @At("HEAD"), cancellable = true)
    private void tickrust$skipUnchangedVisibility(List<ServerPlayer> players, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_TRACKER_DIFF)) {
            return;
        }
        int pCount = players.size();
        if (pCount == 0) {
            this.tickrust$lastPlayerCount = 0;
            return;
        }
        if (!(this.entity.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        long now = serverLevel.getGameTime();
        long pHash = CoreTrackerDiffEngine.getPrecomputedPlayerHash(serverLevel, players, pCount);
        if (now - this.tickrust$lastFullTick >= 20L || pCount != this.tickrust$lastPlayerCount) {
            this.tickrust$recordState(pHash, pCount, now);
            return;
        }
        long eKey = (((long) (int) Math.floor(this.entity.getX()) >> 2) << 32)
                ^ (((long) (int) Math.floor(this.entity.getZ()) >> 2) & 0xFFFF_FFFFL);
        if (eKey != this.tickrust$lastEntityBlockKey) {
            this.tickrust$recordState(pHash, pCount, now);
            return;
        }
        if (pHash != this.tickrust$lastPlayerPosHash) {
            this.tickrust$lastPlayerPosHash = pHash;
            this.tickrust$lastFullTick = now;
            return;
        }
        double r = this.range;
        double innerSq = (r > 10.0) ? (r - 10.0) * (r - 10.0) : -1.0;
        double outerSq = (r + 10.0) * (r + 10.0);
        double ex = this.entity.getX();
        double ez = this.entity.getZ();
        for (int i = 0; i < pCount; i++) {
            ServerPlayer sp = players.get(i);
            if (sp.isRemoved() || sp.level() != serverLevel) {
                this.tickrust$lastFullTick = now;
                return;
            }
            double dx = sp.getX() - ex;
            double dz = sp.getZ() - ez;
            double dSq = dx * dx + dz * dz;
            if (dSq >= innerSq && dSq <= outerSq) {
                this.tickrust$lastFullTick = now;
                return;
            }
        }
        ci.cancel();
    }

    @Unique
    private void tickrust$recordState(long pHash, int pCount, long now) {
        this.tickrust$lastEntityBlockKey = (((long) (int) Math.floor(this.entity.getX()) >> 2) << 32)
                ^ (((long) (int) Math.floor(this.entity.getZ()) >> 2) & 0xFFFF_FFFFL);
        this.tickrust$lastPlayerCount = pCount;
        this.tickrust$lastPlayerPosHash = pHash;
        this.tickrust$lastFullTick = now;
    }
}
