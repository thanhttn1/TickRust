package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.core.CoreMsptGovernor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
public abstract class GovernorEntityMixin {
    @Inject(
            method = "tickNonPassenger(Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private void tickrust$governEntityTick(Entity entity, CallbackInfo ci) {
        if (!RuntimeFlags.isGovernorEnabled()) {
            return;
        }
        // Let externally-frozen entities (e.g. DoesPotatoTick) reach EntityTickEvent.Pre so wake-up/sync still runs.
        if (entity instanceof Player
                || CoreMsptGovernor.hasPlayerPassenger(entity)
                || TickRust.isEntityExternallyFrozen(entity)) {
            return;
        }
        if (!CoreMsptGovernor.shouldTickEntity((ServerLevel) (Object) this, entity)) {
            ci.cancel();
        }
    }
}
