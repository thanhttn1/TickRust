package me.thanhtnt2.tickrust.client;

import net.minecraft.client.gui.screens.Screen;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TickRustConfigScreenRouter {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/ConfigUI");
    public static final String YACL_MOD_ID = "yet_another_config_lib_v3";

    private TickRustConfigScreenRouter() {
    }

    public static Screen create(ModContainer container, Screen parent) {
        // isolate YACL bytecode behind ModList check
        if (isYaclAvailable()) {
            try {
                return TickRustYaclScreenFactory.create(container, parent);
            } catch (Throwable t) {
                LOGGER.warn("[TickRust] YACL screen creation failed ({}); falling back to NeoForge ConfigurationScreen.",
                        t.toString());
            }
        }
        return new ConfigurationScreen(container, parent);
    }

    public static boolean isYaclAvailable() {
        try {
            ModList list = ModList.get();
            if (list != null && list.isLoaded(YACL_MOD_ID)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }
}
