package me.thanhtnt2.tickrust.mixin.compat.mobs;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.jenkimods.bioforge.infection.natural.NaturalInfectionManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = NaturalInfectionManager.class, remap = false)
public abstract class BioForgeNaturalRuleMixin {
    @Inject(method = "onLivingTick(Lnet/neoforged/neoforge/event/tick/EntityTickEvent$Post;)V", at = @At("HEAD"), cancellable = true)
    private static void tickrust$fastRejectBioForgeTick(EntityTickEvent.Post event, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_BIOFORGE) || event == null) {
            return;
        }
        Entity entity = event.getEntity();
        if (!(entity instanceof LivingEntity living) || !living.isAlive() || living.level().isClientSide()) {
            ci.cancel();
            return;
        }
        if (NaturalInfectionManager.INSTANCE.rules().isEmpty()) {
            ci.cancel();
        }
    }
}
