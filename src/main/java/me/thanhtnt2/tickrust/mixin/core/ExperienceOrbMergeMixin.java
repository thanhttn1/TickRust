package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import me.thanhtnt2.tickrust.core.CoreExperienceOrbAccess;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.entity.XpOrbTargetingEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ExperienceOrb.class)
public abstract class ExperienceOrbMergeMixin implements CoreExperienceOrbAccess {
    @Shadow
    private Player followingPlayer;

    @Shadow
    private boolean canMerge(ExperienceOrb orb) {
        return false;
    }

    @Shadow
    private void merge(ExperienceOrb orb) {
    }

    @Override
    public boolean tickrust$canMerge(ExperienceOrb other) {
        return this.canMerge(other);
    }

    @Override
    public void tickrust$merge(ExperienceOrb other) {
        this.merge(other);
    }

    @Inject(method = "scanForEntities()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void tickrust$skipBatchedXpMerge(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ITEM_XP_MERGE)) {
            return;
        }
        ExperienceOrb self = (ExperienceOrb) (Object) this;
        if (CoreEntitySpatialEngine.wasXpHandledThisTick(self)) {
            if (this.followingPlayer == null || this.followingPlayer.distanceToSqr(self) > 64.0) {
                this.followingPlayer = NeoForge.EVENT_BUS.post(new XpOrbTargetingEvent(self, 8.0)).getFollowingPlayer();
            }
            ci.cancel();
        }
    }
}
