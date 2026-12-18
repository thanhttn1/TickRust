package me.thanhtnt2.tickrust.mixin.compat.sable;

import dev.ryanhcode.sable.ActiveSableCompanion;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.sublevel.SubLevel;
import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collections;

@Mixin(value = ActiveSableCompanion.class, remap = false)
public abstract class ActiveSableCompanionMixin {
    @Inject(
            method = "getAllIntersecting(Lnet/minecraft/world/level/Level;Ldev/ryanhcode/sable/companion/math/BoundingBox3dc;)Ljava/lang/Iterable;",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$fastRejectNoSubLevels(
            Level level,
            BoundingBox3dc box,
            CallbackInfoReturnable<Iterable<SubLevel>> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE_AND_SABLE)) {
            return;
        }
        if (SableIdleCaches.hasNoSubLevels(level)) {
            cir.setReturnValue(Collections.emptyList());
        }
    }
}
