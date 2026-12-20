package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import me.thanhtnt2.tickrust.core.CoreItemEntityAccess;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemEntity.class)
public abstract class ItemEntityMergeMixin implements CoreItemEntityAccess {
    @Shadow
    private boolean isMergable() {
        return false;
    }

    @Shadow
    private void tryToMerge(ItemEntity itemEntity) {
    }

    @Override
    public boolean tickrust$isMergable() {
        return this.isMergable();
    }

    @Override
    public void tickrust$tryToMerge(ItemEntity other) {
        this.tryToMerge(other);
    }

    @Inject(method = "mergeWithNeighbours()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void tickrust$skipBatchedItemMerge(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ITEM_XP_MERGE)) {
            return;
        }
        if (CoreEntitySpatialEngine.wasItemHandledThisTick((ItemEntity) (Object) this)) {
            ci.cancel();
        }
    }
}
