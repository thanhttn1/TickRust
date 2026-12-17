use crate::ffi::{
    read_f32_le, read_i32_le, write_i32_le, ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY,
};

pub const PATH_TYPE_COUNT: usize = 26;
pub const PATH_TYPE_UNKNOWN: u8 = 255;

const PT_BLOCKED: u8 = 0;
const PT_OPEN: u8 = 1;
const PT_WALKABLE: u8 = 2;
const PT_WATER: u8 = 9;
const PT_DOOR_OPEN: u8 = 17;
const PT_DOOR_WOOD_CLOSED: u8 = 18;

const MAX_GRID_CELLS: usize = 128 * 64 * 128;

#[derive(Clone, Copy)]
struct HeapItem {
    f: f32,
    idx: u32,
}

struct QuarternaryHeap {
    items: Vec<HeapItem>,
}

impl QuarternaryHeap {
    fn with_capacity(cap: usize) -> Self {
        Self {
            items: Vec::with_capacity(cap),
        }
    }

    #[inline]
    fn push(&mut self, item: HeapItem) {
        let mut i = self.items.len();
        self.items.push(item);
        while i > 0 {
            let parent = (i - 1) >> 2;
            if self.items[parent].f <= item.f {
                break;
            }
            self.items[i] = self.items[parent];
            i = parent;
        }
        self.items[i] = item;
    }

    #[inline]
    fn pop(&mut self) -> Option<HeapItem> {
        let len = self.items.len();
        if len == 0 {
            return None;
        }
        let top = self.items[0];
        let last = self.items.pop().unwrap();
        let new_len = len - 1;
        if new_len == 0 {
            return Some(top);
        }
        let mut i = 0usize;
        loop {
            let c0 = (i << 2) + 1;
            if c0 >= new_len {
                break;
            }
            let c_end = (c0 + 4).min(new_len);
            let mut best = c0;
            let mut best_f = self.items[c0].f;
            for (c, item) in self.items.iter().enumerate().take(c_end).skip(c0 + 1) {
                let cf = item.f;
                if cf < best_f {
                    best_f = cf;
                    best = c;
                }
            }
            if last.f <= best_f {
                break;
            }
            self.items[i] = self.items[best];
            i = best;
        }
        self.items[i] = last;
        Some(top)
    }
}

