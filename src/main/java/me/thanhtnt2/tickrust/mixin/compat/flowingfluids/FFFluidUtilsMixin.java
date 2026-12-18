package me.thanhtnt2.tickrust.mixin.compat.flowingfluids;

import it.unimi.dsi.fastutil.Pair;
import me.thanhtnt2.tickrust.compat.flowingfluids.FFFluidCaches;
import me.thanhtnt2.tickrust.compat.flowingfluids.FFRustWorldBridge;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import traben.flowing_fluids.FFFluidUtils;

import java.util.List;

@Mixin(value = FFFluidUtils.class, remap = false)
public abstract class FFFluidUtilsMixin {
    @Inject(method = "matchInfiniteBiomes(Lnet/minecraft/core/Holder;)Z", at = @At("HEAD"), cancellable = true)
    private static void tickrust$lookupInfiniteBiome(Holder<Biome> biome, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || biome == null) {
            return;
        }
        Boolean cached = FFFluidCaches.getInfiniteBiome(biome);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(method = "matchInfiniteBiomes(Lnet/minecraft/core/Holder;)Z", at = @At("RETURN"))
    private static void tickrust$storeInfiniteBiome(Holder<Biome> biome, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || biome == null) {
            return;
        }
        Boolean res = cir.getReturnValue();
        if (res != null) {
            FFFluidCaches.putInfiniteBiome(biome, res.booleanValue());
        }
    }

    @Inject(
            method = "checkBlockIsNonDisplacer(Lnet/minecraft/world/level/material/Fluid;Lnet/minecraft/world/level/block/state/BlockState;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$lookupNonDisplacer(Fluid fluid, BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || fluid == null || state == null) {
            return;
        }
        Boolean cached = FFFluidCaches.getNonDisplacer(fluid, state);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(
            method = "checkBlockIsNonDisplacer(Lnet/minecraft/world/level/material/Fluid;Lnet/minecraft/world/level/block/state/BlockState;)Z",
            at = @At("RETURN")
    )
    private static void tickrust$storeNonDisplacer(Fluid fluid, BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || fluid == null || state == null) {
            return;
        }
        Boolean res = cir.getReturnValue();
        if (res != null) {
            FFFluidCaches.putNonDisplacer(fluid, state, res.booleanValue());
        }
    }

    @Inject(
            method = "getStateForFluidByAmount(Lnet/minecraft/world/level/material/Fluid;I)Lnet/minecraft/world/level/material/FluidState;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$lutFluidStateByAmount(Fluid fluid, int amount, CallbackInfoReturnable<FluidState> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || fluid == null) {
            return;
        }
        FluidState cached = FFFluidCaches.getFluidStateByAmount(fluid, amount);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(
            method = "getBlockForFluidByAmount(Lnet/minecraft/world/level/material/Fluid;I)Lnet/minecraft/world/level/block/state/BlockState;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$lutBlockStateByAmount(Fluid fluid, int amount, CallbackInfoReturnable<BlockState> cir) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || fluid == null) {
            return;
        }
        BlockState cached = FFFluidCaches.getBlockStateByAmount(fluid, amount);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(
            method = "isSame(Lnet/minecraft/world/level/material/Fluid;Lnet/minecraft/world/level/material/Fluid;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$fastIdentityIsSame(Fluid a, Fluid b, CallbackInfoReturnable<Boolean> cir) {
        if (a != null && a == b && RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS)) {
            cir.setReturnValue(Boolean.TRUE);
        }
    }

    @Inject(
            method = "placeConnectedFluidAmountAndPlaceActionCanIgnoreStart(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;ILnet/minecraft/world/level/material/FlowingFluid;IZZLjava/util/List;ZLnet/minecraft/world/level/block/state/BlockState;)Lit/unimi/dsi/fastutil/Pair;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$rustSolveConnectedPlace(
            LevelAccessor level,
            BlockPos startPos,
            int amountToPlace,
            FlowingFluid fluid,
            int maxDepth,
            boolean doUp,
            boolean doDown,
            List<BlockPos> ignorePositions,
            boolean notifyListeners,
            BlockState startState,
            CallbackInfoReturnable<Pair<Integer, Runnable>> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS)) {
            return;
        }
        Pair<Integer, Runnable> res = FFRustWorldBridge.trySolveConnectedPlace(
                level, startPos, amountToPlace, fluid, maxDepth, doUp, doDown, ignorePositions, notifyListeners, startState
        );
        if (res != null) {
            cir.setReturnValue(res);
        }
    }
}
