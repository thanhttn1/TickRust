use crate::ffi::{
    read_f64_le, read_i64_le, read_u32_le, write_f64_le, write_i32_le, ERR_INVALID_ARGUMENT,
    ERR_OUTPUT_CAPACITY,
};
use std::cell::RefCell;

pub const ENTITY_RECORD_BYTES: usize = 56;
pub const PUSH_RESULT_BYTES: usize = 20;

pub const MERGE_RECORD_BYTES: usize = 32;
pub const MERGE_PAIR_BYTES: usize = 8;

pub const FLAG_PUSHABLE: u32 = 1 << 0;
pub const FLAG_LIVING: u32 = 1 << 1;

const CELL_SHIFT: f64 = 0.5;
const NONE: u32 = u32::MAX;

#[inline]
fn cell_key(cx: i32, cy: i32, cz: i32) -> i64 {
    ((cx as i64 & 0x3F_FFFF) << 42)
        | ((cz as i64 & 0x3F_FFFF) << 20)
        | (cy as i64 & 0xF_FFFF)
}

#[inline]
fn hash_u64(mut x: u64, mask: usize) -> usize {
    x ^= x >> 33;
    x = x.wrapping_mul(0xFF51_AFD7_ED55_8CCD);
    x ^= x >> 33;
    (x as usize) & mask
}

struct PushScratch {
    min_x: Vec<f64>,
    min_y: Vec<f64>,
    min_z: Vec<f64>,
    max_x: Vec<f64>,
    max_y: Vec<f64>,
    max_z: Vec<f64>,
    flags: Vec<u32>,
    cell_keys: Vec<i64>,
    cell_gens: Vec<u32>,
    cell_heads: Vec<u32>,
    mask: usize,
    cur_gen: u32,
    used_cells: usize,
    node_entity: Vec<u32>,
    node_next: Vec<u32>,
    seen_stamp: Vec<u32>,
    stamp: u32,
}

impl PushScratch {
    fn new() -> Self {
        let cap = 4_096usize;
        Self {
            min_x: Vec::with_capacity(256),
            min_y: Vec::with_capacity(256),
            min_z: Vec::with_capacity(256),
            max_x: Vec::with_capacity(256),
            max_y: Vec::with_capacity(256),
            max_z: Vec::with_capacity(256),
            flags: Vec::with_capacity(256),
            cell_keys: vec![0i64; cap],
            cell_gens: vec![0u32; cap],
            cell_heads: vec![NONE; cap],
            mask: cap - 1,
            cur_gen: 1,
            used_cells: 0,
            node_entity: Vec::with_capacity(1_024),
            node_next: Vec::with_capacity(1_024),
            seen_stamp: Vec::with_capacity(256),
            stamp: 0,
        }
    }

    fn reset(&mut self, count: usize) {
        self.min_x.clear();
        self.min_y.clear();
        self.min_z.clear();
        self.max_x.clear();
        self.max_y.clear();
        self.max_z.clear();
        self.flags.clear();
        self.node_entity.clear();
        self.node_next.clear();

        let needed_cap = (count.saturating_mul(4)).max(1_024).next_power_of_two();
        if needed_cap > self.cell_keys.len() {
            self.cell_keys.resize(needed_cap, 0);
            self.cell_gens.fill(0);
            self.cell_gens.resize(needed_cap, 0);
            self.cell_heads.resize(needed_cap, NONE);
            self.mask = needed_cap - 1;
            self.cur_gen = 1;
        } else {
            self.cur_gen = self.cur_gen.wrapping_add(1);
            if self.cur_gen == 0 {
                self.cell_gens.fill(0);
                self.cur_gen = 1;
            }
        }
        self.used_cells = 0;

        if self.seen_stamp.len() < count {
            self.seen_stamp.resize(count, 0);
        }
    }

