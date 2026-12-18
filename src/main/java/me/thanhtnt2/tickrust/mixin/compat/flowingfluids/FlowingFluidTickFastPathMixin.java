package me.thanhtnt2.tickrust.mixin.compat.flowingfluids;

import me.thanhtnt2.tickrust.compat.flowingfluids.FFTickFastPath;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = FlowingFluid.class, priority = 995)
public abstract class FlowingFluidTickFastPathMixin {
    @Shadow
    protected abstract int getDropOff(LevelReader level);

    @Shadow
    protected abstract int getSlopeFindDistance(LevelReader level);

    @Inject(
            method = "tick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/material/FluidState;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$fastFlowingFluidTick(Level level, BlockPos pos, FluidState state, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS)) {
            return;
        }
        FlowingFluid self = (FlowingFluid) (Object) this;
        if (FFTickFastPath.tryFastTick(self, level, pos, state, this.getDropOff(level), this.getSlopeFindDistance(level))) {
            ci.cancel();
        }
    }
}
