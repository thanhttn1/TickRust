use crate::ffi::{
    read_f64_le, read_u32_le, write_f64_le, write_i32_le, ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY,
};
use rustc_hash::FxHashMap;

pub const ENTITY_RECORD_BYTES: usize = 56;
pub const PUSH_RESULT_BYTES: usize = 20;

pub const FLAG_PUSHABLE: u32 = 1 << 0;
pub const FLAG_LIVING: u32 = 1 << 1;

const CELL_SHIFT: f64 = 0.5;

#[inline]
fn cell_key(cx: i32, cy: i32, cz: i32) -> i64 {
    ((cx as i64 & 0x3F_FFFF) << 42)
        | ((cz as i64 & 0x3F_FFFF) << 20)
        | (cy as i64 & 0xF_FFFF)
}

pub fn solve_entity_push_batch(count: usize, input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    if count == 0 {
        return Ok(0);
    }
    let needed_in = count
        .checked_mul(ENTITY_RECORD_BYTES)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let needed_out = count
        .checked_mul(PUSH_RESULT_BYTES)
        .ok_or(ERR_OUTPUT_CAPACITY)?;
    if input.len() < needed_in {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if output.len() < needed_out {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    let mut min_x = Vec::with_capacity(count);
    let mut min_y = Vec::with_capacity(count);
    let mut min_z = Vec::with_capacity(count);
    let mut max_x = Vec::with_capacity(count);
    let mut max_y = Vec::with_capacity(count);
    let mut max_z = Vec::with_capacity(count);
    let mut flags = Vec::with_capacity(count);

    let mut grid: FxHashMap<i64, Vec<u32>> = FxHashMap::with_capacity_and_hasher(count * 2, Default::default());

    for i in 0..count {
        let off = i * ENTITY_RECORD_BYTES;
        let x0 = read_f64_le(input, off);
        let y0 = read_f64_le(input, off + 8);
        let z0 = read_f64_le(input, off + 16);
        let x1 = read_f64_le(input, off + 24);
        let y1 = read_f64_le(input, off + 32);
        let z1 = read_f64_le(input, off + 40);
        let fl = read_u32_le(input, off + 48);

        min_x.push(x0);
        min_y.push(y0);
        min_z.push(z0);
        max_x.push(x1);
        max_y.push(y1);
        max_z.push(z1);
        flags.push(fl);

        if (fl & FLAG_PUSHABLE) == 0
            || !x0.is_finite()
            || !y0.is_finite()
            || !z0.is_finite()
            || !x1.is_finite()
            || !y1.is_finite()
            || !z1.is_finite()
        {
            continue;
        }

        let cx0 = (x0 * CELL_SHIFT).floor() as i32;
        let cy0 = (y0 * CELL_SHIFT).floor() as i32;
        let cz0 = (z0 * CELL_SHIFT).floor() as i32;
        let cx1 = (x1 * CELL_SHIFT).floor() as i32;
        let cy1 = (y1 * CELL_SHIFT).floor() as i32;
        let cz1 = (z1 * CELL_SHIFT).floor() as i32;

        let cx1 = cx1.min(cx0.saturating_add(4));
        let cy1 = cy1.min(cy0.saturating_add(4));
        let cz1 = cz1.min(cz0.saturating_add(4));

        for cx in cx0..=cx1 {
            for cy in cy0..=cy1 {
                for cz in cz0..=cz1 {
                    grid.entry(cell_key(cx, cy, cz))
                        .or_default()
                        .push(i as u32);
                }
            }
        }
    }

    let mut seen_stamp = vec![0u32; count];
    let mut stamp = 0u32;

    for i in 0..count {
        let out_off = i * PUSH_RESULT_BYTES;
        if (flags[i] & FLAG_PUSHABLE) == 0 {
            write_f64_le(output, out_off, 0.0);
            write_f64_le(output, out_off + 8, 0.0);
            write_i32_le(output, out_off + 16, 0);
            continue;
        }

        let x0 = min_x[i];
        let y0 = min_y[i];
        let z0 = min_z[i];
        let x1 = max_x[i];
        let y1 = max_y[i];
        let z1 = max_z[i];
        if !x0.is_finite() || !x1.is_finite() {
            write_f64_le(output, out_off, 0.0);
            write_f64_le(output, out_off + 8, 0.0);
            write_i32_le(output, out_off + 16, 0);
            continue;
        }

        let ix = (x0 + x1) * 0.5;
        let iz = (z0 + z1) * 0.5;

        stamp = stamp.wrapping_add(1);
        if stamp == 0 {
            seen_stamp.fill(0);
            stamp = 1;
        }
        seen_stamp[i] = stamp;

        let cx0 = (x0 * CELL_SHIFT).floor() as i32;
        let cy0 = (y0 * CELL_SHIFT).floor() as i32;
        let cz0 = (z0 * CELL_SHIFT).floor() as i32;
        let cx1 = ((x1 * CELL_SHIFT).floor() as i32).min(cx0.saturating_add(4));
        let cy1 = ((y1 * CELL_SHIFT).floor() as i32).min(cy0.saturating_add(4));
        let cz1 = ((z1 * CELL_SHIFT).floor() as i32).min(cz0.saturating_add(4));

        let mut acc_dx = 0.0f64;
        let mut acc_dz = 0.0f64;
        let mut cram = 0i32;

        for cx in cx0..=cx1 {
            for cy in cy0..=cy1 {
                for cz in cz0..=cz1 {
                    let Some(bucket) = grid.get(&cell_key(cx, cy, cz)) else {
                        continue;
                    };
                    for &ju32 in bucket {
                        let j = ju32 as usize;
                        if seen_stamp[j] == stamp {
                            continue;
                        }
                        seen_stamp[j] = stamp;

                        if x0 < max_x[j]
                            && x1 > min_x[j]
                            && y0 < max_y[j]
                            && y1 > min_y[j]
                            && z0 < max_z[j]
                            && z1 > min_z[j]
                        {
                            cram += 1;
                            let jx = (min_x[j] + max_x[j]) * 0.5;
                            let jz = (min_z[j] + max_z[j]) * 0.5;
                            let mut d0 = jx - ix;
                            let mut d1 = jz - iz;
                            let mut d2 = d0.abs().max(d1.abs());
                            if d2 >= 0.01 {
                                d2 = d2.sqrt();
                                d0 /= d2;
                                d1 /= d2;
                                let mut d3 = 1.0 / d2;
                                if d3 > 1.0 {
                                    d3 = 1.0;
                                }
                                d0 *= d3;
                                d1 *= d3;
                                d0 *= 0.05;
                                d1 *= 0.05;
                                acc_dx -= d0;
                                acc_dz -= d1;
                            }
                        }
                    }
                }
            }
        }

        write_f64_le(output, out_off, acc_dx);
        write_f64_le(output, out_off + 8, acc_dz);
        write_i32_le(output, out_off + 16, cram);
    }

    Ok(count as i32)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::{read_i32_le, write_u32_le};

    #[test]
    fn two_overlapping_entities_push_symmetrically() {
        let mut input = vec![0u8; 2 * ENTITY_RECORD_BYTES];
        write_f64_le(&mut input, 0, 0.0);
        write_f64_le(&mut input, 8, 0.0);
        write_f64_le(&mut input, 16, 0.0);
        write_f64_le(&mut input, 24, 0.6);
        write_f64_le(&mut input, 32, 1.8);
        write_f64_le(&mut input, 40, 0.6);
        write_u32_le(&mut input, 48, FLAG_PUSHABLE | FLAG_LIVING);

        let o = ENTITY_RECORD_BYTES;
        write_f64_le(&mut input, o, 0.3);
        write_f64_le(&mut input, o + 8, 0.0);
        write_f64_le(&mut input, o + 16, 0.0);
        write_f64_le(&mut input, o + 24, 0.9);
        write_f64_le(&mut input, o + 32, 1.8);
        write_f64_le(&mut input, o + 40, 0.6);
        write_u32_le(&mut input, o + 48, FLAG_PUSHABLE | FLAG_LIVING);

        let mut output = vec![0u8; 2 * PUSH_RESULT_BYTES];
        let solved = solve_entity_push_batch(2, &input, &mut output).unwrap();
        assert_eq!(solved, 2);

        let dx0 = read_f64_le(&output, 0);
        let dx1 = read_f64_le(&output, PUSH_RESULT_BYTES);
        assert!(dx0 < 0.0);
        assert!((dx0 + dx1).abs() < 1e-12);
        assert_eq!(read_i32_le(&output, 16), 1);
        assert_eq!(read_i32_le(&output, PUSH_RESULT_BYTES + 16), 1);
    }
}
