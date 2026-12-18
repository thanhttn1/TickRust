package me.thanhtnt2.tickrust.mixin.compat.sable;

import dev.ryanhcode.sable.util.SubLevelInclusiveLevelEntityGetter;
import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

@Mixin(value = SubLevelInclusiveLevelEntityGetter.class, remap = false)
public abstract class SubLevelInclusiveLevelEntityGetterMixin<T extends EntityAccess> {
    @Shadow
    @Final
    private Level level;

    @Shadow
    @Final
    private LevelEntityGetter<T> delegate;

    @Inject(
            method = "get(Lnet/minecraft/world/phys/AABB;Ljava/util/function/Consumer;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$bypassEmptySubLevelsConsumer(AABB aabb, Consumer<T> consumer, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE_AND_SABLE) || aabb == null) {
            return;
        }
        if (aabb.getSize() <= 100000.0 && SableIdleCaches.hasNoSubLevels(this.level)) {
            this.delegate.get(aabb, consumer);
            ci.cancel();
        }
    }

    @Inject(
            method = "get(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/util/AbortableIterationConsumer;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private <U extends T> void tickrust$bypassEmptySubLevelsTyped(
            EntityTypeTest<T, U> test,
            AABB aabb,
            AbortableIterationConsumer<U> consumer,
            CallbackInfo ci
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE_AND_SABLE) || aabb == null) {
            return;
        }
        if (aabb.getSize() <= 100000.0 && SableIdleCaches.hasNoSubLevels(this.level)) {
            this.delegate.get(test, aabb, consumer);
            ci.cancel();
        }
    }
}
