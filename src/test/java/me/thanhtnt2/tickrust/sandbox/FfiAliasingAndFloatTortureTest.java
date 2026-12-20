package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T-01: FFI aliasing overlap detection (-7), Java buffer contract checks,
 * float/integer torture across live ABI v2 exports, and PE import-table audit.
 */
final class FfiAliasingAndFloatTortureTest {
    private static final Path RESOURCE_DLL = Path.of("src/main/resources/natives/windows-x64/tickrust_native.dll");
    private static final Set<String> FORBIDDEN_LIBM_IMPORTS = Set.of(
            "floor", "floorf", "hypot", "hypotf", "_hypot", "_hypotf"
    );

    @BeforeAll
    static void initNative() {
        RuntimeFlags.resetToDefaults();
        System.setProperty("tickrust.native.dir", Path.of("native/target/release").toAbsolutePath().toString());
        NativeStatus st = NativeBridgeLoader.init();
        assertEquals(NativeStatus.ACTIVE, st, "Native Rust engine must be ACTIVE: " + NativeBridgeLoader.failureReason());
    }

    @AfterEach
    void cleanup() {
        TickRustNative.shutdownAllSafe();
        RuntimeFlags.resetToDefaults();
        assertEquals(0, TickRustNative.nativeActiveHandles(), "All native handles must be freed after each test");
    }

    private static ByteBuffer allocDirect(int bytes) {
        return ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test
    void abiVersionIsTwoAndPeImportTableHasZeroFloorOrHypotImports() throws Exception {
        assertEquals(2, NativeBridgeLoader.EXPECTED_ABI_VERSION);
        assertEquals(2, TickRustNative.nativeAbiVersion());
        assertEquals(2, NativeBridgeLoader.abiVersion());
        assertTrue(NativeBridgeLoader.isNativeActive());

        assertTrue(Files.isRegularFile(RESOURCE_DLL), "Missing embedded DLL: " + RESOURCE_DLL.toAbsolutePath());
        byte[] pe = Files.readAllBytes(RESOURCE_DLL);
        List<String> importedSymbols = parsePe64ImportNames(pe);
        assertTrue(importedSymbols.size() >= 10,
                "PE import table parser must decode real imports (found only " + importedSymbols.size() + ")");

        List<String> forbiddenFound = new ArrayList<>();
        for (String sym : importedSymbols) {
            if (FORBIDDEN_LIBM_IMPORTS.contains(sym.toLowerCase(Locale.ROOT))) {
                forbiddenFound.add(sym);
            }
        }
        assertTrue(forbiddenFound.isEmpty(),
                "Embedded DLL must not import slow libm floor/hypot symbols, found: " + forbiddenFound);
    }

    @Test
    void allNineMultiBufferExportsRejectAliasedAndSlicedOverlap() {
        long panicsBefore = TickRustNative.nativePanicCount();

        // 1. nativeCoreExplosionDda
        {
            ByteBuffer buf = allocDirect(8192);
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeCoreExplosionDda(buf, 6000, buf, 4000));
            ByteBuffer slice = buf.duplicate().position(64).limit(4096).slice().order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeCoreExplosionDda(buf, 6000, slice, 4000));
        }

