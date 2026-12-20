use crate::ffi::{
    read_f32_le, read_f64_le, read_i32_le, write_i32_le, ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY,
};
use crate::simd;
use std::cell::RefCell;
use std::sync::OnceLock;

const MAX_EXPLOSION_DIM: i32 = 256;
const MAX_EXPLOSION_CELLS: usize = 64 * 64 * 64;
const RAY_COUNT_VANILLA: usize = 1352;
const RES_OFFSET: usize = 48 + RAY_COUNT_VANILLA * 4;

static RAY_DIRS: OnceLock<[(f64, f64, f64); RAY_COUNT_VANILLA]> = OnceLock::new();

thread_local! {
    static BLOWN_SCRATCH: RefCell<Vec<u64>> = RefCell::new(Vec::with_capacity(512));
}

pub fn shrink_tls_scratch() {
    BLOWN_SCRATCH.with(|c| {
        let mut v = c.borrow_mut();
        v.clear();
        v.shrink_to_fit();
    });
}

fn ray_dirs() -> &'static [(f64, f64, f64); RAY_COUNT_VANILLA] {
    RAY_DIRS.get_or_init(|| {
        let mut dirs = [(0.0f64, 0.0f64, 0.0f64); RAY_COUNT_VANILLA];
        let mut idx = 0usize;
        for j in 0..16 {
            for k in 0..16 {
                for l in 0..16 {
                    if j != 0 && j != 15 && k != 0 && k != 15 && l != 0 && l != 15 {
                        continue;
                    }
                    let d0 = (j as f64) / 15.0 * 2.0 - 1.0;
                    let d1 = (k as f64) / 15.0 * 2.0 - 1.0;
                    let d2 = (l as f64) / 15.0 * 2.0 - 1.0;
                    let d3 = (d0 * d0 + d1 * d1 + d2 * d2).sqrt();
                    dirs[idx] = (d0 / d3, d1 / d3, d2 / d3);
                    idx += 1;
                }
            }
        }
        dirs
    })
}

pub fn march_explosion_rays(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    #[cfg(target_arch = "x86_64")]
    if simd::has_avx2_fma() {
        return unsafe { march_explosion_rays_avx2(input, output) };
    }
    march_explosion_rays_sse2(input, output)
}

type ExplosionHeader<'a> = (f64, f64, f64, i32, i32, i32, i32, i32, i32, usize, &'a [u8]);

