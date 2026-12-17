package me.thanhtnt2.tickrust.mixin.compat.mobs;

import com.github.alexthe666.rats.server.entity.ai.goal.harvest.BaseRatHarvestGoal;
import com.github.alexthe666.rats.server.entity.rat.TamedRat;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BaseRatHarvestGoal.class, remap = false)
public abstract class RatsRebornHarvestMixin {
    @Shadow
    @Final
    protected TamedRat rat;

    @Inject(method = "canUse()Z", at = @At("HEAD"), cancellable = true)
    private void tickrust$guardInactiveRatHarvest(CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_RATS)) {
            return;
        }
        Entity entity = (Entity) (Object) this.rat;
        if (entity == null || !entity.isAlive() || entity.isRemoved() || entity.level().isClientSide()) {
            cir.setReturnValue(false);
        }
    }
}
