use crate::ffi::{
    read_f64_le, read_i32_le, write_f64_le, ERR_CONVERGENCE_OR_SOLVER, ERR_INVALID_ARGUMENT,
    ERR_OUTPUT_CAPACITY,
};

const MAX_DENSE_N: usize = 256;
const MAX_SPARSE_N: usize = 16_384;

pub fn solve_dense_gaussian(n: usize, a_buf: &[u8], b_buf: &[u8], out_x: &mut [u8]) -> Result<i32, i32> {
    if n == 0 || n > MAX_DENSE_N {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let a_bytes = n
        .checked_mul(n)
        .and_then(|v| v.checked_mul(8))
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let b_bytes = n.checked_mul(8).ok_or(ERR_INVALID_ARGUMENT)?;
    if a_buf.len() < a_bytes || b_buf.len() < b_bytes {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if out_x.len() < b_bytes {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    let mut a = Vec::with_capacity(n * n);
    for i in 0..(n * n) {
        let v = read_f64_le(a_buf, i * 8);
        if !v.is_finite() {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        a.push(v);
    }
    let mut b = Vec::with_capacity(n);
    for i in 0..n {
        let v = read_f64_le(b_buf, i * 8);
        if !v.is_finite() {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        b.push(v);
    }

    for col in 0..n {
        let mut pivot_row = col;
        let mut max_abs = a[col * n + col].abs();
        for row in (col + 1)..n {
            let v = a[row * n + col].abs();
            if v > max_abs {
                max_abs = v;
                pivot_row = row;
            }
        }
        if max_abs < 1e-14 {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        if pivot_row != col {
            for k in col..n {
                a.swap(col * n + k, pivot_row * n + k);
            }
            b.swap(col, pivot_row);
        }

        let diag = a[col * n + col];
        let pivot_base = col * n;
        let b_col = b[col];
        for (row, b_row) in b.iter_mut().enumerate().skip(col + 1) {
            let row_base = row * n;
            let factor = a[row_base + col] / diag;
            if factor == 0.0 {
                continue;
            }
            a[row_base + col] = 0.0;
            for k in (col + 1)..n {
                a[row_base + k] -= factor * a[pivot_base + k];
            }
            *b_row -= factor * b_col;
        }
    }

    let mut x = vec![0.0f64; n];
    for i in (0..n).rev() {
        let mut sum = b[i];
        let row_base = i * n;
        for k in (i + 1)..n {
            sum -= a[row_base + k] * x[k];
        }
        let diag = a[row_base + i];
        if diag.abs() < 1e-14 {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        let xi = sum / diag;
        if !xi.is_finite() {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        x[i] = xi;
    }

    for (i, &val) in x.iter().enumerate() {
        write_f64_le(out_x, i * 8, val);
    }
    Ok(n as i32)
}

pub fn solve_sparse_cg(input: &[u8], out_x: &mut [u8]) -> Result<i32, i32> {
    if input.len() < 20 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let n = read_i32_le(input, 0) as usize;
    let nnz = read_i32_le(input, 4) as usize;
    let max_iters = read_i32_le(input, 8).clamp(1, 20_000) as usize;
    let tol = read_f64_le(input, 12);
    if n == 0 || n > MAX_SPARSE_N || nnz == 0 || !tol.is_finite() || tol <= 0.0 {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let row_ptr_off = 20usize;
    let col_idx_off = row_ptr_off + (n + 1) * 4;
    let val_off = col_idx_off + nnz * 4;
    let b_off = val_off + nnz * 8;
    let total_in = b_off + n * 8;
    if input.len() < total_in {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if out_x.len() < n * 8 {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    let mut row_ptr = Vec::with_capacity(n + 1);
    for i in 0..=n {
        let p = read_i32_le(input, row_ptr_off + i * 4);
        if p < 0 || (p as usize) > nnz {
            return Err(ERR_INVALID_ARGUMENT);
        }
        row_ptr.push(p as usize);
    }
    let mut col_idx = Vec::with_capacity(nnz);
    let mut vals = Vec::with_capacity(nnz);
    for i in 0..nnz {
        let c = read_i32_le(input, col_idx_off + i * 4);
        if c < 0 || (c as usize) >= n {
            return Err(ERR_INVALID_ARGUMENT);
        }
        col_idx.push(c as usize);
        vals.push(read_f64_le(input, val_off + i * 8));
    }
    let mut b = Vec::with_capacity(n);
    for i in 0..n {
        b.push(read_f64_le(input, b_off + i * 8));
    }

    let mut inv_diag = vec![1.0f64; n];
    for r in 0..n {
        for idx in row_ptr[r]..row_ptr[r + 1] {
            if col_idx[idx] == r && vals[idx].abs() > 1e-14 {
                inv_diag[r] = 1.0 / vals[idx];
                break;
            }
        }
    }

    let mut x = vec![0.0f64; n];
    let mut r = b;
    let mut z: Vec<f64> = (0..n).map(|i| r[i] * inv_diag[i]).collect();
    let mut p = z.clone();
    let mut ap = vec![0.0f64; n];

    let mut rz_old: f64 = r.iter().zip(z.iter()).map(|(ri, zi)| ri * zi).sum();
    let tol_sq = tol * tol;

    let mut iters = 0usize;
    while iters < max_iters {
        let r_norm_sq: f64 = r.iter().map(|v| v * v).sum();
        if r_norm_sq <= tol_sq {
            break;
        }
        for row in 0..n {
            let mut sum = 0.0f64;
            for idx in row_ptr[row]..row_ptr[row + 1] {
                sum += vals[idx] * p[col_idx[idx]];
            }
            ap[row] = sum;
        }
        let pap: f64 = p.iter().zip(ap.iter()).map(|(pi, api)| pi * api).sum();
        if !pap.is_finite() || pap < 0.0 {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        // guard near-zero pAp on singular subgraphs
        if pap <= 1e-30 {
            if r_norm_sq <= 1e-14 {
                break;
            }
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        let alpha = rz_old / pap;
        let mut rz_new = 0.0f64;
        for i in 0..n {
            x[i] += alpha * p[i];
            r[i] -= alpha * ap[i];
            z[i] = r[i] * inv_diag[i];
            rz_new += r[i] * z[i];
        }
        let beta = if rz_old.abs() > 1e-30 { rz_new / rz_old } else { 0.0 };
        for i in 0..n {
            p[i] = z[i] + beta * p[i];
        }
        rz_old = rz_new;
        iters += 1;
    }

    for (i, &val) in x.iter().enumerate() {
        if !val.is_finite() {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        write_f64_le(out_x, i * 8, val);
    }
    Ok(iters as i32)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::write_i32_le;

    #[test]
    fn dense_gaussian_solves_3x3_system_exactly() {
        let a_vals = [4.0, 1.0, 0.0, 1.0, 3.0, 1.0, 0.0, 1.0, 2.0];
        let b_vals = [7.0, 2.0, 5.0];
        let mut a_buf = vec![0u8; 9 * 8];
        let mut b_buf = vec![0u8; 3 * 8];
        for (i, &v) in a_vals.iter().enumerate() {
            write_f64_le(&mut a_buf, i * 8, v);
        }
        for (i, &v) in b_vals.iter().enumerate() {
            write_f64_le(&mut b_buf, i * 8, v);
        }
        let mut out = vec![0u8; 3 * 8];
        assert_eq!(solve_dense_gaussian(3, &a_buf, &b_buf, &mut out).unwrap(), 3);
        assert!((read_f64_le(&out, 0) - 2.0).abs() < 1e-12);
        assert!((read_f64_le(&out, 8) - (-1.0)).abs() < 1e-12);
        assert!((read_f64_le(&out, 16) - 3.0).abs() < 1e-12);

        let row_ptr = [0i32, 2, 5, 7];
        let col_idx = [0i32, 1, 0, 1, 2, 1, 2];
        let vals = [4.0, 1.0, 1.0, 3.0, 1.0, 1.0, 2.0];
        let mut cg_in = vec![0u8; 20 + 4 * 4 + 7 * 4 + 7 * 8 + 3 * 8];
        write_i32_le(&mut cg_in, 0, 3);
        write_i32_le(&mut cg_in, 4, 7);
        write_i32_le(&mut cg_in, 8, 100);
        write_f64_le(&mut cg_in, 12, 1e-12);
        let mut off = 20;
        for &rp in &row_ptr {
            write_i32_le(&mut cg_in, off, rp);
            off += 4;
        }
        for &ci in &col_idx {
            write_i32_le(&mut cg_in, off, ci);
            off += 4;
        }
        for &v in &vals {
            write_f64_le(&mut cg_in, off, v);
            off += 8;
        }
        for &bv in &b_vals {
            write_f64_le(&mut cg_in, off, bv);
            off += 8;
        }
        let mut out_cg = vec![0u8; 3 * 8];
        solve_sparse_cg(&cg_in, &mut out_cg).unwrap();
        assert!((read_f64_le(&out_cg, 0) - 2.0).abs() < 1e-9);
        assert!((read_f64_le(&out_cg, 8) - (-1.0)).abs() < 1e-9);
        assert!((read_f64_le(&out_cg, 16) - 3.0).abs() < 1e-9);
    }
}
