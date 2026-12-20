package me.thanhtnt2.tickrust.compat.hbm;

import me.thanhtnt2.tickrust.TickRust;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class HbmCompatBootstrap {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/HBM");

    static {
        TickRust.registerUnloadHook(HbmCompatBootstrap::onServerStopping);
    }

    private HbmCompatBootstrap() {
    }

    public static void tryInstall() {
        ModList list = ModList.get();
        if (list == null || !list.isLoaded("hbm")) {
            return;
        }
        try {
            HbmRustRadiationBackend.install();
            HbmRustNukeRayHook.install();
            HbmRustExplosionVntHook.install();
            LOGGER.info("[TickRust] HBM Continuum 1.0.8 official Zero-Mixin hooks installed.");
        } catch (Throwable t) {
            LOGGER.warn("[TickRust] Failed to install HBM official hooks (gracefully skipped): {}", t.toString());
        }
    }

    public static void onServerStopping() {
        HbmFastCaches.clearAll();
        HbmMixinCaches.clearAll();
        try {
            ModList list = ModList.get();
            if (list != null && list.isLoaded("hbm")) {
                HbmRustRadiationBackend.uninstallAndFlushAll();
                HbmRustNukeRayHook.releaseAllActiveRays();
            }
        } catch (Throwable ignored) {
        }
    }
}
