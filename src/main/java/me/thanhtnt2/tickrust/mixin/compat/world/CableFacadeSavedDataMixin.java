package me.thanhtnt2.tickrust.mixin.compat.world;

import com.portingdeadmods.cable_facades.data.CableFacadeSavedData;
import com.portingdeadmods.cable_facades.data.FacadeData;
import me.thanhtnt2.tickrust.compat.world.CableFacadesCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = CableFacadeSavedData.class, remap = false)
public abstract class CableFacadeSavedDataMixin {
    @Inject(
            method = "get(Lnet/minecraft/server/level/ServerLevel;)Lcom/portingdeadmods/cable_facades/data/CableFacadeSavedData;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$cachedGet(
            ServerLevel level,
            CallbackInfoReturnable<CableFacadeSavedData> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CABLE_FACADES)) {
            return;
        }
        CableFacadeSavedData cached = CableFacadesCache.getCachedSavedData(level);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(
            method = "get(Lnet/minecraft/server/level/ServerLevel;)Lcom/portingdeadmods/cable_facades/data/CableFacadeSavedData;",
            at = @At("RETURN")
    )
    private static void tickrust$recordGet(
            ServerLevel level,
            CallbackInfoReturnable<CableFacadeSavedData> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CABLE_FACADES)) {
            return;
        }
        CableFacadeSavedData res = cir.getReturnValue();
        if (res != null) {
            CableFacadesCache.registerIfAbsent(level, res);
        }
    }

    @Inject(
            method = "addFacade(Lnet/minecraft/core/BlockPos;Lcom/portingdeadmods/cable_facades/data/FacadeData;)V",
            at = @At("TAIL")
    )
    private void tickrust$onAddFacade(BlockPos pos, FacadeData data, CallbackInfo ci) {
        if (RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CABLE_FACADES)) {
            CableFacadesCache.onAddFacade((CableFacadeSavedData) (Object) this, pos);
        }
    }

    @Inject(
            method = "addDirectionalFacade(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/resources/ResourceLocation;)V",
            at = @At("TAIL")
    )
    private void tickrust$onAddDirectionalFacade(
            BlockPos pos,
            Direction face,
            BlockState state,
            ResourceLocation typeId,
            CallbackInfo ci
    ) {
        if (RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CABLE_FACADES)) {
            CableFacadesCache.onAddFacade((CableFacadeSavedData) (Object) this, pos);
        }
    }

    @Inject(
            method = "removeFacade(Lnet/minecraft/core/BlockPos;)V",
            at = @At("TAIL")
    )
    private void tickrust$onRemoveFacade(BlockPos pos, CallbackInfo ci) {
        if (RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CABLE_FACADES)) {
            CableFacadesCache.onRemoveFacade((CableFacadeSavedData) (Object) this);
        }
    }

    @Inject(
            method = "removeDirectionalFacade(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;)V",
            at = @At("TAIL")
    )
    private void tickrust$onRemoveDirectionalFacade(BlockPos pos, Direction face, CallbackInfo ci) {
        if (RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CABLE_FACADES)) {
            CableFacadesCache.onRemoveFacade((CableFacadeSavedData) (Object) this);
        }
    }
}
