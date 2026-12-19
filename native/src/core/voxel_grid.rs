use crate::arena;
use crate::ffi::{
    pack_need_section, pack_status, read_i32_le, write_i32_le, ERR_INVALID_ARGUMENT,
    ERR_INVALID_HANDLE, ERR_OUTPUT_CAPACITY, STATUS_FALLBACK_JAVA,
};
use rustc_hash::FxHashMap;
use std::cell::RefCell;

pub const VOXEL_OPEN: u8 = 0;
pub const VOXEL_FULL_SOLID: u8 = 1;
pub const VOXEL_NON_FULL_FALLBACK: u8 = 2;
pub const VOXEL_WATER: u8 = 3;
pub const VOXEL_LAVA: u8 = 4;
pub const VOXEL_DANGER: u8 = 5;
pub const VOXEL_LEAVES: u8 = 6;
pub const VOXEL_SLOPE: u8 = 7;

pub const FLAG_HAS_LEAVES: i32 = 1 << 0;
pub const FLAG_HAS_SLOPE: i32 = 1 << 1;
pub const FLAG_HAS_FALLBACK: i32 = 1 << 2;

pub const MOB_CAN_OPEN_DOORS: i32 = 1 << 0;
pub const MOB_CAN_FLOAT: i32 = 1 << 1;
pub const MOB_CAN_FLY: i32 = 1 << 2;
pub const MOB_CAN_SWIM: i32 = 1 << 3;
pub const MOB_TALL_2: i32 = 1 << 4;
pub const MOB_FIRE_IMMUNE: i32 = 1 << 5;

pub const SECTION_BYTES: usize = 2_048;
pub const MAX_SECTIONS: usize = 4_096;
pub const PATCH_RECORD_BYTES: usize = 16;

const NONE: u32 = u32::MAX;
const MAX_LOS_DIST: f64 = 128.0;
const MAX_LOS_STEPS: usize = 512;
const MAX_ASTAR_RANGE: i32 = 64;
const MAX_ASTAR_NODES: usize = 16_384;

#[derive(Clone, Copy, PartialEq, Eq, Hash)]
struct SectionKey {
    cx: i32,
    sy: i32,
    cz: i32,
}

#[inline]
fn voxel_idx(bx: i32, by: i32, bz: i32) -> usize {
    (((by & 15) as usize) << 8) | (((bz & 15) as usize) << 4) | ((bx & 15) as usize)
}

#[inline]
fn read_nibble(nibbles: &[u8; SECTION_BYTES], idx: usize) -> u8 {
    let b = nibbles[idx >> 1];
    if (idx & 1) == 0 {
        b & 0x0F
    } else {
        (b >> 4) & 0x0F
    }
}

#[inline]
fn write_nibble(nibbles: &mut [u8; SECTION_BYTES], idx: usize, code: u8) {
    let slot = &mut nibbles[idx >> 1];
    let c = code & 0x0F;
    if (idx & 1) == 0 {
        *slot = (*slot & 0xF0) | c;
    } else {
        *slot = (*slot & 0x0F) | (c << 4);
    }
}

struct VoxelSection {
    key: SectionKey,
    prev: u32,
    next: u32,
    leaves_count: u16,
    slope_count: u16,
    fallback_count: u16,
    nibbles: Box<[u8; SECTION_BYTES]>,
}

impl VoxelSection {
    fn recompute_counts(&mut self) {
        let mut leaves = 0u16;
        let mut slope = 0u16;
        let mut fallback = 0u16;
        for &b in self.nibbles.iter() {
            match b & 0x0F {
                VOXEL_LEAVES => leaves += 1,
                VOXEL_SLOPE => slope += 1,
                VOXEL_NON_FULL_FALLBACK => fallback += 1,
                _ => {}
            }
            match (b >> 4) & 0x0F {
                VOXEL_LEAVES => leaves += 1,
                VOXEL_SLOPE => slope += 1,
                VOXEL_NON_FULL_FALLBACK => fallback += 1,
                _ => {}
            }
        }
        self.leaves_count = leaves;
        self.slope_count = slope;
        self.fallback_count = fallback;
    }

    #[inline]
    fn summary_mask(&self) -> i32 {
        let mut mask = 0i32;
        if self.leaves_count > 0 {
            mask |= FLAG_HAS_LEAVES;
        }
        if self.slope_count > 0 {
            mask |= FLAG_HAS_SLOPE;
        }
        if self.fallback_count > 0 {
            mask |= FLAG_HAS_FALLBACK;
        }
        mask
    }

    #[inline]
    fn patch(&mut self, idx: usize, new_code: u8) {
        let code = new_code & 0x0F;
        let old = read_nibble(&self.nibbles, idx);
        if old == code {
            return;
        }
        match old {
            VOXEL_LEAVES => self.leaves_count = self.leaves_count.saturating_sub(1),
            VOXEL_SLOPE => self.slope_count = self.slope_count.saturating_sub(1),
            VOXEL_NON_FULL_FALLBACK => self.fallback_count = self.fallback_count.saturating_sub(1),
            _ => {}
        }
        write_nibble(&mut self.nibbles, idx, code);
        match code {
            VOXEL_LEAVES => self.leaves_count = self.leaves_count.saturating_add(1),
            VOXEL_SLOPE => self.slope_count = self.slope_count.saturating_add(1),
            VOXEL_NON_FULL_FALLBACK => self.fallback_count = self.fallback_count.saturating_add(1),
            _ => {}
        }
    }
}

pub struct VoxelWorld {
    slots: Vec<Option<VoxelSection>>,
    free_slots: Vec<u32>,
    index: FxHashMap<SectionKey, u32>,
    lru_head: u32,
    lru_tail: u32,
    live_sections: usize,
}

impl VoxelWorld {
    pub fn new() -> Self {
        Self {
            slots: Vec::with_capacity(64),
            free_slots: Vec::with_capacity(32),
            index: FxHashMap::default(),
            lru_head: NONE,
            lru_tail: NONE,
            live_sections: 0,
        }
    }

