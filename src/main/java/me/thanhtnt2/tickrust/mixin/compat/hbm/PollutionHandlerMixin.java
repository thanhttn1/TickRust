package me.thanhtnt2.tickrust.mixin.compat.hbm;

import com.hbm.handler.pollution.PollutionHandler;
import com.hbm.handler.pollution.PollutionSavedData;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = PollutionHandler.class, remap = false)
public abstract class PollutionHandlerMixin {
    @Inject(method = "diffuse(Lcom/hbm/handler/pollution/PollutionSavedData;)V",
            at = @At("HEAD"), cancellable = true)
    private static void tickrust$skipCleanPollutionDiffuse(PollutionSavedData data, CallbackInfo ci) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.HBM_ENTITY_AND_HAZARD)) {
            return;
        }
        if (data == null || data.pollution.isEmpty()) {
            ci.cancel();
            return;
        }
        boolean anyActive = false;
        for (PollutionSavedData.PollutionData pd : data.pollution.values()) {
            if (pd != null && pd.pollution != null && pd.pollution.length >= 3) {
                if (pd.pollution[0] > 0.0f || pd.pollution[1] > 0.0f || pd.pollution[2] > 0.0f) {
                    anyActive = true;
                    break;
                }
            }
        }
        if (!anyActive) {
            ci.cancel();
        }
    }
}
