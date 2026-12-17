package me.thanhtnt2.tickrust.mixin.compat.hbm;

import com.hbm.tileentity.machine.TileEntityReactorZirnox;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = TileEntityReactorZirnox.class, remap = false)
public abstract class TileEntityReactorZirnoxMixin {
    @Inject(
            method = "serverTick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lcom/hbm/tileentity/machine/TileEntityReactorZirnox;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$idleZirnoxGuard(Level level, BlockPos pos, BlockState state, TileEntityReactorZirnox te, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_RBMK_AND_MACHINES)) {
            return;
        }
        if (te != null && !te.isOn && !te.redstonePowered && te.heat == 0 && te.pressure == 0
                && (te.steam == null || te.steam.getFill() == 0)) {
            if ((level.getGameTime() + pos.hashCode()) % 10L != 0L) {
                ci.cancel();
            }
        }
    }
}
