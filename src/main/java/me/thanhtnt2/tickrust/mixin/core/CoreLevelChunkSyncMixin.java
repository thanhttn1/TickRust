package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.core.CoreVoxelGridBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
public abstract class CoreLevelChunkSyncMixin {
    @Inject(
            method = "setBlockState(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;",
            at = @At("TAIL"),
            require = 1
    )
    private void tickrust$onBlockStateChangedTail(
            BlockPos pos,
            BlockState newState,
            boolean isMoving,
            CallbackInfoReturnable<BlockState> cir
    ) {
        if (!RuntimeFlags.isMasterEnabled()) {
            return;
        }
        BlockState oldState = cir.getReturnValue();
        if (oldState == null) {
            return;
        }
        Level level = ((LevelChunk) (Object) this).getLevel();
        if (level instanceof ServerLevel serverLevel) {
            MinecraftServer server = serverLevel.getServer();
            if (server != null && !server.isSameThread()) {
                CoreVoxelGridBridge.enqueueAsyncSectionInvalidation(
                        serverLevel, pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4
                );
                return;
            }
            CoreVoxelGridBridge.onBlockStateChanged(serverLevel, pos, oldState, newState);
        }
    }
}
