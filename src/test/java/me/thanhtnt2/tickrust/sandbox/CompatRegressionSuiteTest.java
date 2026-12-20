package me.thanhtnt2.tickrust.sandbox;

import de.devin.pipesnphysics.engine.solve.NetworkSolver;
import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.compat.ecosystem.C2meCompatBridge;
import me.thanhtnt2.tickrust.compat.hbm.HbmFastCaches;
import me.thanhtnt2.tickrust.compat.industrial.AdAstraGravityCache;
import me.thanhtnt2.tickrust.compat.pipes.PipesSolverBridge;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustLogLevel;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-08..T-12: Deep Compat regression suite covering HBM Rad/VNT/MK5/TileEntityLoadedBase/Distribution,
 * PipesNPhysics Exploit A/B, Create/Create:Fluid/Sable, FlowingFluids 70 fluids + LRU eviction +
 * NoRandomTicks polarity, DivineRPG/Burnt/AdAstra/C2ME/DoesPotatoTick, and Startup TOML fuzzing.
 */
final class CompatRegressionSuiteTest {
    private static final Path MAIN_CLASSES = Path.of("build/classes/java/main");

    @BeforeAll
    static void initNative() {
        RuntimeFlags.resetToDefaults();
        System.setProperty("tickrust.native.dir", Path.of("native/target/release").toAbsolutePath().toString());
        NativeStatus st = NativeBridgeLoader.init();
        assertEquals(NativeStatus.ACTIVE, st, "Native Rust engine must be ACTIVE: " + NativeBridgeLoader.failureReason());
    }

    @AfterEach
    void cleanup() {
        AdAstraGravityCache.clearAll();
        HbmFastCaches.clearAll();
        DirectBufferPool.clearThreadLocalPool();
        TickRustNative.shutdownAllSafe();
        RuntimeFlags.resetToDefaults();
    }

