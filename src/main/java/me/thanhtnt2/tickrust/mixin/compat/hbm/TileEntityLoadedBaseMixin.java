package me.thanhtnt2.tickrust.mixin.compat.hbm;

import com.hbm.tileentity.TileEntityLoadedBase;
import dev.golem.core.net.GolemSync;
import me.thanhtnt2.tickrust.compat.hbm.HbmFastCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = TileEntityLoadedBase.class, remap = false)
public abstract class TileEntityLoadedBaseMixin extends BlockEntity {
    @Shadow
    protected boolean hasDataChanged;

    @Shadow
    private long lastPackedBufHash;

    @Shadow
    public abstract void serialize(RegistryFriendlyByteBuf buf);

    @Unique
    private long tickrust$lastSavedHash = Long.MIN_VALUE;

    protected TileEntityLoadedBaseMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    @Inject(method = "networkPackNT(Z)V", at = @At("HEAD"), cancellable = true)
    private void tickrust$pooledZeroAllocPack(boolean save, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_IDLE_SYNC_AND_PACK)) {
            return;
        }
        if (this.level == null || this.level.isClientSide() || !(this.level instanceof ServerLevel serverLevel)) {
            ci.cancel();
            return;
        }
        boolean watched = GolemSync.isWatched(serverLevel, this.worldPosition);
        if (!watched) {
            if (save && Math.floorMod(serverLevel.getGameTime() + this.worldPosition.hashCode(), 100) == 0) {
                if (this.hasDataChanged || this.tickrust$lastSavedHash != this.lastPackedBufHash) {
                    this.setChanged();
                    this.tickrust$lastSavedHash = this.lastPackedBufHash;
                } else {
                    RegistryFriendlyByteBuf pooled = HbmFastCaches.acquirePackBuf(serverLevel.registryAccess());
                    this.serialize(pooled);
                    long hash = HbmFastCaches.fnv1a64(pooled);
                    if (hash != this.lastPackedBufHash) {
                        this.lastPackedBufHash = hash;
                        this.setChanged();
                        this.tickrust$lastSavedHash = hash;
                    }
                }
            }
            ci.cancel();
            return;
        }

        RegistryFriendlyByteBuf pooled = HbmFastCaches.acquirePackBuf(serverLevel.registryAccess());
        this.serialize(pooled);
        long hash = HbmFastCaches.fnv1a64(pooled);
        if (hash == this.lastPackedBufHash) {
            if (save && (this.hasDataChanged || this.tickrust$lastSavedHash != hash)
                    && Math.floorMod(serverLevel.getGameTime() + this.worldPosition.hashCode(), 100) == 0) {
                this.setChanged();
                this.tickrust$lastSavedHash = hash;
            }
            ci.cancel();
            return;
        }
        if (save) {
            this.setChanged();
            this.tickrust$lastSavedHash = hash;
        }
        HbmFastCaches.stashPrebuiltPayload(HbmFastCaches.copyReadableBytes(pooled));
    }

    @Inject(method = "compilePayload()[B", at = @At("HEAD"), cancellable = true)
    private void tickrust$reusePrebuiltPayload(CallbackInfoReturnable<byte[]> cir) {
        byte[] stashed = HbmFastCaches.takePrebuiltPayload();
        if (stashed != null) {
            cir.setReturnValue(stashed);
        }
    }
}
