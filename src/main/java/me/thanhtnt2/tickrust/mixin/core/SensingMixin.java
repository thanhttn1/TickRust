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
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Sensing.class, priority = 1100)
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

    @Unique
    private boolean tickrust$skipStore;

    @Inject(method = "hasLineOfSight", at = @At("HEAD"), cancellable = true, require = 1)
    private void tickrust$lookupSymmetricLos(Entity target, CallbackInfoReturnable<Boolean> cir) {
        this.tickrust$skipStore = false;
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS)) {
            this.tickrust$skipStore = true;
            return;
        }
        int tid = target.getId();
        if (this.seen.contains(tid)) {
            this.tickrust$skipStore = true;
            cir.setReturnValue(true);
            return;
        }
        if (this.unseen.contains(tid)) {
            this.tickrust$skipStore = true;
            cir.setReturnValue(false);
            return;
        }
        byte cached = CoreSymmetricLosCache.lookup(this.mob, target);
        if (cached == CoreSymmetricLosCache.VISIBLE) {
            this.seen.add(tid);
            this.tickrust$skipStore = true;
            cir.setReturnValue(true);
        } else if (cached == CoreSymmetricLosCache.BLOCKED) {
            this.unseen.add(tid);
            this.tickrust$skipStore = true;
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "hasLineOfSight", at = @At("RETURN"), require = 1)
    private void tickrust$storeSymmetricLos(Entity target, CallbackInfoReturnable<Boolean> cir) {
        if (this.tickrust$skipStore) {
            this.tickrust$skipStore = false;
            return;
        }
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_SYMMETRIC_LOS)) {
            return;
        }
        Boolean res = cir.getReturnValue();
        if (res != null) {
            CoreSymmetricLosCache.store(this.mob, target, res);
        }
    }
}
