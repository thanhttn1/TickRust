package me.thanhtnt2.tickrust.mixin.core;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.core.CoreExplosionDdaEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;

@Mixin(value = Explosion.class, priority = 1100)
public abstract class ExplosionDdaMixin {
    @Shadow
    @Final
    private Level level;

    @Shadow
    @Final
    private double x;

    @Shadow
    @Final
    private double y;

    @Shadow
    @Final
    private double z;

    @Shadow
    @Final
    private Entity source;

    @Shadow
    @Final
    private float radius;

    @Shadow
    @Final
    private DamageSource damageSource;

    @Shadow
    @Final
    private ExplosionDamageCalculator damageCalculator;

    @Shadow
    @Final
    private ObjectArrayList<BlockPos> toBlow;

    @Shadow
    @Final
    private Map<Player, Vec3> hitPlayers;

    @Inject(method = "explode", at = @At("HEAD"), cancellable = true, require = 1)
    private void tickrust$fastRustExplode(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.CORE_EXPLOSION_DDA)) {
            return;
        }
        Explosion self = (Explosion) (Object) this;
        ObjectArrayList<BlockPos> collected = new ObjectArrayList<>(256);
        if (!CoreExplosionDdaEngine.tryCollectDestroyedBlocks(
                this.level, self, this.damageCalculator, this.x, this.y, this.z, this.radius, collected)) {
            return;
        }

        this.level.gameEvent(this.source, GameEvent.EXPLODE, new Vec3(this.x, this.y, this.z));
        this.toBlow.addAll(collected);

        float doubleRadius = this.radius * 2.0f;
        int x0 = Mth.floor(this.x - doubleRadius - 1.0);
        int x1 = Mth.floor(this.x + doubleRadius + 1.0);
        int y0 = Mth.floor(this.y - doubleRadius - 1.0);
        int y1 = Mth.floor(this.y + doubleRadius + 1.0);
        int z0 = Mth.floor(this.z - doubleRadius - 1.0);
        int z1 = Mth.floor(this.z + doubleRadius + 1.0);
        List<Entity> entities = this.level.getEntities(this.source, new AABB(x0, y0, z0, x1, y1, z1));
        EventHooks.onExplosionDetonate(this.level, self, entities, doubleRadius);

        Vec3 origin = new Vec3(this.x, this.y, this.z);
        for (Entity entity : entities) {
            if (entity.ignoreExplosion(self)) {
                continue;
            }
            double distNorm = Math.sqrt(entity.distanceToSqr(origin)) / doubleRadius;
            if (distNorm <= 1.0) {
                double dx = entity.getX() - this.x;
                double dy = (entity instanceof PrimedTnt ? entity.getY() : entity.getEyeY()) - this.y;
                double dz = entity.getZ() - this.z;
                double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (len != 0.0) {
                    dx /= len;
                    dy /= len;
                    dz /= len;
                    if (this.damageCalculator.shouldDamageEntity(self, entity)) {
                        entity.hurt(this.damageSource, this.damageCalculator.getEntityDamageAmount(self, entity));
                    }
                    double exposure = (1.0 - distNorm) * Explosion.getSeenPercent(origin, entity)
                            * this.damageCalculator.getKnockbackMultiplier(entity);
                    double knockback;
                    if (entity instanceof LivingEntity living) {
                        knockback = exposure * (1.0 - living.getAttributeValue(Attributes.EXPLOSION_KNOCKBACK_RESISTANCE));
                    } else {
                        knockback = exposure;
                    }
                    dx *= knockback;
                    dy *= knockback;
                    dz *= knockback;
                    Vec3 impulse = EventHooks.getExplosionKnockback(this.level, self, entity, new Vec3(dx, dy, dz));
                    entity.setDeltaMovement(entity.getDeltaMovement().add(impulse));
                    if (entity instanceof Player player && !player.isSpectator()
                            && (!player.isCreative() || !player.getAbilities().flying)) {
                        this.hitPlayers.put(player, impulse);
                    }
                    entity.onExplosionHit(this.source);
                }
            }
        }
        ci.cancel();
    }
}
