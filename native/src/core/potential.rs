use crate::ffi::{read_f64_le, ERR_INVALID_ARGUMENT};
use crate::simd;

// SoA layout: xs[stride_cap]:f64 | ys[stride_cap]:f64 | zs[stride_cap]:f64 | charges[stride_cap]:f64
pub fn eval_potential_soa(
    charge_count: usize,
    stride_cap: usize,
    qx: f64,
    qy: f64,
    qz: f64,
    query_charge: f64,
    soa_buf: &[u8],
) -> Result<f64, i32> {
    if !qx.is_finite() || !qy.is_finite() || !qz.is_finite() || !query_charge.is_finite() {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if charge_count > stride_cap {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let needed = stride_cap.checked_mul(32).ok_or(ERR_INVALID_ARGUMENT)?;
    if soa_buf.len() < needed {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if query_charge == 0.0 || charge_count == 0 {
        return Ok(0.0);
    }

    #[cfg(target_arch = "x86_64")]
    if simd::has_avx2_fma() {
        return Ok(unsafe {
            eval_potential_soa_avx2(charge_count, stride_cap, qx, qy, qz, query_charge, soa_buf)
        });
    }
    Ok(eval_potential_soa_sse2(
        charge_count,
        stride_cap,
        qx,
        qy,
        qz,
        query_charge,
        soa_buf,
    ))
}

#[inline]
pub fn eval_potential_soa_sse2(
    charge_count: usize,
    stride_cap: usize,
    qx: f64,
    qy: f64,
    qz: f64,
    query_charge: f64,
    soa_buf: &[u8],
) -> f64 {
    let plane_bytes = stride_cap * 8;
    let y_off = plane_bytes;
    let z_off = plane_bytes * 2;
    let c_off = plane_bytes * 3;
    let mut acc = 0.0f64;

    for i in 0..charge_count {
        let off = i * 8;
        let dx = read_f64_le(soa_buf, off) - qx;
        let dy = read_f64_le(soa_buf, y_off + off) - qy;
        let dz = read_f64_le(soa_buf, z_off + off) - qz;
        let c = read_f64_le(soa_buf, c_off + off);
        let dist_sq = dx * dx + dy * dy + dz * dz;
        if dist_sq == 0.0 {
            acc += if c >= 0.0 {
                f64::INFINITY
            } else {
                f64::NEG_INFINITY
            };
        } else {
            acc += c / dist_sq.sqrt();
        }
    }
    acc * query_charge
}

/// # Safety
/// Caller must verify AVX2 and FMA support via `simd::has_avx2_fma()` and valid `soa_buf` length.
#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2", enable = "fma")]
pub unsafe fn eval_potential_soa_avx2(
    charge_count: usize,
    stride_cap: usize,
    qx: f64,
    qy: f64,
    qz: f64,
    query_charge: f64,
    soa_buf: &[u8],
) -> f64 {
    use std::arch::x86_64::*;

    let plane_bytes = stride_cap * 8;
    let base = soa_buf.as_ptr();
    let xs = base as *const f64;
    let ys = base.add(plane_bytes) as *const f64;
    let zs = base.add(plane_bytes * 2) as *const f64;
    let cs = base.add(plane_bytes * 3) as *const f64;

    let vqx = _mm256_set1_pd(qx);
    let vqy = _mm256_set1_pd(qy);
    let vqz = _mm256_set1_pd(qz);
    let vzero = _mm256_setzero_pd();
    let vpos_inf = _mm256_set1_pd(f64::INFINITY);
    let vneg_inf = _mm256_set1_pd(f64::NEG_INFINITY);
    let mut vacc = _mm256_setzero_pd();

    let mut i = 0usize;
    while i + 4 <= charge_count {
        let dx = _mm256_sub_pd(_mm256_loadu_pd(xs.add(i)), vqx);
        let dy = _mm256_sub_pd(_mm256_loadu_pd(ys.add(i)), vqy);
        let dz = _mm256_sub_pd(_mm256_loadu_pd(zs.add(i)), vqz);
        let d2 = _mm256_fmadd_pd(dx, dx, _mm256_fmadd_pd(dy, dy, _mm256_mul_pd(dz, dz)));
        let vc = _mm256_loadu_pd(cs.add(i));
        let dist = _mm256_sqrt_pd(d2);
        let quot = _mm256_div_pd(vc, dist);
        let eq0 = _mm256_cmp_pd::<_CMP_EQ_OQ>(d2, vzero);
        let c_ge0 = _mm256_cmp_pd::<_CMP_GE_OQ>(vc, vzero);
        let zero_val = _mm256_blendv_pd(vneg_inf, vpos_inf, c_ge0);
        let contrib = _mm256_blendv_pd(quot, zero_val, eq0);
        vacc = _mm256_add_pd(vacc, contrib);
        i += 4;
    }

    let mut lanes = [0.0f64; 4];
    _mm256_storeu_pd(lanes.as_mut_ptr(), vacc);
    let mut acc = (lanes[0] + lanes[1]) + (lanes[2] + lanes[3]);

    while i < charge_count {
        let off = i * 8;
        let dx = read_f64_le(soa_buf, off) - qx;
        let dy = read_f64_le(soa_buf, plane_bytes + off) - qy;
        let dz = read_f64_le(soa_buf, plane_bytes * 2 + off) - qz;
        let c = read_f64_le(soa_buf, plane_bytes * 3 + off);
        let dist_sq = dx * dx + dy * dy + dz * dz;
        if dist_sq == 0.0 {
            acc += if c >= 0.0 {
                f64::INFINITY
            } else {
                f64::NEG_INFINITY
            };
        } else {
            acc += c / dist_sq.sqrt();
        }
        i += 1;
    }
    acc * query_charge
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::write_f64_le;

    fn pack_soa(xs: &[f64], ys: &[f64], zs: &[f64], cs: &[f64], stride_cap: usize) -> Vec<u8> {
        let mut buf = vec![0u8; stride_cap * 32];
        let plane = stride_cap * 8;
        for i in 0..xs.len() {
            write_f64_le(&mut buf, i * 8, xs[i]);
            write_f64_le(&mut buf, plane + i * 8, ys[i]);
            write_f64_le(&mut buf, plane * 2 + i * 8, zs[i]);
            write_f64_le(&mut buf, plane * 3 + i * 8, cs[i]);
        }
        buf
    }

    #[test]
    fn potential_matches_vanilla_formula_and_zero_dist_infinity() {
        let buf = pack_soa(&[3.0, 0.0], &[4.0, 0.0], &[0.0, 0.0], &[10.0, 2.0], 4);
        let inf_pos = eval_potential_soa(2, 4, 0.0, 0.0, 0.0, 3.0, &buf).unwrap();
        assert_eq!(inf_pos, f64::INFINITY);

        let buf_neg = pack_soa(&[0.0], &[0.0], &[0.0], &[-2.0], 2);
        let inf_neg = eval_potential_soa(1, 2, 0.0, 0.0, 0.0, 3.0, &buf_neg).unwrap();
        assert_eq!(inf_neg, f64::NEG_INFINITY);

        let buf_zero_c = pack_soa(&[0.0], &[0.0], &[0.0], &[0.0], 1);
        let inf_zero = eval_potential_soa(1, 1, 0.0, 0.0, 0.0, 1.0, &buf_zero_c).unwrap();
        assert_eq!(inf_zero, f64::INFINITY);

        let finite_only = pack_soa(&[3.0, 0.0], &[4.0, 8.0], &[0.0, 6.0], &[10.0, 20.0], 4);
        let val = eval_potential_soa(2, 4, 0.0, 0.0, 0.0, 3.0, &finite_only).unwrap();
        // (10/5 + 20/10) * 3 = 12.0
        assert!((val - 12.0).abs() < 1e-12);
    }

    #[test]
    fn potential_avx2_matches_sse2_across_10k_samples() {
        let mut seed = 0xD1B5_4A32_D192_ED03u64;
        let mut next_f64 = || -> f64 {
            seed = seed
                .wrapping_mul(6364136223846793005)
                .wrapping_add(1442695040888963407);
            ((seed >> 11) as f64) * (1.0 / ((1u64 << 53) as f64))
        };

        let n = 37usize;
        let cap = 64usize;
        let mut xs = vec![0.0; n];
        let mut ys = vec![0.0; n];
        let mut zs = vec![0.0; n];
        let mut cs = vec![0.0; n];
        for i in 0..n {
            xs[i] = next_f64() * 128.0 - 64.0;
            ys[i] = next_f64() * 64.0;
            zs[i] = next_f64() * 128.0 - 64.0;
            cs[i] = 0.5 + next_f64() * 4.0;
        }
        let buf = pack_soa(&xs, &ys, &zs, &cs, cap);

        for _ in 0..10_000 {
            let qx = next_f64() * 128.0 - 64.0;
            let qy = next_f64() * 64.0;
            let qz = next_f64() * 128.0 - 64.0;
            let qc = 0.5 + next_f64() * 2.0;
            let sse = eval_potential_soa_sse2(n, cap, qx, qy, qz, qc, &buf);
            #[cfg(target_arch = "x86_64")]
            if simd::has_avx2_fma() {
                let avx = unsafe { eval_potential_soa_avx2(n, cap, qx, qy, qz, qc, &buf) };
                let tol = sse.abs().max(1.0) * 1e-13;
                assert!((avx - sse).abs() <= tol, "avx={avx} sse={sse}");
            }
        }
    }
}
