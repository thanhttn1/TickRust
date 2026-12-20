use std::sync::OnceLock;

#[derive(Clone, Copy)]
pub struct KernelDispatch {
    pub avx2_fma: bool,
}

static DISPATCH: OnceLock<KernelDispatch> = OnceLock::new();

#[inline]
pub fn dispatch() -> &'static KernelDispatch {
    DISPATCH.get_or_init(|| {
        #[cfg(target_arch = "x86_64")]
        let avx2_fma = std::arch::is_x86_feature_detected!("avx2")
            && std::arch::is_x86_feature_detected!("fma");
        #[cfg(not(target_arch = "x86_64"))]
        let avx2_fma = false;
        KernelDispatch { avx2_fma }
    })
}

#[inline]
pub fn has_avx2_fma() -> bool {
    dispatch().avx2_fma
}

// Inline SSE2 floor avoiding external ucrtbase!floor calls across normal MC coordinates.
#[inline(always)]
pub fn floor_f64_sse2(x: f64) -> f64 {
    if !x.is_finite() || x == 0.0 || x.abs() >= 4_503_599_627_370_496.0 {
        return x;
    }
    let t = x as i64 as f64;
    if x < t {
        t - 1.0
    } else {
        t
    }
}

#[inline(always)]
pub fn floor_to_i32_sse2(x: f64) -> i32 {
    floor_f64_sse2(x) as i32
}

/// # Safety
/// Caller must verify AVX2 and FMA support via `has_avx2_fma()`.
#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2", enable = "fma")]
#[inline]
pub unsafe fn floor_f64_avx2(x: f64) -> f64 {
    use std::arch::x86_64::{_mm_cvtsd_f64, _mm_floor_sd, _mm_set_sd};
    let v = _mm_set_sd(x);
    _mm_cvtsd_f64(_mm_floor_sd(v, v))
}

/// # Safety
/// Caller must verify AVX2 and FMA support via `has_avx2_fma()`.
#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2", enable = "fma")]
#[inline]
pub unsafe fn floor_to_i32_avx2(x: f64) -> i32 {
    floor_f64_avx2(x) as i32
}

#[inline(always)]
pub fn hypot_fast_f64(a: f64, b: f64) -> f64 {
    (a * a + b * b).sqrt()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn floor_sse2_and_avx2_match_std_bit_exact() {
        let edges = [
            0.0,
            -0.0,
            1e-15,
            -1e-15,
            0.5,
            -0.5,
            1.0,
            -1.0,
            1.999999999,
            -1.000000001,
            30_000_000.25,
            -30_000_000.25,
            4_503_599_627_370_495.0,
            4_503_599_627_370_496.0,
            -4_503_599_627_370_496.0,
            f64::INFINITY,
            f64::NEG_INFINITY,
            f64::NAN,
        ];
        let mut seed = 0x517C_C1B7_2722_0A95u64;
        for i in 0..10_000 {
            let x = if i < edges.len() {
                edges[i]
            } else {
                seed = seed
                    .wrapping_mul(6364136223846793005)
                    .wrapping_add(1442695040888963407);
                let frac = ((seed >> 11) as f64) * (1.0 / ((1u64 << 53) as f64));
                (frac - 0.5) * 60_000_000.0
            };
            let std_v = x.floor();
            let sse_v = floor_f64_sse2(x);
            if std_v.is_nan() {
                assert!(sse_v.is_nan());
            } else {
                assert_eq!(sse_v.to_bits(), std_v.to_bits(), "sse2 mismatch on {x}");
            }
            #[cfg(target_arch = "x86_64")]
            if has_avx2_fma() {
                let avx_v = unsafe { floor_f64_avx2(x) };
                if std_v.is_nan() {
                    assert!(avx_v.is_nan());
                } else {
                    assert_eq!(avx_v.to_bits(), std_v.to_bits(), "avx2 mismatch on {x}");
                }
            }
        }
    }
}
