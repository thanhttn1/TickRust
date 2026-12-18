package me.thanhtnt2.tickrust.mixin.compat.sable;

import dev.ryanhcode.sable.api.physics.object.ArbitraryPhysicsObject;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager;
import me.thanhtnt2.tickrust.compat.sable.SableIdleCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collection;

@Mixin(value = SubLevelPhysicsSystem.class, remap = false)
public abstract class SubLevelPhysicsSystemMixin {
    @Shadow
    @Final
    private ServerLevel level;

    @Shadow
    @Final
    private PhysicsChunkTicketManager ticketManager;

    @Shadow
    @Final
    private Collection<ArbitraryPhysicsObject> arbitraryObjects;

    @Shadow
    public abstract void wakeUpObjectsAt(int x, int y, int z);

    @Inject(
            method = "handleBlockChange(Lnet/minecraft/core/SectionPos;Lnet/minecraft/world/level/chunk/LevelChunkSection;IIILnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void tickrust$skipUntrackedBlockChange(
            SectionPos sectionPos,
            LevelChunkSection section,
            int lx,
            int ly,
            int lz,
            BlockState oldState,
            BlockState newState,
            CallbackInfo ci
    ) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_CREATE_AND_SABLE)) {
            return;
        }
        int action = SableIdleCaches.classifyBlockChange(
                this.level,
                this.ticketManager,
                this.arbitraryObjects,
                sectionPos,
                lx,
                ly,
                lz,
                oldState,
                newState
        );
        if (action == SableIdleCaches.ACTION_SKIP_ALL) {
            ci.cancel();
        } else if (action == SableIdleCaches.ACTION_WAKE_ONLY) {
            this.wakeUpObjectsAt((sectionPos.x() << 4) + lx, (sectionPos.y() << 4) + ly, (sectionPos.z() << 4) + lz);
            ci.cancel();
        }
    }
}
