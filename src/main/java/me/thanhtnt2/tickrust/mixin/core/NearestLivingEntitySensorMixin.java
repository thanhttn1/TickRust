package me.thanhtnt2.tickrust.mixin.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.NearestVisibleLivingEntities;
import net.minecraft.world.entity.ai.sensing.NearestLivingEntitySensor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(NearestLivingEntitySensor.class)
public abstract class NearestLivingEntitySensorMixin<T extends LivingEntity> {
    @Shadow
    protected abstract int radiusXZ();

    @Shadow
    protected abstract int radiusY();

    @Inject(method = "doTick", at = @At("HEAD"), cancellable = true, require = 1)
    private void tickrust$fastNearestLiving(ServerLevel level, T entity, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH)) {
            return;
        }
        List<LivingEntity> found = CoreEntitySpatialEngine.tryQueryNearestLiving(level, entity, this.radiusXZ(), this.radiusY());
        if (found != null) {
            Brain<?> brain = entity.getBrain();
            brain.setMemory(MemoryModuleType.NEAREST_LIVING_ENTITIES, found);
            brain.setMemory(MemoryModuleType.NEAREST_VISIBLE_LIVING_ENTITIES, new NearestVisibleLivingEntities(entity, found));
            ci.cancel();
        }
    }
}
