package me.thanhtnt2.tickrust.mixin.core;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CorePoiPrefetchManager;
import me.thanhtnt2.tickrust.core.TickRustPoiPrefetchAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

@Mixin(SectionStorage.class)
public abstract class CoreSectionStoragePrefetchMixin implements TickRustPoiPrefetchAccess {
    @Shadow
    @Final
    private Long2ObjectMap<?> storage;

    @Shadow
    @Final
    protected LevelHeightAccessor levelHeightAccessor;

    @Shadow
    private CompletableFuture<Optional<CompoundTag>> tryRead(ChunkPos pos) {
        throw new AssertionError();
    }

    @Unique
    private final ConcurrentHashMap<Long, CorePoiPrefetchManager.PrefetchEntry> tickrust$prefetchMap =
            new ConcurrentHashMap<>(128);

    @Unique
    private volatile boolean tickrust$registered = false;

    @Override
    public void tickrust$prefetchColumn(ChunkPos pos) {
        if (pos == null || !RuntimeFlags.isEnabled(TickRustModuleId.CORE_ASYNC_POI_PREFETCH)) {
            return;
        }
        long minSecKey = SectionPos.asLong(pos.x, this.levelHeightAccessor.getMinSection(), pos.z);
        if (this.storage.containsKey(minSecKey)) {
            return;
        }
        if (this.tickrust$prefetchMap.size() >= CorePoiPrefetchManager.MAX_PREFETCH_INFLIGHT) {
            return;
        }
        if (!this.tickrust$registered) {
            this.tickrust$registered = true;
            CorePoiPrefetchManager.register(this);
        }
        long chunkKey = pos.toLong();
        if (this.tickrust$prefetchMap.containsKey(chunkKey)) {
            return;
        }
        CorePoiPrefetchManager.setInPrefetch(true);
        try {
            CompletableFuture<Optional<CompoundTag>> future = this.tryRead(pos);
            this.tickrust$prefetchMap.putIfAbsent(
                    chunkKey,
                    new CorePoiPrefetchManager.PrefetchEntry(future, System.currentTimeMillis())
            );
        } finally {
            CorePoiPrefetchManager.setInPrefetch(false);
        }
    }

    @Override
    public void tickrust$sweepExpiredPrefetches(long nowMs) {
        CorePoiPrefetchManager.sweepExpired(this.tickrust$prefetchMap, nowMs);
    }

    @Override
    public void tickrust$clearPrefetches() {
        this.tickrust$prefetchMap.clear();
    }

    @Inject(
            method = "tryRead(Lnet/minecraft/world/level/ChunkPos;)Ljava/util/concurrent/CompletableFuture;",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private void tickrust$consumePrefetchedColumn(
            ChunkPos pos,
            CallbackInfoReturnable<CompletableFuture<Optional<CompoundTag>>> cir
    ) {
        if (pos == null || CorePoiPrefetchManager.isInPrefetch()) {
            return;
        }
        CorePoiPrefetchManager.PrefetchEntry hit = this.tickrust$prefetchMap.remove(pos.toLong());
        if (hit != null && hit.future() != null && !hit.future().isCompletedExceptionally()) {
            cir.setReturnValue(hit.future());
        }
    }

    @Inject(method = "writeColumn(Lnet/minecraft/world/level/ChunkPos;)V", at = @At("HEAD"), require = 1)
    private void tickrust$invalidateOnWriteColumn(ChunkPos pos, CallbackInfo ci) {
        if (pos != null) {
            this.tickrust$prefetchMap.remove(pos.toLong());
        }
    }

    @Inject(method = "flush(Lnet/minecraft/world/level/ChunkPos;)V", at = @At("HEAD"), require = 1)
    private void tickrust$invalidateOnFlush(ChunkPos pos, CallbackInfo ci) {
        if (pos != null) {
            this.tickrust$prefetchMap.remove(pos.toLong());
        }
    }

    @Inject(method = "close()V", at = @At("HEAD"), require = 1)
    private void tickrust$clearOnClose(CallbackInfo ci) {
        this.tickrust$prefetchMap.clear();
    }
}
