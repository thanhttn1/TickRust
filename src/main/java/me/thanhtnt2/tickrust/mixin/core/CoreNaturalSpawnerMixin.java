package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.core.CoreNaturalSpawnEngine;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(NaturalSpawner.class)
public abstract class CoreNaturalSpawnerMixin {
    @Inject(
            method = "spawnCategoryForChunk(Lnet/minecraft/world/entity/MobCategory;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/world/level/NaturalSpawner$SpawnPredicate;Lnet/minecraft/world/level/NaturalSpawner$AfterSpawnCallback;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private static void tickrust$fastSkipEmptySpawnChunk(
            MobCategory category,
            ServerLevel level,
            LevelChunk chunk,
            NaturalSpawner.SpawnPredicate filter,
            NaturalSpawner.AfterSpawnCallback callback,
            CallbackInfo ci
    ) {
        if (CoreNaturalSpawnEngine.canConservativelySkipChunk(category, level, chunk)) {
            ci.cancel();
        }
    }
}
