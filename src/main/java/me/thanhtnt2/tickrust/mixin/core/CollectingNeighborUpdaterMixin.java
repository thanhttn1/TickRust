package me.thanhtnt2.tickrust.mixin.core;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.redstone.CollectingNeighborUpdater;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(CollectingNeighborUpdater.class)
public abstract class CollectingNeighborUpdaterMixin {
    @Shadow
    private int count;

    @Shadow
    @Final
    private List<?> addedThisLayer;

    @Unique
    private LongOpenHashSet tickrust$layerDedup;

    @Inject(
            method = "neighborChanged(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;Lnet/minecraft/core/BlockPos;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$dedupSimpleUpdate(BlockPos pos, Block sourceBlock, BlockPos neighborPos, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_NEIGHBOR_COALESCER) || this.count <= 0) {
            return;
        }
        if (tickrust$isSensitiveRedstone(sourceBlock)) {
            return;
        }
        LongOpenHashSet set = tickrust$prepareLayerSet();
        long key = tickrust$mixKey(1L, pos.asLong(), neighborPos.asLong(), System.identityHashCode(sourceBlock));
        if (!set.add(key)) {
            ci.cancel();
        }
    }

    @Inject(
            method = "updateNeighborsAtExceptFromFacing(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;Lnet/minecraft/core/Direction;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$dedupMultiUpdate(BlockPos pos, Block block, Direction skipDirection, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_NEIGHBOR_COALESCER) || this.count <= 0) {
            return;
        }
        if (tickrust$isSensitiveRedstone(block)) {
            return;
        }
        LongOpenHashSet set = tickrust$prepareLayerSet();
        int skipOrd = skipDirection != null ? skipDirection.ordinal() + 1 : 0;
        long key = tickrust$mixKey(2L, pos.asLong(), skipOrd, System.identityHashCode(block));
        if (!set.add(key)) {
            ci.cancel();
        }
    }

    @Inject(
            method = "shapeUpdate(Lnet/minecraft/core/Direction;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;II)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$dedupShapeUpdate(
            Direction direction,
            BlockState state,
            BlockPos pos,
            BlockPos neighborPos,
            int flags,
            int recursionLevel,
            CallbackInfo ci
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_NEIGHBOR_COALESCER) || this.count <= 0) {
            return;
        }
        if (state.isSignalSource() || state.hasAnalogOutputSignal() || tickrust$isSensitiveRedstone(state.getBlock())) {
            return;
        }
        LongOpenHashSet set = tickrust$prepareLayerSet();
        int stateId = Block.BLOCK_STATE_REGISTRY.getId(state);
        int extra = (direction.ordinal() << 24) ^ (flags << 16) ^ (recursionLevel << 8) ^ stateId;
        long key = tickrust$mixKey(3L, pos.asLong(), neighborPos.asLong(), extra);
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
    private LongOpenHashSet tickrust$prepareLayerSet() {
        LongOpenHashSet set = this.tickrust$layerDedup;
        if (set == null) {
            set = new LongOpenHashSet(64);
            this.tickrust$layerDedup = set;
        } else if (this.addedThisLayer.isEmpty() && !set.isEmpty()) {
            set.clear();
        }
        return set;
    }

    @Unique
    private static boolean tickrust$isSensitiveRedstone(Block block) {
        return block instanceof RedStoneWireBlock
                || block instanceof DiodeBlock
                || block instanceof ObserverBlock
                || block instanceof PistonBaseBlock;
    }

    @Unique
    private static long tickrust$mixKey(long kind, long a, long b, int c) {
        long h = (kind * 0xD6E8_FEB8_6659_FD93L) ^ (a * 0x9E37_79B9_7F4A_7C15L);
        h ^= Long.rotateLeft(b, 27) * 0xBF58_476D_1CE4_E5B9L;
        h ^= ((long) c) * 0x94D0_49BB_1331_11EBL;
        return h ^ (h >>> 31);
    }
}
