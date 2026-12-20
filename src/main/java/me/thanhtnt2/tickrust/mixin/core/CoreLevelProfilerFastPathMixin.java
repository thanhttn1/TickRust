package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.core.CoreProfilerFastPath;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
public abstract class CoreLevelProfilerFastPathMixin {
    @Shadow
    @Final
    public boolean isClientSide;

    @Inject(
            method = "getProfiler()Lnet/minecraft/util/profiling/ProfilerFiller;",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private void tickrust$fastInactiveServerProfiler(CallbackInfoReturnable<ProfilerFiller> cir) {
        if (!this.isClientSide && CoreProfilerFastPath.isFastPathActive()) {
            cir.setReturnValue(InactiveProfiler.INSTANCE);
        }
    }
}
