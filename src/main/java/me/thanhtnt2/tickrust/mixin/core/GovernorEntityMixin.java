package me.thanhtnt2.tickrust.mixin.core;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.core.CoreMsptGovernor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerLevel.class)
public abstract class GovernorEntityMixin {
    @WrapWithCondition(
            method = "tickNonPassenger(Lnet/minecraft/world/entity/Entity;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;tick()V")
    )
    private boolean tickrust$governEntityTick(Entity entity) {
        if (!RuntimeFlags.isGovernorEnabled()) {
            return true;
        }
        return CoreMsptGovernor.shouldTickEntity((ServerLevel) (Object) this, entity);
    }
}
