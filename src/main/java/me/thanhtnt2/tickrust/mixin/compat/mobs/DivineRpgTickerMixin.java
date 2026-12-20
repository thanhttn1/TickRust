package me.thanhtnt2.tickrust.mixin.compat.mobs;

import divinerpg.events.Ticker;
import divinerpg.registries.TagRegistry;
import me.thanhtnt2.tickrust.compat.mobs.DivineRpgCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Ticker.class, remap = false)
public abstract class DivineRpgTickerMixin {
    @Inject(method = "onEntityLeave(Lnet/neoforged/neoforge/event/entity/EntityLeaveLevelEvent;)V", at = @At("HEAD"), cancellable = true)
    private void tickrust$fastRejectNonConvertibleItemLeave(EntityLeaveLevelEvent event, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_MISC_IDLE_GUARDS) || event == null) {
            return;
        }
        if (event.getLevel().isClientSide()) {
            ci.cancel();
            return;
        }
        Entity entity = event.getEntity();
        if (!(entity instanceof ItemEntity itemEntity)) {
            ci.cancel();
            return;
        }
        ItemStack stack = itemEntity.getItem();
        if (stack.isEmpty()) {
            ci.cancel();
            return;
        }
        if (stack.is(TagRegistry.CLOCKS)) {
            return;
        }
        if (event.getLevel() instanceof ServerLevel serverLevel
                && DivineRpgCache.canSkipFireConversion(serverLevel.getRecipeManager(), stack.getItem())) {
            ci.cancel();
        }
    }
}
