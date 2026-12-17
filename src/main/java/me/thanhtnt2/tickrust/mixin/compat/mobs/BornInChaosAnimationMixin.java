package me.thanhtnt2.tickrust.mixin.compat.mobs;

import me.thanhtnt2.tickrust.compat.mobs.MobCompatCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.mcreator.borninchaosv.init.EntityAnimationFactory;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EntityAnimationFactory.class, remap = false)
public abstract class BornInChaosAnimationMixin {
    @Inject(method = "onEntityTick(Lnet/neoforged/neoforge/event/tick/EntityTickEvent$Pre;)V", at = @At("HEAD"), cancellable = true)
    private static void tickrust$fastRejectNonBicEntity(EntityTickEvent.Pre event, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_BORN_IN_CHAOS) || event == null) {
            return;
        }
        Entity entity = event.getEntity();
        if (entity == null || !MobCompatCaches.isBornInChaosEntity(entity)) {
            ci.cancel();
        }
    }
}
