package me.thanhtnt2.tickrust.mixin.compat.create;

import me.thanhtnt2.tickrust.compat.create.CreateOxidizedCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "dev.mrmulle.createoxidized.OxidationProperties", remap = false)
public abstract class OxidationPropertiesMixin {
    @Inject(method = "hasProperties(Lnet/minecraft/world/level/block/state/BlockState;)Z", at = @At("HEAD"), cancellable = true)
    private static void tickrust$cachedHasProperties(BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE_AND_SABLE)) {
            return;
        }
        Boolean cached = CreateOxidizedCache.tryHasProperties(state);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }
}
