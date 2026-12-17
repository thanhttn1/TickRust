package me.thanhtnt2.tickrust.mixin.compat.adpother;

import com.endertech.minecraft.forge.world.ChunkLoc;
import com.endertech.minecraft.mods.adpother.emissions.DelayedTileEmission;
import com.endertech.minecraft.mods.adpother.emissions.PeriodicEntityEmission;
import com.endertech.minecraft.mods.adpother.emissions.PeriodicTileEmission;
import com.endertech.minecraft.mods.adpother.pollution.ChunkPollution;
import com.endertech.minecraft.mods.adpother.pollution.EntityPollution;
import com.endertech.minecraft.mods.adpother.pollution.WorldData;
import com.endertech.minecraft.mods.adpother.sources.DroppedTorch;
import me.thanhtnt2.tickrust.compat.adpother.AdPotherWorldDataAccess;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

@Mixin(value = WorldData.class, remap = false)
public abstract class AdPotherWorldDataMixin implements AdPotherWorldDataAccess {
    @Shadow
    @Final
    protected Map<ChunkLoc, ChunkPollution> pollutionForChunk;

    @Shadow
    @Final
    protected Map<Entity, EntityPollution> pollutionForEntity;

    @Shadow
    @Final
    protected Map<BlockEntity, DelayedTileEmission> delayedTileEmissions;

    @Shadow
    @Final
    protected Map<BlockEntity, PeriodicTileEmission> periodicTileEmissions;

    @Shadow
    @Final
    protected Map<Entity, PeriodicEntityEmission> periodicEntityEmissions;

    @Shadow
    @Final
    protected Map<ItemEntity, DroppedTorch> droppedTorches;

    @Override
    public boolean tickrust$hasAnyChunkPollution() {
        return this.pollutionForChunk != null && !this.pollutionForChunk.isEmpty();
    }

    @Inject(method = "tick()V", at = @At("HEAD"), cancellable = true)
    private void tickrust$skipIdleWorldTick(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG)) {
            return;
        }
        if ((this.pollutionForChunk == null || this.pollutionForChunk.isEmpty())
                && (this.pollutionForEntity == null || this.pollutionForEntity.isEmpty())
                && (this.delayedTileEmissions == null || this.delayedTileEmissions.isEmpty())
                && (this.periodicTileEmissions == null || this.periodicTileEmissions.isEmpty())
                && (this.periodicEntityEmissions == null || this.periodicEntityEmissions.isEmpty())
                && (this.droppedTorches == null || this.droppedTorches.isEmpty())) {
            ci.cancel();
        }
    }
}
