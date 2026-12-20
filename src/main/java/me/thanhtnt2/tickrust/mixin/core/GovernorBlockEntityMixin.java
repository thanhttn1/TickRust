package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.core.CoreMsptGovernor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity")
public abstract class GovernorBlockEntityMixin {
    @Shadow
    @Final
    private BlockEntity blockEntity;

    @Inject(method = "tick()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void tickrust$governBlockEntityTick(CallbackInfo ci) {
        if (!RuntimeFlags.isGovernorEnabled()) {
            return;
        }
        Level level = this.blockEntity.getLevel();
        if (level instanceof ServerLevel serverLevel) {
            if (!CoreMsptGovernor.shouldTickBlockEntity(serverLevel, this.blockEntity)) {
                ci.cancel();
            }
        }
    }
}
