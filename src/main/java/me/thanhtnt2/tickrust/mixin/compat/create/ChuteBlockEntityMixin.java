package me.thanhtnt2.tickrust.mixin.compat.create;

import com.simibubi.create.content.logistics.chute.ChuteBlockEntity;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ChuteBlockEntity.class, remap = false)
public abstract class ChuteBlockEntityMixin {
    @Shadow
    ItemStack item;

    @Shadow
    boolean canPickUpItems;

    @Inject(method = "findEntities(F)V", at = @At("HEAD"), cancellable = true)
    private void tickrust$skipOccupiedOrDisabledChuteSearch(float itemMotion, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE_AND_SABLE)) {
            return;
        }
        if (!this.canPickUpItems || (this.item != null && !this.item.isEmpty())) {
            ci.cancel();
        }
    }
}
