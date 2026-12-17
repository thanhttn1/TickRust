use crate::ffi::{read_i32_le, write_i32_le, ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY};

const MAX_FLOOD_CELLS: usize = 128 * 128 * 128;

pub fn run_floodfill_3d(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    if input.len() < 36 || output.len() < 8 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let sx = read_i32_le(input, 0);
    let sy = read_i32_le(input, 4);
    let sz = read_i32_le(input, 8);
    let ox = read_i32_le(input, 12);
    let oy = read_i32_le(input, 16);
    let oz = read_i32_le(input, 20);
    let max_blocks = read_i32_le(input, 24).clamp(1, 262_144) as usize;
    let max_radius_sq = read_i32_le(input, 28);
    let mode = read_i32_le(input, 32);

    if sx <= 0 || sy <= 0 || sz <= 0 || ox < 0 || ox >= sx || oy < 0 || oy >= sy || oz < 0 || oz >= sz {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let (ux, uy, uz) = (sx as usize, sy as usize, sz as usize);
    let total = ux
        .checked_mul(uy)
        .and_then(|v| v.checked_mul(uz))
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if total == 0 || total > MAX_FLOOD_CELLS || input.len() < 36 + total {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let grid = &input[36..36 + total];
    let stride_y = ux * uz;
    let start_idx = (ox as usize) + ux * (oz as usize) + stride_y * (oy as usize);

    let start_cell = grid[start_idx];
    if (mode == 0 && start_cell == 1) || (mode == 1 && (start_cell & 0x40) != 0) {
        write_i32_le(output, 0, 0);
        write_i32_le(output, 4, 0);
        return Ok(0);
    }

    let mut visited = vec![0u8; total.div_ceil(8)];
    let mut queue: Vec<u32> = Vec::with_capacity(max_blocks.min(4096));
    visited[start_idx >> 3] |= 1u8 << (start_idx & 7);
    queue.push(start_idx as u32);

    let mut leaked = false;
    let mut head = 0usize;

    const DIRS: [(i32, i32, i32, u8, u8); 6] = [
        (1, 0, 0, 1 << 0, 1 << 1),
        (-1, 0, 0, 1 << 1, 1 << 0),
        (0, 1, 0, 1 << 2, 1 << 3),
        (0, -1, 0, 1 << 3, 1 << 2),
        (0, 0, 1, 1 << 4, 1 << 5),
        (0, 0, -1, 1 << 5, 1 << 4),
    ];

    while head < queue.len() {
        let cur = queue[head] as usize;
        head += 1;

        let cur_cell = grid[cur];
        if (mode == 0 && cur_cell == 2) || (mode == 1 && (cur_cell & 0x80) != 0) {
            leaked = true;
            break;
        }

        let cy = (cur / stride_y) as i32;
        let rem = cur % stride_y;
        let cz = (rem / ux) as i32;
        let cx = (rem % ux) as i32;

        for &(dx, dy, dz, exit_bit, enter_bit) in &DIRS {
            if mode == 1 && (cur_cell & exit_bit) != 0 {
                continue;
            }
            let nx = cx + dx;
            let ny = cy + dy;
            let nz = cz + dz;
            if nx < 0 || nx >= sx || ny < 0 || ny >= sy || nz < 0 || nz >= sz {
                leaked = true;
                break;
            }
            if max_radius_sq > 0 {
                let rx = nx - ox;
                let ry = ny - oy;
                let rz = nz - oz;
                if rx * rx + ry * ry + rz * rz > max_radius_sq {
                    leaked = true;
                    break;
                }
            }
            let nidx = (nx as usize) + ux * (nz as usize) + stride_y * (ny as usize);
            if (visited[nidx >> 3] & (1u8 << (nidx & 7))) != 0 {
                continue;
            }
            let ncell = grid[nidx];
            if mode == 0 {
                if ncell == 1 {
                    continue;
                }
            } else if (ncell & 0x40) != 0 || (ncell & enter_bit) != 0 {
                continue;
            }
            visited[nidx >> 3] |= 1u8 << (nidx & 7);
            queue.push(nidx as u32);
            if queue.len() > max_blocks {
                leaked = true;
                break;
            }
        }
        if leaked {
            break;
        }
    }

    let count = if leaked { 0 } else { queue.len() };
    let needed_out = 8usize
        .checked_add(count.checked_mul(4).ok_or(ERR_OUTPUT_CAPACITY)?)
        .ok_or(ERR_OUTPUT_CAPACITY)?;
    if output.len() < needed_out {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    write_i32_le(output, 0, count as i32);
    write_i32_le(output, 4, if leaked { 1 } else { 0 });
    for (i, &cidx_u32) in queue.iter().take(count).enumerate() {
        let cidx = cidx_u32 as usize;
        let cy = cidx / stride_y;
        let rem = cidx % stride_y;
        let cz = rem / ux;
        let cx = rem % ux;
        let packed = (cx as i32) | ((cy as i32) << 10) | ((cz as i32) << 20);
        write_i32_le(output, 8 + i * 4, packed);
    }
    Ok(count as i32)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sealed_room_floods_and_breach_detects_leak() {
        let (sx, sy, sz) = (7, 7, 7);
        let mut inp = vec![0u8; 36 + sx * sy * sz];
        write_i32_le(&mut inp, 0, sx as i32);
        write_i32_le(&mut inp, 4, sy as i32);
        write_i32_le(&mut inp, 8, sz as i32);
        write_i32_le(&mut inp, 12, 3);
        write_i32_le(&mut inp, 16, 3);
        write_i32_le(&mut inp, 20, 3);
        write_i32_le(&mut inp, 24, 1000);
        write_i32_le(&mut inp, 28, 100);
        write_i32_le(&mut inp, 32, 0);

        for y in 0..sy {
            for z in 0..sz {
                for x in 0..sx {
                    let wall = x == 0 || x == 6 || y == 0 || y == 6 || z == 0 || z == 6;
                    inp[36 + x + sx * z + sx * sz * y] = if wall { 1 } else { 0 };
                }
            }
        }
        let mut out = vec![0u8; 8 + 1000 * 4];
        let filled = run_floodfill_3d(&inp, &mut out).unwrap();
        assert_eq!(filled, 5 * 5 * 5);
        assert_eq!(read_i32_le(&out, 4), 0, "Room must be sealed");

        inp[36 + 3 * sx + 3 * sx * sz] = 0;
        let breached = run_floodfill_3d(&inp, &mut out).unwrap();
        assert_eq!(breached, 0);
        assert_eq!(read_i32_le(&out, 4), 1, "Breached room must report leak");
    }
}