    #[inline]
    pub fn estimated_bytes(&self) -> usize {
        self.live_sections * SECTION_BYTES
    }

    #[inline]
    pub fn live_sections(&self) -> usize {
        self.live_sections
    }

    fn unlink(&mut self, idx: u32) {
        let (prev, next) = {
            let slot = self.slots[idx as usize].as_mut().unwrap();
            let p = slot.prev;
            let n = slot.next;
            slot.prev = NONE;
            slot.next = NONE;
            (p, n)
        };
        if prev != NONE {
            self.slots[prev as usize].as_mut().unwrap().next = next;
        } else if self.lru_head == idx {
            self.lru_head = next;
        }
        if next != NONE {
            self.slots[next as usize].as_mut().unwrap().prev = prev;
        } else if self.lru_tail == idx {
            self.lru_tail = prev;
        }
    }

    fn push_front(&mut self, idx: u32) {
        let old_head = self.lru_head;
        {
            let slot = self.slots[idx as usize].as_mut().unwrap();
            slot.prev = NONE;
            slot.next = old_head;
        }
        if old_head != NONE {
            self.slots[old_head as usize].as_mut().unwrap().prev = idx;
        } else {
            self.lru_tail = idx;
        }
        self.lru_head = idx;
    }

    #[inline]
    fn touch(&mut self, idx: u32) {
        if self.lru_head == idx {
            return;
        }
        self.unlink(idx);
        self.push_front(idx);
    }

    pub fn upload_section(
        &mut self,
        cx: i32,
        sy: i32,
        cz: i32,
        nibbles2048: &[u8],
    ) -> Result<i32, i32> {
        if nibbles2048.len() < SECTION_BYTES {
            return Err(ERR_INVALID_ARGUMENT);
        }
        let key = SectionKey { cx, sy, cz };

        if let Some(&slot_idx) = self.index.get(&key) {
            if let Some(slot) = self.slots[slot_idx as usize].as_mut() {
                slot.nibbles.copy_from_slice(&nibbles2048[..SECTION_BYTES]);
                slot.recompute_counts();
                let mask = slot.summary_mask();
                self.touch(slot_idx);
                return Ok(mask);
            }
        }

        if self.live_sections >= MAX_SECTIONS && self.lru_tail != NONE {
            let victim = self.lru_tail;
            self.unlink(victim);
            let old_key = self.slots[victim as usize].as_ref().unwrap().key;
            self.index.remove(&old_key);
            let mask = {
                let slot = self.slots[victim as usize].as_mut().unwrap();
                slot.key = key;
                slot.nibbles.copy_from_slice(&nibbles2048[..SECTION_BYTES]);
                slot.recompute_counts();
                slot.summary_mask()
            };
            self.index.insert(key, victim);
            self.push_front(victim);
            return Ok(mask);
        }

        let mut boxed = Box::new([0u8; SECTION_BYTES]);
        boxed.copy_from_slice(&nibbles2048[..SECTION_BYTES]);
        let mut sec = VoxelSection {
            key,
            prev: NONE,
            next: NONE,
            leaves_count: 0,
            slope_count: 0,
            fallback_count: 0,
            nibbles: boxed,
        };
        sec.recompute_counts();
        let mask = sec.summary_mask();

        let slot_idx = if let Some(free_idx) = self.free_slots.pop() {
            self.slots[free_idx as usize] = Some(sec);
            free_idx
        } else {
            let idx = self.slots.len() as u32;
            self.slots.push(Some(sec));
            idx
        };
        self.index.insert(key, slot_idx);
        self.push_front(slot_idx);
        self.live_sections += 1;
        Ok(mask)
    }

    pub fn patch_batch(&mut self, in_buf: &[u8], count: usize) -> Result<i32, i32> {
        let needed = count
            .checked_mul(PATCH_RECORD_BYTES)
            .ok_or(ERR_INVALID_ARGUMENT)?;
        if in_buf.len() < needed {
            return Err(ERR_INVALID_ARGUMENT);
        }
        let mut cache = (0i32, 0i32, 0i32, NONE);
        let mut patched = 0i32;
        for i in 0..count {
            let off = i * PATCH_RECORD_BYTES;
            let bx = read_i32_le(in_buf, off);
            let by = read_i32_le(in_buf, off + 4);
            let bz = read_i32_le(in_buf, off + 8);
            let code = (read_i32_le(in_buf, off + 12) & 0x0F) as u8;
            let cx = bx >> 4;
            let sy = by >> 4;
            let cz = bz >> 4;
            let slot_idx = if cache.3 != NONE && cache.0 == cx && cache.1 == sy && cache.2 == cz {
                cache.3
            } else {
                match self.index.get(&SectionKey { cx, sy, cz }).copied() {
                    Some(idx) => {
                        cache = (cx, sy, cz, idx);
                        idx
                    }
                    None => continue,
                }
            };
            if let Some(slot) = self.slots[slot_idx as usize].as_mut() {
                slot.patch(voxel_idx(bx, by, bz), code);
                patched += 1;
            }
        }
        Ok(patched)
    }

    pub fn evict_section(&mut self, cx: i32, sy: i32, cz: i32) -> i32 {
        let key = SectionKey { cx, sy, cz };
        let Some(slot_idx) = self.index.remove(&key) else {
            return 0;
        };
        self.unlink(slot_idx);
        self.slots[slot_idx as usize] = None;
        self.free_slots.push(slot_idx);
        self.live_sections -= 1;
        1
    }

    #[inline]
    fn get_voxel_cached(
        &mut self,
        bx: i32,
        by: i32,
        bz: i32,
        cache: &mut (i32, i32, i32, u32),
    ) -> Result<u8, (i32, i32, i32)> {
        let cx = bx >> 4;
        let sy = by >> 4;
        let cz = bz >> 4;
        let slot_idx = if cache.3 != NONE && cache.0 == cx && cache.1 == sy && cache.2 == cz {
            cache.3
        } else {
            let Some(&idx) = self.index.get(&SectionKey { cx, sy, cz }) else {
                return Err((cx, sy, cz));
            };
            self.touch(idx);
            *cache = (cx, sy, cz, idx);
            idx
        };
        let slot = self.slots[slot_idx as usize].as_ref().unwrap();
        Ok(read_nibble(&slot.nibbles, voxel_idx(bx, by, bz)))
    }