pub fn solve_astar(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    if input.len() < 144 || output.len() < 8 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let sx = read_i32_le(input, 0);
    let sy = read_i32_le(input, 4);
    let sz = read_i32_le(input, 8);
    let start_x = read_i32_le(input, 12);
    let start_y = read_i32_le(input, 16);
    let start_z = read_i32_le(input, 20);
    let target_count = read_i32_le(input, 24);
    let max_visited = read_i32_le(input, 28).clamp(1, 32_768) as usize;
    let max_range = read_f32_le(input, 32);
    let flags = read_i32_le(input, 36);

    if sx <= 0 || sy <= 0 || sz <= 0 || target_count <= 0 || target_count > 256 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if !max_range.is_finite() || max_range <= 0.0 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if start_x < 0 || start_x >= sx || start_y < 0 || start_y >= sy || start_z < 0 || start_z >= sz {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let (ux, uy, uz) = (sx as usize, sy as usize, sz as usize);
    let total_cells = ux
        .checked_mul(uy)
        .and_then(|v| v.checked_mul(uz))
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if total_cells == 0 || total_cells > MAX_GRID_CELLS {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let targets_bytes = (target_count as usize)
        .checked_mul(12)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let grid_offset = 144usize
        .checked_add(targets_bytes)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let expected_len = grid_offset
        .checked_add(total_cells)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if input.len() < expected_len {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let can_open_doors = (flags & 1) != 0;
    let can_float = (flags & 2) != 0;
    let can_fly = (flags & 4) != 0;
    let can_swim = (flags & 8) != 0;

    let mut malus = [0.0f32; PATH_TYPE_COUNT];
    for (i, m) in malus.iter_mut().enumerate() {
        let v = read_f32_le(input, 40 + i * 4);
        *m = if v.is_nan() { -1.0 } else { v };
    }

    let mut targets = Vec::with_capacity(target_count as usize);
    for t in 0..(target_count as usize) {
        let off = 144 + t * 12;
        targets.push((
            read_i32_le(input, off),
            read_i32_le(input, off + 4),
            read_i32_le(input, off + 8),
        ));
    }

    let grid = &input[grid_offset..grid_offset + total_cells];
    let stride_z = ux;
    let stride_y = ux * uz;

    let idx_of = |x: i32, y: i32, z: i32| -> usize {
        (x as usize) + stride_z * (z as usize) + stride_y * (y as usize)
    };

    let cell_malus = |pt: u8| -> f32 {
        if pt as usize >= PATH_TYPE_COUNT {
            return -1.0;
        }
        if pt == PT_DOOR_WOOD_CLOSED && can_open_doors {
            return 0.0;
        }
        if pt == PT_WATER && (can_float || can_swim) {
            return malus[pt as usize].max(0.0);
        }
        if pt == PT_OPEN && can_fly {
            return 0.0;
        }
        malus[pt as usize]
    };

    let is_walkable_cell = |x: i32, y: i32, z: i32| -> (bool, f32) {
        if x < 0 || x >= sx || y < 0 || y >= sy || z < 0 || z >= sz {
            return (false, -1.0);
        }
        let pt = grid[idx_of(x, y, z)];
        if pt == PT_BLOCKED || pt == PATH_TYPE_UNKNOWN {
            return (false, -1.0);
        }
        let m = cell_malus(pt);
        if m < 0.0 {
            return (false, -1.0);
        }
        if can_fly || can_swim {
            return (true, m);
        }
        if pt == PT_WALKABLE || pt == PT_DOOR_OPEN || pt == PT_WATER || (pt == PT_DOOR_WOOD_CLOSED && can_open_doors) {
            return (true, m);
        }
        if pt == PT_OPEN && y > 0 {
            let below = grid[idx_of(x, y - 1, z)];
            if below == PT_BLOCKED || below == PT_WALKABLE {
                return (true, m);
            }
        }
        (false, -1.0)
    };

    let heuristic = |x: i32, y: i32, z: i32| -> f32 {
        let mut best = f32::MAX;
        for &(tx, ty, tz) in &targets {
            let dx = (x - tx).abs() as f32;
            let dy = (y - ty).abs() as f32;
            let dz = (z - tz).abs() as f32;
            let d = dx + dy + dz;
            if d < best {
                best = d;
            }
        }
        best
    };

    let start_idx = idx_of(start_x, start_y, start_z);
    let mut g_score = vec![f32::INFINITY; total_cells];
    let mut parent = vec![u32::MAX; total_cells];
    let mut closed = vec![0u8; total_cells];
    let mut open = QuarternaryHeap::with_capacity(256.min(total_cells));

    g_score[start_idx] = 0.0;
    let start_h = heuristic(start_x, start_y, start_z);
    open.push(HeapItem {
        f: start_h * 1.5,
        idx: start_idx as u32,
    });

    let mut best_idx = start_idx;
    let mut best_h = start_h;
    let mut reached = false;
    let mut visited = 0usize;

    const CARDINALS: [(i32, i32); 4] = [(1, 0), (-1, 0), (0, 1), (0, -1)];
    const DIAGONALS: [(i32, i32); 4] = [(1, 1), (1, -1), (-1, 1), (-1, -1)];

    while let Some(cur) = open.pop() {
        let cidx = cur.idx as usize;
        if closed[cidx] != 0 {
            continue;
        }
        closed[cidx] = 1;
        visited += 1;

        let cy = (cidx / stride_y) as i32;
        let rem = cidx % stride_y;
        let cz = (rem / stride_z) as i32;
        let cx = (rem % stride_z) as i32;

        let ch = heuristic(cx, cy, cz);
        if ch < best_h {
            best_h = ch;
            best_idx = cidx;
        }
        if ch <= 0.001 {
            reached = true;
            best_idx = cidx;
            break;
        }
        if visited >= max_visited {
            break;
        }

        let cur_g = g_score[cidx];
        let mut try_relax = |nx: i32, ny: i32, nz: i32, step_cost: f32, extra_malus: f32| {
            let nidx = idx_of(nx, ny, nz);
            if closed[nidx] != 0 {
                return;
            }
            let dist_from_start = ((nx - start_x) as f32).hypot(((ny - start_y) as f32).hypot((nz - start_z) as f32));
            if dist_from_start > max_range {
                return;
            }
            let tentative_g = cur_g + step_cost + extra_malus;
            if tentative_g < g_score[nidx] {
                g_score[nidx] = tentative_g;
                parent[nidx] = cidx as u32;
                let h = heuristic(nx, ny, nz);
                open.push(HeapItem {
                    f: tentative_g + h * 1.5,
                    idx: nidx as u32,
                });
            }
        };

        let mut card_ok = [false; 4];
        for (ci, &(dx, dz)) in CARDINALS.iter().enumerate() {
            let nx = cx + dx;
            let nz = cz + dz;
            if nx < 0 || nx >= sx || nz < 0 || nz >= sz {
                continue;
            }
            let (ok, m) = is_walkable_cell(nx, cy, nz);
            if ok {
                card_ok[ci] = true;
                try_relax(nx, cy, nz, 1.0, m);
            } else if !can_fly {
                let (ok_up, m_up) = is_walkable_cell(nx, cy + 1, nz);
                if ok_up && (cy + 1 < sy) {
                    try_relax(nx, cy + 1, nz, std::f32::consts::SQRT_2, m_up);
                } else {
                    for drop in 1..=3 {
                        let ny = cy - drop;
                        if ny < 0 {
                            break;
                        }
                        let (ok_dn, m_dn) = is_walkable_cell(nx, ny, nz);
                        if ok_dn {
                            try_relax(nx, ny, nz, 1.0 + 0.25 * (drop as f32), m_dn);
                            break;
                        }
                        let pt_mid = grid[idx_of(nx, ny, nz)];
                        if pt_mid == PT_BLOCKED {
                            break;
                        }
                    }
                }
            }
        }

        if can_fly || can_swim {
            for dy in [-1, 1] {
                let ny = cy + dy;
                let (ok, m) = is_walkable_cell(cx, ny, cz);
                if ok {
                    try_relax(cx, ny, cz, 1.0, m);
                }
            }
        }

        for &(dx, dz) in &DIAGONALS {
            let ok_x = if dx > 0 { card_ok[0] } else { card_ok[1] };
            let ok_z = if dz > 0 { card_ok[2] } else { card_ok[3] };
            if ok_x && ok_z {
                let nx = cx + dx;
                let nz = cz + dz;
                let (ok, m) = is_walkable_cell(nx, cy, nz);
                if ok {
                    try_relax(nx, cy, nz, std::f32::consts::SQRT_2, m);
                }
            }
        }
    }

    let mut rev_path = Vec::with_capacity(64);
    let mut p = best_idx;
    let mut guard_steps = 0usize;
    while p != u32::MAX as usize && guard_steps <= total_cells {
        rev_path.push(p);
        if p == start_idx {
            break;
        }
        let next = parent[p];
        if next == u32::MAX {
            break;
        }
        p = next as usize;
        guard_steps += 1;
    }
    rev_path.reverse();

    let node_count = rev_path.len();
    let needed_out = 8usize
        .checked_add(node_count.checked_mul(12).ok_or(ERR_OUTPUT_CAPACITY)?)
        .ok_or(ERR_OUTPUT_CAPACITY)?;
    if output.len() < needed_out {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    write_i32_le(output, 0, node_count as i32);
    write_i32_le(output, 4, if reached { 1 } else { 0 });
    for (i, &cidx) in rev_path.iter().enumerate() {
        let cy = (cidx / stride_y) as i32;
        let rem = cidx % stride_y;
        let cz = (rem / stride_z) as i32;
        let cx = (rem % stride_z) as i32;
        let off = 8 + i * 12;
        write_i32_le(output, off, cx);
        write_i32_le(output, off + 4, cy);
        write_i32_le(output, off + 8, cz);
    }
    Ok(node_count as i32)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::write_f32_le;

    #[test]
    fn astar_routes_around_wall() {
        let (sx, sy, sz) = (8, 3, 8);
        let mut input = vec![0u8; 144 + 12 + sx * sy * sz];
        write_i32_le(&mut input, 0, sx as i32);
        write_i32_le(&mut input, 4, sy as i32);
        write_i32_le(&mut input, 8, sz as i32);
        write_i32_le(&mut input, 12, 1);
        write_i32_le(&mut input, 16, 1);
        write_i32_le(&mut input, 20, 1);
        write_i32_le(&mut input, 24, 1);
        write_i32_le(&mut input, 28, 1024);
        write_f32_le(&mut input, 32, 32.0);
        write_i32_le(&mut input, 36, 0);
        for i in 0..PATH_TYPE_COUNT {
            write_f32_le(&mut input, 40 + i * 4, if i == 0 { -1.0 } else { 0.0 });
        }
        write_i32_le(&mut input, 144, 6);
        write_i32_le(&mut input, 148, 1);
        write_i32_le(&mut input, 152, 1);

        let grid_off = 156;
        for x in 0..sx {
            for z in 0..sz {
                let idx = x + sx * z + sx * sz;
                input[grid_off + idx] = if x == 3 && z < 6 { PT_BLOCKED } else { PT_WALKABLE };
            }
        }

        let mut output = vec![0u8; 4096];
        let count = solve_astar(&input, &mut output).expect("solve_astar must succeed");
        assert!(count > 5);
        assert_eq!(read_i32_le(&output, 4), 1, "target should be reached");
        let last_off = 8 + ((count as usize) - 1) * 12;
        assert_eq!(read_i32_le(&output, last_off), 6);
        assert_eq!(read_i32_le(&output, last_off + 4), 1);
        assert_eq!(read_i32_le(&output, last_off + 8), 1);
    }
}
