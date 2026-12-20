package me.thanhtnt2.tickrust.mixin.compat.ntmspace;

import com.ntmspace.atmosphere.AtmosphereBlob;
import com.ntmspace.atmosphere.AtmosphereHandler;
import com.ntmspace.atmosphere.AtmosphereProvider;
import com.ntmspace.trait.CBT_Atmosphere;
import me.thanhtnt2.tickrust.compat.ntmspace.NtmSpaceCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.LinkedHashMap;
import java.util.Map;

@Mixin(value = AtmosphereHandler.class, remap = false)
public abstract class AtmosphereHandlerMixin {
    @Shadow
    @Final
    private static Map<ResourceKey<Level>, LinkedHashMap<AtmosphereProvider, AtmosphereBlob>> worldBlobs;

    @Inject(
            method = "getAtmosphere(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lcom/ntmspace/atmosphere/AtmosphereBlob;)Lcom/ntmspace/trait/CBT_Atmosphere;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$fastZeroBlobAtmosphere(
            Level level,
            BlockPos pos,
            AtmosphereBlob ignore,
            CallbackInfoReturnable<CBT_Atmosphere> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_ATMOSPHERE_RUST) || level == null || level.isClientSide()) {
            return;
        }
        LinkedHashMap<AtmosphereProvider, AtmosphereBlob> blobs = worldBlobs.get(level.dimension());
        if (blobs != null && !blobs.isEmpty()) {
            return;
        }
        long now = level.getGameTime();
        NtmSpaceCaches.CachedAtmo cached = NtmSpaceCaches.getPlanetAtmo(level);
        if (cached != null) {
            long dt = now - cached.tick();
            if (dt >= 0L && dt < 20L) {
                CBT_Atmosphere template = cached.atmo();
                cir.setReturnValue(template == null ? null : template.copy());
                return;
            }
        }
        CBT_Atmosphere fresh = AtmosphereHandler.getCelestialAtmosphere(level);
        if (fresh == null || fresh.fluids == null || fresh.fluids.isEmpty()) {
            NtmSpaceCaches.putPlanetAtmo(level, now, null);
            cir.setReturnValue(null);
            return;
        }
        NtmSpaceCaches.putPlanetAtmo(level, now, fresh.copy());
        cir.setReturnValue(fresh);
    }
}
