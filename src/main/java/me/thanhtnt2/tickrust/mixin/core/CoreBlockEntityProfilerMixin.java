package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity", priority = 1050)
public abstract class CoreBlockEntityProfilerMixin {
    @Shadow
    @Final
    private BlockEntity blockEntity;

    @Unique
    private long tickrust$profStartNs;

    @Inject(method = "tick()V", at = @At("HEAD"), require = 1)
    private void tickrust$onBeTickProfileStart(CallbackInfo ci) {
        if (CoreBlockEntityClusterEngine.isProfilerActive()) {
            this.tickrust$profStartNs = System.nanoTime();
        }
    }

    @Inject(method = "tick()V", at = @At("RETURN"), require = 1)
    private void tickrust$onBeTickProfileEnd(CallbackInfo ci) {
        long start = this.tickrust$profStartNs;
        if (start != 0L) {
            this.tickrust$profStartNs = 0L;
            CoreBlockEntityClusterEngine.recordBlockEntitySample(this.blockEntity, System.nanoTime() - start);
        }
    }
}
