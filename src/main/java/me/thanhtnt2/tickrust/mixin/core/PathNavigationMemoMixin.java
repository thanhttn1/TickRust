package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.core.CoreAStarEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.Path;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

@Mixin(PathNavigation.class)
public abstract class PathNavigationMemoMixin {
    @Shadow
    @Final
    protected Mob mob;

    @Shadow
    @Final
    protected Level level;

    @Shadow
    protected NodeEvaluator nodeEvaluator;

    @Inject(
            method = "createPath(Ljava/util/Set;IZIF)Lnet/minecraft/world/level/pathfinder/Path;",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private void tickrust$shortCircuitMemoizedUnreachablePath(
            Set<BlockPos> targets,
            int regionOffset,
            boolean offsetUpward,
            int accuracy,
            float followRange,
            CallbackInfoReturnable<Path> cir
    ) {
        if (CoreAStarEngine.isMemoizedNegativePath(
                this.level, this.mob, targets, followRange, accuracy, this.nodeEvaluator)) {
            cir.setReturnValue(null);
        }
    }
}
