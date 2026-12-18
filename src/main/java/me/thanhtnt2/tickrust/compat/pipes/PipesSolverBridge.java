package me.thanhtnt2.tickrust.compat.pipes;

import de.devin.pipesnphysics.engine.solve.NetworkSolver;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.util.List;

public final class PipesSolverBridge {
    private static final int MAX_RUST_NODES = 16_384;
    private static final int MAX_RUST_BRANCHES = 65_536;

    private PipesSolverBridge() {
    }

    public static NetworkSolver.Result trySolveNetworkRust(
            List<NetworkSolver.NodeSpec> nodes,
            List<NetworkSolver.BranchSpec> branches,
            double dt,
            double gravity
    ) {
        if (!NativeBridgeLoader.isNativeActive() || nodes == null || branches == null) {
            return null;
        }
        int n = nodes.size();
        int m = branches.size();
        if ((n < 4 && m < 4) || n <= 0 || n > MAX_RUST_NODES || m > MAX_RUST_BRANCHES) {
            return null;
        }
        int inBytes = 24 + n * 40 + m * 64;
        int outBytes = n * 20 + m * 11;
        try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(outBytes)) {
            ByteBuffer in = inL.buffer();
            ByteBuffer out = outL.buffer();
            in.putInt(0, n);
            in.putInt(4, m);
            in.putDouble(8, dt);
            in.putDouble(16, gravity);

            int off = 24;
            for (int i = 0; i < n; i++) {
                NetworkSolver.NodeSpec node = nodes.get(i);
                if (node == null) {
                    return null;
                }
                in.putDouble(off, node.capacitance());
                in.putDouble(off + 8, node.head());
                in.putDouble(off + 16, node.floor());
                in.putDouble(off + 24, node.ceiling());
                in.putDouble(off + 32, node.reachHead());
                off += 40;
            }
            for (int j = 0; j < m; j++) {
                NetworkSolver.BranchSpec br = branches.get(j);
                if (br == null) {
                    return null;
                }
                in.putInt(off, br.a());
                in.putInt(off + 4, br.b());
                in.putInt(off + 8, br.allowedSign());
                in.putInt(off + 12, br.crestWet() ? 1 : 0);
                in.putDouble(off + 16, br.conductance());
                in.putDouble(off + 24, br.emf());
                in.putDouble(off + 32, br.crestHeight());
                in.putDouble(off + 40, br.crestFloor());
                in.putDouble(off + 48, br.crestPos());
                in.putDouble(off + 56, br.primeAllowance());
                off += 64;
            }

            int solved = TickRustNative.nativeCompatPipesSolveNetwork(in, inBytes, out, outBytes);
            if (solved != n) {
                return null;
            }

            double[] heads = new double[n];
            double[] flows = new double[m];
            double[] netInflow = new double[n];
            out.position(0);
            DoubleBuffer odb = out.asDoubleBuffer();
            odb.get(heads);
            odb.get(flows);
            odb.get(netInflow);
            out.position(0);

            int satOff = (n + m + n) * 8;
            int[] saturation = new int[n];
            for (int i = 0; i < n; i++) {
                saturation[i] = out.getInt(satOff + i * 4);
            }
            int activeOff = satOff + n * 4;
            int crestOff = activeOff + m;
            int backflowOff = crestOff + m;
            boolean[] active = new boolean[m];
            boolean[] crestBlocked = new boolean[m];
            boolean[] backflowBlocked = new boolean[m];
            for (int j = 0; j < m; j++) {
                active[j] = out.get(activeOff + j) != 0;
                crestBlocked[j] = out.get(crestOff + j) != 0;
                backflowBlocked[j] = out.get(backflowOff + j) != 0;
            }
            return new NetworkSolver.Result(heads, flows, netInflow, active, crestBlocked, backflowBlocked, saturation);
        }
    }

    public static double[] trySolveGaussianRust(double[][] a, double[] b) {
        if (!NativeBridgeLoader.isNativeActive() || a == null || b == null) {
            return null;
        }
        int n = b.length;
        if (n < 4 || n > 256 || a.length != n) {
            return null;
        }
        int aBytes = n * n * 8;
        int bBytes = n * 8;
        try (DirectBufferPool.Lease aL = DirectBufferPool.acquire(aBytes);
             DirectBufferPool.Lease bL = DirectBufferPool.acquire(bBytes);
             DirectBufferPool.Lease xL = DirectBufferPool.acquire(bBytes)) {
            ByteBuffer ab = aL.buffer();
            ByteBuffer bb = bL.buffer();
            ByteBuffer xb = xL.buffer();
            for (int r = 0; r < n; r++) {
                double[] row = a[r];
                if (row == null || row.length != n) {
                    return null;
                }
                int base = r * n * 8;
                for (int c = 0; c < n; c++) {
                    ab.putDouble(base + c * 8, row[c]);
                }
                bb.putDouble(r * 8, b[r]);
            }
            int solved = TickRustNative.nativeCompatPipesGaussianSolve(n, ab, bb, xb);
            if (solved != n) {
                return null;
            }
            double[] x = new double[n];
            for (int i = 0; i < n; i++) {
                x[i] = xb.getDouble(i * 8);
            }
            return x;
        }
    }

    public static double[] solveSparseCg(int n, int[] rowPtr, int[] colIdx, double[] vals, double[] b, int maxIters, double tol) {
        if (n <= 0 || rowPtr == null || colIdx == null || vals == null || b == null
                || rowPtr.length != n + 1 || b.length != n || colIdx.length != vals.length) {
            return null;
        }
        int nnz = vals.length;
        if (NativeBridgeLoader.isNativeActive() && n <= 16_384 && nnz > 0) {
            int inBytes = 20 + (n + 1) * 4 + nnz * 4 + nnz * 8 + n * 8;
            int outBytes = n * 8;
            try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
                 DirectBufferPool.Lease outL = DirectBufferPool.acquire(outBytes)) {
                ByteBuffer in = inL.buffer();
                ByteBuffer out = outL.buffer();
                in.putInt(0, n);
                in.putInt(4, nnz);
                in.putInt(8, maxIters);
                in.putDouble(12, tol);
                int off = 20;
                for (int i = 0; i <= n; i++) {
                    in.putInt(off, rowPtr[i]);
                    off += 4;
                }
                for (int i = 0; i < nnz; i++) {
                    in.putInt(off, colIdx[i]);
                    off += 4;
                }
                for (int i = 0; i < nnz; i++) {
                    in.putDouble(off, vals[i]);
                    off += 8;
                }
                for (int i = 0; i < n; i++) {
                    in.putDouble(off, b[i]);
                    off += 8;
                }
                int res = TickRustNative.nativeCompatPipesSparseCg(in, inBytes, out, outBytes);
                if (res >= 0) {
                    double[] x = new double[n];
                    for (int i = 0; i < n; i++) {
                        x[i] = out.getDouble(i * 8);
                    }
                    return x;
                }
            }
        }
        return solveSparseCgJava(n, rowPtr, colIdx, vals, b, maxIters, tol);
    }

    public static double[] solveGaussianJava(double[][] aIn, double[] bIn) {
        int n = bIn.length;
        double[][] a = new double[n][n];
        double[] b = new double[n];
        for (int i = 0; i < n; i++) {
            System.arraycopy(aIn[i], 0, a[i], 0, n);
            b[i] = bIn[i];
        }
        for (int col = 0; col < n; col++) {
            int pivot = col;
            double maxAbs = Math.abs(a[col][col]);
            for (int r = col + 1; r < n; r++) {
                double v = Math.abs(a[r][col]);
                if (v > maxAbs) {
                    maxAbs = v;
                    pivot = r;
                }
            }
            if (maxAbs < 1e-12) {
                continue;
            }
            if (pivot != col) {
                double[] tmp = a[col];
                a[col] = a[pivot];
                a[pivot] = tmp;
                double tb = b[col];
                b[col] = b[pivot];
                b[pivot] = tb;
            }
            double diag = a[col][col];
            for (int r = col + 1; r < n; r++) {
                double f = a[r][col] / diag;
                if (f == 0.0) {
                    continue;
                }
                a[r][col] = 0.0;
                for (int k = col + 1; k < n; k++) {
                    a[r][k] -= f * a[col][k];
                }
                b[r] -= f * b[col];
            }
        }
        double[] x = new double[n];
        for (int i = n - 1; i >= 0; i--) {
            if (Math.abs(a[i][i]) < 1e-12) {
                x[i] = 0.0;
                continue;
            }
            double s = b[i];
            for (int k = i + 1; k < n; k++) {
                s -= a[i][k] * x[k];
            }
            x[i] = s / a[i][i];
        }
        return x;
    }

    public static double[] solveSparseCgJava(int n, int[] rowPtr, int[] colIdx, double[] vals, double[] b, int maxIters, double tol) {
        double[] invDiag = new double[n];
        java.util.Arrays.fill(invDiag, 1.0);
        for (int r = 0; r < n; r++) {
            for (int idx = rowPtr[r]; idx < rowPtr[r + 1]; idx++) {
                if (colIdx[idx] == r && Math.abs(vals[idx]) > 1e-14) {
                    invDiag[r] = 1.0 / vals[idx];
                    break;
                }
            }
        }
        double[] x = new double[n];
        double[] r = b.clone();
        double[] z = new double[n];
        double[] p = new double[n];
        double[] ap = new double[n];
        double rzOld = 0.0;
        for (int i = 0; i < n; i++) {
            z[i] = r[i] * invDiag[i];
            p[i] = z[i];
            rzOld += r[i] * z[i];
        }
        double tolSq = tol * tol;
        for (int it = 0; it < maxIters; it++) {
            double rNormSq = 0.0;
            for (int i = 0; i < n; i++) {
                rNormSq += r[i] * r[i];
            }
            if (rNormSq <= tolSq) {
                break;
            }
            double pap = 0.0;
            for (int row = 0; row < n; row++) {
                double s = 0.0;
                for (int idx = rowPtr[row]; idx < rowPtr[row + 1]; idx++) {
                    s += vals[idx] * p[colIdx[idx]];
                }
                ap[row] = s;
                pap += p[row] * s;
            }
            if (!Double.isFinite(pap) || pap < 0.0) {
                return null;
            }
            if (pap <= 1e-30) {
                if (rNormSq <= 1e-14) {
                    break;
                }
                return null;
            }
            double alpha = rzOld / pap;
            double rzNew = 0.0;
            for (int i = 0; i < n; i++) {
                x[i] += alpha * p[i];
                r[i] -= alpha * ap[i];
                z[i] = r[i] * invDiag[i];
                rzNew += r[i] * z[i];
            }
            double beta = Math.abs(rzOld) > 1e-30 ? rzNew / rzOld : 0.0;
            for (int i = 0; i < n; i++) {
                p[i] = z[i] + beta * p[i];
            }
            rzOld = rzNew;
        }
        return x;
    }
}
