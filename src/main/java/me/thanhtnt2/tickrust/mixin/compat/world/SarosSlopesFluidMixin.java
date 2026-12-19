package me.thanhtnt2.tickrust.mixin.compat.world;

import me.thanhtnt2.tickrust.compat.world.SarosSlopesCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "me.thanhtnt2.saros.slopes.core.fluid.SlopeFluidFlowEngine", remap = false)
public abstract class SarosSlopesFluidMixin {
    @Inject(
            method = "handleFluidTickHook(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/material/FluidState;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$skipSlopelessFluidTick(
            Level level,
            BlockPos pos,
            FluidState fluidState,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_SAROSSLOPES)) {
            return;
        }
        if (level instanceof ServerLevel serverLevel && !SarosSlopesCache.hasNearbySlope(serverLevel, pos)) {
            cir.setReturnValue(Boolean.FALSE);
        }
    }
}