    @Test
    void t08HbmRadiationConservationAndBytecodeGuards() throws Exception {
        // 1. Radiation total conservation under pure diffusion (retentionDt=1.0, diffusionDt=0.1) + ERR_OUTPUT_CAPACITY
        long rad = TickRustNative.nativeHbmRadCreateWorld();
        assertTrue(rad > 0L);
        try {
            assertEquals(0, TickRustNative.nativeHbmRadLoadChunk(rad, 0, 0));
            assertEquals(0, TickRustNative.nativeHbmRadLoadChunk(rad, 1, 0));

            double seededTotal = 0.0;
            for (int sy = 0; sy < 5; sy++) {
                double val = 200.0;
                assertEquals(0, TickRustNative.nativeHbmRadSet(rad, 4, sy * 16 + 4, 4, val, 1_000_000.0, 1e-6));
                seededTotal += val;
            }
            for (int t = 0; t < 20; t++) {
                assertTrue(TickRustNative.nativeHbmRadStepTick(rad, 1.0, 0.1, 1e-6, 1_000_000.0, 0, 6) >= 0);
            }

            // Tiny output buffer must return ERR_OUTPUT_CAPACITY (-4) rather than silently truncating
            ByteBuffer tiny = ByteBuffer.allocateDirect(16).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(TickRustNative.ERR_OUTPUT_CAPACITY,
                    TickRustNative.nativeHbmRadExportPockets(rad, 0, 0, 0, tiny, 16),
                    "Undersized exportPockets buffer must return ERR_OUTPUT_CAPACITY (-4)");

            // Full export must conserve seeded radiation (only interior/boundary diffusion in loaded 2-chunk volume)
            ByteBuffer full = ByteBuffer.allocateDirect(64 * 1024).order(ByteOrder.LITTLE_ENDIAN);
            int exported = TickRustNative.nativeHbmRadExportPockets(rad, 0, 0, 0, full, full.capacity());
            assertTrue(exported >= 5, "Expected >=5 diffused pockets, got " + exported);
            double sumAfter = 0.0;
            for (int i = 0; i < exported; i++) {
                sumAfter += full.getDouble(i * 24 + 16);
            }
            assertEquals(seededTotal, sumAfter, 1e-3,
                    "Pure-diffusion radiation must be conserved across step ticks (seeded=" + seededTotal + ", got=" + sumAfter + ")");
        } finally {
            TickRustNative.nativeArenaFree(rad);
        }

        // 2. Distribution weightedShareExactJava: share >= total caps at min(amount, cap) without overflow
        assertEquals(100L, HbmFastCaches.weightedShareExactJava(100L, 150L, 100L, 500L));
        assertEquals(40L, HbmFastCaches.weightedShareExactJava(100L, 150L, 100L, 40L));
        assertEquals(Long.MAX_VALUE, HbmFastCaches.weightedShareExactJava(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE));
        assertEquals(0L, HbmFastCaches.weightedShareExactJava(100L, 0L, 100L, 500L));

        // 3. Bytecode verification of HBM compat fixes
        ClassNode bootstrap = readMainClass("me/thanhtnt2/tickrust/compat/hbm/HbmCompatBootstrap");
        MethodNode onStop = findMethod(bootstrap, "onServerStopping");
        assertTrue(methodCalls(onStop, "me/thanhtnt2/tickrust/compat/hbm/HbmRustRadiationBackend", "uninstallAndFlushAll"),
                "HbmCompatBootstrap.onServerStopping must call uninstallAndFlushAll");
        assertFalse(methodCalls(onStop, "me/thanhtnt2/tickrust/compat/hbm/HbmRustRadiationBackend", "install"),
                "HbmCompatBootstrap.onServerStopping must NOT call install");

        ClassNode radBackend = readMainClass("me/thanhtnt2/tickrust/compat/hbm/HbmRustRadiationBackend");
        assertTrue(hasStringConstant(radBackend, "me.thanhtnt2.universal.compat.radiation.RadiationTakeover"),
                "HbmRustRadiationBackend must probe MUT RadiationTakeover");
        assertTrue(hasClassRef(radBackend, "com/hbm/interfaces/IRadResistantBlock"),
                "HbmRustRadiationBackend must respect IRadResistantBlock");
        assertTrue(hasFieldRef(radBackend, "RADIATION_RESISTANT"),
                "HbmRustRadiationBackend must respect HbmBlockTags.RADIATION_RESISTANT");

        ClassNode vntHook = readMainClass("me/thanhtnt2/tickrust/compat/hbm/HbmRustExplosionVntHook");
        assertTrue(hasCall(vntHook, "dev/golem/core/world/Protection", "gate"),
                "HbmRustExplosionVntHook must call Protection.gate");
        ClassNode mk5Ray = readMainClass("me/thanhtnt2/tickrust/compat/hbm/HbmRustNukeRayHook$RustMk5ExplosionRay");
        assertTrue(hasCall(mk5Ray, "dev/golem/core/world/Protection", "gate"),
                "HbmRustNukeRayHook must call Protection.gate");

        ClassNode teMixin = readMainClass("me/thanhtnt2/tickrust/mixin/compat/hbm/TileEntityLoadedBaseMixin");
        assertTrue(hasFieldRef(teMixin, "tickrust$lastSavedHash"),
                "TileEntityLoadedBaseMixin must track tickrust$lastSavedHash");
        assertTrue(hasCall(teMixin, "dev/golem/core/net/GolemSync", "isWatched"),
                "TileEntityLoadedBaseMixin must check GolemSync.isWatched");
        MethodNode packMethod = findMethod(teMixin, "tickrust$pooledZeroAllocPack");
        int setChangedCalls = countCalls(packMethod, "setChanged");
        assertTrue(setChangedCalls >= 3,
                "TileEntityLoadedBaseMixin must call setChanged() in unwatched, unchanged-watched, and changed-watched branches (found " + setChangedCalls + ")");
    }