#[inline(always)]
fn parse_header_and_validate(input: &[u8]) -> Result<ExplosionHeader<'_>, i32> {
    if input.len() < RES_OFFSET {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let ox = read_f64_le(input, 0);
    let oy = read_f64_le(input, 8);
    let oz = read_f64_le(input, 16);
    let min_x = read_i32_le(input, 24);
    let min_y = read_i32_le(input, 28);
    let min_z = read_i32_le(input, 32);
    let sx = read_i32_le(input, 36);
    let sy = read_i32_le(input, 40);
    let sz = read_i32_le(input, 44);

    if sx <= 0
        || sy <= 0
        || sz <= 0
        || sx > MAX_EXPLOSION_DIM
        || sy > MAX_EXPLOSION_DIM
        || sz > MAX_EXPLOSION_DIM
        || !ox.is_finite()
        || !oy.is_finite()
        || !oz.is_finite()
    {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let (ux, uy, uz) = (sx as usize, sy as usize, sz as usize);
    let total = ux
        .checked_mul(uy)
        .and_then(|v| v.checked_mul(uz))
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if total == 0 || total > MAX_EXPLOSION_CELLS {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let atten_bytes_len = total.checked_mul(4).ok_or(ERR_INVALID_ARGUMENT)?;
    let needed_in = RES_OFFSET
        .checked_add(atten_bytes_len)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if input.len() < needed_in {
        return Err(ERR_INVALID_ARGUMENT);
    }
    for i in 0..RAY_COUNT_VANILLA {
        let e = read_f32_le(input, 48 + i * 4);
        if !e.is_finite() {
            return Err(ERR_INVALID_ARGUMENT);
        }
    }
    Ok((
        ox,
        oy,
        oz,
        min_x,
        min_y,
        min_z,
        sx,
        sy,
        sz,
        total,
        &input[RES_OFFSET..RES_OFFSET + atten_bytes_len],
    ))
}

#[inline(always)]
fn emit_blown_coords(
    blown: &[u64],
    total: usize,
    ux: usize,
    stride_y: usize,
    output: &mut [u8],
) -> Result<i32, i32> {
    let max_out = output.len() / 4;
    let mut written = 0usize;
    for (wi, &word0) in blown.iter().enumerate() {
        let mut word = word0;
        while word != 0 {
            let bit = word.trailing_zeros() as usize;
            word &= word - 1;
            let idx = (wi << 6) | bit;
            if idx >= total {
                break;
            }
            if written >= max_out {
                return Err(ERR_OUTPUT_CAPACITY);
            }
            let ly = idx / stride_y;
            let rem = idx - ly * stride_y;
            let lz = rem / ux;
            let lx = rem - lz * ux;
            let packed = (lx as i32) | ((ly as i32) << 8) | ((lz as i32) << 16);
            write_i32_le(output, written * 4, packed);
            written += 1;
        }
    }
    Ok(written as i32)
}

pub fn march_explosion_rays_sse2(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    let (ox, oy, oz, min_x, min_y, min_z, sx, sy, sz, total, atten_bytes) =
        parse_header_and_validate(input)?;
    let (ux, uz) = (sx as usize, sz as usize);
    let stride_y = ux * uz;
    let word_count = total.div_ceil(64);
    let dirs = ray_dirs();

    BLOWN_SCRATCH.with(|cell| {
        let mut blown = cell.borrow_mut();
        if blown.len() < word_count {
            blown.resize(word_count, 0);
        }
        blown[..word_count].fill(0);

        for (ray_idx, &(d0, d1, d2)) in dirs.iter().enumerate() {
            let mut f = read_f32_le(input, 48 + ray_idx * 4);
            let step_x = d0 * 0.3;
            let step_y = d1 * 0.3;
            let step_z = d2 * 0.3;
            let mut d4 = ox;
            let mut d6 = oy;
            let mut d8 = oz;

            while f > 0.0 {
                let bx = simd::floor_to_i32_sse2(d4);
                let by = simd::floor_to_i32_sse2(d6);
                let bz = simd::floor_to_i32_sse2(d8);
                let Some(lx) = bx.checked_sub(min_x) else {
                    break;
                };
                let Some(ly) = by.checked_sub(min_y) else {
                    break;
                };
                let Some(lz) = bz.checked_sub(min_z) else {
                    break;
                };
                if lx < 0 || lx >= sx || ly < 0 || ly >= sy || lz < 0 || lz >= sz {
                    break;
                }
                let idx = (lx as usize) + ux * (lz as usize) + stride_y * (ly as usize);
                let a = read_f32_le(atten_bytes, idx * 4);
                // NaN is the air sentinel; finite negative resistances are valid modded blocks.
                if !a.is_nan() {
                    if a.is_infinite() {
                        if a.is_sign_negative() {
                            return Err(ERR_INVALID_ARGUMENT);
                        }
                        break;
                    }
                    f -= a;
                    if f > 0.0 {
                        blown[idx >> 6] |= 1u64 << (idx & 63);
                    }
                }
                d4 += step_x;
                d6 += step_y;
                d8 += step_z;
                f -= 0.225_000_01f32;
            }
        }
        emit_blown_coords(&blown[..word_count], total, ux, stride_y, output)
    })
}

/// # Safety
/// Caller must verify AVX2 and FMA support via `simd::has_avx2_fma()`.
#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2", enable = "fma")]
pub unsafe fn march_explosion_rays_avx2(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    let (ox, oy, oz, min_x, min_y, min_z, sx, sy, sz, total, atten_bytes) =
        parse_header_and_validate(input)?;
    let (ux, uz) = (sx as usize, sz as usize);
    let stride_y = ux * uz;
    let word_count = total.div_ceil(64);
    let dirs = ray_dirs();

    BLOWN_SCRATCH.with(|cell| {
        let mut blown = cell.borrow_mut();
        if blown.len() < word_count {
            blown.resize(word_count, 0);
        }
        blown[..word_count].fill(0);

        let blown_ptr = blown.as_mut_ptr();
        let atten_ptr = atten_bytes.as_ptr();

        for (ray_idx, &(d0, d1, d2)) in dirs.iter().enumerate() {
            let mut f = read_f32_le(input, 48 + ray_idx * 4);
            let step_x = d0 * 0.3;
            let step_y = d1 * 0.3;
            let step_z = d2 * 0.3;
            let mut d4 = ox;
            let mut d6 = oy;
            let mut d8 = oz;

            while f > 0.0 {
                // Hardware vroundsd: zero external ucrtbase!floor calls.
                let bx = simd::floor_to_i32_avx2(d4);
                let by = simd::floor_to_i32_avx2(d6);
                let bz = simd::floor_to_i32_avx2(d8);
                let Some(lx) = bx.checked_sub(min_x) else {
                    break;
                };
                let Some(ly) = by.checked_sub(min_y) else {
                    break;
                };
                let Some(lz) = bz.checked_sub(min_z) else {
                    break;
                };
                if (lx as u32) >= (sx as u32)
                    || (ly as u32) >= (sy as u32)
                    || (lz as u32) >= (sz as u32)
                {
                    break;
                }
                let idx = (lx as usize) + ux * (lz as usize) + stride_y * (ly as usize);
                let a = f32::from_le_bytes(*(atten_ptr.add(idx * 4) as *const [u8; 4]));
                if !a.is_nan() {
                    if a.is_infinite() {
                        if a.is_sign_negative() {
                            return Err(ERR_INVALID_ARGUMENT);
                        }
                        break;
                    }
                    f -= a;
                    if f > 0.0 {
                        *blown_ptr.add(idx >> 6) |= 1u64 << (idx & 63);
                    }
                }
                d4 += step_x;
                d6 += step_y;
                d8 += step_z;
                f -= 0.225_000_01f32;
            }
        }
        emit_blown_coords(&blown[..word_count], total, ux, stride_y, output)
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::{write_f32_le, write_f64_le};

    fn make_test_grid(sx: usize, sy: usize, sz: usize, neg_res_block: bool) -> Vec<u8> {
        let mut input = vec![0u8; RES_OFFSET + sx * sy * sz * 4];
        write_f64_le(&mut input, 0, (sx / 2) as f64 + 0.5);
        write_f64_le(&mut input, 8, (sy / 2) as f64 + 0.5);
        write_f64_le(&mut input, 16, (sz / 2) as f64 + 0.5);
        write_i32_le(&mut input, 24, 0);
        write_i32_le(&mut input, 28, 0);
        write_i32_le(&mut input, 32, 0);
        write_i32_le(&mut input, 36, sx as i32);
        write_i32_le(&mut input, 40, sy as i32);
        write_i32_le(&mut input, 44, sz as i32);
        for i in 0..RAY_COUNT_VANILLA {
            write_f32_le(&mut input, 48 + i * 4, 4.0 + ((i % 7) as f32) * 0.2);
        }
        for ly in 0..sy {
            for lz in 0..sz {
                for lx in 0..sx {
                    let idx = lx + sx * lz + sx * sz * ly;
                    let a = if ly == sy / 2 - 1 {
                        1_000_000.0f32
                    } else if lx == sx / 2 && ly == sy / 2 && lz == sz / 2 {
                        f32::NAN
                    } else if neg_res_block && lx == sx / 2 + 1 && ly == sy / 2 && lz == sz / 2 {
                        -0.06f32
                    } else {
                        (0.5f32 + 0.3f32) * 0.3f32
                    };
                    write_f32_le(&mut input, RES_OFFSET + idx * 4, a);
                }
            }
        }
        input
    }

    #[test]
    fn explosion_destroys_dirt_stops_at_bedrock_and_handles_negative_resistance() {
        let input = make_test_grid(17, 17, 17, true);
        let mut out = vec![0u8; 65536];
        let destroyed = march_explosion_rays(&input, &mut out).unwrap();
        assert!(destroyed > 50);
        let mut hit_neg = false;
        let mut hit_air_origin = false;
        for i in 0..(destroyed as usize) {
            let p = read_i32_le(&out, i * 4);
            let lx = p & 0xFF;
            let ly = (p >> 8) & 0xFF;
            let lz = (p >> 16) & 0xFF;
            assert_ne!(ly, 7, "Bedrock floor must never be destroyed");
            if lx == 9 && ly == 8 && lz == 8 {
                hit_neg = true;
            }
            if lx == 8 && ly == 8 && lz == 8 {
                hit_air_origin = true;
            }
        }
        assert!(
            hit_neg,
            "Modded negative-resistance block must be destroyed"
        );
        assert!(
            !hit_air_origin,
            "NaN air origin must never be marked destroyed"
        );
    }

    #[test]
    fn explosion_avx2_matches_sse2_bit_exact() {
        let input = make_test_grid(25, 25, 25, true);
        let mut out_sse = vec![0u8; 25 * 25 * 25 * 4];
        let mut out_avx = vec![0u8; 25 * 25 * 25 * 4];
        let n_sse = march_explosion_rays_sse2(&input, &mut out_sse).unwrap();
        #[cfg(target_arch = "x86_64")]
        if simd::has_avx2_fma() {
            let n_avx = unsafe { march_explosion_rays_avx2(&input, &mut out_avx).unwrap() };
            assert_eq!(n_avx, n_sse);
            assert_eq!(
                &out_avx[..(n_avx as usize) * 4],
                &out_sse[..(n_sse as usize) * 4]
            );
        }
    }

    #[test]
    fn explosion_rejects_dim_over_256_and_non_finite_origin() {
        let mut bad_dim = vec![0u8; RES_OFFSET + 300 * 4];
        write_f64_le(&mut bad_dim, 0, 1.0);
        write_f64_le(&mut bad_dim, 8, 1.0);
        write_f64_le(&mut bad_dim, 16, 1.0);
        write_i32_le(&mut bad_dim, 36, 300);
        write_i32_le(&mut bad_dim, 40, 1);
        write_i32_le(&mut bad_dim, 44, 1);
        let mut out = vec![0u8; 4096];
        assert_eq!(
            march_explosion_rays(&bad_dim, &mut out),
            Err(ERR_INVALID_ARGUMENT)
        );

        let mut bad_nan = make_test_grid(5, 5, 5, false);
        write_f64_le(&mut bad_nan, 0, f64::NAN);
        assert_eq!(
            march_explosion_rays(&bad_nan, &mut out),
            Err(ERR_INVALID_ARGUMENT)
        );
    }
}
