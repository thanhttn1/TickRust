package me.thanhtnt2.tickrust.mixin.compat.hbm;

import dev.golem.core.world.Attributes;
import me.thanhtnt2.tickrust.compat.hbm.HbmFastCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Attributes.class, remap = false)
public abstract class GolemAttributesMixin {
    @Inject(method = "has(Lnet/minecraft/world/entity/ai/attributes/AttributeInstance;Ljava/lang/String;)Z",
            at = @At("HEAD"), cancellable = true)
    private static void tickrust$cachedHas(AttributeInstance inst, String id, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_IDLE_SYNC_AND_PACK)) {
            return;
        }
        if (inst == null || id == null) {
            cir.setReturnValue(false);
            return;
        }
        ResourceLocation rl = HbmFastCaches.parseIdCached(id);
        if (rl != null) {
            cir.setReturnValue(inst.getModifier(rl) != null);
        }
    }

    @Inject(method = "modifierAmount(Lnet/minecraft/world/entity/ai/attributes/AttributeInstance;Ljava/lang/String;)D",
            at = @At("HEAD"), cancellable = true)
    private static void tickrust$cachedModifierAmount(AttributeInstance inst, String id, CallbackInfoReturnable<Double> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_IDLE_SYNC_AND_PACK)) {
            return;
        }
        if (inst == null || id == null) {
            cir.setReturnValue(0.0);
            return;
        }
        ResourceLocation rl = HbmFastCaches.parseIdCached(id);
        if (rl != null) {
            AttributeModifier mod = inst.getModifier(rl);
            cir.setReturnValue(mod == null ? 0.0 : mod.amount());
        }
    }
}
