package me.thanhtnt2.tickrust.mixin.core;

import it.unimi.dsi.fastutil.ints.IntSet;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreSymmetricLosCache;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.sensing.Sensing;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Sensing.class)
public abstract class SensingMixin {
    @Shadow
    @Final
    private Mob mob;

    @Shadow
    @Final
    private IntSet seen;

    @Shadow
    @Final
    private IntSet unseen;

    @Inject(method = "hasLineOfSight", at = @At("HEAD"), cancellable = true)
    private void tickrust$lookupSymmetricLos(Entity target, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS)) {
            return;
        }
        int tid = target.getId();
        if (this.seen.contains(tid)) {
            cir.setReturnValue(true);
            return;
        }
        if (this.unseen.contains(tid)) {
            cir.setReturnValue(false);
            return;
        }
        byte cached = CoreSymmetricLosCache.lookup(this.mob, target);
        if (cached == 1) {
            this.seen.add(tid);
            cir.setReturnValue(true);
        } else if (cached == 2) {
            this.unseen.add(tid);
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "hasLineOfSight", at = @At("RETURN"))
    private void tickrust$storeSymmetricLos(Entity target, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS)) {
            return;
        }
        Boolean res = cir.getReturnValue();
        if (res != null) {
            CoreSymmetricLosCache.store(this.mob, target, res);
        }
    }
}
