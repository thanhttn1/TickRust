package me.thanhtnt2.tickrust.mixin.compat.nr;

import igentuman.nr.api.shielding.ArmorProtectionRegistry;
import me.thanhtnt2.tickrust.compat.nr.NrRadiationCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "igentuman.nr.radiation.simulation.entity.EntityDoseProcessor", remap = false)
public abstract class NrEntityDoseMixin {
    @Inject(
            method = "computeContamination(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;DDLigentuman/nr/api/shielding/ArmorProtectionRegistry$Protection;)Ligentuman/nr/radiation/simulation/entity/EntityDoseProcessor$Dose;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$fastZeroContamination(
            ServerLevel level,
            LivingEntity entity,
            double dtSeconds,
            double scale,
            ArmorProtectionRegistry.Protection protection,
            CallbackInfoReturnable<Object> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_NUCLEAR_RADIATION_RUST)) {
            return;
        }
        Object zero = NrRadiationCaches.tryFastZeroContamination(level);
        if (zero != null) {
            cir.setReturnValue(zero);
        }
    }

    @Inject(
            method = "backgroundRadiation(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;DLigentuman/nr/api/shielding/ArmorProtectionRegistry$Protection;)Ligentuman/nr/radiation/simulation/entity/EntityDoseProcessor$Dose;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$fastBackgroundRadiation(
            ServerLevel level,
            LivingEntity entity,
            double dtSeconds,
            ArmorProtectionRegistry.Protection protection,
            CallbackInfoReturnable<Object> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_NUCLEAR_RADIATION_RUST)) {
            return;
        }
        Object dose = NrRadiationCaches.tryFastBackgroundRadiation(level, entity, dtSeconds, protection);
        if (dose != null) {
            cir.setReturnValue(dose);
        }
    }
}
