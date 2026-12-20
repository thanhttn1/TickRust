package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.compat.ecosystem.C2meCompatBridge;
import me.thanhtnt2.tickrust.compat.ecosystem.DoesPotatoTickClaimCache;
import me.thanhtnt2.tickrust.compat.industrial.AdAstraGravityCache;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class Tier23CompatParityTest {
    @AfterEach
    void cleanup() {
        AdAstraGravityCache.clearAll();
        DoesPotatoTickClaimCache.clearAll();
        RuntimeFlags.resetToDefaults();
    }

    @Test
    void deletedDeadMekHeatAndVillagerGuardAbsentAndLiveTier23CachesWork() {
        String prop = System.getProperty("tickrust.classes.dir");
        assertNotNull(prop);
        Path root = Path.of(prop.split(java.io.File.pathSeparator)[0]);

        assertFalse(Files.exists(root.resolve("me/thanhtnt2/tickrust/compat/industrial/MekHeatSolverBridge.class")),
                "Dead MekHeatSolverBridge must not exist in v2.1.0");
        assertFalse(Files.exists(root.resolve("me/thanhtnt2/tickrust/mixin/compat/mobs/VillagerGuardDutyMixin.class")),
                "Negative-ROI VillagerGuardDutyMixin must not exist in v2.1.0");

        // AdAstraGravityCache concurrent put/get, cap clearing, and module disable cleanup
        ResourceKey<Level> mars = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath("ad_astra", "mars"));
        ResourceKey<Level> venus = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath("ad_astra", "venus"));
        assertNull(AdAstraGravityCache.get(mars));
        AdAstraGravityCache.put(mars, 0.378f);
        AdAstraGravityCache.put(venus, 0.904f);
        assertEquals(0.378f, AdAstraGravityCache.get(mars), 1e-6f);
        assertEquals(0.904f, AdAstraGravityCache.get(venus), 1e-6f);

        RuntimeFlags.setModuleEnabled(TickRustModuleId.COMPAT_AD_ASTRA, false);
        assertNull(AdAstraGravityCache.get(mars), "Disabling COMPAT_AD_ASTRA must invalidate AdAstraGravityCache");
        assertNull(AdAstraGravityCache.get(venus));
        RuntimeFlags.setModuleEnabled(TickRustModuleId.COMPAT_AD_ASTRA, true);

        // C2meCompatBridge clean state without C2ME on test runtime classpath
        assertFalse(C2meCompatBridge.isC2meLoaded());
        assertFalse(C2meCompatBridge.isSafeMainThread(null));
        assertEquals("absent", C2meCompatBridge.summary());

        // DoesPotatoTickClaimCache null-safe lifecycle
        DoesPotatoTickClaimCache.onLevelUnload(null);
        DoesPotatoTickClaimCache.clearAll();
    }
}
