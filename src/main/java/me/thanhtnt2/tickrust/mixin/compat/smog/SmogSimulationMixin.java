package me.thanhtnt2.tickrust.mixin.compat.smog;

import dev.eecler.smog.Simulation;
import me.thanhtnt2.tickrust.compat.smog.SmogAbsorptionCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Simulation.class, remap = false)
public abstract class SmogSimulationMixin {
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
        if (val != null && Float.isFinite(val.floatValue())) {
            SmogAbsorptionCache.store(level, chunk.getPos().toLong(), val.floatValue());
        }
    }
}