        // 2. nativeCoreNaturalSpawnBatch
        {
            long world = TickRustNative.nativeCoreBitVoxelCreateWorld();
            assertTrue(world > 0L);
            try {
                ByteBuffer secBuf = allocDirect(4096);
                ByteBuffer outBuf = allocDirect(4096);
                secBuf.putInt(0, 0).putInt(4, 0).putInt(8, 0);
                // inSections == out
                assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                        TickRustNative.nativeCoreNaturalSpawnBatch(world, secBuf, 1, null, 0, 1, secBuf, 16));
                // players == out
                assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                        TickRustNative.nativeCoreNaturalSpawnBatch(world, secBuf, 1, outBuf, 1, 1, outBuf, 16));
                // sliced overlap into out
                ByteBuffer slicedOut = secBuf.duplicate().position(8).limit(1024).slice().order(ByteOrder.LITTLE_ENDIAN);
                assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                        TickRustNative.nativeCoreNaturalSpawnBatch(world, secBuf, 1, null, 0, 1, slicedOut, 16));
                // Read+read overlap (inSections == players) with disjoint writable out is valid!
                int ok = TickRustNative.nativeCoreNaturalSpawnBatch(world, secBuf, 1, secBuf, 1, 1, outBuf, 16);
                assertNotEquals(TickRustNative.ERR_ALIASING_OVERLAP, ok,
                        "Read+read overlap with disjoint writable output must not fail aliasing");
            } finally {
                TickRustNative.nativeArenaFree(world);
            }
        }

        // 3. nativeCoreBitAStarSolve
        {
            long world = TickRustNative.nativeCoreBitVoxelCreateWorld();
            assertTrue(world > 0L);
            try {
                ByteBuffer buf = allocDirect(4096);
                buf.putInt(0, 5).putInt(4, 1).putInt(8, 5);
                long same = TickRustNative.nativeCoreBitAStarSolve(
                        world, 0, 1, 0, buf, 1, 256, 16, 0, 3, 0, buf, 1024);
                assertFalse(TickRustNative.isPackedNeedSection(same));
                assertEquals(TickRustNative.ERR_ALIASING_OVERLAP, TickRustNative.decodePackedStatus(same));

                ByteBuffer sliced = buf.duplicate().position(4).limit(1028).slice().order(ByteOrder.LITTLE_ENDIAN);
                long overlap = TickRustNative.nativeCoreBitAStarSolve(
                        world, 0, 1, 0, buf, 1, 256, 16, 0, 3, 0, sliced, 1024);
                assertFalse(TickRustNative.isPackedNeedSection(overlap));
                assertEquals(TickRustNative.ERR_ALIASING_OVERLAP, TickRustNative.decodePackedStatus(overlap));
            } finally {
                TickRustNative.nativeArenaFree(world);
            }
        }

        // 4. nativeHbmVntMarch
        {
            ByteBuffer buf = allocDirect(8192);
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeHbmVntMarch(buf, 6000, buf, 4000));
            ByteBuffer sliced = buf.duplicate().position(32).limit(4096).slice().order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeHbmVntMarch(buf, 6000, sliced, 4000));
        }

        // 5. nativeHbmNukeMk5March
        {
            ByteBuffer buf = allocDirect(8192);
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeHbmNukeMk5March(buf, 4096, buf, 4096));
            ByteBuffer sliced = buf.duplicate().position(16).limit(16 + 4096).slice().order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeHbmNukeMk5March(buf, 4096, sliced, 4096));
        }

        // 6. nativeCompatPipesGaussianSolve
        {
            ByteBuffer aBuf = allocDirect(256);
            ByteBuffer bBuf = allocDirect(256);
            ByteBuffer xBuf = allocDirect(256);
            // 4x4 identity matrix
            for (int i = 0; i < 4; i++) {
                aBuf.putDouble((i * 4 + i) * 8, 1.0);
                bBuf.putDouble(i * 8, i + 1.0);
            }
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeCompatPipesGaussianSolve(4, aBuf, bBuf, aBuf));
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeCompatPipesGaussianSolve(4, aBuf, bBuf, bBuf));
            ByteBuffer slicedX = aBuf.duplicate().position(16).limit(128).slice().order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeCompatPipesGaussianSolve(4, aBuf, bBuf, slicedX));
            // Read+read overlap (aBuf == bBuf) with disjoint writable xBuf succeeds
            assertEquals(4, TickRustNative.nativeCompatPipesGaussianSolve(4, aBuf, aBuf, xBuf));
        }

        // 7. nativeCompatPipesSolveNetwork
        {
            ByteBuffer buf = allocDirect(4096);
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeCompatPipesSolveNetwork(buf, 512, buf, 512));
            ByteBuffer sliced = buf.duplicate().position(24).limit(536).slice().order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeCompatPipesSolveNetwork(buf, 512, sliced, 512));
        }

        // 8. nativeCompatCreateCollideMany
        {
            ByteBuffer buf = allocDirect(4096);
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeCompatCreateCollideMany(buf, 512, buf, 512));
            ByteBuffer sliced = buf.duplicate().position(16).limit(528).slice().order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                    TickRustNative.nativeCompatCreateCollideMany(buf, 512, sliced, 512));
        }

        // 9. nativeCompatFFUploadSection
        {
            long ff = TickRustNative.nativeCompatFFCreateWorld();
            assertTrue(ff > 0L);
            try {
                ByteBuffer vox = allocDirect(4096);
                assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                        TickRustNative.nativeCompatFFUploadSection(ff, 0, 0, 0, 1, 1, vox, vox));
                ByteBuffer sliced = vox.duplicate().position(64).limit(80).slice().order(ByteOrder.LITTLE_ENDIAN);
                assertEquals(TickRustNative.ERR_ALIASING_OVERLAP,
                        TickRustNative.nativeCompatFFUploadSection(ff, 0, 0, 0, 1, 1, vox, sliced));
            } finally {
                TickRustNative.nativeArenaFree(ff);
            }
        }

        assertEquals(panicsBefore, TickRustNative.nativePanicCount(),
                "Aliasing overlap checks must return -7 without panicking");
    }

    @Test
    void javaBoundaryRejectsReadOnlyBigEndianHeapAndNullBuffers() {
        ByteBuffer writableLe = allocDirect(64);
        ByteBuffer readOnlyLe = writableLe.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer directBe = ByteBuffer.allocateDirect(64).order(ByteOrder.BIG_ENDIAN);
        ByteBuffer heapLe = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);

        // checkWritableDirect
        assertDoesNotThrow(() -> TickRustNative.checkWritableDirect(writableLe));
        assertThrows(IllegalArgumentException.class, () -> TickRustNative.checkWritableDirect(null));
        assertThrows(IllegalArgumentException.class, () -> TickRustNative.checkWritableDirect(readOnlyLe));
        assertThrows(IllegalArgumentException.class, () -> TickRustNative.checkWritableDirect(directBe));
        assertThrows(IllegalArgumentException.class, () -> TickRustNative.checkWritableDirect(heapLe));

        // checkReadableDirect
        assertDoesNotThrow(() -> TickRustNative.checkReadableDirect(writableLe));
        assertDoesNotThrow(() -> TickRustNative.checkReadableDirect(readOnlyLe));
        assertThrows(IllegalArgumentException.class, () -> TickRustNative.checkReadableDirect(null));
        assertThrows(IllegalArgumentException.class, () -> TickRustNative.checkReadableDirect(directBe));
        assertThrows(IllegalArgumentException.class, () -> TickRustNative.checkReadableDirect(heapLe));

        // Raw JNI rejects heap and null gracefully without crashing JVM or panicking
        long panicsBefore = TickRustNative.nativePanicCount();
        assertEquals(TickRustNative.ERR_NULL_OR_INVALID_BUFFER,
                TickRustNative.nativeCoreExplosionDda(heapLe, 64, writableLe, 64));
        assertEquals(TickRustNative.ERR_NULL_OR_INVALID_BUFFER,
                TickRustNative.nativeCoreExplosionDda(null, 64, writableLe, 64));
        assertEquals(TickRustNative.ERR_NULL_OR_INVALID_BUFFER,
                TickRustNative.nativeCompatPipesGaussianSolve(4, heapLe, writableLe, allocDirect(64)));
        assertEquals(panicsBefore, TickRustNative.nativePanicCount());
    }

    @Test
    void floatAndIntegerTortureNeverPanicsAcrossExports() {
        long panicsBefore = TickRustNative.nativePanicCount();
        double[] nastyDoubles = new double[]{
                Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -0.0, Double.MAX_VALUE, -Double.MAX_VALUE
        };

        // 1. Explosion DDA with NaN/Inf origins & energies & attenuations
        {
            int sx = 5, sy = 5, sz = 5;
            int total = sx * sy * sz;
            int resOff = 48 + 1352 * 4;
            int inBytes = resOff + total * 4;
            ByteBuffer in = allocDirect(inBytes);
            ByteBuffer out = allocDirect(total * 4);
            for (double bad : nastyDoubles) {
                in.putDouble(0, bad).putDouble(8, 2.5).putDouble(16, 2.5);
                in.putInt(24, 0).putInt(28, 0).putInt(32, 0);
                in.putInt(36, sx).putInt(40, sy).putInt(44, sz);
                for (int r = 0; r < 1352; r++) {
                    in.putFloat(48 + r * 4, (r % 3 == 0) ? Float.NaN : (r % 3 == 1 ? Float.POSITIVE_INFINITY : -1.0f));
                }
                for (int v = 0; v < total; v++) {
                    in.putFloat(resOff + v * 4, (v % 4 == 0) ? Float.NaN
                            : (v % 4 == 1 ? Float.POSITIVE_INFINITY : (v % 4 == 2 ? Float.NEGATIVE_INFINITY : -0.0f)));
                }
                int rc = TickRustNative.nativeCoreExplosionDda(in, inBytes, out, total * 4);
                assertTrue(rc == TickRustNative.ERR_INVALID_ARGUMENT || (rc >= 0 && rc <= total),
                        "Unexpected explosion DDA return for bad=" + bad + ": " + rc);
            }
        }

        // 2. Potential SoA torture
        {
            ByteBuffer soa = allocDirect(64 * 32);
            for (int i = 0; i < 64; i++) {
                soa.putDouble(i * 8, nastyDoubles[i % nastyDoubles.length]);
                soa.putDouble(64 * 8 + i * 8, nastyDoubles[(i + 1) % nastyDoubles.length]);
                soa.putDouble(64 * 16 + i * 8, nastyDoubles[(i + 2) % nastyDoubles.length]);
                soa.putDouble(64 * 24 + i * 8, nastyDoubles[(i + 3) % nastyDoubles.length]);
            }
            // Invalid args
            assertTrue(Double.isNaN(TickRustNative.nativeCorePotentialEvalSoa(65, 64, 0, 0, 0, 1.0, soa)));
            assertTrue(Double.isNaN(TickRustNative.nativeCorePotentialEvalSoa(-1, 64, 0, 0, 0, 1.0, soa)));
            assertTrue(Double.isNaN(TickRustNative.nativeCorePotentialEvalSoa(64, 0, 0, 0, 0, 1.0, soa)));
            // Non-finite inputs must not panic
            TickRustNative.nativeCorePotentialEvalSoa(64, 64, Double.NaN, Double.POSITIVE_INFINITY, -0.0, 1.0, soa);
        }

        // 3. BitVoxel + BitAStar + NaturalSpawn extreme ints & NaN players
        {
            long w = TickRustNative.nativeCoreBitVoxelCreateWorld();
            assertTrue(w > 0L);
            try {
                ByteBuffer tBuf = allocDirect(64);
                ByteBuffer outBuf = allocDirect(1024);
                tBuf.putInt(0, Integer.MAX_VALUE).putInt(4, Integer.MIN_VALUE).putInt(8, Integer.MAX_VALUE);
                long r1 = TickRustNative.nativeCoreBitAStarSolve(
                        w, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
                        tBuf, 1, 128, 64, 0, 3, 0, outBuf, 1024);
                assertFalse(TickRustNative.isPackedNeedSection(r1));
                assertTrue(TickRustNative.decodePackedStatus(r1) < 0);

                long r2 = TickRustNative.nativeCoreBitAStarSolve(
                        w, 0, 0, 0, tBuf, 1, 128, 0, 0, -5, 0, outBuf, 1024);
                assertTrue(TickRustNative.decodePackedStatus(r2) < 0);

                ByteBuffer secBuf = allocDirect(48);
                secBuf.putInt(0, 0).putInt(4, 0).putInt(8, 0);
                ByteBuffer pBuf = allocDirect(96);
                for (int i = 0; i < 3; i++) {
                    pBuf.putDouble(i * 24, nastyDoubles[i]);
                    pBuf.putDouble(i * 24 + 8, nastyDoubles[i + 1]);
                    pBuf.putDouble(i * 24 + 16, nastyDoubles[i + 2]);
                }
                int sp = TickRustNative.nativeCoreNaturalSpawnBatch(w, secBuf, 1, pBuf, 3, 2, outBuf, 16);
                assertTrue(sp >= 0 || sp == TickRustNative.ERR_INVALID_ARGUMENT);
                assertTrue(TickRustNative.nativeCoreNaturalSpawnBatch(w, secBuf, -1, pBuf, 3, 2, outBuf, 16) < 0);
            } finally {
                TickRustNative.nativeArenaFree(w);
            }
        }

        // 4. HBM Radiation NaN/Inf/extreme coordinates
        {
            long rad = TickRustNative.nativeHbmRadCreateWorld();
            assertTrue(rad > 0L);
            try {
                TickRustNative.nativeHbmRadLoadChunk(rad, 0, 0);
                for (double bad : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -10.0}) {
                    TickRustNative.nativeHbmRadSet(rad, 1, 64, 1, bad, 1000.0, 1e-5);
                    TickRustNative.nativeHbmRadIncrement(rad, 1, 64, 1, bad, 1000.0, 1000.0, 1e-5);
                    TickRustNative.nativeHbmRadDecrement(rad, 1, 64, 1, bad, 1000.0, 1e-5);
                }
                double got = TickRustNative.nativeHbmRadGet(rad, 1, 64, 1);
                assertTrue(Double.isFinite(got) && got >= 0.0, "Radiation must remain finite & non-negative, got " + got);
                TickRustNative.nativeHbmRadStepTick(rad, Double.NaN, Double.POSITIVE_INFINITY, -1.0, 1000.0, -4, 20);
            } finally {
                TickRustNative.nativeArenaFree(rad);
            }
        }

        // 5. Pipes Gaussian & Network NaN/Inf must reject (< 0)
        {
            ByteBuffer a = allocDirect(128);
            ByteBuffer b = allocDirect(32);
            ByteBuffer x = allocDirect(32);
            for (int i = 0; i < 4; i++) {
                a.putDouble((i * 4 + i) * 8, i == 2 ? Double.NaN : 2.0);
                b.putDouble(i * 8, 1.0);
            }
            assertTrue(TickRustNative.nativeCompatPipesGaussianSolve(4, a, b, x) < 0,
                    "Gaussian solver must reject NaN matrix");

            // Network with NaN dt
            ByteBuffer netIn = allocDirect(24 + 40 + 64);
            ByteBuffer netOut = allocDirect(256);
            netIn.putInt(0, 1).putInt(4, 0).putDouble(8, Double.NaN).putDouble(16, 9.81);
            assertTrue(TickRustNative.nativeCompatPipesSolveNetwork(netIn, 24 + 40, netOut, 256) < 0,
                    "Network solver must reject NaN dt");
        }

        // 6. Create OBB & FlowingFluids invalid args
        {
            ByteBuffer obbIn = allocDirect(256);
            ByteBuffer obbOut = allocDirect(256);
            obbIn.putInt(0, 1);
            for (int off = 4; off < 164; off += 8) {
                obbIn.putDouble(off, Double.NaN);
            }
            int obbRc = TickRustNative.nativeCompatCreateCollideMany(obbIn, 256, obbOut, 256);
            assertTrue(obbRc <= 1);

            long ff = TickRustNative.nativeCompatFFCreateWorld();
            assertTrue(ff > 0L);
            try {
                ByteBuffer vox = allocDirect(4096);
                ByteBuffer ev = allocDirect(16);
                assertEquals(TickRustNative.ERR_INVALID_ARGUMENT,
                        TickRustNative.nativeCompatFFUploadSection(ff, 0, 0, 0, -1, 1, vox, ev),
                        "FF upload with negative fluidId must fail");
                assertEquals(TickRustNative.ERR_INVALID_ARGUMENT,
                        TickRustNative.nativeCompatFFUploadSection(ff, 0, 0, 0, 65_536, 1, vox, ev),
                        "FF upload with fluidId > 65535 must fail");
                long slope = TickRustNative.nativeCompatFFSolveSlopePacked(ff, 0, 0, 0, 0, 0, -1, 0, 0);
                assertFalse(TickRustNative.isPackedNeedSection(slope));
                assertTrue(TickRustNative.decodePackedStatus(slope) < 0);
            } finally {
                TickRustNative.nativeArenaFree(ff);
            }
        }

        assertEquals(panicsBefore, TickRustNative.nativePanicCount(),
                "Float/integer torture across all exports must produce 0 Rust panics");
    }

    /**
     * Minimal, zero-dependency PE32+ Import Directory Table parser (x64 Windows DLL).
     * Reads real IMAGE_IMPORT_DESCRIPTOR entries and returns all imported symbol names.
     */
    private static List<String> parsePe64ImportNames(byte[] bytes) {
        ByteBuffer bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(0x5A4D, Short.toUnsignedInt(bb.getShort(0)), "Missing MZ DOS signature");
        int peOff = bb.getInt(0x3C);
        assertEquals(0x00004550, bb.getInt(peOff), "Missing PE\\0\\0 signature");

        int machine = Short.toUnsignedInt(bb.getShort(peOff + 4));
        assertEquals(0x8664, machine, "Expected x86_64 PE machine type");
        int numSections = Short.toUnsignedInt(bb.getShort(peOff + 6));
        int optHeaderSize = Short.toUnsignedInt(bb.getShort(peOff + 20));
        int optOff = peOff + 24;
        int magic = Short.toUnsignedInt(bb.getShort(optOff));
        assertEquals(0x020B, magic, "Expected PE32+ optional header magic");

        // PE32+ DataDirectory starts at optOff + 112; entry[1] (Import Table) is at +8
        int importRva = bb.getInt(optOff + 112 + 8);
        int importSize = bb.getInt(optOff + 112 + 12);
        assertTrue(importRva > 0 && importSize > 0, "DLL must have a valid Import Directory Table");

        int secTableOff = optOff + optHeaderSize;
        int[][] sections = new int[numSections][4]; // [virtualAddr, virtualSize, rawPtr, rawSize]
        for (int i = 0; i < numSections; i++) {
            int sOff = secTableOff + i * 40;
            sections[i][0] = bb.getInt(sOff + 12);
            sections[i][1] = bb.getInt(sOff + 8);
            sections[i][2] = bb.getInt(sOff + 20);
            sections[i][3] = bb.getInt(sOff + 16);
        }

        int impOff = rvaToOffset(sections, importRva);
        assertTrue(impOff >= 0, "Could not map Import Table RVA to file offset");

        List<String> imports = new ArrayList<>();
        for (int desc = impOff; desc + 20 <= bytes.length; desc += 20) {
            int origFirstThunk = bb.getInt(desc);
            int nameRva = bb.getInt(desc + 12);
            int firstThunk = bb.getInt(desc + 16);
            if (origFirstThunk == 0 && nameRva == 0 && firstThunk == 0) {
                break;
            }
            int thunkRva = origFirstThunk != 0 ? origFirstThunk : firstThunk;
            int thunkOff = rvaToOffset(sections, thunkRva);
            if (thunkOff < 0) {
                continue;
            }
            for (int t = thunkOff; t + 8 <= bytes.length; t += 8) {
                long entry = bb.getLong(t);
                if (entry == 0L) {
                    break;
                }
                if (entry < 0L) {
                    continue; // import by ordinal (bit 63 set)
                }
                int hintNameOff = rvaToOffset(sections, (int) (entry & 0x7FFF_FFFFL));
                if (hintNameOff >= 0 && hintNameOff + 2 < bytes.length) {
                    String name = readCString(bytes, hintNameOff + 2);
                    if (!name.isEmpty()) {
                        imports.add(name);
                    }
                }
            }
        }
        return imports;
    }

    private static int rvaToOffset(int[][] sections, int rva) {
        long uRva = Integer.toUnsignedLong(rva);
        for (int[] sec : sections) {
            long va = Integer.toUnsignedLong(sec[0]);
            long span = Math.max(Integer.toUnsignedLong(sec[1]), Integer.toUnsignedLong(sec[3]));
            if (uRva >= va && uRva < va + span) {
                return (int) (Integer.toUnsignedLong(sec[2]) + (uRva - va));
            }
        }
        return -1;
    }

    private static String readCString(byte[] bytes, int off) {
        int end = off;
        while (end < bytes.length && bytes[end] != 0) {
            end++;
        }
        return new String(bytes, off, end - off, StandardCharsets.US_ASCII);
    }
}
