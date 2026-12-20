package me.thanhtnt2.tickrust.mixin.compat.ntmspace;

import com.hbm.capability.HbmLivingProps;
import com.ntmspace.fork.neutron.NeutronActivation;
import me.thanhtnt2.tickrust.compat.ntmspace.NtmSpaceCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = NeutronActivation.class, remap = false)
public abstract class NeutronActivationMixin {
    @Inject(method = "registeredNeutron(Lnet/minecraft/world/item/ItemStack;)F", at = @At("HEAD"), cancellable = true)
    private static void tickrust$memoizeRegisteredNeutronHead(ItemStack stack, CallbackInfoReturnable<Float> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_BREATHING_AND_NEUTRON)) {
            return;
        }
        if (stack == null || stack.isEmpty()) {
            cir.setReturnValue(0.0f);
            return;
        }
        float cached = NtmSpaceCaches.getNeutron(stack.getItem());
        if (cached != NtmSpaceCaches.NEUTRON_MISS) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(method = "registeredNeutron(Lnet/minecraft/world/item/ItemStack;)F", at = @At("RETURN"))
    private static void tickrust$memoizeRegisteredNeutronReturn(ItemStack stack, CallbackInfoReturnable<Float> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_BREATHING_AND_NEUTRON)) {
            return;
        }
        if (stack != null && !stack.isEmpty()) {
            Float val = cir.getReturnValue();
            if (val != null) {
                NtmSpaceCaches.putNeutron(stack.getItem(), val.floatValue());
            }
        }
    }

    @Inject(method = "livingTick(Lnet/minecraft/world/entity/LivingEntity;)V", at = @At("HEAD"), cancellable = true)
    private static void tickrust$skipZeroActivationWrite(LivingEntity entity, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_BREATHING_AND_NEUTRON)) {
            return;
        }
        if (entity == null || entity.level().isClientSide()) {
            return;
        }
        if (!HbmLivingProps.DATA.has(entity)) {
            ci.cancel();
            return;
        }
        if (NeutronActivation.getActivation(entity) == 0.0f) {
            ci.cancel();
        }
    }
}
