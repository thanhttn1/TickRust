package me.thanhtnt2.tickrust.mixin.compat.flowingfluids;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.WaterFluid;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WaterFluid.class)
public abstract class WaterFluidBeforeDestroyMixin {
    @Inject(
            method = "beforeDestroyingBlock(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$skipLiquidBlockDestroyEvent(
            LevelAccessor level,
            BlockPos pos,
            BlockState state,
            CallbackInfo ci
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || state == null) {
            return;
        }
        Block block = state.getBlock();
        if (block == Blocks.WATER || block == Blocks.LAVA) {
            ci.cancel();
            return;
        }
        if (state.liquid()
                && !state.hasBlockEntity()
                && block.getLootTable() == BuiltInLootTables.EMPTY) {
            ci.cancel();
        }
    }
}
