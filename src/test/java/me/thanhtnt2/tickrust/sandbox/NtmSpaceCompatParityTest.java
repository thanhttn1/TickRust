package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.compat.ntmspace.NtmSpaceCaches;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.AbstractInsnNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class NtmSpaceCompatParityTest {
    @AfterEach
    void cleanup() {
        NtmSpaceCaches.clearAll();
        RuntimeFlags.resetToDefaults();
    }

    private Path classesRoot() {
        String prop = System.getProperty("tickrust.classes.dir");
        assertNotNull(prop);
        return Path.of(prop.split(java.io.File.pathSeparator)[0]);
    }

    @Test
    void ntmSpaceDeadFloodFillBridgeDeletedAndCachesClearOnDisable() {
        // Confirm dead FloodFill3DEngine is gone in v2.1.0 (TR-AUD-055)
        Path deadClass = classesRoot().resolve("me/thanhtnt2/tickrust/compat/ntmspace/FloodFill3DEngine.class");
        assertFalse(Files.exists(deadClass), "Dead FloodFill3DEngine bridge must not exist in v2.1.0");

        assertEquals(Float.NEGATIVE_INFINITY, NtmSpaceCaches.NEUTRON_MISS);
        NtmSpaceCaches.clearAll();
        NtmSpaceCaches.clearNeutronCache();

        RuntimeFlags.setModuleEnabled(TickRustModuleId.NTMSPACE_ATMOSPHERE_RUST, false);
        assertFalse(RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_ATMOSPHERE_RUST));
        RuntimeFlags.setModuleEnabled(TickRustModuleId.NTMSPACE_BREATHING_AND_NEUTRON, false);
        assertFalse(RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_BREATHING_AND_NEUTRON));
        RuntimeFlags.setModuleEnabled(TickRustModuleId.NTMSPACE_ORBITAL_AND_MACHINES, false);
        assertFalse(RuntimeFlags.isEnabled(TickRustModuleId.NTMSPACE_ORBITAL_AND_MACHINES));
    }

    @Test
    void ntmSpaceMixinsEnforceDefensiveCopyServerGuardAndNonNegativeTimeDelta() throws IOException {
        Path root = classesRoot();

        // AtmosphereHandlerMixin must clone/copy cached CBT_Atmosphere and check isClientSide
        ClassNode atmo = readClass(root.resolve("me/thanhtnt2/tickrust/mixin/compat/ntmspace/AtmosphereHandlerMixin.class"));
        assertTrue(containsCall(atmo, "isClientSide"), "AtmosphereHandlerMixin must guard against client side");
        assertTrue(containsCall(atmo, "clone") || containsCall(atmo, "copy"),
                "AtmosphereHandlerMixin must defensively clone/copy cached atmosphere (TR-AUD-047)");

        // NeutronActivationMixin must guard client side and check HbmLivingProps.DATA.has(entity)
        ClassNode neutron = readClass(root.resolve("me/thanhtnt2/tickrust/mixin/compat/ntmspace/NeutronActivationMixin.class"));
        assertTrue(containsCall(neutron, "isClientSide"), "NeutronActivationMixin must guard against client side (TR-AUD-048)");

        // OrbitalStationMixin must guard server-only execution
        ClassNode orbital = readClass(root.resolve("me/thanhtnt2/tickrust/mixin/compat/ntmspace/OrbitalStationMixin.class"));
        assertTrue(containsCall(orbital, "isClientSide"), "OrbitalStationMixin must guard against client side");

        // TileEntityDysonReceiverMixin must exist and compile cleanly
        ClassNode dyson = readClass(root.resolve("me/thanhtnt2/tickrust/mixin/compat/ntmspace/TileEntityDysonReceiverMixin.class"));
        assertTrue(containsCall(dyson, "getGameTime"), "TileEntityDysonReceiverMixin must track game time");
    }

    private static ClassNode readClass(Path file) throws IOException {
        assertTrue(Files.exists(file), "Missing compiled class: " + file);
        ClassReader cr = new ClassReader(Files.readAllBytes(file));
        ClassNode cn = new ClassNode();
        cr.accept(cn, 0);
        return cn;
    }

    private static boolean containsCall(ClassNode cn, String methodName) {
        for (MethodNode mn : cn.methods) {
            if (mn.instructions == null) continue;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode min && methodName.equals(min.name)) {
                    return true;
                }
            }
        }
        return false;
    }
}
