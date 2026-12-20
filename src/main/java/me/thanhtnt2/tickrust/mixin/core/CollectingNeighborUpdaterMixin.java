package me.thanhtnt2.tickrust.mixin.core;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreNeighborUpdateKey;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BasePressurePlateBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CrafterBlock;
import net.minecraft.world.level.block.DaylightDetectorBlock;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import net.minecraft.world.level.block.SculkSensorBlock;
import net.minecraft.world.level.block.TargetBlock;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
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
    @Final
    private Level level;

    @Shadow
    private int count;

    @Shadow
    @Final
    private List<?> addedThisLayer;

    @Unique
    private ObjectOpenHashSet<CoreNeighborUpdateKey> tickrust$layerDedup;

    @Inject(
            method = "neighborChanged(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;Lnet/minecraft/core/BlockPos;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private void tickrust$dedupSimpleUpdate(BlockPos pos, Block sourceBlock, BlockPos neighborPos, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_NEIGHBOR_COALESCER) || this.count <= 0) {
            return;
        }
        if (tickrust$isSensitiveBlock(sourceBlock) || tickrust$isSensitiveTarget(pos)) {
            return;
        }
        ObjectOpenHashSet<CoreNeighborUpdateKey> set = tickrust$prepareLayerSet();
        CoreNeighborUpdateKey key = new CoreNeighborUpdateKey((byte) 1, pos.asLong(), neighborPos.asLong(), sourceBlock, 0);
        if (!set.add(key)) {
            ci.cancel();
        }
    }

    @Inject(
            method = "updateNeighborsAtExceptFromFacing(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;Lnet/minecraft/core/Direction;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private void tickrust$dedupMultiUpdate(BlockPos pos, Block block, Direction skipDirection, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_NEIGHBOR_COALESCER) || this.count <= 0) {
            return;
        }
        if (tickrust$isSensitiveBlock(block) || tickrust$isSensitiveNeighborhood(pos, skipDirection)) {
            return;
        }
        ObjectOpenHashSet<CoreNeighborUpdateKey> set = tickrust$prepareLayerSet();
        int skipOrd = skipDirection != null ? skipDirection.ordinal() + 1 : 0;
        CoreNeighborUpdateKey key = new CoreNeighborUpdateKey((byte) 2, pos.asLong(), skipOrd, block, 0);
        if (!set.add(key)) {
            ci.cancel();
        }
    }

    @Inject(
            method = "shapeUpdate(Lnet/minecraft/core/Direction;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;II)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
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
        if (tickrust$isSensitiveState(state) || tickrust$isSensitiveTarget(pos)) {
            return;
        }
        ObjectOpenHashSet<CoreNeighborUpdateKey> set = tickrust$prepareLayerSet();
        int packedMeta = (direction.ordinal() & 0x7)
                | ((flags & 0x3FF) << 3)
                | ((recursionLevel & 0x3FFFF) << 13);
        CoreNeighborUpdateKey key = new CoreNeighborUpdateKey((byte) 3, pos.asLong(), neighborPos.asLong(), state, packedMeta);
        if (!set.add(key)) {
            ci.cancel();
        }
    }

    @Inject(
            method = "runUpdates()V",
            at = @At(value = "INVOKE", target = "Ljava/util/List;clear()V"),
            require = 1
    )
    private void tickrust$clearDedupOnLayerOrFinally(CallbackInfo ci) {
        ObjectOpenHashSet<CoreNeighborUpdateKey> set = this.tickrust$layerDedup;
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
    private ObjectOpenHashSet<CoreNeighborUpdateKey> tickrust$prepareLayerSet() {
        ObjectOpenHashSet<CoreNeighborUpdateKey> set = this.tickrust$layerDedup;
        if (set == null) {
            set = new ObjectOpenHashSet<>(64);
            this.tickrust$layerDedup = set;
        } else if (this.addedThisLayer.isEmpty() && !set.isEmpty()) {
            set.clear();
        }
        return set;
    }

    @Unique
    private boolean tickrust$isSensitiveTarget(BlockPos pos) {
        if (this.level == null || !this.level.isLoaded(pos)) {
            return true;
        }
        return tickrust$isSensitiveState(this.level.getBlockState(pos));
    }

    @Unique
    private boolean tickrust$isSensitiveNeighborhood(BlockPos pos, Direction skipDirection) {
        if (this.level == null || !this.level.isLoaded(pos)) {
            return true;
        }
        if (tickrust$isSensitiveState(this.level.getBlockState(pos))) {
            return true;
        }
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        Direction[] dirs = CoreNeighborUpdateKey.DIRECTIONS;
        for (int i = 0; i < dirs.length; i++) {
            Direction d = dirs[i];
            if (d == skipDirection) {
                continue;
            }
            cursor.setWithOffset(pos, d);
            if (!this.level.isLoaded(cursor) || tickrust$isSensitiveState(this.level.getBlockState(cursor))) {
                return true;
            }
        }
        return false;
    }

    @Unique
    private static boolean tickrust$isSensitiveState(BlockState state) {
        if (state == null) {
            return true;
        }
        return state.isSignalSource()
                || state.hasAnalogOutputSignal()
                || state.hasBlockEntity()
                || tickrust$isSensitiveBlock(state.getBlock());
    }

    @Unique
    private static boolean tickrust$isSensitiveBlock(Block block) {
        return block instanceof RedStoneWireBlock
                || block instanceof DiodeBlock
                || block instanceof ObserverBlock
                || block instanceof PistonBaseBlock
                || block instanceof MovingPistonBlock
                || block instanceof PistonHeadBlock
                || block instanceof BaseRailBlock
                || block instanceof RedstoneTorchBlock
                || block instanceof RedstoneLampBlock
                || block instanceof DispenserBlock
                || block instanceof HopperBlock
                || block instanceof CrafterBlock
                || block instanceof NoteBlock
                || block instanceof BellBlock
                || block instanceof SculkSensorBlock
                || block instanceof LecternBlock
                || block instanceof TargetBlock
                || block instanceof DaylightDetectorBlock
                || block instanceof TntBlock
                || block instanceof DoorBlock
                || block instanceof TrapDoorBlock
                || block instanceof FenceGateBlock
                || block instanceof ButtonBlock
                || block instanceof LeverBlock
                || block instanceof BasePressurePlateBlock
                || block instanceof TripWireHookBlock
                || block instanceof TripWireBlock;
    }
}