    fn grow_table(&mut self) {
        let new_cap = (self.cell_keys.len() * 2).max(1_024);
        let new_mask = new_cap - 1;
        let mut new_keys = vec![0i64; new_cap];
        let mut new_gens = vec![0u32; new_cap];
        let mut new_heads = vec![NONE; new_cap];
        let g = self.cur_gen;
        for i in 0..self.cell_keys.len() {
            if self.cell_gens[i] == g {
                let k = self.cell_keys[i];
                let mut s = hash_u64(k as u64, new_mask);
                while new_gens[s] == g {
                    s = (s + 1) & new_mask;
                }
                new_gens[s] = g;
                new_keys[s] = k;
                new_heads[s] = self.cell_heads[i];
            }
        }
        self.cell_keys = new_keys;
        self.cell_gens = new_gens;
        self.cell_heads = new_heads;
        self.mask = new_mask;
    }

    #[inline]
    fn insert_entity(&mut self, key: i64, entity_idx: u32) {
        if (self.used_cells + 1) * 2 >= self.cell_keys.len() {
            self.grow_table();
        }
        let g = self.cur_gen;
        let mut s = hash_u64(key as u64, self.mask);
        while self.cell_gens[s] == g {
            if self.cell_keys[s] == key {
                let node_idx = self.node_entity.len() as u32;
                self.node_entity.push(entity_idx);
                self.node_next.push(self.cell_heads[s]);
                self.cell_heads[s] = node_idx;
                return;
            }
            s = (s + 1) & self.mask;
        }
        let node_idx = self.node_entity.len() as u32;
        self.node_entity.push(entity_idx);
        self.node_next.push(NONE);
        self.cell_gens[s] = g;
        self.cell_keys[s] = key;
        self.cell_heads[s] = node_idx;
        self.used_cells += 1;
    }

    #[inline]
    fn head_of(&self, key: i64) -> u32 {
        let g = self.cur_gen;
        let mut s = hash_u64(key as u64, self.mask);
        while self.cell_gens[s] == g {
            if self.cell_keys[s] == key {
                return self.cell_heads[s];
            }
            s = (s + 1) & self.mask;
        }
        NONE
    }
}

struct MergeScratch {
    xs: Vec<f64>,
    ys: Vec<f64>,
    zs: Vec<f64>,
    groups: Vec<i64>,
    cxs: Vec<i32>,
    cys: Vec<i32>,
    czs: Vec<i32>,
    valid: Vec<u8>,
    next: Vec<u32>,
    consumed: Vec<u32>,
    consumed_gen: u32,
    slot_cell_keys: Vec<i64>,
    slot_group_keys: Vec<i64>,
    slot_gens: Vec<u32>,
    slot_heads: Vec<u32>,
    mask: usize,
    cur_gen: u32,
    used_slots: usize,
}

impl MergeScratch {
    fn new() -> Self {
        let cap = 2_048usize;
        Self {
            xs: Vec::with_capacity(256),
            ys: Vec::with_capacity(256),
            zs: Vec::with_capacity(256),
            groups: Vec::with_capacity(256),
            cxs: Vec::with_capacity(256),
            cys: Vec::with_capacity(256),
            czs: Vec::with_capacity(256),
            valid: Vec::with_capacity(256),
            next: Vec::with_capacity(256),
            consumed: Vec::with_capacity(256),
            consumed_gen: 1,
            slot_cell_keys: vec![0i64; cap],
            slot_group_keys: vec![0i64; cap],
            slot_gens: vec![0u32; cap],
            slot_heads: vec![NONE; cap],
            mask: cap - 1,
            cur_gen: 1,
            used_slots: 0,
        }
    }

