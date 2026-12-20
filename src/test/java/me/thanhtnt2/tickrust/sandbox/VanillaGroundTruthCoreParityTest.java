package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine;
import me.thanhtnt2.tickrust.core.CoreExplosionDdaEngine;
import me.thanhtnt2.tickrust.core.CoreInlineBlockCollider;
import me.thanhtnt2.tickrust.core.CorePoiPrefetchManager;
import me.thanhtnt2.tickrust.core.CorePotentialEngine;
import me.thanhtnt2.tickrust.core.CoreVoxelGridBridge;
import me.thanhtnt2.tickrust.core.GovernorSafetyAllowlist;
import me.thanhtnt2.tickrust.core.TickRustPoiPrefetchAccess;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.monster.Strider;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-06, T-07 & T-14: Vanilla ground-truth gameplay parity for all Core engines
 * (Spatial Push/Merge, Explosion DDA, Potential SoA, BitA*, NaturalSpawner, Governor,
 * Inline Block Collider, POI Prefetch), Dedicated-Server strict URLClassLoader isolation,
 * zero .compat. bytecode references in TickRust, and Jasione 6/6 Enum.values() scan.
 */
final class VanillaGroundTruthCoreParityTest {
    private static final Path MAIN_CLASSES = Path.of("build/classes/java/main");

    private static final int MOB_CAN_FLOAT = 1 << 1;
    private static final int MOB_CAN_SWIM = 1 << 3;
    private static final int MOB_TALL_2 = 1 << 4;
    private static final int REACHED_FLAG = 1 << 30;
    private static final int SPAWN_FLAG_MISSING_SECTION = Integer.MIN_VALUE;

    @BeforeAll
    static void initNative() {
        RuntimeFlags.resetToDefaults();
        System.setProperty("tickrust.native.dir", Path.of("native/target/release").toAbsolutePath().toString());
        NativeStatus st = NativeBridgeLoader.init();
        assertEquals(NativeStatus.ACTIVE, st, "Native Rust engine must be ACTIVE: " + NativeBridgeLoader.failureReason());
    }

    @AfterEach
    void cleanup() {
        CorePotentialEngine.releaseBuffers();
        CoreExplosionDdaEngine.releaseBuffers();
        CorePoiPrefetchManager.clearAll();
        TickRustNative.shutdownAllSafe();
        RuntimeFlags.resetToDefaults();
    }

    @Test
    @SuppressWarnings("unchecked")
    void spatialPushOverridesDoPushForceCrammingItemMergeAndBytecodeGuards() throws Exception {
        // 1. OVERRIDES_DO_PUSH ClassValue must flag Warden & IronGolem, NOT Zombie & Cow
        Field cvField = CoreEntitySpatialEngine.class.getDeclaredField("OVERRIDES_DO_PUSH");
        cvField.setAccessible(true);
        ClassValue<Boolean> overridesDoPush = (ClassValue<Boolean>) cvField.get(null);
        assertTrue(overridesDoPush.get(Warden.class), "Warden overrides doPush and must stay on Vanilla path");
        assertTrue(overridesDoPush.get(IronGolem.class), "IronGolem overrides doPush and must stay on Vanilla path");
        assertFalse(overridesDoPush.get(Zombie.class), "Zombie does not override doPush");
        assertFalse(overridesDoPush.get(Cow.class), "Cow does not override doPush");

        // 2. 1.000x Vanilla push force ground truth: living-living (0.10) vs living-nonliving (0.05)
        double[] minX = {0.0, 0.30};
        double[] minY = {0.0, 0.0};
        double[] minZ = {0.0, 0.15};
        double[] maxX = {0.6, 0.90};
        double[] maxY = {1.8, 1.8};
        double[] maxZ = {0.6, 0.75};
        double[] outDx = new double[2];
        double[] outDz = new double[2];
        int[] outCram = new int[2];

        // Exact independent Vanilla Entity.push math
        double d0 = ((minX[1] + maxX[1]) * 0.5) - ((minX[0] + maxX[0]) * 0.5);
        double d1 = ((minZ[1] + maxZ[1]) * 0.5) - ((minZ[0] + maxZ[0]) * 0.5);
        double d2 = Math.sqrt(Math.max(Math.abs(d0), Math.abs(d1)));
        double nx = (d0 / d2) * Math.min(1.0, 1.0 / d2);
        double nz = (d1 / d2) * Math.min(1.0, 1.0 / d2);

        // Living <-> Living: symmetric tick impulse = 2 * 0.05 = 0.10
        int[] bothLiving = {
                CoreEntitySpatialEngine.FLAG_PUSHABLE | CoreEntitySpatialEngine.FLAG_LIVING,
                CoreEntitySpatialEngine.FLAG_PUSHABLE | CoreEntitySpatialEngine.FLAG_LIVING
        };
        CoreEntitySpatialEngine.solvePushJava(2, minX, minY, minZ, maxX, maxY, maxZ, bothLiving, outDx, outDz, outCram);
        assertEquals(-nx * 0.10, outDx[0], 1e-12, "Living-living X impulse must be 1.000x Vanilla (0.10)");
        assertEquals(-nz * 0.10, outDz[0], 1e-12, "Living-living Z impulse must be 1.000x Vanilla (0.10)");
        assertEquals(nx * 0.10, outDx[1], 1e-12);
        assertEquals(1, outCram[0]);

        // Living <-> Non-living (e.g. Minecart): 1 * 0.05 = 0.05
        int[] livingAndCart = {
                CoreEntitySpatialEngine.FLAG_PUSHABLE | CoreEntitySpatialEngine.FLAG_LIVING,
                CoreEntitySpatialEngine.FLAG_PUSHABLE
        };
        CoreEntitySpatialEngine.solvePushJava(2, minX, minY, minZ, maxX, maxY, maxZ, livingAndCart, outDx, outDz, outCram);
        assertEquals(-nx * 0.05, outDx[0], 1e-12, "Living-nonliving X impulse must be 0.05");
        assertEquals(-nz * 0.05, outDz[0], 1e-12, "Living-nonliving Z impulse must be 0.05");

        // 3. 24-cow cramming boundary (maxEntityCramming=24: 24 cows -> 23 neighbors -> NO damage; 25 cows -> 24 neighbors -> damage)
        int maxCram = 24;
        for (int cows : new int[]{24, 25}) {
            double[] cx0 = new double[cows];
            double[] cy0 = new double[cows];
            double[] cz0 = new double[cows];
            double[] cx1 = new double[cows];
            double[] cy1 = new double[cows];
            double[] cz1 = new double[cows];
            int[] cf = new int[cows];
            for (int i = 0; i < cows; i++) {
                cx0[i] = 0.0;
                cy0[i] = 0.0;
                cz0[i] = 0.0;
                cx1[i] = 0.9;
                cy1[i] = 1.4;
                cz1[i] = 0.9;
                cf[i] = CoreEntitySpatialEngine.FLAG_PUSHABLE | CoreEntitySpatialEngine.FLAG_LIVING;
            }
            double[] cdx = new double[cows];
            double[] cdz = new double[cows];
            int[] cram = new int[cows];
            CoreEntitySpatialEngine.solvePushJava(cows, cx0, cy0, cz0, cx1, cy1, cz1, cf, cdx, cdz, cram);
            assertEquals(cows - 1, cram[0]);
            boolean wouldCram = cram[0] > maxCram - 1;
            assertEquals(cows == 25, wouldCram, "24 cows must not cram; 25 cows must cram");
        }

        // 4. 64x1 -> 1x64 item merge chaining
        int remaining = 64;
        int totalMerged = 0;
        int[] stackCounts = new int[64];
        Arrays.fill(stackCounts, 1);
        for (int round = 0; round < 10 && remaining > 1; round++) {
            double[] ix = new double[remaining];
            double[] iy = new double[remaining];
            double[] iz = new double[remaining];
            long[] keys = new long[remaining];
            Arrays.fill(keys, 42L);
            int[] pairs = new int[remaining];
            int pairCount = CoreEntitySpatialEngine.solveMergeJava(remaining, ix, iy, iz, keys, 0.5, 0.0, pairs);
            assertTrue(pairCount > 0, "Colocated items must pair");
            boolean[] dead = new boolean[remaining];
            for (int p = 0; p < pairCount; p++) {
                int dst = pairs[p * 2];
                int src = pairs[p * 2 + 1];
                assertFalse(dead[dst] || dead[src]);
                stackCounts[dst] += stackCounts[src];
                dead[src] = true;
                totalMerged++;
            }
            int nextN = 0;
            for (int i = 0; i < remaining; i++) {
                if (!dead[i]) {
                    stackCounts[nextN++] = stackCounts[i];
                }
            }
            remaining = nextN;
        }
        assertEquals(1, remaining, "64 colocated items must coalesce to 1 stack");
        assertEquals(64, stackCounts[0], "Single coalesced stack must conserve all 64 items");
        assertEquals(63, totalMerged);

        // 5. Bytecode verification for Team.CollisionRule, Vehicle/Passenger, & sparse-neighbor border skip
        ClassNode spatialNode = readMainClass("me/thanhtnt2/tickrust/core/CoreEntitySpatialEngine");
        assertTrue(hasMethodCall(spatialNode, "getTeam"), "CoreEntitySpatialEngine must guard Team.CollisionRule via getTeam");
        assertTrue(hasMethodCall(spatialNode, "isVehicle"), "CoreEntitySpatialEngine must guard vehicles");
        assertTrue(hasMethodCall(spatialNode, "isPassenger"), "CoreEntitySpatialEngine must guard passengers");
        ClassNode snapNode = readMainClass("me/thanhtnt2/tickrust/core/CoreEntitySpatialEngine$LevelSpatialSnapshot");
        assertTrue(hasFieldNamed(snapNode, "visitedSectionKeys"),
                "LevelSpatialSnapshot must track visitedSectionKeys for Pass-1 sparse-neighbor border safety");
    }

