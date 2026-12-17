use crate::ffi::{
    read_f32_le, read_f64_le, read_i32_le, write_i32_le, write_u64_le, ERR_INVALID_ARGUMENT,
    ERR_OUTPUT_CAPACITY,
};
use crate::pool;
use rayon::prelude::*;
use rustc_hash::FxHashMap;
use std::f64::consts::PI;

const MAX_MK5_RAYS_PER_CALL: usize = 524_288;

pub fn march_mk5_rays(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    if input.len() < 64 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let ox = read_i32_le(input, 0) as f64 + 0.5;
    let oy = read_i32_le(input, 4) as f64 + 0.5;
    let oz = read_i32_le(input, 8) as f64 + 0.5;
    let strength = read_i32_le(input, 12);
    let radius = read_i32_le(input, 16);
    let min_x = read_i32_le(input, 20);
    let min_y = read_i32_le(input, 24);
    let min_z = read_i32_le(input, 28);
    let sx = read_i32_le(input, 32);
    let sy = read_i32_le(input, 36);
    let sz = read_i32_le(input, 40);
    let start_ray = read_i32_le(input, 44);
    let ray_count = read_i32_le(input, 48);
    let total_rays = read_i32_le(input, 52);
    let class_count = read_i32_le(input, 56);
    let table_len = read_i32_le(input, 60);

    if strength <= 0
        || radius <= 0
        || sx <= 0
        || sy <= 0
        || sz <= 0
        || start_ray < 0
        || ray_count < 0
        || ray_count as usize > MAX_MK5_RAYS_PER_CALL
        || total_rays <= 0
        || class_count <= 0
        || class_count > 255
        || table_len < radius
    {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let (ux, uy, uz) = (sx as usize, sy as usize, sz as usize);
    let total_cells = ux
        .checked_mul(uy)
        .and_then(|v| v.checked_mul(uz))
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let tables_elems = (class_count as usize)
        .checked_mul(table_len as usize)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let tables_bytes = tables_elems.checked_mul(8).ok_or(ERR_INVALID_ARGUMENT)?;
    let grid_off = 64usize
        .checked_add(tables_bytes)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let needed_in = grid_off
        .checked_add(total_cells)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if input.len() < needed_in {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let word_count = total_cells.div_ceil(64);
    let needed_out = word_count.checked_mul(8).ok_or(ERR_OUTPUT_CAPACITY)?;
    if output.len() < needed_out {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    let mut tables = Vec::with_capacity(tables_elems);
    for i in 0..tables_elems {
        tables.push(read_f64_le(input, 64 + i * 8));
    }
    let grid = &input[grid_off..grid_off + total_cells];
    let tlen = table_len as usize;
    let stride_y = ux * uz;
    let init_energy = (strength as f64) * 0.3;

    let golden_angle = PI * (3.0 - 5.0_f64.sqrt());
    let total_f = total_rays as f64;
    let end_ray = (start_ray + ray_count).min(total_rays);

    let march_chunk = |r_start: i32, r_end: i32| -> Vec<u64> {
        let mut local_bits = vec![0u64; word_count];
        for r in r_start..r_end {
            let y_dir = 1.0 - ((r as f64 + 0.5) * 2.0 / total_f);
            let radial = (1.0 - y_dir * y_dir).max(0.0).sqrt();
            let theta = golden_angle * (r as f64);
            let x_dir = theta.cos() * radial;
            let z_dir = theta.sin() * radial;

            let mut energy = init_energy;
            let mut px = ox;
            let mut py = oy;
            let mut pz = oz;

            for dist in 0..radius {
                let lx = (px.floor() as i32) - min_x;
                let ly = (py.floor() as i32) - min_y;
                let lz = (pz.floor() as i32) - min_z;
                if lx < 0 || lx >= sx || ly < 0 || ly >= sy || lz < 0 || lz >= sz {
                    break;
                }
                let idx = (lx as usize) + ux * (lz as usize) + stride_y * (ly as usize);
                let cls = grid[idx];
                if cls == 255 {
                    break;
                }
                if cls != 0 {
                    let cls_u = cls as usize;
                    if cls_u < class_count as usize {
                        let loss = tables[cls_u * tlen + (dist as usize)];
                        energy -= loss;
                        if energy <= 0.0 {
                            break;
                        }
                        local_bits[idx >> 6] |= 1u64 << (idx & 63);
                    }
                }
                px += x_dir;
                py += y_dir;
                pz += z_dir;
            }
        }
        local_bits
    };

    let merged_bits = if (end_ray - start_ray) >= 2048 {
        let chunk_sz = 2048i32;
        let ranges: Vec<(i32, i32)> = (start_ray..end_ray)
            .step_by(chunk_sz as usize)
            .map(|s| (s, (s + chunk_sz).min(end_ray)))
            .collect();
        pool::run_burst(|| {
            ranges
                .par_iter()
                .map(|&(s, e)| march_chunk(s, e))
                .reduce(
                    || vec![0u64; word_count],
                    |mut a, b| {
                        for (wa, wb) in a.iter_mut().zip(b.iter()) {
                            *wa |= *wb;
                        }
                        a
                    },
                )
        })
    } else {
        march_chunk(start_ray, end_ray)
    };

    let mut total_set = 0u32;
    for (i, &w) in merged_bits.iter().enumerate() {
        write_u64_le(output, i * 8, w);
        total_set = total_set.saturating_add(w.count_ones());
    }
    Ok(total_set as i32)
}

pub fn march_vnt_rays(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    if input.len() < 56 {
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
    let resolution = read_i32_le(input, 48);
    let ray_count = read_i32_le(input, 52);

    if sx <= 0 || sy <= 0 || sz <= 0 || !(2..=64).contains(&resolution) || ray_count <= 0 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let (ux, uy, uz) = (sx as usize, sy as usize, sz as usize);
    let total = ux
        .checked_mul(uy)
        .and_then(|v| v.checked_mul(uz))
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let res_off = 56usize
        .checked_add((ray_count as usize).checked_mul(4).ok_or(ERR_INVALID_ARGUMENT)?)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let needed_in = res_off
        .checked_add(total.checked_mul(4).ok_or(ERR_INVALID_ARGUMENT)?)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if input.len() < needed_in {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let mut atten = Vec::with_capacity(total);
    for i in 0..total {
        atten.push(read_f32_le(input, res_off + i * 4));
    }

    let stride_y = ux * uz;
    let mut hit_set: FxHashMap<usize, ()> = FxHashMap::with_capacity_and_hasher(512, Default::default());
    let denom = (resolution - 1) as f64;
    let mut r_idx = 0usize;

    for i in 0..resolution {
        for j in 0..resolution {
            for k in 0..resolution {
                if i != 0
                    && i != resolution - 1
                    && j != 0
                    && j != resolution - 1
                    && k != 0
                    && k != resolution - 1
                {
                    continue;
                }
                if r_idx >= ray_count as usize {
                    break;
                }
                let mut dx = (i as f64) / denom * 2.0 - 1.0;
                let mut dy = (j as f64) / denom * 2.0 - 1.0;
                let mut dz = (k as f64) / denom * 2.0 - 1.0;
                let len = (dx * dx + dy * dy + dz * dz).sqrt();
                dx /= len;
                dy /= len;
                dz /= len;

                let mut energy = read_f32_le(input, 56 + r_idx * 4);
                r_idx += 1;

                let mut px = ox;
                let mut py = oy;
                let mut pz = oz;
                while energy > 0.0 {
                    let lx = (px.floor() as i32) - min_x;
                    let ly = (py.floor() as i32) - min_y;
                    let lz = (pz.floor() as i32) - min_z;
                    if lx < 0 || lx >= sx || ly < 0 || ly >= sy || lz < 0 || lz >= sz {
                        break;
                    }
                    let idx = (lx as usize) + ux * (lz as usize) + stride_y * (ly as usize);
                    let a = atten[idx];
                    if a >= 0.0 {
                        energy -= a;
                        if energy > 0.0 {
                            hit_set.insert(idx, ());
                        }
                    }
                    px += dx * 0.3;
                    py += dy * 0.3;
                    pz += dz * 0.3;
                    energy -= 0.225_000_01f32;
                }
            }
        }
    }

    let max_out = output.len() / 4;
    if hit_set.len() > max_out {
        return Err(ERR_OUTPUT_CAPACITY);
    }
    let mut sorted_hits: Vec<usize> = hit_set.into_keys().collect();
    sorted_hits.sort_unstable();
    for (out_i, idx) in sorted_hits.iter().enumerate() {
        let ly = idx / stride_y;
        let rem = idx % stride_y;
        let lz = rem / ux;
        let lx = rem % ux;
        let packed = (lx as i32) | ((ly as i32) << 10) | ((lz as i32) << 20);
        write_i32_le(output, out_i * 4, packed);
    }
    Ok(sorted_hits.len() as i32)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::write_f64_le;

    #[test]
    fn mk5_raymarch_carves_sphere_and_stops_at_bedrock() {
        let (sx, sy, sz) = (17, 17, 17);
        let radius = 8;
        let class_count = 2;
        let table_len = 9;
        let grid_off = 64 + class_count * table_len * 8;
        let mut input = vec![0u8; grid_off + sx * sy * sz];
        write_i32_le(&mut input, 0, 8);
        write_i32_le(&mut input, 4, 8);
        write_i32_le(&mut input, 8, 8);
        write_i32_le(&mut input, 12, 20);
        write_i32_le(&mut input, 16, radius);
        write_i32_le(&mut input, 20, 0);
        write_i32_le(&mut input, 24, 0);
        write_i32_le(&mut input, 28, 0);
        write_i32_le(&mut input, 32, sx as i32);
        write_i32_le(&mut input, 36, sy as i32);
        write_i32_le(&mut input, 40, sz as i32);
        write_i32_le(&mut input, 44, 0);
        write_i32_le(&mut input, 48, 2500);
        write_i32_le(&mut input, 52, 2500);
        write_i32_le(&mut input, 56, class_count as i32);
        write_i32_le(&mut input, 60, table_len as i32);

        for d in 0..table_len {
            write_f64_le(&mut input, 64 + (table_len + d) * 8, 1.0);
        }
        for ly in 0..sy {
            for lz in 0..sz {
                for lx in 0..sx {
                    let idx = lx + sx * lz + sx * sz * ly;
                    input[grid_off + idx] = if ly == 5 { 255 } else { 1 };
                }
            }
        }

        let mut out = vec![0u8; (sx * sy * sz).div_ceil(64) * 8];
        let carved = march_mk5_rays(&input, &mut out).unwrap();
        assert!(carved > 100);
        for lz in 0..sz {
            for lx in 0..sx {
                let idx = lx + sx * lz + sx * sz * 5;
                let w = crate::ffi::read_u64_le(&out, (idx >> 6) * 8);
                assert_eq!((w >> (idx & 63)) & 1, 0, "Bedrock plane must stay intact");
            }
        }
    }
}