    @Test
    void t09PipesExploitsCreateFluidSlimeFallAndSableWorldMotion() throws Exception {
        // 1. Pipes Exploit A: NaN / +Inf / -Inf in dt, gravity, node, or branch -> rejected (null)
        List<NetworkSolver.NodeSpec> validNodes = List.of(
                new NetworkSolver.NodeSpec(1.0, 10.0, 0.0, 20.0, 10.0),
                new NetworkSolver.NodeSpec(1.0, 2.0, 0.0, 20.0, 2.0),
                new NetworkSolver.NodeSpec(1.0, 2.0, 0.0, 20.0, 2.0),
                new NetworkSolver.NodeSpec(1.0, 2.0, 0.0, 20.0, 2.0)
        );
        List<NetworkSolver.BranchSpec> validBranches = List.of(
                new NetworkSolver.BranchSpec(0, 1, 1.0, 0.0, 0, Double.NaN, Double.NaN, 0.5, false, 0.0),
                new NetworkSolver.BranchSpec(1, 2, 1.0, 0.0, 0, Double.NaN, Double.NaN, 0.5, false, 0.0),
                new NetworkSolver.BranchSpec(2, 3, 1.0, 0.0, 0, Double.NaN, Double.NaN, 0.5, false, 0.0),
                new NetworkSolver.BranchSpec(3, 0, 1.0, 0.0, 0, Double.NaN, Double.NaN, 0.5, false, 0.0)
        );
        assertNotNull(PipesSolverBridge.trySolveNetworkRust(validNodes, validBranches, 0.05, 9.81),
                "Baseline valid pipe network must solve in Rust");

        for (double poison : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertNull(PipesSolverBridge.trySolveNetworkRust(validNodes, validBranches, poison, 9.81),
                    "Exploit A: poison dt=" + poison + " must return null");
            assertNull(PipesSolverBridge.trySolveNetworkRust(validNodes, validBranches, 0.05, poison),
                    "Exploit A: poison gravity=" + poison + " must return null");

            List<NetworkSolver.NodeSpec> badNodes = new ArrayList<>(validNodes);
            badNodes.set(1, new NetworkSolver.NodeSpec(1.0, poison, 0.0, 20.0, 2.0));
            assertNull(PipesSolverBridge.trySolveNetworkRust(badNodes, validBranches, 0.05, 9.81),
                    "Exploit A: poison node head=" + poison + " must return null");

            List<NetworkSolver.BranchSpec> badBranches = new ArrayList<>(validBranches);
            badBranches.set(0, new NetworkSolver.BranchSpec(0, 1, poison, 0.0, 0, Double.NaN, Double.NaN, 0.5, false, 0.0));
            assertNull(PipesSolverBridge.trySolveNetworkRust(validNodes, badBranches, 0.05, 9.81),
                    "Exploit A: poison branch conductance=" + poison + " must return null");
        }

        // 2. Pipes Exploit B: dry 100-block hill with dt=0.05 -> crestBlocked=true, flow=0.0 (parity vs real NetworkSolver)
        List<NetworkSolver.NodeSpec> hillNodes = List.of(
                new NetworkSolver.NodeSpec(2.0, 10.0, 0.0, 20.0, 10.0),
                new NetworkSolver.NodeSpec(2.0, 0.0, 0.0, 20.0, 0.0),
                new NetworkSolver.NodeSpec(2.0, 0.0, 0.0, 20.0, 0.0),
                new NetworkSolver.NodeSpec(2.0, 0.0, 0.0, 20.0, 0.0)
        );
        List<NetworkSolver.BranchSpec> hillBranches = List.of(
                // Branch 0 crosses a dry 100-block hill!
                new NetworkSolver.BranchSpec(0, 1, 2.0, 0.0, 0, 100.0, 99.0, 0.5, false, 0.0),
                new NetworkSolver.BranchSpec(1, 2, 2.0, 0.0, 0, Double.NaN, Double.NaN, 0.5, false, 0.0),
                new NetworkSolver.BranchSpec(2, 3, 2.0, 0.0, 0, Double.NaN, Double.NaN, 0.5, false, 0.0),
                new NetworkSolver.BranchSpec(3, 1, 2.0, 0.0, 0, Double.NaN, Double.NaN, 0.5, false, 0.0)
        );
        NetworkSolver.Result vanillaHill = NetworkSolver.solve(hillNodes, hillBranches, 0.05, 9.81);
        NetworkSolver.Result rustHill = PipesSolverBridge.trySolveNetworkRust(hillNodes, hillBranches, 0.05, 9.81);
        assertNotNull(rustHill);
        assertTrue(vanillaHill.crestBlocked()[0], "Ground truth NetworkSolver must crest-block dry 100-block hill");
        assertTrue(rustHill.crestBlocked()[0], "Exploit B: Rust must crest-block dry 100-block hill");
        assertEquals(0.0, rustHill.flows()[0], 1e-12, "Exploit B: flow over dry 100-block hill must be 0.0");
        assertEquals(vanillaHill.heads()[0], rustHill.heads()[0], 1e-9);
        assertEquals(vanillaHill.heads()[1], rustHill.heads()[1], 1e-9);

        // 3. Create: ChuteBlockEntityMixin absent + AirCurrentMixin clears caughtEntities at speed == 0
        assertFalse(Files.exists(MAIN_CLASSES.resolve("me/thanhtnt2/tickrust/mixin/compat/create/ChuteBlockEntityMixin.class")),
                "ChuteBlockEntityMixin must remain deleted");
        ClassNode airCurrent = readMainClass("me/thanhtnt2/tickrust/mixin/compat/create/AirCurrentMixin");
        assertTrue(methodCalls(findMethod(airCurrent, "tickrust$skipEmptyAffectedEntities"), "java/util/List", "clear"),
                "AirCurrentMixin must clear caughtEntities when speed == 0 in tickAffectedEntities");
        assertTrue(methodCalls(findMethod(airCurrent, "tickrust$skipIdleFindEntities"), "java/util/List", "clear"),
                "AirCurrentMixin must clear caughtEntities when speed == 0 in findEntities");

        // 4. Create:Fluid Slime fall guard scans undeflated AABB directly via LevelChunkSection.getFluidState
        ClassNode fluidGuard = readMainClass("me/thanhtnt2/tickrust/compat/flowingfluids/CreateFluidGuard");
        MethodNode scanAabb = findMethod(fluidGuard, "hasAnyFluidInUndeflatedAabb");
        assertTrue(methodCalls(scanAabb, "net/minecraft/world/level/chunk/LevelChunkSection", "getFluidState"),
                "CreateFluidGuard must scan LevelChunkSection.getFluidState across undeflated AABB");
        assertFalse(methodCalls(scanAabb, "net/minecraft/world/phys/AABB", "deflate"),
                "CreateFluidGuard must NOT deflate the entity AABB (preserves Slime fall fluid contact)");

        // 5. Sable worldMotion preservation in SubLevelEntityCollisionMixin
        ClassNode sableMixin = readMainClass("me/thanhtnt2/tickrust/mixin/compat/sable/SubLevelEntityCollisionMixin");
        MethodNode skipColl = findMethod(sableMixin, "tickrust$skipNoPhysicsCollision");
        assertTrue(methodCalls(skipColl, "net/minecraft/world/phys/Vec3", "add"),
                "SubLevelEntityCollisionMixin must preserve motion.add(worldMotion) for non-ServerPlayer entities");
    }

