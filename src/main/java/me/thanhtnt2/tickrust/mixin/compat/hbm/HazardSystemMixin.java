package me.thanhtnt2.tickrust.mixin.compat.hbm;

import com.hbm.hazard.HazardEntry;
import com.hbm.hazard.HazardSystem;
import me.thanhtnt2.tickrust.compat.hbm.HbmMixinCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collections;
import java.util.List;

@Mixin(value = HazardSystem.class, remap = false)
public abstract class HazardSystemMixin {
    @Inject(method = "clearCaches()V", at = @At("HEAD"))
    private static void tickrust$clearCleanItems(CallbackInfo ci) {
        HbmMixinCaches.clearCleanItems();
    }

    @Inject(method = "getHazardsFromStack(Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;",
            at = @At("HEAD"), cancellable = true)
    private static void tickrust$fastEmptyForCleanItem(ItemStack stack, CallbackInfoReturnable<List<HazardEntry>> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_ENTITY_AND_HAZARD)) {
            return;
        }
        if (stack == null || stack.isEmpty()) {
            cir.setReturnValue(Collections.emptyList());
            return;
        }
        if (stack.getComponentsPatch().isEmpty() && HbmMixinCaches.isKnownCleanItem(stack.getItem())) {
            cir.setReturnValue(Collections.emptyList());
        }
    }

    @Inject(method = "getHazardsFromStack(Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;",
            at = @At("RETURN"))
    private static void tickrust$recordCleanItem(ItemStack stack, CallbackInfoReturnable<List<HazardEntry>> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_ENTITY_AND_HAZARD)) {
            return;
        }
        if (stack != null && !stack.isEmpty() && stack.getComponentsPatch().isEmpty()) {
            List<HazardEntry> result = cir.getReturnValue();
            if (result != null && result.isEmpty()) {
                HbmMixinCaches.markCleanItem(stack.getItem());
            }
        }
    }
}
