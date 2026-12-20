package me.thanhtnt2.tickrust.mixin.compat.industrial;

import earth.terrarium.adastra.common.utils.floodfill.FloodFill3D;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

@Mixin(value = FloodFill3D.class, remap = false)
public abstract class AdAstraFloodFillMixin {
    @Inject(
            method = "run(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;ILearth/terrarium/adastra/common/utils/floodfill/FloodFill3D$SolidBlockPredicate;Z)Ljava/util/Set;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$guardDegenerateFloodFill(
            Level level,
            BlockPos startingPos,
            int maxPositions,
            FloodFill3D.SolidBlockPredicate predicate,
            boolean limitToArea,
            CallbackInfoReturnable<Set<BlockPos>> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_AD_ASTRA)) {
            return;
        }
        if (level == null || startingPos == null || maxPositions <= 0 || !level.isLoaded(startingPos)) {
            cir.setReturnValue(limitToArea ? new LinkedHashSet<>(0) : new HashSet<>(0));
        }
    }
}