    @Test
    void t10FlowingFluids70FluidsLruEvictionAndNoRandomTicksPolarity() throws Exception {
        long ff = TickRustNative.nativeCompatFFCreateWorld();
        assertTrue(ff > 0L);
        try {
            ByteBuffer vox = ByteBuffer.allocateDirect(4096).order(ByteOrder.LITTLE_ENDIAN);
            ByteBuffer evicted = ByteBuffer.allocateDirect(16).order(ByteOrder.LITTLE_ENDIAN);
            // Simple floor at ly=0 (VOXEL_FULL_SOLID=0x20), fluid at ly=1..15 (VOXEL_AIR=0x10)
            for (int ly = 0; ly < 16; ly++) {
                byte val = (ly == 0) ? (byte) 0x20 : (byte) 0x10;
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        vox.put((ly << 8) | (lz << 4) | lx, val);
                    }
                }
            }
            // Place source fluid at (8, 1, 8) and drop pit at (9, 0, 8)
            vox.put((1 << 8) | (8 << 4) | 8, (byte) (0x40 | 8));
            vox.put((0 << 8) | (8 << 4) | 9, (byte) 0x10);

            // 1. Upload 70 distinct fluids (fluidId = 1..70) into 70 sections without overflow/collision
            for (int fid = 1; fid <= 70; fid++) {
                int rc = TickRustNative.nativeCompatFFUploadSection(ff, fid, 0, 0, fid, fid, vox, evicted);
                assertEquals(0, rc, "Upload for fluidId=" + fid + " should not evict yet");
            }
            for (int fid : new int[]{1, 35, 70}) {
                int ox = (fid << 4) + 8;
                long slope = TickRustNative.nativeCompatFFSolveSlopePacked(ff, ox, 1, 8, fid, 8, 4, 1, 0);
                assertFalse(TickRustNative.isPackedNeedSection(slope),
                        "Slope solve for fluidId=" + fid + " should resolve inside uploaded section");
                int status = TickRustNative.decodePackedStatus(slope);
                assertTrue(status >= 0, "Slope solve for fluidId=" + fid + " must succeed, got " + status);
            }

