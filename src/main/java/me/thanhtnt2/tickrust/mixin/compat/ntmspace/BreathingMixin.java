package me.thanhtnt2.tickrust.mixin.compat.ntmspace;

import com.ntmspace.atmosphere.AtmosphereHandler;
import com.ntmspace.breathing.Breathing;
import com.ntmspace.trait.CBT_Atmosphere;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Breathing.class, remap = false)
public abstract class BreathingMixin {
    @Inject(
            method = "handleCorrosion(Lnet/minecraft/world/entity/LivingEntity;Lcom/ntmspace/trait/CBT_Atmosphere;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$checkWillCorrodeFirst(LivingEntity entity, CBT_Atmosphere atmo, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_BREATHING_AND_NEUTRON)) {
            return;
        }
        if (atmo == null || !AtmosphereHandler.willCorrode(atmo)) {
            ci.cancel();
        }
    }
}
