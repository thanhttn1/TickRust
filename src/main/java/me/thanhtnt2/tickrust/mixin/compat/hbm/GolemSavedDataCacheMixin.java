package me.thanhtnt2.tickrust.mixin.compat.hbm;

import com.mojang.serialization.Codec;
import dev.golem.core.world.CompatSavedData;
import me.thanhtnt2.tickrust.compat.hbm.HbmFastCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Supplier;

@Mixin(value = CompatSavedData.class, remap = false)
public abstract class GolemSavedDataCacheMixin {
    @Inject(
            method = "get(Lnet/minecraft/server/level/ServerLevel;Ljava/lang/String;Ljava/util/function/Supplier;Lcom/mojang/serialization/Codec;)Ldev/golem/core/world/CompatSavedData;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static <T extends CompatSavedData<T>> void tickrust$lookupSavedData(
            ServerLevel level,
            String name,
            Supplier<T> defaultSupplier,
            Codec<T> codec,
            CallbackInfoReturnable<T> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_IDLE_SYNC_AND_PACK)) {
            return;
        }
        Object cached = HbmFastCaches.getSavedData(level, name);
        if (cached != null) {
            @SuppressWarnings("unchecked")
            T typed = (T) cached;
            cir.setReturnValue(typed);
        }
    }

    @Inject(
            method = "get(Lnet/minecraft/server/level/ServerLevel;Ljava/lang/String;Ljava/util/function/Supplier;Lcom/mojang/serialization/Codec;)Ldev/golem/core/world/CompatSavedData;",
            at = @At("RETURN")
    )
    private static <T extends CompatSavedData<T>> void tickrust$storeSavedData(
            ServerLevel level,
            String name,
            Supplier<T> defaultSupplier,
            Codec<T> codec,
            CallbackInfoReturnable<T> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_IDLE_SYNC_AND_PACK)) {
            return;
        }
        T res = cir.getReturnValue();
        if (res != null) {
            HbmFastCaches.putSavedDataIfAbsent(level, name, res);
        }
    }
}
