package me.thanhtnt2.tickrust.compat.flowingfluids;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

public final class CreateFluidGuard {
    private CreateFluidGuard() {
    }

    public static boolean shouldSkipEntityTick(EntityTickEvent.Pre event) {
        if (!RuntimeFlags.isEnabled(TickRustModuleId.COMPAT_FLOWING_FLUIDS) || event == null) {
            return false;
        }
        Entity entity = event.getEntity();
        if (entity == null) {
            return false;
        }
        if (entity.level().isClientSide || !entity.isAlive()) {
            return true;
        }
        return !entity.isInFluidType();
    }
}
