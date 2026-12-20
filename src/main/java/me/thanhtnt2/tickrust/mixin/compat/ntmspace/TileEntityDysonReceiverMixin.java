package me.thanhtnt2.tickrust.mixin.compat.ntmspace;

import com.ntmspace.tileentity.dyson.TileEntityDysonReceiver;
import me.thanhtnt2.tickrust.compat.ntmspace.NtmSpaceCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = TileEntityDysonReceiver.class, remap = false)
public abstract class TileEntityDysonReceiverMixin {
    @Inject(
            method = "isOccluded(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$cachedOcclusionHead(Level level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_ORBITAL_AND_MACHINES)
                || level == null
                || level.isClientSide()
                || pos == null) {
            return;
        }
        long now = level.getGameTime();
        long packed = NtmSpaceCaches.getDysonOcclusion(level, pos.asLong());
        if (packed != Long.MIN_VALUE) {
            long cachedTick = packed >>> 1;
            long dt = now - cachedTick;
            if (dt >= 0L && dt < 20L) {
                cir.setReturnValue((packed & 1L) != 0L);
            }
        }
    }

    @Inject(
            method = "isOccluded(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)Z",
            at = @At("RETURN")
    )
    private static void tickrust$cachedOcclusionStore(Level level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_ORBITAL_AND_MACHINES)
                || level == null
                || level.isClientSide()
                || pos == null) {
            return;
        }
        Boolean res = cir.getReturnValue();
        if (res != null) {
            long packed = (level.getGameTime() << 1) | (res ? 1L : 0L);
            NtmSpaceCaches.putDysonOcclusion(level, pos.asLong(), packed);
        }
    }
}
