package me.thanhtnt2.tickrust.mixin.compat.mobs;

import com.bobmowzie.mowziesmobs.server.ServerEventHandler;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ServerEventHandler.class, remap = false)
public abstract class MowziesServerEventMixin {
    @Inject(method = "onLivingTick(Lnet/neoforged/neoforge/event/tick/EntityTickEvent$Post;)V", at = @At("HEAD"), cancellable = true)
    private void tickrust$fastRejectNonLivingMowzieTick(EntityTickEvent.Post event, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_MISC_IDLE_GUARDS) || event == null) {
            return;
        }
        Entity entity = event.getEntity();
        if (!(entity instanceof LivingEntity living) || living.isRemoved()) {
            ci.cancel();
        }
    }
}
