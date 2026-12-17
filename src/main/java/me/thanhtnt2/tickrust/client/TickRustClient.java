package me.thanhtnt2.tickrust.client;

import me.thanhtnt2.tickrust.TickRust;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

@Mod(value = TickRust.MOD_ID, dist = Dist.CLIENT)
public final class TickRustClient {
    public TickRustClient(ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class, TickRustConfigScreenRouter::create);
    }
}
