package me.thanhtnt2.tickrust.mixin.compat.mobs;

import com.Harbinger.Spore.Sevents.LivingTickEvent;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LivingTickEvent.class, remap = false)
public abstract class SporeLivingTickMixin {
    @Inject(method = "TickEvents(Lnet/neoforged/neoforge/event/tick/EntityTickEvent$Pre;)V", at = @At("HEAD"), cancellable = true)
    private static void tickrust$fastRejectNonLiving(EntityTickEvent.Pre event, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_SPORE) || event == null) {
            return;
        }
        Entity e = event.getEntity();
        if (!(e instanceof LivingEntity living) || !living.isAlive()) {
            ci.cancel();
            return;
        }
        if (!(living instanceof Player)
                && living.getActiveEffectsMap().isEmpty()
                && !living.isInFluidType()
                && (living.tickCount % 20) != 0) {
            ci.cancel();
        }
    }
}