    fn reset(&mut self, count: usize) {
        self.xs.clear();
        self.ys.clear();
        self.zs.clear();
        self.groups.clear();
        self.cxs.clear();
        self.cys.clear();
        self.czs.clear();
        self.valid.clear();
        self.next.clear();
        self.next.resize(count, NONE);

        if self.consumed.len() < count {
            self.consumed.resize(count, 0);
        }
        self.consumed_gen = self.consumed_gen.wrapping_add(1);
        if self.consumed_gen == 0 {
            self.consumed.fill(0);
            self.consumed_gen = 1;
        }

        let needed_cap = (count.saturating_mul(2)).max(1_024).next_power_of_two();
        if needed_cap > self.slot_cell_keys.len() {
            self.slot_cell_keys.resize(needed_cap, 0);
            self.slot_group_keys.resize(needed_cap, 0);
            self.slot_gens.fill(0);
            self.slot_gens.resize(needed_cap, 0);
            self.slot_heads.resize(needed_cap, NONE);
            self.mask = needed_cap - 1;
            self.cur_gen = 1;
        } else {
            self.cur_gen = self.cur_gen.wrapping_add(1);
            if self.cur_gen == 0 {
                self.slot_gens.fill(0);
                self.cur_gen = 1;
            }
        }
        self.used_slots = 0;
    }

    #[inline]
    fn composite_hash(ck: i64, gk: i64, mask: usize) -> usize {
        let mixed = (ck as u64) ^ (gk as u64).wrapping_mul(0x9E37_79B9_7F4A_7C15);
        hash_u64(mixed, mask)
    }

    fn grow(&mut self) {
        let new_cap = (self.slot_cell_keys.len() * 2).max(1_024);
        let new_mask = new_cap - 1;
        let mut new_ck = vec![0i64; new_cap];
        let mut new_gk = vec![0i64; new_cap];
        let mut new_gens = vec![0u32; new_cap];
        let mut new_heads = vec![NONE; new_cap];
        let g = self.cur_gen;
        for i in 0..self.slot_cell_keys.len() {
            if self.slot_gens[i] == g {
                let ck = self.slot_cell_keys[i];
                let gk = self.slot_group_keys[i];
                let mut s = Self::composite_hash(ck, gk, new_mask);
                while new_gens[s] == g {
                    s = (s + 1) & new_mask;
                }
                new_gens[s] = g;
                new_ck[s] = ck;
                new_gk[s] = gk;
                new_heads[s] = self.slot_heads[i];
            }
        }
        self.slot_cell_keys = new_ck;
        self.slot_group_keys = new_gk;
        self.slot_gens = new_gens;
        self.slot_heads = new_heads;
        self.mask = new_mask;
    }

    #[inline]
    fn insert(&mut self, ck: i64, gk: i64, idx: u32) {
        if (self.used_slots + 1) * 2 >= self.slot_cell_keys.len() {
            self.grow();
        }
        let g = self.cur_gen;
        let mut s = Self::composite_hash(ck, gk, self.mask);
        while self.slot_gens[s] == g {
            if self.slot_cell_keys[s] == ck && self.slot_group_keys[s] == gk {
                self.next[idx as usize] = self.slot_heads[s];
                self.slot_heads[s] = idx;
                return;
            }
            s = (s + 1) & self.mask;
        }
        self.slot_gens[s] = g;
        self.slot_cell_keys[s] = ck;
        self.slot_group_keys[s] = gk;
        self.next[idx as usize] = NONE;
        self.slot_heads[s] = idx;
        self.used_slots += 1;
    }

    #[inline]
    fn head_of(&self, ck: i64, gk: i64) -> u32 {
        let g = self.cur_gen;
        let mut s = Self::composite_hash(ck, gk, self.mask);
        while self.slot_gens[s] == g {
            if self.slot_cell_keys[s] == ck && self.slot_group_keys[s] == gk {
                return self.slot_heads[s];
            }
            s = (s + 1) & self.mask;
        }
        NONE
    }
}

thread_local! {
    static PUSH_SCRATCH: RefCell<PushScratch> = RefCell::new(PushScratch::new());
    static MERGE_SCRATCH: RefCell<MergeScratch> = RefCell::new(MergeScratch::new());
}

