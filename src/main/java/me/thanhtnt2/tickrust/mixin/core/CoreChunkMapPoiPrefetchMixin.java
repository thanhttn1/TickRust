package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.TickRustPoiPrefetchAccess;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

@Mixin(ChunkMap.class)
public abstract class CoreChunkMapPoiPrefetchMixin {
    @Shadow
    @Final
    private PoiManager poiManager;

    @Inject(
            method = "scheduleChunkLoad(Lnet/minecraft/world/level/ChunkPos;)Ljava/util/concurrent/CompletableFuture;",
            at = @At("HEAD"),
            require = 1
    )
    private void tickrust$prefetchPoiColumnOnChunkLoad(ChunkPos chunkPos, CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ASYNC_POI_PREFETCH)) {
            return;
        }
        if (this.poiManager instanceof TickRustPoiPrefetchAccess access) {
            access.tickrust$prefetchColumn(chunkPos);
        }
    }
}
