package me.thanhtnt2.tickrust.mixin.compat.adpother;

import com.endertech.minecraft.mods.adpother.events.ChunkEvents;
import com.endertech.minecraft.mods.adpother.pollution.WorldData;
import me.thanhtnt2.tickrust.compat.adpother.AdPotherWorldDataAccess;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ChunkEvents.class, remap = false)
public abstract class AdPotherChunkEventsMixin {
    @Inject(
            method = "onChunkTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/LevelChunk;I)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$skipCleanWorldChunkTick(ServerLevel level, LevelChunk chunk, int randomTickSpeed, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG) || level == null) {
            return;
        }
        WorldData data = WorldData.getData(level);
        if (data instanceof AdPotherWorldDataAccess access && !access.tickrust$hasAnyChunkPollution()) {
            ci.cancel();
        }
    }
}
