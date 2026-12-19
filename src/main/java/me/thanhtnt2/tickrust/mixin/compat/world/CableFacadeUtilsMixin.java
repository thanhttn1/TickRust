package me.thanhtnt2.tickrust.mixin.compat.world;

import com.portingdeadmods.cable_facades.data.FacadeData;
import com.portingdeadmods.cable_facades.utils.FacadeUtils;
import me.thanhtnt2.tickrust.compat.world.CableFacadesCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = FacadeUtils.class, remap = false)
public abstract class CableFacadeUtilsMixin {
    @Inject(
            method = "getFacadeData(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lcom/portingdeadmods/cable_facades/data/FacadeData;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$fastGetFacadeData(
            BlockGetter level,
            BlockPos pos,
            CallbackInfoReturnable<FacadeData> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CABLE_FACADES)) {
            return;
        }
        if (level instanceof ServerLevel serverLevel) {
            Object hit = CableFacadesCache.tryFastGetFacadeData(serverLevel, pos);
            if (hit != CableFacadesCache.CACHE_MISS) {
                cir.setReturnValue((FacadeData) hit);
            }
        }
    }
}