            // 2. Upload remaining sections up to 2,049 total -> 2,049th triggers LRU eviction of oldest (cx=1,sy=0,cz=0,fid=1)
            for (int i = 71; i <= 2048; i++) {
                int rc = TickRustNative.nativeCompatFFUploadSection(ff, i, 0, 0, (i % 70) + 1, i, vox, evicted);
                assertEquals(0, rc, "Upload #" + i + " should fit in 2048-section LRU cap");
            }
            // Touch fluid 1..70? No, keep oldest untouched (cx=1, sy=0, cz=0, fid=1 was used at tickEpoch=1;
            // note fid=1,35,70 were touched by solveSlopePacked above -> oldest untouched is cx=2, sy=0, cz=0, fid=2!)
            evicted.putInt(0, -999).putInt(4, -999).putInt(8, -999).putInt(12, -999);
            int evictRc = TickRustNative.nativeCompatFFUploadSection(ff, 2049, 0, 0, 7, 2049, vox, evicted);
            assertEquals(1, evictRc, "2,049th section upload must report 1 LRU eviction");
            assertEquals(2, evicted.getInt(0), "Evicted cx must be oldest untouched section (cx=2)");
            assertEquals(0, evicted.getInt(4), "Evicted sy must be 0");
            assertEquals(0, evicted.getInt(8), "Evicted cz must be 0");
            assertEquals(2, evicted.getInt(12), "Evicted fluidId must be 2");
        } finally {
            TickRustNative.nativeArenaFree(ff);
        }

        // 3. ASM check on FFTickFastPath: NoRandomTicks.isTickingAllowedFluids + boolean negation polarity
        ClassNode ffPath = readMainClass("me/thanhtnt2/tickrust/compat/flowingfluids/FFTickFastPath");
        assertTrue(hasStringConstant(ffPath, "com.cdxx_lxix.norandomticks.NoRandomTicks"),
                "FFTickFastPath must probe NoRandomTicks");
        assertTrue(hasStringConstant(ffPath, "isTickingAllowedFluids"),
                "FFTickFastPath must bind isTickingAllowedFluids");
        MethodNode blockedMethod = findMethod(ffPath, "isBlockedByNoRandomTicks");
        boolean foundInvokeExact = false;
        boolean foundInvertBranch = false;
        for (AbstractInsnNode insn = blockedMethod.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode mi && "invokeExact".equals(mi.name)) {
                foundInvokeExact = true;
            } else if (foundInvokeExact && (insn.getOpcode() == Opcodes.IFNE || insn.getOpcode() == Opcodes.IFEQ)) {
                foundInvertBranch = true;
            }
        }
        assertTrue(foundInvokeExact && foundInvertBranch,
                "isBlockedByNoRandomTicks must invoke isTickingAllowedFluids and invert its boolean return");
    }

    @Test
    void t11DivineRpgBurntAdAstraC2meAndDoesPotatoTick() throws Exception {
        // 1. DivineRPG 3 clocks tag
        ClassNode divine = readMainClass("me/thanhtnt2/tickrust/mixin/compat/mobs/DivineRpgTickerMixin");
        assertTrue(hasExactFieldRef(divine, "divinerpg/registries/TagRegistry", "CLOCKS"),
                "DivineRpgTickerMixin must guard TagRegistry.CLOCKS");

        // 2. Burnt Weather2: BOTH HEAD and RETURN injectors on isGloballyRaining
        ClassNode burnt = readMainClass("me/thanhtnt2/tickrust/mixin/compat/mobs/BurntRainCacheMixin");
        boolean hasHead = false;
        boolean hasReturn = false;
        for (MethodNode mn : burnt.methods) {
            if (mn.visibleAnnotations != null) {
                for (AnnotationNode an : mn.visibleAnnotations) {
                    if ("Lorg/spongepowered/asm/mixin/injection/Inject;".equals(an.desc) && an.values != null) {
                        for (int i = 0; i < an.values.size(); i += 2) {
                            if ("at".equals(an.values.get(i)) && an.values.get(i + 1) instanceof List<?> atList) {
                                for (Object o : atList) {
                                    if (o instanceof AnnotationNode atAn && atAn.values != null) {
                                        for (int j = 0; j < atAn.values.size(); j += 2) {
                                            if ("value".equals(atAn.values.get(j))) {
                                                Object v = atAn.values.get(j + 1);
                                                if ("HEAD".equals(v)) {
                                                    hasHead = true;
                                                }
                                                if ("RETURN".equals(v)) {
                                                    hasReturn = true;
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(hasHead && hasReturn,
                "BurntRainCacheMixin must have BOTH HEAD and RETURN injectors to preserve Weather2/SimpleClouds");

        // 3. Ad Astra TTL/unload/cap
        Field ttlField = AdAstraGravityCache.class.getDeclaredField("TTL_NS");
        ttlField.setAccessible(true);
        assertEquals(10_000_000_000L, ttlField.getLong(null), "AdAstraGravityCache TTL must be 10s (200 ticks)");
        ResourceKey<Level> moonKey = ResourceKey.create(Registries.DIMENSION, ResourceLocation.fromNamespaceAndPath("ad_astra", "moon"));
        AdAstraGravityCache.put(moonKey, 0.165f);
        assertEquals(0.165f, AdAstraGravityCache.get(moonKey), 1e-6f);
        // Exceed 256 cap -> triggers clean clear + keeps new entry
        for (int i = 0; i < 260; i++) {
            ResourceKey<Level> k = ResourceKey.create(Registries.DIMENSION,
                    ResourceLocation.fromNamespaceAndPath("testdim", "d" + i));
            AdAstraGravityCache.put(k, 1.0f + i);
        }
        ResourceKey<Level> last = ResourceKey.create(Registries.DIMENSION,
                ResourceLocation.fromNamespaceAndPath("testdim", "d259"));
        assertEquals(260.0f, AdAstraGravityCache.get(last), 1e-6f);
        AdAstraGravityCache.clearAll();
        assertNull(AdAstraGravityCache.get(last));

        // 4. C2ME async invalidation guard in CoreLevelChunkSyncMixin & bridge summary
        assertEquals("absent", C2meCompatBridge.summary());
        ClassNode syncMixin = readMainClass("me/thanhtnt2/tickrust/mixin/core/CoreLevelChunkSyncMixin");
        assertTrue(hasCall(syncMixin, "net/minecraft/server/MinecraftServer", "isSameThread"),
                "CoreLevelChunkSyncMixin must guard off-thread C2ME mutations via isSameThread()");
        assertTrue(hasCall(syncMixin, "me/thanhtnt2/tickrust/core/CoreVoxelGridBridge", "enqueueAsyncSectionInvalidation"),
                "CoreLevelChunkSyncMixin must defer off-thread mutations to enqueueAsyncSectionInvalidation");

        // 5. DoesPotatoTick claim-cache fast-exit & bridge reload safety
        ClassNode dptMixin = readMainClass("me/thanhtnt2/tickrust/mixin/compat/ecosystem/DoesPotatoTickClaimCacheMixin");
        assertTrue(hasFieldRef(dptMixin, "FTB_LOADED") && hasFieldRef(dptMixin, "OPAC_LOADED"),
                "DoesPotatoTickClaimCacheMixin must fast-exit when !FTB_LOADED && !OPAC_LOADED");
        assertTrue(hasCall(dptMixin, "me/thanhtnt2/tickrust/compat/ecosystem/DoesPotatoTickClaimCache", "lookup"));
        assertTrue(hasCall(dptMixin, "me/thanhtnt2/tickrust/compat/ecosystem/DoesPotatoTickClaimCache", "store"));

        ClassNode dptBridge = readMainClass("me/thanhtnt2/tickrust/compat/ecosystem/DoesPotatoTickBridge");
        assertTrue(hasCall(dptBridge, "me/thanhtnt2/tickrust/TickRust", "registerExternalEntityFreezePredicate"),
                "DoesPotatoTickBridge must register external freeze predicate with TickRust");
        assertTrue(hasCall(dptBridge, "me/thanhtnt2/tickrust/config/RuntimeFlags", "enqueueServerCleanup"),
                "DoesPotatoTickBridge must enqueue server cleanup on disable (restore vanilla alwaysTick)");
    }

    @Test
    void t12StartupConfigAdversarialTomlFuzzingAndConcurrency(@TempDir Path tempDir) throws Exception {
        Path toml = tempDir.resolve("tickrust-startup.toml");
        String adversarial = "\uFEFF" // UTF-8 BOM
                + "# Leading comment\n"
                + "[general]\n"
                + "master_enabled = yes # invalid boolean -> must preserve default true\n"
                + "log_level = \"DEBUG\" # trailing comment outside quotes\n"
                + "[core]\n"
                + "core_astar_pathfinding = 'false' # single-quoted false\n"
                + "core_explosion_dda = 1 # invalid -> keep default true\n"
                + "core_potential_simd = tru # invalid -> keep default true\n"
                + "core_bitmask_spawner = true\n"
                + "core_bitmask_spawner = false # duplicate key -> last valid wins\n"
                + "[industrial]\n"
                + "compat_create_and_sable = false # legacy key migrates BOTH create & sable\n"
                + "compat_pipesnphysics_rust = FALSE_ISH # invalid -> keep default true\n"
                + "quoted_hash_ignored = \"foo#bar\" # hash inside quotes must not break parser\n"
                + "garbage_line_without_equals\n"
                + " = missing_key\n";
        Files.writeString(toml, adversarial, StandardCharsets.UTF_8);

        TickRustStartupConfig cfg = TickRustStartupConfig.forPath(toml);
        assertTrue(cfg.isMasterEnabled(), "Invalid boolean 'yes' must preserve default master_enabled=true");
        assertEquals(TickRustLogLevel.DEBUG, cfg.getLogLevel(), "Quoted log_level with trailing comment must parse as DEBUG");
        assertFalse(cfg.getRawModuleMixinEnabled(TickRustModuleId.CORE_ASTAR_PATHFINDING),
                "Single-quoted 'false' must disable core_astar_pathfinding");
        assertTrue(cfg.getRawModuleMixinEnabled(TickRustModuleId.CORE_EXPLOSION_DDA),
                "Invalid boolean '1' must preserve default true");
        assertTrue(cfg.getRawModuleMixinEnabled(TickRustModuleId.CORE_POTENTIAL_SIMD),
                "Invalid boolean 'tru' must preserve default true");
        assertFalse(cfg.getRawModuleMixinEnabled(TickRustModuleId.CORE_BITMASK_SPAWNER),
                "Duplicate key must take last valid boolean (false)");
        assertFalse(cfg.getRawModuleMixinEnabled(TickRustModuleId.COMPAT_CREATE),
                "Legacy compat_create_and_sable=false must disable COMPAT_CREATE");
        assertFalse(cfg.getRawModuleMixinEnabled(TickRustModuleId.COMPAT_SABLE),
                "Legacy compat_create_and_sable=false must disable COMPAT_SABLE");
        assertTrue(cfg.getRawModuleMixinEnabled(TickRustModuleId.COMPAT_PIPESNPHYSICS_RUST),
                "Invalid boolean 'FALSE_ISH' must preserve default true");

        // 4-thread concurrent loadOrCreate() + save() stress test (atomic rename, 0 corrupt files, 0 leftover .tmp)
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> err = new AtomicReference<>();
        Thread[] threads = new Thread[4];
        for (int t = 0; t < 4; t++) {
            final int id = t;
            threads[t] = new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < 60; i++) {
                        cfg.setModuleMixinEnabled(TickRustModuleId.CORE_EXPLOSION_DDA, ((i + id) & 1) == 0);
                        cfg.save();
                        cfg.loadOrCreate();
                    }
                } catch (Throwable ex) {
                    err.compareAndSet(null, ex);
                }
            }, "toml-stress-" + t);
            threads[t].start();
        }
        start.countDown();
        for (Thread th : threads) {
            th.join(15_000);
            assertFalse(th.isAlive());
        }
        assertNull(err.get(), "Concurrent startup TOML save/load failed: " + err.get());

        // Reload fresh instance from saved file & check 0 leftover .tmp files
        TickRustStartupConfig reloaded = TickRustStartupConfig.forPath(toml);
        assertEquals(TickRustLogLevel.DEBUG, reloaded.getLogLevel());
        try (Stream<Path> list = Files.list(tempDir)) {
            List<Path> tmps = list.filter(p -> p.getFileName().toString().endsWith(".tmp")).toList();
            assertTrue(tmps.isEmpty(), "Atomic TOML save must leave 0 .tmp files, found: " + tmps);
        }
    }

    private static ClassNode readMainClass(String internalName) throws IOException {
        Path p = MAIN_CLASSES.resolve(internalName + ".class");
        assertTrue(Files.isRegularFile(p), "Missing compiled class: " + p.toAbsolutePath());
        ClassNode cn = new ClassNode();
        new ClassReader(Files.readAllBytes(p)).accept(cn, 0);
        return cn;
    }

    private static MethodNode findMethod(ClassNode cn, String name) {
        return cn.methods.stream()
                .filter(m -> name.equals(m.name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing method " + cn.name + "." + name));
    }

    private static boolean methodCalls(MethodNode mn, String owner, String name) {
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode mi && owner.equals(mi.owner) && name.equals(mi.name)) {
                return true;
            }
        }
        return false;
    }

    private static int countCalls(MethodNode mn, String name) {
        int c = 0;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode mi && name.equals(mi.name)) {
                c++;
            }
        }
        return c;
    }

    private static boolean hasCall(ClassNode cn, String owner, String name) {
        for (MethodNode mn : cn.methods) {
            if (methodCalls(mn, owner, name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasFieldRef(ClassNode cn, String name) {
        for (MethodNode mn : cn.methods) {
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FieldInsnNode fi && name.equals(fi.name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasExactFieldRef(ClassNode cn, String owner, String name) {
        for (MethodNode mn : cn.methods) {
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FieldInsnNode fi && owner.equals(fi.owner) && name.equals(fi.name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasStringConstant(ClassNode cn, String value) {
        for (MethodNode mn : cn.methods) {
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof LdcInsnNode ldc && value.equals(ldc.cst)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasClassRef(ClassNode cn, String internalName) {
        for (MethodNode mn : cn.methods) {
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof org.objectweb.asm.tree.TypeInsnNode ti && internalName.equals(ti.desc)) {
                    return true;
                }
                if (insn instanceof MethodInsnNode mi && internalName.equals(mi.owner)) {
                    return true;
                }
            }
        }
        return false;
    }
}