    @Test
    void explosionDdaNegativeResistanceNanAirUnloadedChunkAndBytecodeGuards() throws Exception {
        int sx = 17, sy = 17, sz = 17;
        int total = sx * sy * sz;
        int strideY = sx * sz;
        int resOff = 48 + CoreExplosionDdaEngine.RAY_COUNT * 4;
        int inBytes = resOff + total * 4;
        int outBytes = total * 4;

        float[] rays = new float[CoreExplosionDdaEngine.RAY_COUNT];
        Random rng = new Random(0xE4910L);
        for (int i = 0; i < rays.length; i++) {
            rays[i] = 4.0f * (0.7f + rng.nextFloat() * 0.6f);
        }

        float[] atten = new float[total];
        Arrays.fill(atten, Float.NaN); // Air sentinel
        // Put stone shell at radius 2..3, one negative-resistance block at (9,8,8), one unloaded (+Inf) wall at x=10
        int negIdx = 9 + sx * 8 + strideY * 8;
        int infIdx = 10 + sx * 8 + strideY * 8;
        int airIdx = 8 + sx * 8 + strideY * 8; // origin air
        for (int ly = 6; ly <= 10; ly++) {
            for (int lz = 6; lz <= 10; lz++) {
                for (int lx = 6; lx <= 10; lx++) {
                    if (lx == 8 && ly == 8 && lz == 8) {
                        continue;
                    }
                    atten[lx + sx * lz + strideY * ly] = (6.0f + 0.3f) * 0.3f;
                }
            }
        }
        atten[negIdx] = -0.5f; // negative-resistance finite block -> MUST be blown (not skipped as air!)
        atten[infIdx] = Float.POSITIVE_INFINITY; // unloaded chunk sentinel -> MUST block & NOT be blown
        atten[airIdx] = Float.NaN; // air -> MUST NOT be blown

        int[] javaOut = new int[total];
        int javaCount = CoreExplosionDdaEngine.marchRaysJava(
                8.5, 8.5, 8.5, 0, 0, 0, sx, sy, sz, rays, atten, javaOut);

        ByteBuffer in = ByteBuffer.allocateDirect(inBytes).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer out = ByteBuffer.allocateDirect(outBytes).order(ByteOrder.LITTLE_ENDIAN);
        in.putDouble(0, 8.5).putDouble(8, 8.5).putDouble(16, 8.5);
        in.putInt(24, 0).putInt(28, 0).putInt(32, 0);
        in.putInt(36, sx).putInt(40, sy).putInt(44, sz);
        for (int i = 0; i < rays.length; i++) {
            in.putFloat(48 + i * 4, rays[i]);
        }
        for (int i = 0; i < total; i++) {
            in.putFloat(resOff + i * 4, atten[i]);
        }

        int rustCount = TickRustNative.nativeCoreExplosionDda(in, inBytes, out, outBytes);
        assertEquals(javaCount, rustCount, "Rust AVX2 explosion DDA count must match Vanilla Java exact");

        Set<Integer> blown = new HashSet<>();
        for (int i = 0; i < rustCount; i++) {
            int p = out.getInt(i * 4);
            assertEquals(javaOut[i], p, "Mismatch at blown index " + i);
            blown.add(p);
        }
        int packedNeg = 9 | (8 << 8) | (8 << 16);
        int packedInf = 10 | (8 << 8) | (8 << 16);
        int packedAir = 8 | (8 << 8) | (8 << 16);
        assertTrue(blown.contains(packedNeg), "Negative-resistance finite block must be blown");
        assertFalse(blown.contains(packedInf), "+Inf unloaded chunk sentinel must NOT be blown");
        assertFalse(blown.contains(packedAir), "NaN air sentinel must NOT be blown");

        // Verify R=16.0f max dimension (sx=sy=sz=61 <= MAX_DIM=64) runs cleanly
        int bDim = 61;
        int bTotal = bDim * bDim * bDim;
        int bInBytes = resOff + bTotal * 4;
        ByteBuffer bIn = ByteBuffer.allocateDirect(bInBytes).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer bOut = ByteBuffer.allocateDirect(bTotal * 4).order(ByteOrder.LITTLE_ENDIAN);
        bIn.putDouble(0, 30.5).putDouble(8, 30.5).putDouble(16, 30.5);
        bIn.putInt(24, 0).putInt(28, 0).putInt(32, 0);
        bIn.putInt(36, bDim).putInt(40, bDim).putInt(44, bDim);
        for (int i = 0; i < CoreExplosionDdaEngine.RAY_COUNT; i++) {
            bIn.putFloat(48 + i * 4, 16.0f);
        }
        for (int i = 0; i < bTotal; i++) {
            bIn.putFloat(resOff + i * 4, 0.5f);
        }
        int bigHits = TickRustNative.nativeCoreExplosionDda(bIn, bInBytes, bOut, bTotal * 4);
        assertTrue(bigHits > 1000, "R=16.0f explosion on 61^3 grid must succeed, got " + bigHits);

        // Bytecode checks on CoreExplosionDdaEngine & ExplosionDdaMixin
        ClassNode expNode = readMainClass("me/thanhtnt2/tickrust/core/CoreExplosionDdaEngine");
        assertTrue(hasTypeRef(expNode, "net/minecraft/world/level/EntityBasedExplosionDamageCalculator"),
                "CoreExplosionDdaEngine must whitelist EntityBasedExplosionDamageCalculator");
        assertTrue(hasMethodCall(expNode, "shouldBlockExplode"),
                "CoreExplosionDdaEngine must call calculator.shouldBlockExplode");
        assertTrue(hasMethodCall(expNode, "getChunkNow"),
                "CoreExplosionDdaEngine must use getChunkNow (0 force-loads)");
        assertFalse(hasExactMethodCall(expNode, "net/minecraft/world/level/chunk/ChunkSource", "getChunk"),
                "CoreExplosionDdaEngine must NEVER force-load chunks via getChunk");
        ClassNode expMixin = readMainClass("me/thanhtnt2/tickrust/mixin/core/ExplosionDdaMixin");
        assertTrue(hasMethodCall(expMixin, "getExplosionKnockback"),
                "ExplosionDdaMixin must invoke NeoForge EventHooks.getExplosionKnockback");
    }