    pub fn raycast_los(
        &mut self,
        x0: f64,
        y0: f64,
        z0: f64,
        x1: f64,
        y1: f64,
        z1: f64,
    ) -> i64 {
        if !x0.is_finite()
            || !y0.is_finite()
            || !z0.is_finite()
            || !x1.is_finite()
            || !y1.is_finite()
            || !z1.is_finite()
        {
            return pack_status(STATUS_FALLBACK_JAVA);
        }
        if x0 == x1 && y0 == y1 && z0 == z1 {
            return pack_status(1);
        }
        let raw_dx = x1 - x0;
        let raw_dy = y1 - y0;
        let raw_dz = z1 - z0;
        if raw_dx * raw_dx + raw_dy * raw_dy + raw_dz * raw_dz > MAX_LOS_DIST * MAX_LOS_DIST {
            return pack_status(STATUS_FALLBACK_JAVA);
        }

        // Exact Vanilla BlockGetter.traverseBlocks endpoint nudge: lerp(-1e-7, a, b) = a - 1e-7*(b - a)
        let tx = x1 + (-1.0e-7) * (x0 - x1);
        let ty = y1 + (-1.0e-7) * (y0 - y1);
        let tz = z1 + (-1.0e-7) * (z0 - z1);
        let fx = x0 + (-1.0e-7) * (x1 - x0);
        let fy = y0 + (-1.0e-7) * (y1 - y0);
        let fz = z0 + (-1.0e-7) * (z1 - z0);

        let mut bx = fx.floor() as i32;
        let mut by = fy.floor() as i32;
        let mut bz = fz.floor() as i32;

        let mut cache = (0i32, 0i32, 0i32, NONE);
        match self.check_los_voxel(bx, by, bz, &mut cache) {
            LosStep::Continue => {}
            LosStep::Return(val) => return val,
        }

        let dx = tx - fx;
        let dy = ty - fy;
        let dz = tz - fz;
        let (step_x, t_delta_x, mut t_max_x) = dda_axis(fx, bx, dx);
        let (step_y, t_delta_y, mut t_max_y) = dda_axis(fy, by, dy);
        let (step_z, t_delta_z, mut t_max_z) = dda_axis(fz, bz, dz);

        let mut steps = 0usize;
        while (t_max_x <= 1.0 || t_max_y <= 1.0 || t_max_z <= 1.0) && steps < MAX_LOS_STEPS {
            steps += 1;
            if t_max_x < t_max_y {
                if t_max_x < t_max_z {
                    bx += step_x;
                    t_max_x += t_delta_x;
                } else {
                    bz += step_z;
                    t_max_z += t_delta_z;
                }
            } else if t_max_y < t_max_z {
                by += step_y;
                t_max_y += t_delta_y;
            } else {
                bz += step_z;
                t_max_z += t_delta_z;
            }

            match self.check_los_voxel(bx, by, bz, &mut cache) {
                LosStep::Continue => {}
                LosStep::Return(val) => return val,
            }
        }
        pack_status(1)
    }