pub fn solve_entity_push_batch(count: usize, input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    if count == 0 {
        return Ok(0);
    }
    if count >= u32::MAX as usize {
        return Err(ERR_INVALID_ARGUMENT);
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

    PUSH_SCRATCH.with(|cell| {
        let mut sc = cell.borrow_mut();
        sc.reset(count);

        for i in 0..count {
            let off = i * ENTITY_RECORD_BYTES;
            sc.min_x.push(read_f64_le(input, off));
            sc.min_y.push(read_f64_le(input, off + 8));
            sc.min_z.push(read_f64_le(input, off + 16));
            sc.max_x.push(read_f64_le(input, off + 24));
            sc.max_y.push(read_f64_le(input, off + 32));
            sc.max_z.push(read_f64_le(input, off + 40));
            sc.flags.push(read_u32_le(input, off + 48));
        }

        // Reverse insert so intrusive heads iterate in ascending entity index order
        for i in (0..count).rev() {
            if (sc.flags[i] & FLAG_PUSHABLE) == 0 {
                continue;
            }
            let x0 = sc.min_x[i];
            let y0 = sc.min_y[i];
            let z0 = sc.min_z[i];
            let x1 = sc.max_x[i];
            let y1 = sc.max_y[i];
            let z1 = sc.max_z[i];
            if !x0.is_finite()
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
            let cx1 = ((x1 * CELL_SHIFT).floor() as i32).min(cx0.saturating_add(4));
            let cy1 = ((y1 * CELL_SHIFT).floor() as i32).min(cy0.saturating_add(4));
            let cz1 = ((z1 * CELL_SHIFT).floor() as i32).min(cz0.saturating_add(4));

            for cx in cx0..=cx1 {
                for cy in cy0..=cy1 {
                    for cz in cz0..=cz1 {
                        sc.insert_entity(cell_key(cx, cy, cz), i as u32);
                    }
                }
            }
        }

        for i in 0..count {
            let out_off = i * PUSH_RESULT_BYTES;
            if (sc.flags[i] & FLAG_PUSHABLE) == 0 {
                write_f64_le(output, out_off, 0.0);
                write_f64_le(output, out_off + 8, 0.0);
                write_i32_le(output, out_off + 16, 0);
                continue;
            }

            let x0 = sc.min_x[i];
            let y0 = sc.min_y[i];
            let z0 = sc.min_z[i];
            let x1 = sc.max_x[i];
            let y1 = sc.max_y[i];
            let z1 = sc.max_z[i];
            if !x0.is_finite()
                || !y0.is_finite()
                || !z0.is_finite()
                || !x1.is_finite()
                || !y1.is_finite()
                || !z1.is_finite()
            {
                write_f64_le(output, out_off, 0.0);
                write_f64_le(output, out_off + 8, 0.0);
                write_i32_le(output, out_off + 16, 0);
                continue;
            }

            let ix = (x0 + x1) * 0.5;
            let iz = (z0 + z1) * 0.5;

            sc.stamp = sc.stamp.wrapping_add(1);
            if sc.stamp == 0 {
                sc.seen_stamp.fill(0);
                sc.stamp = 1;
            }
            let cur_stamp = sc.stamp;
            sc.seen_stamp[i] = cur_stamp;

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
                        let mut cur = sc.head_of(cell_key(cx, cy, cz));
                        while cur != NONE {
                            let j = sc.node_entity[cur as usize] as usize;
                            cur = sc.node_next[cur as usize];
                            if sc.seen_stamp[j] == cur_stamp {
                                continue;
                            }
                            sc.seen_stamp[j] = cur_stamp;

                            if x0 < sc.max_x[j]
                                && x1 > sc.min_x[j]
                                && y0 < sc.max_y[j]
                                && y1 > sc.min_y[j]
                                && z0 < sc.max_z[j]
                                && z1 > sc.min_z[j]
                            {
                                cram += 1;
                                let jx = (sc.min_x[j] + sc.max_x[j]) * 0.5;
                                let jz = (sc.min_z[j] + sc.max_z[j]) * 0.5;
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
    })
}

pub fn solve_entity_spatial_merge(
    input: &[u8],
    count: usize,
    radius_xz: f64,
    radius_y: f64,
    out_pairs: &mut [u8],
    max_pairs: usize,
) -> Result<i32, i32> {
    if !radius_xz.is_finite() || !radius_y.is_finite() || radius_xz < 0.0 || radius_y < 0.0 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if count >= u32::MAX as usize {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let needed_in = count
        .checked_mul(MERGE_RECORD_BYTES)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let needed_out = max_pairs
        .checked_mul(MERGE_PAIR_BYTES)
        .ok_or(ERR_OUTPUT_CAPACITY)?;
    if input.len() < needed_in {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if out_pairs.len() < needed_out {
        return Err(ERR_OUTPUT_CAPACITY);
    }
    if count < 2 || max_pairs == 0 {
        return Ok(0);
    }

    // Pad cell width slightly so IEEE-754 rounding never splits an in-radius pair across 2 cells
    let inv_xz = 1.0 / (radius_xz.max(1.0) * 1.0001);
    let inv_y = 1.0 / (radius_y.max(1.0) * 1.0001);

    MERGE_SCRATCH.with(|cell| {
        let mut sc = cell.borrow_mut();
        sc.reset(count);

        for i in 0..count {
            let off = i * MERGE_RECORD_BYTES;
            let x = read_f64_le(input, off);
            let y = read_f64_le(input, off + 8);
            let z = read_f64_le(input, off + 16);
            let gk = read_i64_le(input, off + 24);
            sc.xs.push(x);
            sc.ys.push(y);
            sc.zs.push(z);
            sc.groups.push(gk);

            if x.is_finite() && y.is_finite() && z.is_finite() {
                let cx = (x * inv_xz).floor() as i32;
                let cy = (y * inv_y).floor() as i32;
                let cz = (z * inv_xz).floor() as i32;
                sc.cxs.push(cx);
                sc.cys.push(cy);
                sc.czs.push(cz);
                sc.valid.push(1);
                sc.insert(cell_key(cx, cy, cz), gk, i as u32);
            } else {
                sc.cxs.push(0);
                sc.cys.push(0);
                sc.czs.push(0);
                sc.valid.push(0);
            }
        }

        let cg = sc.consumed_gen;
        let mut written = 0usize;

        for i in 0..count {
            if sc.valid[i] == 0 || sc.consumed[i] == cg {
                continue;
            }
            let xi = sc.xs[i];
            let yi = sc.ys[i];
            let zi = sc.zs[i];
            let gi = sc.groups[i];
            let cx = sc.cxs[i];
            let cy = sc.cys[i];
            let cz = sc.czs[i];

            for dcx in -1..=1 {
                for dcy in -1..=1 {
                    for dcz in -1..=1 {
                        let ck = cell_key(cx + dcx, cy + dcy, cz + dcz);
                        let mut cur = sc.head_of(ck, gi);
                        // Bucket chains descend strictly in index; stop once cur <= i
                        while cur != NONE {
                            let j = cur as usize;
                            if j <= i {
                                break;
                            }
                            cur = sc.next[j];
                            if sc.consumed[j] == cg {
                                continue;
                            }
                            if (sc.xs[j] - xi).abs() <= radius_xz
                                && (sc.zs[j] - zi).abs() <= radius_xz
                                && (sc.ys[j] - yi).abs() <= radius_y
                            {
                                if written >= max_pairs {
                                    return Ok(written as i32);
                                }
                                sc.consumed[j] = cg;
                                let o = written * MERGE_PAIR_BYTES;
                                write_i32_le(out_pairs, o, i as i32);
                                write_i32_le(out_pairs, o + 4, j as i32);
                                written += 1;
                                if written >= max_pairs {
                                    return Ok(written as i32);
                                }
                            }
                        }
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
    use crate::ffi::{read_i32_le, write_i64_le, write_u32_le};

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
        for _ in 0..4 {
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

    #[test]
    fn spatial_merge_groups_respects_radii_and_never_double_consumes() {
        let items: [(f64, f64, f64, i64); 6] = [
            (10.0, 64.0, -5.0, 101),
            (10.4, 64.1, -4.7, 101),
            (10.2, 63.9, -5.2, 101),
            (10.1, 64.0, -5.0, 202),
            (10.1, 65.0, -5.0, 101),
            (15.0, 64.0, -5.0, 101),
        ];
        let mut input = vec![0u8; items.len() * MERGE_RECORD_BYTES];
        for (i, &(x, y, z, gk)) in items.iter().enumerate() {
            let off = i * MERGE_RECORD_BYTES;
            write_f64_le(&mut input, off, x);
            write_f64_le(&mut input, off + 8, y);
            write_f64_le(&mut input, off + 16, z);
            write_i64_le(&mut input, off + 24, gk);
        }

        let mut pairs = vec![0u8; 16 * MERGE_PAIR_BYTES];
        let count = solve_entity_spatial_merge(&input, items.len(), 0.5, 0.25, &mut pairs, 16)
            .unwrap();
        assert_eq!(count, 2);

        let mut seen_src = [false; 6];
        for k in 0..(count as usize) {
            let dst = read_i32_le(&pairs, k * 8);
            let src = read_i32_le(&pairs, k * 8 + 4);
            assert_eq!(dst, 0);
            assert!(dst < src);
            assert!(src == 1 || src == 2);
            assert!(!seen_src[src as usize], "src {src} double-consumed");
            seen_src[src as usize] = true;
        }
        assert!(seen_src[1] && seen_src[2]);
    }

    #[test]
    fn scratch_handles_two_consecutive_grows_and_fp_radius_boundary() {
        let x0 = f64::from_bits(5.0f64.to_bits() - 1);
        let x1 = x0 + 2.5;
        let mut merge_in = vec![0u8; 2 * MERGE_RECORD_BYTES];
        write_f64_le(&mut merge_in, 0, x0);
        write_f64_le(&mut merge_in, 8, 64.0);
        write_f64_le(&mut merge_in, 16, 0.0);
        write_i64_le(&mut merge_in, 24, 7);
        write_f64_le(&mut merge_in, 32, x1);
        write_f64_le(&mut merge_in, 40, 64.0);
        write_f64_le(&mut merge_in, 48, 0.0);
        write_i64_le(&mut merge_in, 56, 7);
        let mut pairs = vec![0u8; 4 * MERGE_PAIR_BYTES];
        assert_eq!(
            solve_entity_spatial_merge(&merge_in, 2, 2.5, 0.5, &mut pairs, 4).unwrap(),
            1
        );

        for n in [1_200usize, 2_500usize] {
            let mut push_in = vec![0u8; n * ENTITY_RECORD_BYTES];
            let mut push_out = vec![0u8; n * PUSH_RESULT_BYTES];
            for i in 0..n {
                let off = i * ENTITY_RECORD_BYTES;
                let x = (i as f64) * 4.0;
                write_f64_le(&mut push_in, off, x);
                write_f64_le(&mut push_in, off + 8, 0.0);
                write_f64_le(&mut push_in, off + 16, 0.0);
                write_f64_le(&mut push_in, off + 24, x + 0.6);
                write_f64_le(&mut push_in, off + 32, 1.8);
                write_f64_le(&mut push_in, off + 40, 0.6);
                write_u32_le(&mut push_in, off + 48, FLAG_PUSHABLE);
            }
            assert_eq!(solve_entity_push_batch(n, &push_in, &mut push_out).unwrap(), n as i32);

            let mut m_in = vec![0u8; n * MERGE_RECORD_BYTES];
            let mut m_out = vec![0u8; 16 * MERGE_PAIR_BYTES];
            for i in 0..n {
                let off = i * MERGE_RECORD_BYTES;
                write_f64_le(&mut m_in, off, (i / 2) as f64 * 4.0 + (i % 2) as f64 * 0.2);
                write_f64_le(&mut m_in, off + 8, 64.0);
                write_f64_le(&mut m_in, off + 16, 0.0);
                write_i64_le(&mut m_in, off + 24, 42);
            }
            assert_eq!(
                solve_entity_spatial_merge(&m_in, n, 0.5, 0.5, &mut m_out, 16).unwrap(),
                16
            );
        }
    }
}