    @Test
    void potentialZeroDistanceSingularityAndSimdParity() {
        // Zero-distance singularity: distSq == 0 -> +Inf (charge >= 0) / -Inf (charge < 0)
        int n = 64;
        double[] xs = new double[n];
        double[] ys = new double[n];
        double[] zs = new double[n];
        double[] cs = new double[n];
        for (int i = 0; i < n; i++) {
            xs[i] = i + 10.0;
            ys[i] = 1.0;
            zs[i] = 1.0;
            cs[i] = 1.0;
        }
        // Positive charge at exact query position
        xs[17] = 5.0;
        ys[17] = 6.0;
        zs[17] = 7.0;
        cs[17] = 3.5;
        assertEquals(Double.POSITIVE_INFINITY,
                CorePotentialEngine.evaluateJavaSoa(n, xs, ys, zs, cs, 5.0, 6.0, 7.0, 2.0));
        assertEquals(Double.POSITIVE_INFINITY,
                CorePotentialEngine.evaluateSoa(new Object(), n, xs, ys, zs, cs, 5.0, 6.0, 7.0, 2.0));

        // Negative charge at exact query position
        cs[17] = -3.5;
        assertEquals(Double.NEGATIVE_INFINITY,
                CorePotentialEngine.evaluateJavaSoa(n, xs, ys, zs, cs, 5.0, 6.0, 7.0, 2.0));
        assertEquals(Double.NEGATIVE_INFINITY,
                CorePotentialEngine.evaluateSoa(new Object(), n, xs, ys, zs, cs, 5.0, 6.0, 7.0, 2.0));
        // Negative charge * negative queryCharge => +Infinity
        assertEquals(Double.POSITIVE_INFINITY,
                CorePotentialEngine.evaluateSoa(new Object(), n, xs, ys, zs, cs, 5.0, 6.0, 7.0, -2.0));

        // Full SIMD parity sweep across scalar/AVX2 tail boundaries
        Random rng = new Random(0x707E01L);
        for (int count : new int[]{1, 31, 32, 33, 64, 256, 1024, 5000}) {
            double[] px = new double[count];
            double[] py = new double[count];
            double[] pz = new double[count];
            double[] pc = new double[count];
            for (int i = 0; i < count; i++) {
                px[i] = (rng.nextDouble() - 0.5) * 40.0;
                py[i] = (rng.nextDouble() - 0.5) * 40.0;
                pz[i] = (rng.nextDouble() - 0.5) * 40.0;
                pc[i] = (rng.nextDouble() - 0.5) * 6.0;
            }
            double javaRes = CorePotentialEngine.evaluateJavaSoa(count, px, py, pz, pc, 1.5, -2.5, 3.5, 1.25);
            double simdRes = CorePotentialEngine.evaluateSoa(new Object(), count, px, py, pz, pc, 1.5, -2.5, 3.5, 1.25);
            assertEquals(javaRes, simdRes, 1e-9, "Potential mismatch at count=" + count);
        }
    }

