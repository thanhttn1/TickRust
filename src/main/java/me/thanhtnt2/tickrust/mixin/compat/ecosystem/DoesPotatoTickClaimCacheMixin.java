package me.thanhtnt2.tickrust.mixin.compat.ecosystem;

import me.thanhtnt2.tickrust.compat.ecosystem.DoesPotatoTickClaimCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "me.kall.doespotatotick.integration.ClaimManager", remap = false)
public abstract class DoesPotatoTickClaimCacheMixin {
    @Shadow
    @Final
    public static boolean FTB_LOADED;

    @Shadow
    @Final
    public static boolean OPAC_LOADED;

    @Inject(
            method = "isClaimedChunk(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)Z",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void tickrust$lookupClaimedChunkCache(
            ServerLevel level,
            BlockPos pos,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (!FTB_LOADED && !OPAC_LOADED) {
            return;
        }
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_DOESPOTATOTICK) || level == null || pos == null) {
            return;
        }
        byte hit = DoesPotatoTickClaimCache.lookup(level, pos);
        if (hit != DoesPotatoTickClaimCache.MISS) {
            cir.setReturnValue(hit == DoesPotatoTickClaimCache.CLAIMED);
        }
    }

    @Inject(
            method = "isClaimedChunk(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)Z",
            at = @At("RETURN")
    )
    private static void tickrust$storeClaimedChunkCache(
            ServerLevel level,
            BlockPos pos,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (!FTB_LOADED && !OPAC_LOADED) {
            return;
        }
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_DOESPOTATOTICK) || level == null || pos == null) {
            return;
        }
        Boolean res = cir.getReturnValue();
        if (res != null) {
            DoesPotatoTickClaimCache.store(level, pos, res.booleanValue());
        }
    }
}
