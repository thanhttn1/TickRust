package me.thanhtnt2.tickrust.compat.pipes;

import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;

import java.nio.ByteBuffer;

public final class PipesSolverBridge {
    private PipesSolverBridge() {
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
            if (maxAbs < 1e-14) {
                return null;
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
