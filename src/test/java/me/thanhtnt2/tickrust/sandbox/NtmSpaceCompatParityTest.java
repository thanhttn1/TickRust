package me.thanhtnt2.tickrust.sandbox;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.compat.ntmspace.FloodFill3DEngine;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class NtmSpaceCompatParityTest {
    @BeforeAll
    static void init() {
        RuntimeFlags.resetToDefaults();
        assertEquals(NativeStatus.ACTIVE, NativeBridgeLoader.init());
    }

    @AfterEach
    void cleanup() {
        TickRustNative.shutdownAllSafe();
        RuntimeFlags.resetToDefaults();
    }

    @Test
    void floodFill3DMode0SealedAndBreachedMatchesJavaExactly() {
        Random rng = new Random(0x5AACE_001L);
        for (int trial = 0; trial < 20; trial++) {
            int sx = 11, sy = 9, sz = 11;
            byte[] grid = new byte[sx * sy * sz];
            int strideY = sx * sz;
            boolean breach = (trial % 3 == 0);
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    for (int x = 0; x < sx; x++) {
                        boolean shell = x == 0 || x == sx - 1 || y == 0 || y == sy - 1 || z == 0 || z == sz - 1;
                        if (shell) {
                            grid[x + sx * z + strideY * y] = 1;
                        } else if (rng.nextDouble() < 0.15 && !(x == 5 && y == 4 && z == 5)) {
                            grid[x + sx * z + strideY * y] = 1;
                        }
                    }
                }
            }
            if (breach) {
                grid[5 + sx * 0 + strideY * 4] = 0;
            }

            var rust = FloodFill3DEngine.run(sx, sy, sz, 5, 4, 5, 2000, 100, 0, grid);
            var java = FloodFill3DEngine.runJava(sx, sy, sz, 5, 4, 5, 2000, 100, 0, grid);
            assertEquals(java.leaked(), rust.leaked(), "Leak status mismatch on trial " + trial);
            assertEquals(java.count(), rust.count(), "Flooded count mismatch on trial " + trial);
            int[] rc = rust.packedCoords().clone();
            int[] jc = java.packedCoords().clone();
            Arrays.sort(rc);
            Arrays.sort(jc);
            assertArrayEquals(jc, rc, "Flooded coordinate set mismatch on trial " + trial);
        }
    }

    @Test
    void floodFill3DMode1PerFaceSolidityMaskMatchesJavaExactly() {
        int sx = 9, sy = 7, sz = 9;
        byte[] grid = new byte[sx * sy * sz];
        int strideY = sx * sz;
        for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++) {
                    boolean shell = x == 0 || x == sx - 1 || y == 0 || y == sy - 1 || z == 0 || z == sz - 1;
                    grid[x + sx * z + strideY * y] = shell ? (byte) 0x40 : (byte) 0;
                }
            }
        }
        for (int y = 1; y < sy - 1; y++) {
            for (int z = 1; z < sz - 1; z++) {
                grid[4 + sx * z + strideY * y] |= (byte) (1 << 0);
            }
        }

        var rust = FloodFill3DEngine.run(sx, sy, sz, 2, 3, 4, 1000, 0, 1, grid);
        var java = FloodFill3DEngine.runJava(sx, sy, sz, 2, 3, 4, 1000, 0, 1, grid);
        assertFalse(rust.leaked());
        assertEquals(java.count(), rust.count());
        assertEquals(4 * 5 * 7, rust.count(), "Thin +X face wall must seal x=1..4 cleanly");
    }
}
