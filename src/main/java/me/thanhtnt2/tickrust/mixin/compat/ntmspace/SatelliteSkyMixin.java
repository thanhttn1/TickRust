package me.thanhtnt2.tickrust.mixin.compat.ntmspace;

import com.ntmspace.satellite.SatelliteSky;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.UUID;

@Mixin(value = SatelliteSky.class, remap = false)
public abstract class SatelliteSkyMixin {
    @Shadow
    @Final
    private static Map<UUID, ?> SENT;

    @Inject(method = "tick(Lnet/minecraft/server/MinecraftServer;)V", at = @At("HEAD"), cancellable = true)
    private static void tickrust$skipEmptySkySync(MinecraftServer server, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_ORBITAL_AND_MACHINES) || server == null) {
            return;
        }
        if (server.getPlayerCount() == 0 && (SENT == null || SENT.isEmpty())) {
            ci.cancel();
        }
    }
}
