package me.thanhtnt2.tickrust.mixin.compat.flowingfluids;

import me.thanhtnt2.tickrust.compat.flowingfluids.CreateFluidGuard;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "com.adonis.fluid.handler.FluidContactEffectHandler", remap = false)
public abstract class CreateFluidContactMixin {
    @Inject(
            method = "onEntityTick(Lnet/neoforged/neoforge/event/tick/EntityTickEvent$Pre;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$skipDryEntityFluidContact(EntityTickEvent.Pre event, CallbackInfo ci) {
        if (CreateFluidGuard.shouldSkipEntityTick(event)) {
            ci.cancel();
        }
    }
}
