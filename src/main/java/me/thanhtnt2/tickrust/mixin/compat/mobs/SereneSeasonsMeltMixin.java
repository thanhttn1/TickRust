package me.thanhtnt2.tickrust.mixin.compat.mobs;

import me.thanhtnt2.tickrust.compat.mobs.MobCompatCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import sereneseasons.season.RandomUpdateHandler;

@Mixin(value = RandomUpdateHandler.class, remap = false)
public abstract class SereneSeasonsMeltMixin {
    @Inject(
            method = "meltInChunk(Lnet/minecraft/server/level/ChunkMap;Lnet/minecraft/world/level/chunk/LevelChunk;F)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$fastMeltInChunk(ChunkMap chunkMap, LevelChunk chunk, float meltChance, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_SERENE_SEASONS)) {
            return;
        }
        if (MobCompatCaches.tryFastMeltInChunk(chunk, meltChance)) {
            ci.cancel();
        }
    }
}
