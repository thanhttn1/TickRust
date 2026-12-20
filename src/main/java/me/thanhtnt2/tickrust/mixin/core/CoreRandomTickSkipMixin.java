package me.thanhtnt2.tickrust.mixin.core;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreVoxelGridBridge;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerLevel.class)
public abstract class CoreRandomTickSkipMixin {
    @WrapOperation(
            method = "tickChunk(Lnet/minecraft/world/level/chunk/LevelChunk;I)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;getBlockState(III)Lnet/minecraft/world/level/block/state/BlockState;"
            ),
            require = 1
    )
    private BlockState tickrust$skipNonRandomTickingBlock(
            LevelChunkSection section,
            int lx,
            int ly,
            int lz,
            Operation<BlockState> original
    ) {
        if (RuntimeFlags.isEnabled(TickRustModuleId.CORE_INLINE_BLOCK_COLLISION)
                && CoreVoxelGridBridge.canSkipRandomTick((ServerLevel) (Object) this, section, lx, ly, lz)) {
            return Blocks.AIR.defaultBlockState();
        }
        return original.call(section, lx, ly, lz);
    }
}