    @Test
    void bitAStarRange64Dy32SunkenLavaWaterAirMaxFallAndTrappedBox() {
        long w = TickRustNative.nativeCoreBitVoxelCreateWorld();
        assertTrue(w > 0L);
        ByteBuffer tBuf = ByteBuffer.allocateDirect(64).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer out = ByteBuffer.allocateDirect(1024 * 16).order(ByteOrder.LITTLE_ENDIAN);

        // 1. R=64 across 5 chunks (cx = 0..4, sy = 0 & 1)
        for (int cx = 0; cx <= 4; cx++) {
            long[] solidFloor = new long[64];
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    setBit(solidFloor, lx, 15, lz);
                }
            }
            uploadSection(w, cx, 0, 0, solidFloor, null, null, null);
            uploadSection(w, cx, 1, 0, new long[64], null, null, null);
        }
        tBuf.putInt(0, 64).putInt(4, 16).putInt(8, 8);
        long res64 = TickRustNative.nativeCoreBitAStarSolve(
                w, 2, 16, 8, tBuf, 1, 4096, 64, 0, 3, MOB_TALL_2, out, out.capacity());
        assertFalse(TickRustNative.isPackedNeedSection(res64), "Should not request missing section for R=64 corridor");
        int st64 = TickRustNative.decodePackedStatus(res64);
        assertTrue(st64 > 0 && (st64 & REACHED_FLAG) != 0, "R=64 path across 5 chunks must reach target, st=" + st64);
        int len64 = st64 & 0xFFFF;
        assertEquals(64, out.getInt((len64 - 1) * 16));
        assertEquals(16, out.getInt((len64 - 1) * 16 + 4));
        assertEquals(8, out.getInt((len64 - 1) * 16 + 8));

        // 2. Sunken lava pit at (5, 15, 8) (floor level by-1): mob walking at y=16 MUST detour around (5,16,8)!
        {
            long[] s0 = new long[64];
            long[] fluid0 = new long[64];
            byte[] haz0 = new byte[2048];
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    if (lx == 5 && lz == 8) {
                        setBit(fluid0, lx, 15, lz);
                        setHazard(haz0, lx, 15, lz, CoreVoxelGridBridge.HAZARD_LAVA);
                    } else {
                        setBit(s0, lx, 15, lz);
                    }
                }
            }
            uploadSection(w, 0, 0, 0, s0, null, fluid0, haz0);
            tBuf.putInt(0, 10).putInt(4, 16).putInt(8, 8);
            long resLava = TickRustNative.nativeCoreBitAStarSolve(
                    w, 2, 16, 8, tBuf, 1, 1024, 16, 0, 3, MOB_TALL_2, out, out.capacity());
            assertFalse(TickRustNative.isPackedNeedSection(resLava));
            int stLava = TickRustNative.decodePackedStatus(resLava);
            assertTrue(stLava > 0 && (stLava & REACHED_FLAG) != 0, "Mob must detour around sunken lava pit");
            int cnt = stLava & 0xFFFF;
            for (int i = 0; i < cnt; i++) {
                int x = out.getInt(i * 16);
                int y = out.getInt(i * 16 + 4);
                int z = out.getInt(i * 16 + 8);
                assertFalse(x == 5 && y == 16 && z == 8,
                        "Mob MUST NOT walk directly over sunken lava at (5,15,8)!");
            }
        }

        // 3. Water-air (airOverWater == 0) & swimming (NODE_TYPE_WATER == 1)
        {
            long wWater = TickRustNative.nativeCoreBitVoxelCreateWorld();
            try {
                long[] s0 = new long[64];
                long[] s1 = new long[64];
                long[] f0 = new long[64];
                byte[] h0 = new byte[2048];
                // Floor at y=14; water canal at y=15 for x=4..8; dry floor at y=15 for x<=3 and x>=9
                // Solid perimeter walls at y=15..18 so the mob must swim across the water canal
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        setBit(s0, lx, 14, lz);
                        boolean wall = lx == 0 || lx == 15 || lz <= 6 || lz >= 10;
                        if (wall) {
                            setBit(s0, lx, 15, lz);
                            setBit(s1, lx, 0, lz);
                            setBit(s1, lx, 1, lz);
                            setBit(s1, lx, 2, lz);
                        } else if (lx >= 4 && lx <= 8) {
                            setBit(f0, lx, 15, lz);
                            setHazard(h0, lx, 15, lz, CoreVoxelGridBridge.HAZARD_WATER);
                        } else {
                            setBit(s0, lx, 15, lz);
                        }
                    }
                }
                uploadSection(wWater, 0, 0, 0, s0, null, f0, h0);
                uploadSection(wWater, 0, 1, 0, s1, null, null, null);
                uploadEmptyRing(wWater, -1, 1, -1, 2, -1, 1, 0, 0, 0, 0, 1, 0);

                tBuf.putInt(0, 12).putInt(4, 16).putInt(8, 8);
                long resWater = TickRustNative.nativeCoreBitAStarSolve(
                        wWater, 1, 16, 8, tBuf, 1, 2048, 24, 0, 3,
                        MOB_CAN_FLOAT | MOB_CAN_SWIM | MOB_TALL_2, out, out.capacity());
                assertFalse(TickRustNative.isPackedNeedSection(resWater));
                int stW = TickRustNative.decodePackedStatus(resWater);
                assertTrue(stW > 0 && (stW & REACHED_FLAG) != 0, "Floating mob must cross water pool, st=" + stW);
                int cntW = stW & 0xFFFF;
                int waterNodes = 0;
                int airOverWater = 0;
                for (int i = 0; i < cntW; i++) {
                    int x = out.getInt(i * 16);
                    int y = out.getInt(i * 16 + 4);
                    int nodeType = out.getInt(i * 16 + 12);
                    if (x >= 4 && x <= 8) {
                        if (y == 16) {
                            airOverWater++;
                        }
                        if (y == 15 && nodeType == 1) {
                            waterNodes++;
                        }
                    }
                }
                assertEquals(0, airOverWater, "Mob must NOT walk on thin air (y=16) over water (y=15)");
                assertTrue(waterNodes > 0, "Mob swimming in water basin must emit NODE_TYPE_WATER (1)");
            } finally {
                TickRustNative.nativeArenaFree(wWater);
            }
        }

        // 4. dy=32 staircase across sy=0, 1, 2 (from y=1 to y=33)
        {
            long wStair = TickRustNative.nativeCoreBitVoxelCreateWorld();
            try {
                long[][] secs = new long[3][64]; // sy = 0, 1, 2
                // Build a clean 1-step-per-X ascending staircase from (1,0,8) up to (33,32,8) across cx=0..2
                long[][][] grid = new long[3][3][64]; // [cx][sy][64]
                for (int step = 0; step <= 33; step++) {
                    int wx = 1 + step;
                    int wy = step; // solid block at wy -> walkable at wy+1
                    int cx = wx >> 4;
                    int sy = wy >> 4;
                    setBit(grid[cx][sy], wx & 15, wy & 15, 8);
                }
                for (int cx = -1; cx <= 3; cx++) {
                    for (int cz = -1; cz <= 1; cz++) {
                        for (int sy = -1; sy <= 3; sy++) {
                            if (cz == 0 && cx >= 0 && cx < 3 && sy >= 0 && sy < 3) {
                                uploadSection(wStair, cx, sy, 0, grid[cx][sy], null, null, null);
                            } else {
                                uploadSection(wStair, cx, sy, cz, new long[64], null, null, null);
                            }
                        }
                    }
                }
                tBuf.putInt(0, 33).putInt(4, 33).putInt(8, 8);
                long resDy = TickRustNative.nativeCoreBitAStarSolve(
                        wStair, 1, 1, 8, tBuf, 1, 4096, 48, 0, 3, MOB_TALL_2, out, out.capacity());
                assertFalse(TickRustNative.isPackedNeedSection(resDy));
                int stDy = TickRustNative.decodePackedStatus(resDy);
                assertTrue(stDy > 0 && (stDy & REACHED_FLAG) != 0, "dy=32 staircase must succeed, st=" + stDy);
                int cnt = stDy & 0xFFFF;
                assertEquals(33, out.getInt((cnt - 1) * 16 + 4), "Final Y must reach 33 (dy=32)");
            } finally {
                TickRustNative.nativeArenaFree(wStair);
            }
        }

        // 5. maxFallDistance = 1 vs 3 over a 2-block drop cliff
        {
            long wCliff = TickRustNative.nativeCoreBitVoxelCreateWorld();
            try {
                long[] s = new long[64];
                // Ledge at y=6 for x=1..4; 2-block drop to y=4 for x=5..10; walled at z=7 & z=9 so only cliff drop exists
                for (int lx = 1; lx <= 10; lx++) {
                    for (int ly = 4; ly <= 9; ly++) {
                        setBit(s, lx, ly, 7);
                        setBit(s, lx, ly, 9);
                    }
                }
                for (int lx = 1; lx <= 4; lx++) {
                    setBit(s, lx, 6, 8);
                }
                for (int lx = 5; lx <= 10; lx++) {
                    setBit(s, lx, 4, 8);
                }
                uploadSection(wCliff, 0, 0, 0, s, null, null, null);
                uploadEmptyRing(wCliff, -1, 1, -1, 1, -1, 1, 0, 0, 0, 0, 0, 0);
                tBuf.putInt(0, 9).putInt(4, 5).putInt(8, 8);

                // maxFallDist = 1 -> cannot drop 2 blocks!
                long failDrop = TickRustNative.nativeCoreBitAStarSolve(
                        wCliff, 2, 7, 8, tBuf, 1, 512, 16, 0, 1, MOB_TALL_2, out, out.capacity());
                assertFalse(TickRustNative.isPackedNeedSection(failDrop));
                int stFail = TickRustNative.decodePackedStatus(failDrop);
                assertTrue(stFail < 0 || (stFail & REACHED_FLAG) == 0,
                        "2-block cliff drop must NOT be reached when maxFallDistance=1, st=" + stFail);

                // maxFallDist = 3 -> reaches target down the 2-block cliff!
                long okDrop = TickRustNative.nativeCoreBitAStarSolve(
                        wCliff, 2, 7, 8, tBuf, 1, 512, 16, 0, 3, MOB_TALL_2, out, out.capacity());
                assertFalse(TickRustNative.isPackedNeedSection(okDrop));
                int stOk = TickRustNative.decodePackedStatus(okDrop);
                assertTrue(stOk > 0 && (stOk & REACHED_FLAG) != 0,
                        "2-block cliff drop must succeed when maxFallDistance=3, st=" + stOk);
            } finally {
                TickRustNative.nativeArenaFree(wCliff);
            }
        }

        // 6. Trapped-in-box (3x3x3 enclosed stone box) -> returns -1 cleanly
        {
            long wBox = TickRustNative.nativeCoreBitVoxelCreateWorld();
            try {
                long[] s = new long[64];
                for (int lx = 6; lx <= 10; lx++) {
                    for (int ly = 6; ly <= 10; ly++) {
                        for (int lz = 6; lz <= 10; lz++) {
                            boolean interior = (lx == 8 && lz == 8 && (ly == 8 || ly == 9));
                            if (!interior) {
                                setBit(s, lx, ly, lz);
                            }
                        }
                    }
                }
                uploadSection(wBox, 0, 0, 0, s, null, null, null);
                uploadSection(wBox, 1, 0, 0, new long[64], null, null, null);
                tBuf.putInt(0, 14).putInt(4, 8).putInt(8, 8);
                long trapped = TickRustNative.nativeCoreBitAStarSolve(
                        wBox, 8, 8, 8, tBuf, 1, 128, 16, 0, 3, MOB_TALL_2, out, out.capacity());
                assertFalse(TickRustNative.isPackedNeedSection(trapped));
                assertEquals(-1, TickRustNative.decodePackedStatus(trapped),
                        "Trapped mob in sealed stone box must return -1 (unreachable)");
            } finally {
                TickRustNative.nativeArenaFree(wBox);
            }
        }

        TickRustNative.nativeArenaFree(w);
    }

    @Test
    void naturalSpawnBatchYBoundaryMissingNeighborPlayerExclusionAndSpectatorBytecode() throws Exception {
        long w = TickRustNative.nativeCoreBitVoxelCreateWorld();
        assertTrue(w > 0L);
        try {
            // Floor at ly=15 in sy=0 -> spawns at wy=16 (ly=0 of sy=1)!
            long[] floorSy0 = new long[64];
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    setBit(floorSy0, lx, 15, lz);
                }
            }
            uploadSection(w, 0, 0, 0, floorSy0, null, null, null);
            uploadSection(w, 0, 1, 0, new long[64], null, null, null);
            uploadSection(w, 0, 2, 0, new long[64], null, null, null);

            ByteBuffer secBuf = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
            secBuf.putInt(0, 0).putInt(4, 1).putInt(8, 0);
            ByteBuffer outBuf = ByteBuffer.allocateDirect(64 * 16).order(ByteOrder.LITTLE_ENDIAN);

            int c0 = TickRustNative.nativeCoreNaturalSpawnBatch(w, secBuf, 1, null, 0, 16, outBuf, 64);
            assertTrue(c0 > 0, "Y-boundary floor at sy=0 ly=15 must yield spawn candidates at wy=16");
            for (int i = 0; i < c0; i++) {
                int wy = outBuf.getInt(i * 16 + 4);
                int flags = outBuf.getInt(i * 16 + 12);
                assertEquals(16, wy, "Expected spawn candidate on Y-boundary wy=16");
                assertNotEquals(SPAWN_FLAG_MISSING_SECTION, flags);
            }

            // Player at (8.5, 16.0, 8.5): entire 16x16 section is within 24 blocks -> 0 candidates!
            ByteBuffer pBuf = ByteBuffer.allocateDirect(48).order(ByteOrder.LITTLE_ENDIAN);
            pBuf.putDouble(0, 8.5).putDouble(8, 16.0).putDouble(16, 8.5);
            int cNear = TickRustNative.nativeCoreNaturalSpawnBatch(w, secBuf, 1, pBuf, 1, 16, outBuf, 64);
            assertEquals(0, cNear, "All blocks in [0..15]x[0..15] are within 24b of (8.5,16,8.5) -> 0 spawns");

            // Player at (-16.0, 16.0, 8.5): blocks with x < 8 excluded, blocks with x >= 8 allowed
            pBuf.putDouble(0, -16.0).putDouble(8, 16.0).putDouble(16, 8.5);
            int cEdge = TickRustNative.nativeCoreNaturalSpawnBatch(w, secBuf, 1, pBuf, 1, 32, outBuf, 64);
            assertTrue(cEdge > 0, "Far half of section beyond 24b player sphere must emit spawns");
            for (int i = 0; i < cEdge; i++) {
                double sx = outBuf.getInt(i * 16) + 0.5;
                double sy = outBuf.getInt(i * 16 + 4);
                double sz = outBuf.getInt(i * 16 + 8) + 0.5;
                double dSq = (sx + 16.0) * (sx + 16.0) + (sy - 16.0) * (sy - 16.0) + (sz - 8.5) * (sz - 8.5);
                assertTrue(dSq >= 24.0 * 24.0 - 1e-6, "Candidate violated 24b exclusion sphere: dSq=" + dSq);
            }

            // Evict sy=0 neighbor -> querying sy=1 must emit conservative SPAWN_FLAG_MISSING_SECTION!
            assertEquals(1, TickRustNative.nativeCoreBitVoxelEvictSection(w, 0, 0, 0));
            int cMiss = TickRustNative.nativeCoreNaturalSpawnBatch(w, secBuf, 1, null, 0, 16, outBuf, 64);
            assertTrue(cMiss >= 1, "Missing lower neighbor section must emit conservative fallback record");
            assertEquals(SPAWN_FLAG_MISSING_SECTION, outBuf.getInt(12),
                    "Missing neighbor must set SPAWN_FLAG_MISSING_SECTION (i32::MIN)");
        } finally {
            TickRustNative.nativeArenaFree(w);
        }

        // Bytecode check: CoreNaturalSpawnEngine filters Spectator players via ServerPlayer.isSpectator()
        ClassNode spawnNode = readMainClass("me/thanhtnt2/tickrust/core/CoreNaturalSpawnEngine");
        assertTrue(hasMethodCall(spawnNode, "isSpectator"),
                "CoreNaturalSpawnEngine must filter out Spectator players");
    }

    @Test
    @SuppressWarnings("unchecked")
    void voxelHazardClassificationStriderGuardTypedBucketAndSpawnerPreCheck() throws Exception {
        // 1. CoreVoxelGridBridge.classifyStateSlow bytecode order & bitmask constants (#186/#188):
        //    BaseFireBlock, LiquidBlock, CampfireBlock, and Magma/Cactus/SweetBerryBush/WitherRose
        //    MUST be classified BEFORE getBlockPathType() and hasDynamicShape() so FIRE=0x38, SOUL_FIRE=0x30,
        //    LAVA=0x2C, WATER=0x14 (no BIT_COMPLEX) and Campfire/Magma retain their hazard nibbles.
        ClassNode voxelNode = readMainClass("me/thanhtnt2/tickrust/core/CoreVoxelGridBridge");
        MethodNode classifyMethod = voxelNode.methods.stream()
                .filter(m -> "classifyStateSlow".equals(m.name))
                .findFirst()
                .orElseThrow();

        int fireIdx = -1;
        int liquidIdx = -1;
        int campfireIdx = -1;
        int magmaIdx = -1;
        int customPathIdx = -1;
        int dynamicShapeIdx = -1;
        boolean sawFireHazardConst = false;   // HAZARD_FIRE << 4 = 0x30 (48)
        boolean sawLavaHazardConst = false;   // HAZARD_LAVA << 4 = 0x20 (32)
        boolean sawWaterHazardConst = false;  // HAZARD_WATER << 4 = 0x10 (16)
        boolean sawCampfireConst = false;     // BIT_COMPLEX | (HAZARD_FIRE << 4) = 0x32 (50)
        boolean sawDangerOtherConst = false;  // BIT_COMPLEX | (HAZARD_DANGER_OTHER << 4) = 0x42 (66)
        int pos = 0;
        for (AbstractInsnNode insn = classifyMethod.instructions.getFirst(); insn != null; insn = insn.getNext(), pos++) {
            if (insn instanceof TypeInsnNode ti && ti.getOpcode() == Opcodes.INSTANCEOF) {
                if ("net/minecraft/world/level/block/BaseFireBlock".equals(ti.desc) && fireIdx < 0) {
                    fireIdx = pos;
                } else if ("net/minecraft/world/level/block/LiquidBlock".equals(ti.desc) && liquidIdx < 0) {
                    liquidIdx = pos;
                } else if ("net/minecraft/world/level/block/CampfireBlock".equals(ti.desc) && campfireIdx < 0) {
                    campfireIdx = pos;
                } else if ("net/minecraft/world/level/block/MagmaBlock".equals(ti.desc) && magmaIdx < 0) {
                    magmaIdx = pos;
                }
            } else if (insn instanceof MethodInsnNode mi) {
                if ("getBlockPathType".equals(mi.name) && customPathIdx < 0) {
                    customPathIdx = pos;
                } else if ("hasDynamicShape".equals(mi.name) && dynamicShapeIdx < 0) {
                    dynamicShapeIdx = pos;
                }
            } else if (insn instanceof org.objectweb.asm.tree.IntInsnNode ii && ii.getOpcode() == Opcodes.BIPUSH) {
                if (ii.operand == (CoreVoxelGridBridge.HAZARD_FIRE << 4)) {
                    sawFireHazardConst = true;
                } else if (ii.operand == (CoreVoxelGridBridge.HAZARD_LAVA << 4)) {
                    sawLavaHazardConst = true;
                } else if (ii.operand == (CoreVoxelGridBridge.HAZARD_WATER << 4)) {
                    sawWaterHazardConst = true;
                } else if (ii.operand == (CoreVoxelGridBridge.BIT_COMPLEX | (CoreVoxelGridBridge.HAZARD_FIRE << 4))) {
                    sawCampfireConst = true;
                } else if (ii.operand == (CoreVoxelGridBridge.BIT_COMPLEX | (CoreVoxelGridBridge.HAZARD_DANGER_OTHER << 4))) {
                    sawDangerOtherConst = true;
                }
            }
        }
        assertTrue(fireIdx >= 0 && liquidIdx >= 0 && campfireIdx >= 0 && magmaIdx >= 0,
                "classifyStateSlow must classify BaseFireBlock, LiquidBlock, CampfireBlock, and MagmaBlock");
        assertTrue(customPathIdx > 0 && dynamicShapeIdx > 0,
                "classifyStateSlow must retain getBlockPathType & hasDynamicShape checks");
        int earliestComplexGate = Math.min(customPathIdx, dynamicShapeIdx);
        assertTrue(fireIdx < earliestComplexGate, "BaseFireBlock must run BEFORE getBlockPathType/hasDynamicShape");
        assertTrue(liquidIdx < earliestComplexGate, "LiquidBlock (WATER/LAVA) must run BEFORE getBlockPathType/hasDynamicShape");
        assertTrue(campfireIdx < earliestComplexGate, "CampfireBlock must run BEFORE getBlockPathType/hasDynamicShape");
        assertTrue(magmaIdx < earliestComplexGate, "MagmaBlock must run BEFORE getBlockPathType/hasDynamicShape");
        assertTrue(sawFireHazardConst && sawLavaHazardConst && sawWaterHazardConst && sawCampfireConst && sawDangerOtherConst,
                "classifyStateSlow must emit exact hazard nibble constants (0x30/0x20/0x10/0x32/0x42)");

        // MAX_JAVA_BIT_SECTIONS must match Rust bit_voxel.rs MAX_SECTIONS = 4096
        Field maxSecField = CoreVoxelGridBridge.class.getDeclaredField("MAX_JAVA_BIT_SECTIONS");
        maxSecField.setAccessible(true);
        assertEquals(4096, maxSecField.getInt(null), "MAX_JAVA_BIT_SECTIONS must be 4096");

        // 2. Strider OVERRIDES_CAN_STAND_ON_FLUID guard in CoreInlineBlockCollider
        Field fluidStandField = CoreInlineBlockCollider.class.getDeclaredField("OVERRIDES_CAN_STAND_ON_FLUID");
        fluidStandField.setAccessible(true);
        ClassValue<Boolean> overridesFluidStand = (ClassValue<Boolean>) fluidStandField.get(null);
        assertTrue(overridesFluidStand.get(Strider.class), "Strider overrides canStandOnFluid and must fall back to Vanilla");
        assertFalse(overridesFluidStand.get(Zombie.class), "Zombie does not override canStandOnFluid");
        assertFalse(overridesFluidStand.get(Cow.class), "Cow does not override canStandOnFluid");

        // 3. Lithium stand-down O(1) typed bucket scan (ITEM_TYPE_TEST & XP_TYPE_TEST) in CoreEntitySpatialEngine
        Field itemTestField = CoreEntitySpatialEngine.class.getDeclaredField("ITEM_TYPE_TEST");
        itemTestField.setAccessible(true);
        Field xpTestField = CoreEntitySpatialEngine.class.getDeclaredField("XP_TYPE_TEST");
        xpTestField.setAccessible(true);
        assertNotNull(itemTestField.get(null), "ITEM_TYPE_TEST must be cached");
        assertNotNull(xpTestField.get(null), "XP_TYPE_TEST must be cached");
        ClassNode snapNode = readMainClass("me/thanhtnt2/tickrust/core/CoreEntitySpatialEngine$LevelSpatialSnapshot");
        boolean foundTypedGetEntities = false;
        for (MethodNode mn : snapNode.methods) {
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode mi
                        && "net/minecraft/world/level/entity/EntitySection".equals(mi.owner)
                        && "getEntities".equals(mi.name)
                        && mi.desc.startsWith("(Lnet/minecraft/world/level/entity/EntityTypeTest;")) {
                    foundTypedGetEntities = true;
                }
            }
        }
        assertTrue(foundTypedGetEntities,
                "LevelSpatialSnapshot must use typed EntitySection.getEntities(EntityTypeTest, ...) during Lithium stand-down");

        // 4. CoreNaturalSpawnEngine pre-upload horizontal distance check executes BEFORE prepareWorldHandleForNaturalSpawn
        ClassNode spawnNode = readMainClass("me/thanhtnt2/tickrust/core/CoreNaturalSpawnEngine");
        MethodNode canSkip = spawnNode.methods.stream()
                .filter(m -> "canConservativelySkipChunk".equals(m.name))
                .findFirst()
                .orElseThrow();
        int despawnIdx = -1;
        int spectatorIdx = -1;
        int prepareIdx = -1;
        int idx = 0;
        for (AbstractInsnNode insn = canSkip.instructions.getFirst(); insn != null; insn = insn.getNext(), idx++) {
            if (insn instanceof MethodInsnNode mi) {
                if ("getDespawnDistance".equals(mi.name) && despawnIdx < 0) {
                    despawnIdx = idx;
                }
                if ("isSpectator".equals(mi.name) && spectatorIdx < 0) {
                    spectatorIdx = idx;
                }
                if ("prepareWorldHandleForNaturalSpawn".equals(mi.name) && prepareIdx < 0) {
                    prepareIdx = idx;
                }
            }
        }
        assertTrue(despawnIdx >= 0 && spectatorIdx > despawnIdx && prepareIdx > spectatorIdx,
                "CoreNaturalSpawnEngine must run horizontal distance + spectator pre-check BEFORE prepareWorldHandleForNaturalSpawn");
    }

    @Test
    void governorSafetyAllowlistZeroGuiExploitAndDptFreezePassthrough() throws Exception {
        // Tier-0 reactors, coolant, pumps, conduits, AE2/Create/AdAstra
        assertTrue(GovernorSafetyAllowlist.isProtectedBlockEntityClassOrId(
                "com.hbm.tileentity.machine.rbmk.TileEntityRBMKRod", "hbm:rbmk_rod"));
        assertTrue(GovernorSafetyAllowlist.isProtectedBlockEntityClassOrId(
                "mekanism.generators.common.tile.fission.TileEntityFissionReactorCasing", "mekanismgenerators:fission_reactor"));
        assertTrue(GovernorSafetyAllowlist.isProtectedBlockEntityClassOrId(
                "com.example.CoolingPumpBlockEntity", "mod:coolant_pump"));
        assertTrue(GovernorSafetyAllowlist.isProtectedBlockEntityClassOrId(
                "earth.terrarium.adastra.common.blockentities.machines.OxygenDistributorBlockEntity", "ad_astra:oxygen_distributor"));
        assertFalse(GovernorSafetyAllowlist.isProtectedBlockEntityClassOrId(
                "net.minecraft.world.level.block.entity.FurnaceBlockEntity", "minecraft:furnace"));

        // Tier-0 bosses, nukes, contraptions + custom allowlist
        assertTrue(GovernorSafetyAllowlist.isProtectedEntityClassOrId("com.hbm.entity.logic.EntityNukeExplosionMK5", "hbm:nuke_mk5"));
        assertTrue(GovernorSafetyAllowlist.isProtectedEntityClassOrId("com.simibubi.create.content.contraptions.ControlledContraptionEntity", "create:contraption"));
        assertFalse(GovernorSafetyAllowlist.isProtectedEntityClassOrId("net.minecraft.world.entity.monster.Zombie", "minecraft:zombie"));
        RuntimeFlags.setGovernorCustomAllowlist(List.of("custom_special_mob"));
        assertTrue(GovernorSafetyAllowlist.isProtectedEntityClassOrId("com.mod.Entity", "mymod:custom_special_mob"));

        // Bytecode audit of GovernorSafetyAllowlist: vanilla Tier-0 types & ZERO 64-block containerMenu exploit
        ClassNode allowNode = readMainClass("me/thanhtnt2/tickrust/core/GovernorSafetyAllowlist");
        for (String requiredType : new String[]{
                "net/minecraft/world/level/block/piston/PistonMovingBlockEntity",
                "net/minecraft/world/level/block/entity/HopperBlockEntity",
                "net/minecraft/world/level/block/entity/BeaconBlockEntity",
                "net/minecraft/world/entity/TamableAnimal",
                "net/minecraft/world/entity/animal/horse/AbstractHorse",
                "net/minecraft/world/entity/monster/ElderGuardian",
                "net/minecraft/world/entity/monster/warden/Warden",
                "net/minecraft/world/entity/boss/wither/WitherBoss",
                "net/minecraft/world/entity/boss/enderdragon/EnderDragon"
        }) {
            assertTrue(hasTypeRef(allowNode, requiredType), "GovernorSafetyAllowlist missing Tier-0 check for " + requiredType);
        }
        assertFalse(hasFieldAccess(allowNode, "containerMenu"),
                "GovernorSafetyAllowlist must NOT retain 64-block containerMenu GUI exploit (TR-AUD-035)");

        // Bytecode audit of GovernorEntityMixin: injects tickNonPassenger HEAD & checks isEntityExternallyFrozen BEFORE shouldTickEntity
        ClassNode govMixin = readMainClass("me/thanhtnt2/tickrust/mixin/core/GovernorEntityMixin");
        MethodNode handler = govMixin.methods.stream()
                .filter(m -> m.name.equals("tickrust$governEntityTick"))
                .findFirst()
                .orElseThrow();
        int freezeCallIdx = -1;
        int shouldTickIdx = -1;
        int idx = 0;
        for (AbstractInsnNode insn = handler.instructions.getFirst(); insn != null; insn = insn.getNext(), idx++) {
            if (insn instanceof MethodInsnNode mi) {
                if (mi.name.equals("isEntityExternallyFrozen")) {
                    freezeCallIdx = idx;
                }
                if (mi.name.equals("shouldTickEntity")) {
                    shouldTickIdx = idx;
                }
            }
        }
        assertTrue(freezeCallIdx >= 0 && shouldTickIdx > freezeCallIdx,
                "GovernorEntityMixin must call TickRust.isEntityExternallyFrozen BEFORE CoreMsptGovernor.shouldTickEntity");
        assertFalse(TickRust.isEntityExternallyFrozen(null));
    }

    @Test
    void coreInlineBlockColliderBitForBitMatchesVanillaShapesCollide() throws Exception {
        // Construct CoreVoxelGridBridge.JavaBitSection via package-private constructor & populate random obstacles
        Constructor<CoreVoxelGridBridge.JavaBitSection> ctor =
                CoreVoxelGridBridge.JavaBitSection.class.getDeclaredConstructor(long.class, LevelChunkSection.class);
        ctor.setAccessible(true);
        CoreVoxelGridBridge.JavaBitSection sec = ctor.newInstance(0L, null);

        Method applyBlock = CoreVoxelGridBridge.JavaBitSection.class.getDeclaredMethod(
                "applyBlock", int.class, int.class, int.class, int.class);
        applyBlock.setAccessible(true);

        int baseX = 0, baseY = 64, baseZ = 0;
        Random rng = new Random(0xC0111DE5L);
        List<VoxelShape> vanillaShapes = new ArrayList<>();
        for (int ly = 0; ly < 16; ly++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    boolean solid = (ly == 0) || (ly == 15) || (rng.nextDouble() < 0.18);
                    if (solid) {
                        applyBlock.invoke(sec, lx, ly, lz, CoreVoxelGridBridge.BIT_SOLID);
                        vanillaShapes.add(Shapes.block().move(baseX + lx, baseY + ly, baseZ + lz));
                    }
                }
            }
        }
        assertEquals(0, sec.complexCount);

        Method resolveSingle = CoreInlineBlockCollider.class.getDeclaredMethod(
                "resolveSingleSection",
                CoreVoxelGridBridge.JavaBitSection.class,
                int.class, int.class, int.class,
                AABB.class,
                double.class, double.class, double.class,
                Vec3.class
        );
        resolveSingle.setAccessible(true);

        int tested = 0;
        for (int i = 0; i < 250; i++) {
            double w = 0.3 + rng.nextDouble() * 1.1;
            double h = 0.5 + rng.nextDouble() * 1.6;
            double x0 = baseX + 2.5 + rng.nextDouble() * (11.0 - w);
            double y0 = baseY + 2.5 + rng.nextDouble() * (11.0 - h);
            double z0 = baseZ + 2.5 + rng.nextDouble() * (11.0 - w);
            double dx = (rng.nextDouble() - 0.5) * 4.0;
            double dy = (rng.nextDouble() - 0.5) * 4.0;
            double dz = (rng.nextDouble() - 0.5) * 4.0;
            // Keep sweep strictly inside [0..15] section bounds
            if (x0 + Math.min(0, dx) < baseX + 0.1 || x0 + w + Math.max(0, dx) > baseX + 15.9
                    || y0 + Math.min(0, dy) < baseY + 0.1 || y0 + h + Math.max(0, dy) > baseY + 15.9
                    || z0 + Math.min(0, dz) < baseZ + 0.1 || z0 + w + Math.max(0, dz) > baseZ + 15.9) {
                continue;
            }
            AABB aabb = new AABB(x0, y0, z0, x0 + w, y0 + h, z0 + w);
            Vec3 orig = new Vec3(dx, dy, dz);

            Vec3 fast = (Vec3) resolveSingle.invoke(null, sec, baseX, baseY, baseZ, aabb, dx, dy, dz, orig);
            Vec3 vanilla = vanillaCollideWithShapes(orig, aabb, vanillaShapes);

            assertEquals(vanilla.x, fast.x, 1e-12, "X mismatch on trial " + i + " aabb=" + aabb + " vec=" + orig);
            assertEquals(vanilla.y, fast.y, 1e-12, "Y mismatch on trial " + i + " aabb=" + aabb + " vec=" + orig);
            assertEquals(vanilla.z, fast.z, 1e-12, "Z mismatch on trial " + i + " aabb=" + aabb + " vec=" + orig);
            tested++;
        }
        assertTrue(tested >= 200, "Must validate at least 200 in-section collision trials, got " + tested);
    }

    @Test
    void corePoiPrefetchBytecodeAndLifecycle() throws Exception {
        ClassNode poiMixin = readMainClass("me/thanhtnt2/tickrust/mixin/core/CoreSectionStoragePrefetchMixin");
        assertTrue(hasExactMethodCall(poiMixin, "net/minecraft/core/SectionPos", "asLong"),
                "CoreSectionStoragePrefetchMixin must key storage with SectionPos.asLong");
        Set<String> injectedMethods = new HashSet<>();
        for (MethodNode mn : poiMixin.methods) {
            if (mn.visibleAnnotations != null) {
                for (AnnotationNode an : mn.visibleAnnotations) {
                    if ("Lorg/spongepowered/asm/mixin/injection/Inject;".equals(an.desc) && an.values != null) {
                        for (int i = 0; i < an.values.size(); i += 2) {
                            if ("method".equals(an.values.get(i))) {
                                Object val = an.values.get(i + 1);
                                if (val instanceof List<?> list) {
                                    for (Object s : list) {
                                        injectedMethods.add(String.valueOf(s));
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue(injectedMethods.stream().anyMatch(m -> m.startsWith("tryRead(")), "Missing tryRead injector");
        assertTrue(injectedMethods.stream().anyMatch(m -> m.startsWith("writeColumn(")), "Missing writeColumn invalidation");
        assertTrue(injectedMethods.stream().anyMatch(m -> m.startsWith("flush(")), "Missing flush invalidation");
        assertTrue(injectedMethods.stream().anyMatch(m -> m.startsWith("close(")), "Missing close cleanup");

        AtomicInteger sweeps = new AtomicInteger();
        AtomicInteger clears = new AtomicInteger();
        TickRustPoiPrefetchAccess dummy = new TickRustPoiPrefetchAccess() {
            @Override
            public void tickrust$prefetchColumn(ChunkPos pos) {
            }

            @Override
            public void tickrust$sweepExpiredPrefetches(long nowMs) {
                sweeps.incrementAndGet();
            }

            @Override
            public void tickrust$clearPrefetches() {
                clears.incrementAndGet();
            }
        };
        CorePoiPrefetchManager.clearAll();
        CorePoiPrefetchManager.register(dummy);
        for (int t = 0; t < 200; t++) {
            CorePoiPrefetchManager.onServerTickPost();
        }
        assertEquals(1, sweeps.get(), "CorePoiPrefetchManager must sweep every 200 ticks");
        CorePoiPrefetchManager.clearAll();
        assertEquals(1, clears.get(), "CorePoiPrefetchManager.clearAll must clear all registered accesses");
    }

    @Test
    void dedicatedServerStrictUrlClassLoaderZeroCompatInTickRustAndJasioneSixOfSix() throws Exception {
        // 1. T-14 Dedicated Server Strict URLClassLoader blocking client, YACL3, and all optional mods
        List<String> blockedPrefixes = List.of(
                "net.minecraft.client.",
                "com.mojang.blaze3d.",
                "dev.isxander.yacl3.",
                "com.hbm.",
                "com.ntmspace.",
                "com.simibubi.create.",
                "traben.flowing_fluids.",
                "de.devin.pipesnphysics.",
                "dev.ryanhcode.sable.",
                "me.kall.doespotatotick.",
                "com.ishland.c2me."
        );

        String[] coreServerClasses = new String[]{
                "me.thanhtnt2.tickrust.TickRust",
                "me.thanhtnt2.tickrust.config.RuntimeFlags",
                "me.thanhtnt2.tickrust.config.TickRustModuleId",
                "me.thanhtnt2.tickrust.config.TickRustStartupConfig",
                "me.thanhtnt2.tickrust.config.TickRustCommonConfig",
                "me.thanhtnt2.tickrust.config.GovernorProfile",
                "me.thanhtnt2.tickrust.config.TickRustLogLevel",
                "me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader",
                "me.thanhtnt2.tickrust.nativebridge.TickRustNative",
                "me.thanhtnt2.tickrust.nativebridge.DirectBufferPool",
                "me.thanhtnt2.tickrust.nativebridge.PinnedDirectBuffer",
                "me.thanhtnt2.tickrust.mixinplugin.TickRustMixinPlugin",
                "me.thanhtnt2.tickrust.mixinplugin.LithiumCompatProbe",
                "me.thanhtnt2.tickrust.command.TickRustCommand",
                "me.thanhtnt2.tickrust.core.TickRustDiagnostics",
                "me.thanhtnt2.tickrust.core.CoreAStarEngine",
                "me.thanhtnt2.tickrust.core.CoreBlockEntityClusterEngine",
                "me.thanhtnt2.tickrust.core.CoreEntitySpatialEngine",
                "me.thanhtnt2.tickrust.core.CoreExplosionDdaEngine",
                "me.thanhtnt2.tickrust.core.CoreInlineBlockCollider",
                "me.thanhtnt2.tickrust.core.CoreMsptGovernor",
                "me.thanhtnt2.tickrust.core.CoreNaturalSpawnEngine",
                "me.thanhtnt2.tickrust.core.CorePoiPrefetchManager",
                "me.thanhtnt2.tickrust.core.CorePotentialEngine",
                "me.thanhtnt2.tickrust.core.CoreProfilerFastPath",
                "me.thanhtnt2.tickrust.core.CoreSymmetricLosCache",
                "me.thanhtnt2.tickrust.core.CoreTrackerDiffEngine",
                "me.thanhtnt2.tickrust.core.CoreVoxelGridBridge",
                "me.thanhtnt2.tickrust.core.GovernorSafetyAllowlist"
        };

        URL mainUrl = MAIN_CLASSES.toUri().toURL();
        try (URLClassLoader strictLoader = new URLClassLoader(
                new URL[]{mainUrl}, VanillaGroundTruthCoreParityTest.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                for (String prefix : blockedPrefixes) {
                    if (name.startsWith(prefix)) {
                        throw new ClassNotFoundException("Dedicated-server strict loader blocked: " + name);
                    }
                }
                if (name.startsWith("me.thanhtnt2.tickrust.")) {
                    synchronized (getClassLoadingLock(name)) {
                        Class<?> c = findLoadedClass(name);
                        if (c == null) {
                            c = findClass(name);
                        }
                        if (resolve) {
                            resolveClass(c);
                        }
                        return c;
                    }
                }
                return super.loadClass(name, resolve);
            }
        }) {
            for (String clsName : coreServerClasses) {
                Class<?> loaded = Class.forName(clsName, false, strictLoader);
                assertNotNull(loaded.getDeclaredMethods(), "Failed to resolve method signatures for " + clsName);
                assertNotNull(loaded.getDeclaredFields(), "Failed to resolve field signatures for " + clsName);
            }
        }

        // 2. Zero .compat. bytecode class/method/field references in TickRust.class
        ClassNode tickRustNode = readMainClass("me/thanhtnt2/tickrust/TickRust");
        List<String> compatRefs = new ArrayList<>();
        for (FieldNode fn : tickRustNode.fields) {
            if (fn.desc != null && fn.desc.contains("tickrust/compat/")) {
                compatRefs.add("field:" + fn.name + ":" + fn.desc);
            }
        }
        for (MethodNode mn : tickRustNode.methods) {
            if (mn.desc != null && mn.desc.contains("tickrust/compat/")) {
                compatRefs.add("method:" + mn.name + mn.desc);
            }
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode mi && mi.owner.contains("tickrust/compat/")) {
                    compatRefs.add("call:" + mn.name + "->" + mi.owner + "." + mi.name);
                } else if (insn instanceof FieldInsnNode fi && fi.owner.contains("tickrust/compat/")) {
                    compatRefs.add("fieldref:" + mn.name + "->" + fi.owner + "." + fi.name);
                } else if (insn instanceof TypeInsnNode ti && ti.desc.contains("tickrust/compat/")) {
                    compatRefs.add("type:" + mn.name + "->" + ti.desc);
                }
            }
        }
        assertTrue(compatRefs.isEmpty(),
                "TickRust.class must have 0 bytecode references to .compat. packages, found: " + compatRefs);

        // 3. Jasione 6/6 bytecode scan: ZERO Enum.values() calls outside <clinit> across ALL compiled classes
        List<String> enumValuesViolations = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(MAIN_CLASSES)) {
            List<Path> classFiles = walk.filter(p -> p.toString().endsWith(".class")).toList();
            assertTrue(classFiles.size() >= 100, "Expected >=100 compiled main classes, found " + classFiles.size());
            for (Path cf : classFiles) {
                ClassNode cn = new ClassNode();
                new ClassReader(Files.readAllBytes(cf)).accept(cn, 0);
                for (MethodNode mn : cn.methods) {
                    if ("<clinit>".equals(mn.name)) {
                        continue;
                    }
                    for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                        if (insn instanceof MethodInsnNode mi
                                && mi.getOpcode() == Opcodes.INVOKESTATIC
                                && "values".equals(mi.name)
                                && mi.desc.startsWith("()[L")
                                && mi.desc.endsWith(";")) {
                            enumValuesViolations.add(cn.name + "." + mn.name + " -> " + mi.owner + ".values()");
                        }
                    }
                }
            }
        }
        assertTrue(enumValuesViolations.isEmpty(),
                "Jasione 6/6 violation: Enum.values() called outside <clinit>: " + enumValuesViolations);
    }

    private static Vec3 vanillaCollideWithShapes(Vec3 vec, AABB aabb, List<VoxelShape> shapes) {
        double dx = vec.x;
        double dy = vec.y;
        double dz = vec.z;
        if (dy != 0.0) {
            dy = Shapes.collide(Direction.Axis.Y, aabb, shapes, dy);
            if (dy != 0.0) {
                aabb = aabb.move(0.0, dy, 0.0);
            }
        }
        boolean zFirst = Math.abs(dx) < Math.abs(dz);
        if (zFirst && dz != 0.0) {
            dz = Shapes.collide(Direction.Axis.Z, aabb, shapes, dz);
            if (dz != 0.0) {
                aabb = aabb.move(0.0, 0.0, dz);
            }
        }
        if (dx != 0.0) {
            dx = Shapes.collide(Direction.Axis.X, aabb, shapes, dx);
            if (!zFirst && dx != 0.0) {
                aabb = aabb.move(dx, 0.0, 0.0);
            }
        }
        if (!zFirst && dz != 0.0) {
            dz = Shapes.collide(Direction.Axis.Z, aabb, shapes, dz);
        }
        return new Vec3(dx, dy, dz);
    }

    private static void setBit(long[] words, int lx, int ly, int lz) {
        int w = (ly << 2) | (lz >> 2);
        long b = 1L << (((lz & 3) << 4) | lx);
        words[w] |= b;
    }

    private static void setHazard(byte[] haz, int lx, int ly, int lz, int code) {
        int idx = (ly << 8) | (lz << 4) | lx;
        int bIdx = idx >> 1;
        int cur = haz[bIdx] & 0xFF;
        if ((idx & 1) == 0) {
            haz[bIdx] = (byte) ((cur & 0xF0) | (code & 0x0F));
        } else {
            haz[bIdx] = (byte) ((cur & 0x0F) | ((code & 0x0F) << 4));
        }
    }

    private static void uploadEmptyRing(
            long world, int cx0, int cx1, int sy0, int sy1, int cz0, int cz1,
            int skipCxA, int skipSyA, int skipCzA, int skipCxB, int skipSyB, int skipCzB
    ) {
        long[] zeros = new long[64];
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int sy = sy0; sy <= sy1; sy++) {
                for (int cz = cz0; cz <= cz1; cz++) {
                    if ((cx == skipCxA && sy == skipSyA && cz == skipCzA)
                            || (cx == skipCxB && sy == skipSyB && cz == skipCzB)) {
                        continue;
                    }
                    uploadSection(world, cx, sy, cz, zeros, null, null, null);
                }
            }
        }
    }

    private static void uploadSection(
            long world, int cx, int sy, int cz,
            long[] solid, long[] complex, long[] fluid, byte[] hazards
    ) {
        boolean hasHaz = hazards != null;
        ByteBuffer buf = ByteBuffer.allocateDirect(hasHaz ? 4096 : 2048).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 64; i++) {
            buf.putLong(i * 8, solid != null ? solid[i] : 0L);
            buf.putLong(512 + i * 8, complex != null ? complex[i] : 0L);
            buf.putLong(1024 + i * 8, fluid != null ? fluid[i] : 0L);
            buf.putLong(1536 + i * 8, 0L);
        }
        if (hasHaz) {
            for (int i = 0; i < 2048; i++) {
                buf.put(2048 + i, hazards[i]);
            }
        }
        long rc = TickRustNative.nativeCoreBitVoxelUploadSection(world, cx, sy, cz, hasHaz ? 1 : 0, buf);
        assertTrue(rc >= 0L, "BitVoxel section upload failed: " + rc);
    }

    private static ClassNode readMainClass(String internalName) throws IOException {
        Path p = MAIN_CLASSES.resolve(internalName + ".class");
        assertTrue(Files.isRegularFile(p), "Missing compiled class: " + p.toAbsolutePath());
        ClassNode cn = new ClassNode();
        new ClassReader(Files.readAllBytes(p)).accept(cn, 0);
        return cn;
    }

    private static boolean hasMethodCall(ClassNode cn, String methodName) {
        for (MethodNode mn : cn.methods) {
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode mi && methodName.equals(mi.name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasExactMethodCall(ClassNode cn, String owner, String methodName) {
        for (MethodNode mn : cn.methods) {
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode mi && owner.equals(mi.owner) && methodName.equals(mi.name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasFieldNamed(ClassNode cn, String fieldName) {
        for (FieldNode fn : cn.fields) {
            if (fieldName.equals(fn.name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasFieldAccess(ClassNode cn, String fieldName) {
        for (MethodNode mn : cn.methods) {
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FieldInsnNode fi && fieldName.equals(fi.name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasTypeRef(ClassNode cn, String internalName) {
        for (MethodNode mn : cn.methods) {
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof TypeInsnNode ti && internalName.equals(ti.desc)) {
                    return true;
                }
                if (insn instanceof org.objectweb.asm.tree.LdcInsnNode ldc
                        && ldc.cst instanceof org.objectweb.asm.Type t
                        && internalName.equals(t.getInternalName())) {
                    return true;
                }
            }
        }
        return false;
    }
}
