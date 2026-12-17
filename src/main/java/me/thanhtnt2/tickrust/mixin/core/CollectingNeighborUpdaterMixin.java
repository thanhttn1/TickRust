package me.thanhtnt2.tickrust.mixin.core;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.redstone.CollectingNeighborUpdater;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CollectingNeighborUpdater.class)
public abstract class CollectingNeighborUpdaterMixin {
    @Shadow
    private int count;

    @Unique
    private LongOpenHashSet tickrust$layerDedup;

    @Inject(
            method = "neighborChanged(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;Lnet/minecraft/core/BlockPos;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$dedupSimpleUpdate(BlockPos pos, Block sourceBlock, BlockPos neighborPos, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_NEIGHBOR_COALESCER)) {
            return;
        }
        if (this.count <= 0) {
            return;
        }
        LongOpenHashSet set = this.tickrust$layerDedup;
        if (set == null) {
            set = new LongOpenHashSet(64);
            this.tickrust$layerDedup = set;
        }
        long key = tickrust$mixKey(pos.asLong(), neighborPos.asLong(), System.identityHashCode(sourceBlock));
        if (!set.add(key)) {
            ci.cancel();
        }
    }

    @Inject(method = "runUpdates", at = @At("RETURN"))
    private void tickrust$clearDedupOnCascadeEnd(CallbackInfo ci) {
        LongOpenHashSet set = this.tickrust$layerDedup;
        if (set != null && !set.isEmpty()) {
            if (set.size() > 1024) {
                set.clear();
                set.trim(64);
            } else {
                set.clear();
            }
        }
    }

    @Unique
    private static long tickrust$mixKey(long a, long b, int c) {
        long h = a * 0x9E37_79B9_7F4A_7C15L;
        h ^= Long.rotateLeft(b, 27) * 0xBF58_476D_1CE4_E5B9L;
        h ^= ((long) c) * 0x94D0_49BB_1331_11EBL;
        return h ^ (h >>> 31);
    }
}
