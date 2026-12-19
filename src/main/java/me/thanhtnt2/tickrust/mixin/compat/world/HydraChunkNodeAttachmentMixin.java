package me.thanhtnt2.tickrust.mixin.compat.world;

import me.thanhtnt2.tickrust.compat.world.HydraKernelCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

@Mixin(targets = "me.thanhtnt2.hydrakernel.kernel.graph.ChunkNodeAttachment", remap = false)
public abstract class HydraChunkNodeAttachmentMixin {
    @Inject(
            method = "indexNode(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)V",
            at = @At("TAIL")
    )
    private static void tickrust$onIndexNode(ServerLevel level, BlockPos pos, CallbackInfo ci) {
        if (RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_HYDRAKERNEL)) {
            HydraKernelCache.onIndexNode(level, pos);
        }
    }

    @Inject(
            method = "removeNode(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)V",
            at = @At("TAIL")
    )
    private static void tickrust$onRemoveNode(ServerLevel level, BlockPos pos, CallbackInfo ci) {
        if (RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_HYDRAKERNEL)) {
            HydraKernelCache.onRemoveNode(level, pos);
        }
    }

    @Inject(
            method = "scanChunkForHydraulicNodes(Lnet/minecraft/world/level/chunk/LevelChunk;)Ljava/util/Set;",
            at = @At("RETURN")
    )
    private static void tickrust$onScanChunk(LevelChunk chunk, CallbackInfoReturnable<Set<BlockPos>> cir) {
        if (RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_HYDRAKERNEL)) {
            HydraKernelCache.onScanChunk(chunk, cir.getReturnValue());
        }
    }

    @Inject(
            method = "clearChunk(Lnet/minecraft/world/level/chunk/LevelChunk;)V",
            at = @At("TAIL")
    )
    private static void tickrust$onClearChunk(LevelChunk chunk, CallbackInfo ci) {
        if (RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_HYDRAKERNEL)) {
            HydraKernelCache.onClearChunk(chunk);
        }
    }
}
