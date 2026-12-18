package me.thanhtnt2.tickrust.mixin.compat.sable;

import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "dev.ryanhcode.sable.physics.impl.rapier.rope.RapierRopeHandle", remap = false)
public abstract class RapierRopeHandleMixin {
    @Shadow
    @Final
    private long sceneHandle;

    @Shadow
    @Final
    private long handle;

    @Inject(method = "remove()V", at = @At("HEAD"))
    private void tickrust$trackRemovedRope(CallbackInfo ci) {
        SableIdleCaches.onRopeRemoved(this.sceneHandle, this.handle);
    }
}