    #[inline]
    fn check_los_voxel(
        &mut self,
        bx: i32,
        by: i32,
        bz: i32,
        cache: &mut (i32, i32, i32, u32),
    ) -> LosStep {
        let code = match self.get_voxel_cached(bx, by, bz, cache) {
            Ok(c) => c,
            Err((cx, sy, cz)) => return LosStep::Return(pack_need_section(cx, sy, cz)),
        };
        match code {
            VOXEL_OPEN | VOXEL_WATER | VOXEL_LAVA => LosStep::Continue,
            VOXEL_FULL_SOLID | VOXEL_LEAVES => LosStep::Return(pack_status(0)),
            VOXEL_NON_FULL_FALLBACK | VOXEL_SLOPE | VOXEL_DANGER => {
                LosStep::Return(pack_status(STATUS_FALLBACK_JAVA))
            }
            _ => LosStep::Return(pack_status(STATUS_FALLBACK_JAVA)),
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn solve_astar_grid(
        &mut self,
        sx: i32,
        sy: i32,
        sz: i32,
        tx: i32,
        ty: i32,
        tz: i32,
        max_nodes: i32,
        max_range: i32,
        mob_flags: i32,
        out_buf: &mut [u8],
    ) -> i64 {
        if max_range <= 0 || max_nodes <= 0 {
            return pack_status(ERR_INVALID_ARGUMENT);
        }
        if max_range > MAX_ASTAR_RANGE {
            return pack_status(STATUS_FALLBACK_JAVA);
        }
        let max_visited = (max_nodes as usize).min(MAX_ASTAR_NODES);
        let range = max_range;
        let range_sq = range * range;

        let mut cache = (0i32, 0i32, 0i32, NONE);
        let start_code = match self.read_astar_voxel(sx, sy, sz, &mut cache) {
            Ok(c) => c,
            Err(ret) => return ret,
        };
        if start_code == VOXEL_DANGER {
            return pack_status(STATUS_FALLBACK_JAVA);
        }

        if sx == tx && sy == ty && sz == tz {
            if out_buf.len() < 12 {
                return pack_status(ERR_OUTPUT_CAPACITY);
            }
            write_i32_le(out_buf, 0, sx);
            write_i32_le(out_buf, 4, sy);
            write_i32_le(out_buf, 8, sz);
            return pack_status(1);
        }

        let dx_64 = (tx as i64) - (sx as i64);
        let dy_64 = (ty as i64) - (sy as i64);
        let dz_64 = (tz as i64) - (sz as i64);
        let r64 = range as i64;
        if dx_64.abs() > r64
            || dy_64.abs() > r64
            || dz_64.abs() > r64
            || dx_64 * dx_64 + dy_64 * dy_64 + dz_64 * dz_64 > r64 * r64
        {
            return pack_status(-1);
        }
        let dx_t = dx_64 as i32;
        let dy_t = dy_64 as i32;
        let dz_t = dz_64 as i32;
        if let Some(&t_slot) = self.index.get(&SectionKey {
            cx: tx >> 4,
            sy: ty >> 4,
            cz: tz >> 4,
        }) {
            let tc = read_nibble(
                &self.slots[t_slot as usize].as_ref().unwrap().nibbles,
                voxel_idx(tx, ty, tz),
            );
            if tc == VOXEL_NON_FULL_FALLBACK || tc == VOXEL_SLOPE {
                return pack_status(STATUS_FALLBACK_JAVA);
            }
        }

        let can_float = (mob_flags & MOB_CAN_FLOAT) != 0;
        let can_fly = (mob_flags & MOB_CAN_FLY) != 0;
        let can_swim = (mob_flags & MOB_CAN_SWIM) != 0;
        let is_tall = (mob_flags & MOB_TALL_2) != 0;
        let fire_immune = (mob_flags & MOB_FIRE_IMMUNE) != 0;

        ASTAR_SCRATCH.with(|cell| {
            let mut scratch = cell.borrow_mut();
            scratch.reset();

            let start_id = scratch.get_or_insert(0, 0, 0);
            scratch.nodes[start_id as usize].g = 0.0;
            let start_h = manhattan_h(0, 0, 0, dx_t, dy_t, dz_t);
            scratch.heap.push(HeapItem {
                f: start_h * 1.5,
                idx: start_id,
            });

            let mut visited = 0usize;
            let mut goal_id = NONE;

            const CARDINALS: [(i32, i32); 4] = [(1, 0), (-1, 0), (0, 1), (0, -1)];
            const DIAGONALS: [(i32, i32); 4] = [(1, 1), (1, -1), (-1, 1), (-1, -1)];

            while let Some(cur) = scratch.heap.pop() {
                let cid = cur.idx as usize;
                if scratch.nodes[cid].closed != 0 {
                    continue;
                }
                scratch.nodes[cid].closed = 1;
                visited += 1;

                let crx = scratch.nodes[cid].rx as i32;
                let cry = scratch.nodes[cid].ry as i32;
                let crz = scratch.nodes[cid].rz as i32;
                if crx == dx_t && cry == dy_t && crz == dz_t {
                    goal_id = cur.idx;
                    break;
                }
                if visited >= max_visited {
                    break;
                }

                let cur_g = scratch.nodes[cid].g;
                let cx = sx + crx;
                let cy = sy + cry;
                let cz = sz + crz;

                let mut card_ok = [false; 4];
                for (ci, &(ox, oz)) in CARDINALS.iter().enumerate() {
                    let nrx = crx + ox;
                    let nrz = crz + oz;
                    if nrx.abs() > range || nrz.abs() > range {
                        continue;
                    }
                    let nx = cx + ox;
                    let nz = cz + oz;

                    let (ok_same, m_same) = match self.eval_standable(
                        nx,
                        cy,
                        nz,
                        can_float,
                        can_fly,
                        can_swim,
                        is_tall,
                        fire_immune,
                        &mut cache,
                    ) {
                        Ok(v) => v,
                        Err(ret) => return ret,
                    };
                    if ok_same {
                        card_ok[ci] = true;
                        if nrx * nrx + cry * cry + nrz * nrz <= range_sq {
                            scratch.relax(
                                cur.idx,
                                nrx,
                                cry,
                                nrz,
                                cur_g + 1.0 + m_same,
                                dx_t,
                                dy_t,
                                dz_t,
                            );
                        }
                    } else if !can_fly {
                        let nry_up = cry + 1;
                        if nry_up.abs() <= range
                            && nrx * nrx + nry_up * nry_up + nrz * nrz <= range_sq
                        {
                            let head_y = cy + if is_tall { 2 } else { 1 };
                            let (head_ok, _) = match self.eval_passable(
                                cx,
                                head_y,
                                cz,
                                can_float,
                                can_fly,
                                can_swim,
                                fire_immune,
                                &mut cache,
                            ) {
                                Ok(v) => v,
                                Err(ret) => return ret,
                            };
                            if head_ok {
                                let (ok_up, m_up) = match self.eval_standable(
                                    nx,
                                    cy + 1,
                                    nz,
                                    can_float,
                                    can_fly,
                                    can_swim,
                                    is_tall,
                                    fire_immune,
                                    &mut cache,
                                ) {
                                    Ok(v) => v,
                                    Err(ret) => return ret,
                                };
                                if ok_up {
                                    scratch.relax(
                                        cur.idx,
                                        nrx,
                                        nry_up,
                                        nrz,
                                        cur_g + std::f32::consts::SQRT_2 + m_up,
                                        dx_t,
                                        dy_t,
                                        dz_t,
                                    );
                                    continue;
                                }
                            }
                        }

                        let (horz_ok, _) = match self.eval_body_passable(
                            nx,
                            cy,
                            nz,
                            can_float,
                            can_fly,
                            can_swim,
                            is_tall,
                            fire_immune,
                            &mut cache,
                        ) {
                            Ok(v) => v,
                            Err(ret) => return ret,
                        };
                        if horz_ok {
                            for drop in 1..=3 {
                                let nry_dn = cry - drop;
                                if nry_dn.abs() > range {
                                    break;
                                }
                                let ny = cy - drop;
                                let (ok_dn, m_dn) = match self.eval_standable(
                                    nx,
                                    ny,
                                    nz,
                                    can_float,
                                    can_fly,
                                    can_swim,
                                    is_tall,
                                    fire_immune,
                                    &mut cache,
                                ) {
                                    Ok(v) => v,
                                    Err(ret) => return ret,
                                };
                                if ok_dn {
                                    if nrx * nrx + nry_dn * nry_dn + nrz * nrz <= range_sq {
                                        scratch.relax(
                                            cur.idx,
                                            nrx,
                                            nry_dn,
                                            nrz,
                                            cur_g + 1.0 + 0.25 * (drop as f32) + m_dn,
                                            dx_t,
                                            dy_t,
                                            dz_t,
                                        );
                                    }
                                    break;
                                }
                                let (mid_ok, _) = match self.eval_passable(
                                    nx,
                                    ny,
                                    nz,
                                    can_float,
                                    can_fly,
                                    can_swim,
                                    fire_immune,
                                    &mut cache,
                                ) {
                                    Ok(v) => v,
                                    Err(ret) => return ret,
                                };
                                if !mid_ok {
                                    break;
                                }
                            }
                        }
                    }
                }

                if can_fly || can_swim {
                    for dy in [-1, 1] {
                        let nry = cry + dy;
                        if nry.abs() > range || crx * crx + nry * nry + crz * crz > range_sq {
                            continue;
                        }
                        let (ok, m) = match self.eval_standable(
                            cx,
                            cy + dy,
                            cz,
                            can_float,
                            can_fly,
                            can_swim,
                            is_tall,
                            fire_immune,
                            &mut cache,
                        ) {
                            Ok(v) => v,
                            Err(ret) => return ret,
                        };
                        if ok {
                            scratch.relax(cur.idx, crx, nry, crz, cur_g + 1.0 + m, dx_t, dy_t, dz_t);
                        }
                    }
                }

                for &(ox, oz) in &DIAGONALS {
                    let ok_x = if ox > 0 { card_ok[0] } else { card_ok[1] };
                    let ok_z = if oz > 0 { card_ok[2] } else { card_ok[3] };
                    if !(ok_x && ok_z) {
                        continue;
                    }
                    let nrx = crx + ox;
                    let nrz = crz + oz;
                    if nrx.abs() > range
                        || nrz.abs() > range
                        || nrx * nrx + cry * cry + nrz * nrz > range_sq
                    {
                        continue;
                    }
                    let (ok, m) = match self.eval_standable(
                        cx + ox,
                        cy,
                        cz + oz,
                        can_float,
                        can_fly,
                        can_swim,
                        is_tall,
                        fire_immune,
                        &mut cache,
                    ) {
                        Ok(v) => v,
                        Err(ret) => return ret,
                    };
                    if ok {
                        scratch.relax(
                            cur.idx,
                            nrx,
                            cry,
                            nrz,
                            cur_g + std::f32::consts::SQRT_2 + m,
                            dx_t,
                            dy_t,
                            dz_t,
                        );
                    }
                }
            }

            if goal_id == NONE {
                return pack_status(-1);
            }

            scratch.rev_path.clear();
            let mut p = goal_id;
            let mut steps = 0usize;
            let limit = scratch.nodes.len();
            while p != NONE && steps <= limit {
                scratch.rev_path.push(p);
                if p == start_id {
                    break;
                }
                p = scratch.nodes[p as usize].parent;
                steps += 1;
            }
            scratch.rev_path.reverse();

            let count = scratch.rev_path.len();
            let Some(needed) = count.checked_mul(12) else {
                return pack_status(ERR_OUTPUT_CAPACITY);
            };
            if out_buf.len() < needed {
                return pack_status(ERR_OUTPUT_CAPACITY);
            }
            for (i, &nid) in scratch.rev_path.iter().enumerate() {
                let node = &scratch.nodes[nid as usize];
                let off = i * 12;
                write_i32_le(out_buf, off, sx + node.rx as i32);
                write_i32_le(out_buf, off + 4, sy + node.ry as i32);
                write_i32_le(out_buf, off + 8, sz + node.rz as i32);
            }
            pack_status(count as i32)
        })
    }

    #[inline]
    fn read_astar_voxel(
        &mut self,
        bx: i32,
        by: i32,
        bz: i32,
        cache: &mut (i32, i32, i32, u32),
    ) -> Result<u8, i64> {
        let code = match self.get_voxel_cached(bx, by, bz, cache) {
            Ok(c) => c,
            Err((cx, sy, cz)) => return Err(pack_need_section(cx, sy, cz)),
        };
        if code == VOXEL_NON_FULL_FALLBACK || code == VOXEL_SLOPE {
            return Err(pack_status(STATUS_FALLBACK_JAVA));
        }
        Ok(code)
    }

    #[allow(clippy::too_many_arguments)]
    #[inline]
    fn eval_passable(
        &mut self,
        bx: i32,
        by: i32,
        bz: i32,
        can_float: bool,
        can_fly: bool,
        can_swim: bool,
        fire_immune: bool,
        cache: &mut (i32, i32, i32, u32),
    ) -> Result<(bool, f32), i64> {
        let code = self.read_astar_voxel(bx, by, bz, cache)?;
        match code {
            VOXEL_OPEN => Ok((true, 0.0)),
            VOXEL_WATER => {
                if can_swim {
                    Ok((true, 0.0))
                } else if can_float {
                    Ok((true, 8.0))
                } else {
                    Ok((false, -1.0))
                }
            }
            VOXEL_LAVA => {
                if fire_immune && (can_fly || can_swim) {
                    Ok((true, 8.0))
                } else {
                    Ok((false, -1.0))
                }
            }
            _ => Ok((false, -1.0)),
        }
    }

    #[allow(clippy::too_many_arguments)]
    #[inline]
    fn eval_body_passable(
        &mut self,
        bx: i32,
        by: i32,
        bz: i32,
        can_float: bool,
        can_fly: bool,
        can_swim: bool,
        is_tall: bool,
        fire_immune: bool,
        cache: &mut (i32, i32, i32, u32),
    ) -> Result<(bool, f32), i64> {
        let (ok0, m0) =
            self.eval_passable(bx, by, bz, can_float, can_fly, can_swim, fire_immune, cache)?;
        if !ok0 {
            return Ok((false, -1.0));
        }
        if is_tall {
            let (ok1, m1) = self.eval_passable(
                bx,
                by + 1,
                bz,
                can_float,
                can_fly,
                can_swim,
                fire_immune,
                cache,
            )?;
            if !ok1 {
                return Ok((false, -1.0));
            }
            return Ok((true, m0.max(m1)));
        }
        Ok((true, m0))
    }

    #[allow(clippy::too_many_arguments)]
    #[inline]
    fn eval_standable(
        &mut self,
        bx: i32,
        by: i32,
        bz: i32,
        can_float: bool,
        can_fly: bool,
        can_swim: bool,
        is_tall: bool,
        fire_immune: bool,
        cache: &mut (i32, i32, i32, u32),
    ) -> Result<(bool, f32), i64> {
        let body_code = self.read_astar_voxel(bx, by, bz, cache)?;
        let m0: f32 = match body_code {
            VOXEL_OPEN => 0.0,
            VOXEL_WATER if can_swim => 0.0,
            VOXEL_WATER if can_float => 8.0,
            VOXEL_LAVA if fire_immune && (can_fly || can_swim) => 8.0,
            _ => return Ok((false, -1.0)),
        };
        let mut total_m: f32 = m0;
        if is_tall {
            let (ok1, m1) = self.eval_passable(
                bx,
                by + 1,
                bz,
                can_float,
                can_fly,
                can_swim,
                fire_immune,
                cache,
            )?;
            if !ok1 {
                return Ok((false, -1.0));
            }
            total_m = total_m.max(m1);
        }
        if can_fly
            || (can_swim && (body_code == VOXEL_WATER || (fire_immune && body_code == VOXEL_LAVA)))
        {
            return Ok((true, total_m));
        }
        if body_code == VOXEL_WATER && can_float {
            return Ok((true, total_m));
        }
        let below = self.read_astar_voxel(bx, by - 1, bz, cache)?;
        match below {
            VOXEL_FULL_SOLID | VOXEL_LEAVES => Ok((true, total_m)),
            VOXEL_WATER if can_float => Ok((true, total_m.max(8.0))),
            _ => Ok((false, -1.0)),
        }
    }
}

impl Default for VoxelWorld {
    fn default() -> Self {
        Self::new()
    }
}

enum LosStep {
    Continue,
    Return(i64),
}

#[inline]
fn dda_axis(origin: f64, block: i32, delta: f64) -> (i32, f64, f64) {
    if delta > 0.0 {
        let t_delta = 1.0 / delta;
        let t_max = ((block as f64) + 1.0 - origin) * t_delta;
        (1, t_delta, t_max)
    } else if delta < 0.0 {
        let t_delta = -1.0 / delta;
        let t_max = (origin - (block as f64)) * t_delta;
        (-1, t_delta, t_max)
    } else {
        (0, f64::INFINITY, f64::INFINITY)
    }
}

#[inline]
fn manhattan_h(rx: i32, ry: i32, rz: i32, tx: i32, ty: i32, tz: i32) -> f32 {
    ((rx - tx).abs() + (ry - ty).abs() + (rz - tz).abs()) as f32
}

#[inline]
fn pack_rel(rx: i32, ry: i32, rz: i32) -> u32 {
    (((rx + 64) as u32) & 0xFF)
        | ((((ry + 64) as u32) & 0xFF) << 8)
        | ((((rz + 64) as u32) & 0xFF) << 16)
}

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
    fn clear(&mut self) {
        self.items.clear();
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
                if item.f < best_f {
                    best_f = item.f;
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

struct GridNode {
    rx: i16,
    ry: i16,
    rz: i16,
    closed: u8,
    g: f32,
    parent: u32,
}

struct AStarScratch {
    keys: Vec<u32>,
    gens: Vec<u32>,
    node_ids: Vec<u32>,
    mask: usize,
    cur_gen: u32,
    used: usize,
    nodes: Vec<GridNode>,
    heap: QuarternaryHeap,
    rev_path: Vec<u32>,
}

impl AStarScratch {
    fn new() -> Self {
        let cap = 4_096usize;
        Self {
            keys: vec![0u32; cap],
            gens: vec![0u32; cap],
            node_ids: vec![0u32; cap],
            mask: cap - 1,
            cur_gen: 1,
            used: 0,
            nodes: Vec::with_capacity(1_024),
            heap: QuarternaryHeap::with_capacity(512),
            rev_path: Vec::with_capacity(128),
        }
    }

    fn reset(&mut self) {
        self.cur_gen = self.cur_gen.wrapping_add(1);
        if self.cur_gen == 0 {
            self.gens.fill(0);
            self.cur_gen = 1;
        }
        self.used = 0;
        self.nodes.clear();
        self.heap.clear();
        self.rev_path.clear();
    }

    #[inline]
    fn hash_slot(key: u32, mask: usize) -> usize {
        (key.wrapping_mul(0x9E37_79B1) as usize) & mask
    }

    fn grow(&mut self) {
        let new_cap = (self.keys.len() * 2).max(4_096);
        let new_mask = new_cap - 1;
        let mut new_keys = vec![0u32; new_cap];
        let mut new_gens = vec![0u32; new_cap];
        let mut new_ids = vec![0u32; new_cap];
        let g = self.cur_gen;
        for i in 0..self.keys.len() {
            if self.gens[i] == g {
                let k = self.keys[i];
                let mut s = Self::hash_slot(k, new_mask);
                while new_gens[s] == g {
                    s = (s + 1) & new_mask;
                }
                new_gens[s] = g;
                new_keys[s] = k;
                new_ids[s] = self.node_ids[i];
            }
        }
        self.keys = new_keys;
        self.gens = new_gens;
        self.node_ids = new_ids;
        self.mask = new_mask;
    }

    #[inline]
    fn get_or_insert(&mut self, rx: i32, ry: i32, rz: i32) -> u32 {
        if (self.used + 1) * 2 >= self.keys.len() {
            self.grow();
        }
        let key = pack_rel(rx, ry, rz);
        let g = self.cur_gen;
        let mut s = Self::hash_slot(key, self.mask);
        while self.gens[s] == g {
            if self.keys[s] == key {
                return self.node_ids[s];
            }
            s = (s + 1) & self.mask;
        }
        let id = self.nodes.len() as u32;
        self.nodes.push(GridNode {
            rx: rx as i16,
            ry: ry as i16,
            rz: rz as i16,
            closed: 0,
            g: f32::INFINITY,
            parent: NONE,
        });
        self.gens[s] = g;
        self.keys[s] = key;
        self.node_ids[s] = id;
        self.used += 1;
        id
    }

    #[allow(clippy::too_many_arguments)]
    #[inline]
    fn relax(
        &mut self,
        parent_id: u32,
        nrx: i32,
        nry: i32,
        nrz: i32,
        tentative_g: f32,
        dx_t: i32,
        dy_t: i32,
        dz_t: i32,
    ) {
        let nid = self.get_or_insert(nrx, nry, nrz);
        let node = &mut self.nodes[nid as usize];
        if node.closed != 0 || tentative_g >= node.g {
            return;
        }
        node.g = tentative_g;
        node.parent = parent_id;
        let h = manhattan_h(nrx, nry, nrz, dx_t, dy_t, dz_t);
        self.heap.push(HeapItem {
            f: tentative_g + h * 1.5,
            idx: nid,
        });
    }
}

thread_local! {
    static ASTAR_SCRATCH: RefCell<AStarScratch> = RefCell::new(AStarScratch::new());
}

pub fn create_world() -> u64 {
    arena::insert(VoxelWorld::new(), 0)
}

pub fn with_world<R, F>(handle: u64, f: F) -> Result<R, i32>
where
    F: FnOnce(&mut VoxelWorld) -> R,
{
    arena::with_mut::<VoxelWorld, R, _>(handle, |w, bytes| {
        let res = f(w);
        *bytes = w.estimated_bytes();
        res
    })
    .ok_or(ERR_INVALID_HANDLE)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::unpack_need_section;

    fn filled_nibbles(code: u8) -> [u8; SECTION_BYTES] {
        let c = code & 0x0F;
        [(c << 4) | c; SECTION_BYTES]
    }

    fn set_nibble_local(buf: &mut [u8; SECTION_BYTES], lx: i32, ly: i32, lz: i32, code: u8) {
        write_nibble(buf, voxel_idx(lx, ly, lz), code);
    }

    #[test]
    fn upload_patch_evict_and_lru_cap() {
        let mut w = VoxelWorld::new();
        let mut sec = filled_nibbles(VOXEL_OPEN);
        set_nibble_local(&mut sec, 1, 2, 3, VOXEL_LEAVES);
        set_nibble_local(&mut sec, 4, 5, 6, VOXEL_SLOPE);
        set_nibble_local(&mut sec, 7, 8, 9, VOXEL_NON_FULL_FALLBACK);

        let mask = w.upload_section(0, 0, 0, &sec).unwrap();
        assert_eq!(mask, FLAG_HAS_LEAVES | FLAG_HAS_SLOPE | FLAG_HAS_FALLBACK);
        assert_eq!(w.live_sections(), 1);
        assert_eq!(w.estimated_bytes(), SECTION_BYTES);

        let mut batch = vec![0u8; 2 * PATCH_RECORD_BYTES];
        write_i32_le(&mut batch, 0, 1);
        write_i32_le(&mut batch, 4, 2);
        write_i32_le(&mut batch, 8, 3);
        write_i32_le(&mut batch, 12, VOXEL_OPEN as i32);
        write_i32_le(&mut batch, 16, 4);
        write_i32_le(&mut batch, 20, 5);
        write_i32_le(&mut batch, 24, 6);
        write_i32_le(&mut batch, 28, VOXEL_OPEN as i32);
        assert_eq!(w.patch_batch(&batch, 2).unwrap(), 2);

        let slot = w.slots[w.index[&SectionKey { cx: 0, sy: 0, cz: 0 }] as usize]
            .as_ref()
            .unwrap();
        assert_eq!(slot.summary_mask(), FLAG_HAS_FALLBACK);

        assert_eq!(w.evict_section(0, 0, 0), 1);
        assert_eq!(w.evict_section(0, 0, 0), 0);
        assert_eq!(w.live_sections(), 0);

        let open = filled_nibbles(VOXEL_OPEN);
        for i in 0..(MAX_SECTIONS + 25) {
            w.upload_section(i as i32, 0, 0, &open).unwrap();
        }
        assert_eq!(w.live_sections(), MAX_SECTIONS);
        assert_eq!(w.estimated_bytes(), MAX_SECTIONS * SECTION_BYTES);
        assert!(!w.index.contains_key(&SectionKey { cx: 0, sy: 0, cz: 0 }));
        assert!(w.index.contains_key(&SectionKey { cx: 25, sy: 0, cz: 0 }));
    }

    #[test]
    fn raycast_los_clear_blocked_fallback_and_need_section() {
        let mut w = VoxelWorld::new();
        let mut sec = filled_nibbles(VOXEL_OPEN);
        set_nibble_local(&mut sec, 5, 4, 4, VOXEL_FULL_SOLID);
        set_nibble_local(&mut sec, 5, 6, 4, VOXEL_NON_FULL_FALLBACK);
        set_nibble_local(&mut sec, 5, 7, 4, VOXEL_SLOPE);
        w.upload_section(0, 0, 0, &sec).unwrap();

        assert_eq!(w.raycast_los(1.5, 2.5, 4.5, 14.5, 2.5, 4.5), pack_status(1));
        assert_eq!(w.raycast_los(1.5, 4.5, 4.5, 14.5, 4.5, 4.5), pack_status(0));
        assert_eq!(
            w.raycast_los(1.5, 6.5, 4.5, 14.5, 6.5, 4.5),
            pack_status(STATUS_FALLBACK_JAVA)
        );
        assert_eq!(
            w.raycast_los(1.5, 7.5, 4.5, 14.5, 7.5, 4.5),
            pack_status(STATUS_FALLBACK_JAVA)
        );

        let miss = w.raycast_los(1.5, 2.5, 4.5, -5.5, -2.5, 4.5);
        assert!(miss < 0);
        let (mcx, msy, mcz) = unpack_need_section(miss).unwrap();
        assert!(mcx == -1 || msy == -1);
        assert_eq!(mcz, 0);

        assert_eq!(w.raycast_los(1.5, 4.5, 4.5, 1.5, 4.5, 4.5), pack_status(1));
        let mut sec_ep = filled_nibbles(VOXEL_OPEN);
        set_nibble_local(&mut sec_ep, 13, 2, 4, VOXEL_FULL_SOLID);
        w.upload_section(0, 0, 0, &sec_ep).unwrap();
        assert_eq!(w.raycast_los(1.3, 2.5, 4.5, 13.0, 2.5, 4.5), pack_status(0));
    }

    #[test]
    fn astar_grid_routes_wall_steps_and_handles_missing_and_fallback() {
        let mut w = VoxelWorld::new();
        let mut sec = filled_nibbles(VOXEL_OPEN);
        for z in 0..16 {
            for x in 0..16 {
                set_nibble_local(&mut sec, x, 1, z, VOXEL_FULL_SOLID);
            }
        }
        for i in 0..16 {
            for y in 2..=4 {
                set_nibble_local(&mut sec, 0, y, i, VOXEL_FULL_SOLID);
                set_nibble_local(&mut sec, i, y, 0, VOXEL_FULL_SOLID);
                set_nibble_local(&mut sec, i, y, 15, VOXEL_FULL_SOLID);
            }
        }
        for z in 1..=10 {
            set_nibble_local(&mut sec, 5, 2, z, VOXEL_FULL_SOLID);
            set_nibble_local(&mut sec, 5, 3, z, VOXEL_FULL_SOLID);
        }
        set_nibble_local(&mut sec, 10, 2, 5, VOXEL_FULL_SOLID);
        w.upload_section(0, 0, 0, &sec).unwrap();

        let mut out = vec![0u8; 4096];
        let res = w.solve_astar_grid(2, 2, 5, 10, 3, 5, 2048, 32, MOB_TALL_2, &mut out);
        assert!(res >= 0, "unexpected need_section: {:?}", unpack_need_section(res));
        let count = res as i32;
        assert!(count > 8, "expected routed path, got {count}");
        assert_eq!(read_i32_le(&out, 0), 2);
        assert_eq!(read_i32_le(&out, 4), 2);
        assert_eq!(read_i32_le(&out, 8), 5);
        let last = ((count as usize) - 1) * 12;
        assert_eq!(read_i32_le(&out, last), 10);
        assert_eq!(read_i32_le(&out, last + 4), 3);
        assert_eq!(read_i32_le(&out, last + 8), 5);

        let cross_miss = w.solve_astar_grid(12, 2, 5, 18, 2, 5, 1024, 32, MOB_TALL_2, &mut out);
        assert!(cross_miss < 0);
        assert_eq!(unpack_need_section(cross_miss), Some((1, 0, 0)));
        let mut sec_east = filled_nibbles(VOXEL_OPEN);
        for z in 0..16 {
            for x in 0..16 {
                set_nibble_local(&mut sec_east, x, 1, z, VOXEL_FULL_SOLID);
            }
        }
        w.upload_section(1, 0, 0, &sec_east).unwrap();
        let cross_ok = w.solve_astar_grid(12, 2, 5, 18, 2, 5, 1024, 32, MOB_TALL_2, &mut out);
        assert!(cross_ok >= 0);
        assert_eq!(cross_ok as i32, 7);

        let mut batch = vec![0u8; PATCH_RECORD_BYTES];
        write_i32_le(&mut batch, 0, 10);
        write_i32_le(&mut batch, 4, 3);
        write_i32_le(&mut batch, 8, 5);
        write_i32_le(&mut batch, 12, VOXEL_NON_FULL_FALLBACK as i32);
        w.patch_batch(&batch, 1).unwrap();
        let fb = w.solve_astar_grid(2, 2, 5, 10, 3, 5, 512, 32, MOB_TALL_2, &mut out);
        assert!(fb >= 0);
        assert_eq!(fb as i32, STATUS_FALLBACK_JAVA);

        let miss = w.solve_astar_grid(-32, -16, -48, -30, -16, -48, 512, 16, 0, &mut out);
        assert!(miss < 0);
        assert_eq!(unpack_need_section(miss), Some((-2, -1, -3)));

        let mut boxed = filled_nibbles(VOXEL_FULL_SOLID);
        set_nibble_local(&mut boxed, 2, 2, 2, VOXEL_OPEN);
        set_nibble_local(&mut boxed, 10, 2, 2, VOXEL_OPEN);
        w.upload_section(4, 0, 0, &boxed).unwrap();
        let no_path = w.solve_astar_grid(66, 2, 2, 74, 2, 2, 512, 16, 0, &mut out);
        assert!(no_path >= 0);
        assert_eq!(no_path as i32, -1);

        let extreme = w.solve_astar_grid(66, 2, 2, i32::MIN, i32::MAX, i32::MIN, 512, 16, 0, &mut out);
        assert!(extreme >= 0);
        assert_eq!(extreme as i32, -1);

        let mut air_room = filled_nibbles(VOXEL_FULL_SOLID);
        for x in 1..15 {
            for y in 1..15 {
                for z in 1..15 {
                    set_nibble_local(&mut air_room, x, y, z, VOXEL_OPEN);
                }
            }
        }
        w.upload_section(8, 0, 0, &air_room).unwrap();
        let swim_air = w.solve_astar_grid(130, 6, 6, 136, 10, 6, 512, 16, MOB_CAN_SWIM, &mut out);
        assert!(swim_air >= 0);
        assert_eq!(swim_air as i32, -1);
        let fly_air = w.solve_astar_grid(130, 6, 6, 136, 10, 6, 512, 16, MOB_CAN_FLY, &mut out);
        assert!(fly_air >= 0 && (fly_air as i32) > 5);

        let mut water_tank = filled_nibbles(VOXEL_FULL_SOLID);
        for x in 1..15 {
            for y in 1..15 {
                for z in 1..15 {
                    set_nibble_local(&mut water_tank, x, y, z, VOXEL_WATER);
                }
            }
        }
        w.upload_section(9, 0, 0, &water_tank).unwrap();
        let swim_ok = w.solve_astar_grid(146, 4, 6, 152, 10, 6, 1024, 16, MOB_CAN_SWIM, &mut out);
        assert!(swim_ok >= 0 && (swim_ok as i32) > 6);
    }
}
