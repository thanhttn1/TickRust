package me.thanhtnt2.tickrust.mixin.compat.sable;

import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "dev.ryanhcode.sable.physics.impl.rapier.box.RapierBoxHandle", remap = false)
public abstract class RapierBoxHandleMixin {
    @Shadow
    @Final
    private long sceneHandle;

    @Shadow
    @Final
    private int id;

    @Inject(method = "remove()V", at = @At("HEAD"))
    private void tickrust$trackRemovedBox(CallbackInfo ci) {
        SableIdleCaches.onBoxRemoved(this.sceneHandle, this.id);
    }
}
