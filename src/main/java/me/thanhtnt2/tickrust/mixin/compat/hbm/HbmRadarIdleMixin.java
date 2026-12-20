package me.thanhtnt2.tickrust.mixin.compat.hbm;

import com.hbm.tileentity.machine.TileEntityMachineRadarNT;
import me.thanhtnt2.tickrust.compat.hbm.HbmFastCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(value = TileEntityMachineRadarNT.class, remap = false)
public abstract class HbmRadarIdleMixin {
    @Shadow
    @Final
    public static List<Entity> matchingEntities;

    @Inject(
            method = "serverTick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lcom/hbm/tileentity/machine/TileEntityMachineRadarNT;)V",
            at = @At("HEAD")
    )
    private static void tickrust$markRadarActive(
            Level level,
            BlockPos pos,
            BlockState state,
            TileEntityMachineRadarNT be,
            CallbackInfo ci
    ) {
        if (RuntimeFlags.isEnabled(TickRustModuleId.HBM_RBMK_AND_MACHINES)) {
            HbmFastCaches.ensureRadarPopulated(level);
        }
    }

    @Inject(method = "updateSystem(Lnet/minecraft/server/MinecraftServer;)V", at = @At("HEAD"), cancellable = true)
    private static void tickrust$skipIdleRadarUpdate(MinecraftServer server, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_RBMK_AND_MACHINES)) {
            return;
        }
        if (HbmFastCaches.wasRadarPopulatedThisTick(server)) {
            ci.cancel();
            return;
        }
        if (HbmFastCaches.shouldSkipRadarUpdate(server)) {
            if (matchingEntities != null && !matchingEntities.isEmpty()) {
                matchingEntities.clear();
            }
            ci.cancel();
            return;
        }
        HbmFastCaches.markRadarPopulated(server);
    }
}
