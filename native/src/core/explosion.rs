use crate::ffi::{
    read_f32_le, read_f64_le, read_i32_le, write_i32_le, ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY,
};
use std::cell::RefCell;
use std::sync::OnceLock;

const MAX_EXPLOSION_CELLS: usize = 64 * 64 * 64;
// 16x16x6 shell = 1352 rays; LE: [ox..oz:f64][min:i32x3][dim:i32x3][rays:f32x1352][atten:f32*N]
const RAY_COUNT_VANILLA: usize = 1352;

static RAY_DIRS: OnceLock<[(f64, f64, f64); RAY_COUNT_VANILLA]> = OnceLock::new();

thread_local! {
    static BLOWN_SCRATCH: RefCell<Vec<u8>> = RefCell::new(Vec::with_capacity(1024));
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
    let res_off = 48 + RAY_COUNT_VANILLA * 4;
    if input.len() < res_off {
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

    if sx <= 0 || sy <= 0 || sz <= 0 || !ox.is_finite() || !oy.is_finite() || !oz.is_finite() {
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
    let needed_in = res_off
        .checked_add(atten_bytes_len)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if input.len() < needed_in {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let atten_bytes = &input[res_off..res_off + atten_bytes_len];
    let dirs = ray_dirs();
    let stride_z = ux;
    let stride_y = ux * uz;
    let bitset_len = total.div_ceil(8);

    BLOWN_SCRATCH.with(|cell| {
        let mut blown = cell.borrow_mut();
        if blown.len() < bitset_len {
            blown.resize(bitset_len, 0);
        }
        blown[..bitset_len].fill(0);

        for (ray_idx, &(d0, d1, d2)) in dirs.iter().enumerate() {
            let mut f = read_f32_le(input, 48 + ray_idx * 4);
            let mut d4 = ox;
            let mut d6 = oy;
            let mut d8 = oz;

            while f > 0.0 {
                let bx = d4.floor() as i32;
                let by = d6.floor() as i32;
                let bz = d8.floor() as i32;
                let lx = bx - min_x;
                let ly = by - min_y;
                let lz = bz - min_z;
                if lx < 0 || lx >= sx || ly < 0 || ly >= sy || lz < 0 || lz >= sz {
                    break;
                }
                let idx = (lx as usize) + stride_z * (lz as usize) + stride_y * (ly as usize);
                let a = read_f32_le(atten_bytes, idx * 4);
                if a >= 0.0 {
                    f -= a;
                    if f > 0.0 {
                        blown[idx >> 3] |= 1u8 << (idx & 7);
                    }
                }
                d4 += d0 * 0.3;
                d6 += d1 * 0.3;
                d8 += d2 * 0.3;
                f -= 0.225_000_01f32;
            }
        }

        let max_out = output.len() / 4;
        let mut written = 0usize;
        for ly in 0..uy {
            for lz in 0..uz {
                let base = ly * stride_y + lz * stride_z;
                for lx in 0..ux {
                    let idx = base + lx;
                    if (blown[idx >> 3] & (1u8 << (idx & 7))) != 0 {
                        if written >= max_out {
                            return Err(ERR_OUTPUT_CAPACITY);
                        }
                        let packed = (lx as i32) | ((ly as i32) << 8) | ((lz as i32) << 16);
                        write_i32_le(output, written * 4, packed);
                        written += 1;
                    }
                }
            }
        }
        Ok(written as i32)
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::{write_f32_le, write_f64_le};

    #[test]
    fn explosion_destroys_dirt_and_stops_at_bedrock() {
        let (sx, sy, sz) = (17, 17, 17);
        let res_off = 48 + RAY_COUNT_VANILLA * 4;
        let mut input = vec![0u8; res_off + sx * sy * sz * 4];
        write_f64_le(&mut input, 0, 8.5);
        write_f64_le(&mut input, 8, 8.5);
        write_f64_le(&mut input, 16, 8.5);
        write_i32_le(&mut input, 24, 0);
        write_i32_le(&mut input, 28, 0);
        write_i32_le(&mut input, 32, 0);
        write_i32_le(&mut input, 36, sx as i32);
        write_i32_le(&mut input, 40, sy as i32);
        write_i32_le(&mut input, 44, sz as i32);
        for i in 0..RAY_COUNT_VANILLA {
            write_f32_le(&mut input, 48 + i * 4, 4.0);
        }
        for ly in 0..sy {
            for lz in 0..sz {
                for lx in 0..sx {
                    let idx = lx + sx * lz + sx * sz * ly;
                    let a = if ly == 7 {
                        1_000_000.0f32
                    } else if lx == 8 && ly == 8 && lz == 8 {
                        -1.0f32
                    } else {
                        (0.5f32 + 0.3f32) * 0.3f32
                    };
                    write_f32_le(&mut input, res_off + idx * 4, a);
                }
            }
        }
        let mut out = vec![0u8; 65536];
        let destroyed = march_explosion_rays(&input, &mut out).unwrap();
        assert!(destroyed > 50);
        for i in 0..(destroyed as usize) {
            let p = read_i32_le(&out, i * 4);
            let ly = (p >> 8) & 0xFF;
            assert_ne!(ly, 7, "Bedrock floor must never be destroyed");
        }
    }
}
