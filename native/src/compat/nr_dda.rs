use crate::ffi::{
    read_f64_le, read_i32_le, write_f64_le, ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY,
};

pub fn batch_shielding_dda(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    if input.len() < 32 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let min_x = read_i32_le(input, 0);
    let min_y = read_i32_le(input, 4);
    let min_z = read_i32_le(input, 8);
    let sx = read_i32_le(input, 12);
    let sy = read_i32_le(input, 16);
    let sz = read_i32_le(input, 20);
    let class_count = read_i32_le(input, 24);
    let ray_count = read_i32_le(input, 28);

    if sx <= 0 || sy <= 0 || sz <= 0 || !(1..=255).contains(&class_count) || ray_count < 0 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let (ux, uy, uz) = (sx as usize, sy as usize, sz as usize);
    let total_cells = ux
        .checked_mul(uy)
        .and_then(|v| v.checked_mul(uz))
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let lut_bytes = (class_count as usize) * 16;
    let rays_off = 32usize + lut_bytes;
    let rays_bytes = (ray_count as usize)
        .checked_mul(48)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let grid_off = rays_off.checked_add(rays_bytes).ok_or(ERR_INVALID_ARGUMENT)?;
    let needed_in = grid_off.checked_add(total_cells).ok_or(ERR_INVALID_ARGUMENT)?;
    if input.len() < needed_in {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let needed_out = (ray_count as usize)
        .checked_mul(16)
        .ok_or(ERR_OUTPUT_CAPACITY)?;
    if output.len() < needed_out {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    let mut lut_x = Vec::with_capacity(class_count as usize);
    let mut lut_n = Vec::with_capacity(class_count as usize);
    for c in 0..(class_count as usize) {
        lut_x.push(read_f64_le(input, 32 + c * 16).max(0.0));
        lut_n.push(read_f64_le(input, 32 + c * 16 + 8).max(0.0));
    }

    let grid = &input[grid_off..grid_off + total_cells];
    let stride_y = ux * uz;

    for r in 0..(ray_count as usize) {
        let roff = rays_off + r * 48;
        let ox = read_f64_le(input, roff);
        let oy = read_f64_le(input, roff + 8);
        let oz = read_f64_le(input, roff + 16);
        let tx = read_f64_le(input, roff + 24);
        let ty = read_f64_le(input, roff + 32);
        let tz = read_f64_le(input, roff + 40);

        let dx = tx - ox;
        let dy = ty - oy;
        let dz = tz - oz;
        let total_dist = (dx * dx + dy * dy + dz * dz).sqrt();
        if !total_dist.is_finite() || total_dist < 1e-9 {
            write_f64_le(output, r * 16, 1.0);
            write_f64_le(output, r * 16 + 8, 1.0);
            continue;
        }

        let dir_x = dx / total_dist;
        let dir_y = dy / total_dist;
        let dir_z = dz / total_dist;

        let mut vx = ox.floor() as i32;
        let mut vy = oy.floor() as i32;
        let mut vz = oz.floor() as i32;

        let step_x = if dir_x >= 0.0 { 1 } else { -1 };
        let step_y = if dir_y >= 0.0 { 1 } else { -1 };
        let step_z = if dir_z >= 0.0 { 1 } else { -1 };

        let t_delta_x = if dir_x.abs() > 1e-12 { (1.0 / dir_x).abs() } else { f64::INFINITY };
        let t_delta_y = if dir_y.abs() > 1e-12 { (1.0 / dir_y).abs() } else { f64::INFINITY };
        let t_delta_z = if dir_z.abs() > 1e-12 { (1.0 / dir_z).abs() } else { f64::INFINITY };

        let mut t_max_x = if dir_x > 1e-12 {
            ((vx + 1) as f64 - ox) / dir_x
        } else if dir_x < -1e-12 {
            (ox - vx as f64) / (-dir_x)
        } else {
            f64::INFINITY
        };
        let mut t_max_y = if dir_y > 1e-12 {
            ((vy + 1) as f64 - oy) / dir_y
        } else if dir_y < -1e-12 {
            (oy - vy as f64) / (-dir_y)
        } else {
            f64::INFINITY
        };
        let mut t_max_z = if dir_z > 1e-12 {
            ((vz + 1) as f64 - oz) / dir_z
        } else if dir_z < -1e-12 {
            (oz - vz as f64) / (-dir_z)
        } else {
            f64::INFINITY
        };

        let mut t_cur = 0.0f64;
        let mut sum_x = 0.0f64;
        let mut sum_n = 0.0f64;

        for _ in 0..512 {
            let t_next = t_max_x.min(t_max_y).min(t_max_z).min(total_dist);
            let seg_len = (t_next - t_cur).max(0.0);

            let lx = vx - min_x;
            let ly = vy - min_y;
            let lz = vz - min_z;
            if lx >= 0 && lx < sx && ly >= 0 && ly < sy && lz >= 0 && lz < sz {
                let cls = grid[(lx as usize) + ux * (lz as usize) + stride_y * (ly as usize)] as usize;
                if cls > 0 && cls < class_count as usize {
                    sum_x += lut_x[cls] * seg_len;
                    sum_n += lut_n[cls] * seg_len;
                    if sum_x > 25.0 && sum_n > 25.0 {
                        break;
                    }
                }
            }

            if t_next >= total_dist - 1e-9 {
                break;
            }
            t_cur = t_next;
            if t_max_x <= t_max_y && t_max_x <= t_max_z {
                vx += step_x;
                t_max_x += t_delta_x;
            } else if t_max_y <= t_max_z {
                vy += step_y;
                t_max_y += t_delta_y;
            } else {
                vz += step_z;
                t_max_z += t_delta_z;
            }
        }

        write_f64_le(output, r * 16, (-sum_x).exp());
        write_f64_le(output, r * 16 + 8, (-sum_n).exp());
    }

    Ok(ray_count)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::write_i32_le;

    #[test]
    fn lead_wall_attenuates_exact_exponential() {
        let (sx, sy, sz) = (8, 3, 3);
        let class_count = 2usize;
        let ray_count = 1usize;
        let rays_off = 32 + class_count * 16;
        let grid_off = rays_off + ray_count * 48;
        let mut inp = vec![0u8; grid_off + sx * sy * sz];
        write_i32_le(&mut inp, 12, sx as i32);
        write_i32_le(&mut inp, 16, sy as i32);
        write_i32_le(&mut inp, 20, sz as i32);
        write_i32_le(&mut inp, 24, class_count as i32);
        write_i32_le(&mut inp, 28, 1);
        write_f64_le(&mut inp, 32 + 16, 2.0);
        write_f64_le(&mut inp, 32 + 24, 0.5);
        write_f64_le(&mut inp, rays_off, 0.5);
        write_f64_le(&mut inp, rays_off + 8, 1.5);
        write_f64_le(&mut inp, rays_off + 16, 1.5);
        write_f64_le(&mut inp, rays_off + 24, 6.5);
        write_f64_le(&mut inp, rays_off + 32, 1.5);
        write_f64_le(&mut inp, rays_off + 40, 1.5);
        inp[grid_off + 3 + sx + sx * sz] = 1;
        inp[grid_off + 4 + sx + sx * sz] = 1;

        let mut out = vec![0u8; 16];
        assert_eq!(batch_shielding_dda(&inp, &mut out).unwrap(), 1);
        assert!((read_f64_le(&out, 0) - (-4.0f64).exp()).abs() < 1e-11);
        assert!((read_f64_le(&out, 8) - (-1.0f64).exp()).abs() < 1e-11);
    }
}
