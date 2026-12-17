package me.thanhtnt2.tickrust.mixin.compat.smog;

import dev.eecler.smog.Simulation;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.thanhtnt2.tickrust.compat.smog.SmogAbsorptionCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

@Mixin(value = Simulation.class, remap = false)
public abstract class SmogSimulationMixin {
    @Shadow
    @Final
    private static Map<ResourceKey<Level>, LongOpenHashSet> LOADED;

    @Inject(method = "step(Lnet/minecraft/server/level/ServerLevel;)V", at = @At("HEAD"), cancellable = true)
    private static void tickrust$skipEmptyDimensionStep(ServerLevel level, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG) || level == null) {
            return;
        }
        LongOpenHashSet loaded = LOADED.get(level.dimension());
        if (loaded == null || loaded.isEmpty()) {
            ci.cancel();
        }
    }

    @Inject(
            method = "absorption(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/LevelChunk;)F",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$lookupCachedAbsorption(ServerLevel level, LevelChunk chunk, CallbackInfoReturnable<Float> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG) || level == null || chunk == null) {
            return;
        }
        float hit = SmogAbsorptionCache.lookup(level, chunk.getPos().toLong());
        if (!Float.isNaN(hit)) {
            cir.setReturnValue(hit);
        }
    }

    @Inject(
            method = "absorption(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/LevelChunk;)F",
            at = @At("RETURN")
    )
    private static void tickrust$storeCachedAbsorption(ServerLevel level, LevelChunk chunk, CallbackInfoReturnable<Float> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG) || level == null || chunk == null) {
            return;
        }
        Float val = cir.getReturnValue();
        if (val != null) {
            SmogAbsorptionCache.store(level, chunk.getPos().toLong(), val.floatValue());
        }
    }
}
