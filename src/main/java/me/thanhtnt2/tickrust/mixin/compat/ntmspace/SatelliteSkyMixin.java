package me.thanhtnt2.tickrust.mixin.compat.ntmspace;

import com.ntmspace.satellite.SatelliteSky;
import me.thanhtnt2.tickrust.compat.ntmspace.NtmSpaceCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SatelliteSky.class, remap = false)
public abstract class SatelliteSkyMixin {
    @Inject(method = "tick(Lnet/minecraft/server/MinecraftServer;)V", at = @At("HEAD"), cancellable = true)
    private static void tickrust$throttleSkySync(MinecraftServer server, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_ORBITAL_AND_MACHINES) || server == null) {
            return;
        }
        if (NtmSpaceCaches.shouldSkipSatelliteSkyTick(server.getPlayerCount(), server.getTickCount())) {
            ci.cancel();
        }
    }
}
