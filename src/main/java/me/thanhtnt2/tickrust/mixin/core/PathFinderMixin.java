package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreAStarEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

@Mixin(PathFinder.class)
public abstract class PathFinderMixin {
    @Shadow
    @Final
    private int maxVisitedNodes;

    @Shadow
    @Final
    private NodeEvaluator nodeEvaluator;

    @Inject(
            method = "findPath(Lnet/minecraft/world/level/PathNavigationRegion;Lnet/minecraft/world/entity/Mob;Ljava/util/Set;FIF)Lnet/minecraft/world/level/pathfinder/Path;",
            at = @At("HEAD"),
            cancellable = true,
            require = 1
    )
    private void tickrust$fastGridAStar(
            PathNavigationRegion region,
            Mob mob,
            Set<BlockPos> targets,
            float maxRange,
            int accuracy,
            float searchDepthMultiplier,
            CallbackInfoReturnable<Path> cir
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ASTAR_PATHFINDING)) {
            return;
        }
        int budget = (int) (this.maxVisitedNodes * searchDepthMultiplier);
        Path fast = CoreAStarEngine.tryFindPath(region, mob, targets, maxRange, accuracy, budget, this.nodeEvaluator);
        if (fast != null) {
            cir.setReturnValue(fast);
        }
    }
}
