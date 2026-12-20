package me.thanhtnt2.tickrust.mixin.compat.sable;

import dev.ryanhcode.sable.api.physics.object.box.BoxHandle;
import dev.ryanhcode.sable.api.physics.object.box.BoxPhysicsObject;
import dev.ryanhcode.sable.api.physics.object.rope.RopeHandle;
import dev.ryanhcode.sable.api.physics.object.rope.RopePhysicsObject;
import dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsScene;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.ReferenceList;
import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline", remap = false)
public abstract class RapierPhysicsPipelineMixin {
    @Shadow
    @Final
    private Int2ObjectMap<?> activeSubLevels;

    @Shadow
    @Final
    private Object2ObjectMap<?, ?> activeContraptions;

    @Shadow
    @Final
    private ReferenceList<?> queuedWakeUps;

    @Shadow
    @Final
    private Long2LongOpenHashMap recentCollisions;

    @Shadow
    private RapierPhysicsScene scene;

    @Shadow
    protected abstract long getSceneHandle();

    @Inject(
            method = "addBox(Ldev/ryanhcode/sable/api/physics/object/box/BoxPhysicsObject;)Ldev/ryanhcode/sable/api/physics/object/box/BoxHandle;",
            at = @At("RETURN")
    )
    private void tickrust$trackAddedBox(BoxPhysicsObject obj, CallbackInfoReturnable<BoxHandle> cir) {
        SableIdleCaches.onBoxAddedObject(cir.getReturnValue());
    }

    @Inject(
            method = "addRope(Ldev/ryanhcode/sable/api/physics/object/rope/RopePhysicsObject;)Ldev/ryanhcode/sable/api/physics/object/rope/RopeHandle;",
            at = @At("RETURN")
    )
    private void tickrust$trackAddedRope(RopePhysicsObject obj, CallbackInfoReturnable<RopeHandle> cir) {
        SableIdleCaches.onRopeAddedObject(cir.getReturnValue());
    }

    @Inject(method = "dispose()V", at = @At("HEAD"))
    private void tickrust$onDisposeScene(CallbackInfo ci) {
        if (this.scene != null) {
            SableIdleCaches.onSceneDisposed(this.getSceneHandle());
        }
    }

    @Inject(method = "prePhysicsTicks()V", at = @At("HEAD"), cancellable = true)
    private void tickrust$skipIdlePrePhysicsTicks(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_SABLE) || this.scene == null) {
            return;
        }
        if (this.activeSubLevels.isEmpty()
                && this.activeContraptions.isEmpty()
                && this.queuedWakeUps.isEmpty()
                && SableIdleCaches.activeDynamicHandles(this.getSceneHandle()) == 0) {
            ci.cancel();
        }
    }

    @Inject(method = "physicsTick(D)V", at = @At("HEAD"), cancellable = true)
    private void tickrust$skipIdlePhysicsTick(double delta, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_SABLE) || this.scene == null) {
            return;
        }
        if (this.activeSubLevels.isEmpty()
                && this.activeContraptions.isEmpty()
                && this.queuedWakeUps.isEmpty()
                && SableIdleCaches.activeDynamicHandles(this.getSceneHandle()) == 0) {
            ci.cancel();
        }
    }

    @Inject(method = "postPhysicsTicks()V", at = @At("HEAD"), cancellable = true)
    private void tickrust$skipIdlePostPhysicsTicks(CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_SABLE) || this.scene == null) {
            return;
        }
        if (this.activeSubLevels.isEmpty()
                && this.activeContraptions.isEmpty()
                && this.queuedWakeUps.isEmpty()
                && (this.recentCollisions == null || this.recentCollisions.isEmpty())
                && SableIdleCaches.activeDynamicHandles(this.getSceneHandle()) == 0) {
            ci.cancel();
        }
    }

    @Inject(
            method = "handleBlockChange(Lnet/minecraft/core/SectionPos;Lnet/minecraft/world/level/chunk/LevelChunkSection;IIILnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$skipIdenticalLiquidBlockChange(
            SectionPos sectionPos,
            LevelChunkSection section,
            int lx,
            int ly,
            int lz,
            BlockState oldState,
            BlockState newState,
            CallbackInfo ci
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_SABLE)) {
            return;
        }
        if (SableIdleCaches.isIdenticalLiquidCollider(oldState, newState)) {
            ci.cancel();
        }
    }
}
