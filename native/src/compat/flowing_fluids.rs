use crate::arena;
use crate::ffi::{
    pack_need_section, pack_status, read_i32_le, write_i32_le, ERR_INVALID_ARGUMENT,
    ERR_INVALID_HANDLE, ERR_OUTPUT_CAPACITY,
};
pub use crate::ffi::{STATUS_FALLBACK_JAVA, STATUS_NEED_SECTION};
use rustc_hash::FxHashMap;

pub const PATCH_BATCH_RECORD_BYTES: usize = 20;

pub const VOXEL_AMOUNT_MASK: u8 = 0x0F;
pub const VOXEL_FOREIGN_AMOUNT: u8 = 9;
pub const VOXEL_AIR: u8 = 0x10;
pub const VOXEL_FULL_SOLID: u8 = 0x20;
pub const VOXEL_SIMPLE_LIQUID: u8 = 0x40;
pub const VOXEL_FALLBACK: u8 = 0x80;

const MAX_SECTIONS: usize = 2_048;
const SECTION_BYTES: usize = 4_096;
const MAX_SLOPE_DIST: i32 = 8;
const MAX_CONNECTED_DEPTH: i32 = 4_096;

// 0=N,1=E,2=S,3=W; MC 3D: 0=D,1=U,2=N,3=S,4=W,5=E
const HORIZ_DX: [i32; 4] = [0, 1, 0, -1];
const HORIZ_DZ: [i32; 4] = [-1, 0, 1, 0];
const HORIZ_TO_MC_DIR: [u8; 4] = [2, 5, 3, 4];

const HORIZONTAL_PERMUTATIONS: [[u8; 4]; 24] = [
    [0, 1, 2, 3],
    [0, 1, 3, 2],
    [0, 3, 1, 2],
    [3, 0, 1, 2],
    [3, 0, 2, 1],
    [0, 3, 2, 1],
    [0, 2, 3, 1],
    [0, 2, 1, 3],
    [2, 0, 1, 3],
    [2, 0, 3, 1],
    [2, 3, 0, 1],
    [3, 2, 0, 1],
    [3, 2, 1, 0],
    [2, 3, 1, 0],
    [2, 1, 3, 0],
    [2, 1, 0, 3],
    [1, 2, 0, 3],
    [1, 2, 3, 0],
    [1, 3, 2, 0],
    [3, 1, 2, 0],
    [3, 1, 0, 2],
    [1, 3, 0, 2],
    [1, 0, 3, 2],
    [1, 0, 2, 3],
];

#[inline]
fn is_fallback(v: u8) -> bool {
    (v & VOXEL_FALLBACK) != 0
        || (v & VOXEL_AMOUNT_MASK) == VOXEL_FOREIGN_AMOUNT
        || (v & (VOXEL_AIR | VOXEL_FULL_SOLID | VOXEL_SIMPLE_LIQUID)) == 0
}

#[inline]
fn is_air(v: u8) -> bool {
    (v & VOXEL_AIR) != 0 && !is_fallback(v)
}

#[inline]
fn is_solid(v: u8) -> bool {
    (v & VOXEL_FULL_SOLID) != 0 && !is_fallback(v)
}

#[inline]
fn is_simple_liquid(v: u8) -> bool {
    (v & VOXEL_SIMPLE_LIQUID) != 0 && !is_fallback(v)
}

#[inline]
fn is_air_or_partial(v: u8) -> bool {
    if is_fallback(v) {
        return false;
    }
    (v & VOXEL_AIR) != 0 || ((v & VOXEL_SIMPLE_LIQUID) != 0 && (v & VOXEL_AMOUNT_MASK) < 8)
}

#[inline]
fn can_spread_horiz(v: u8, flow_amount: i32) -> bool {
    if (v & VOXEL_AIR) != 0 {
        return true;
    }
    (v & VOXEL_SIMPLE_LIQUID) != 0 && ((v & VOXEL_AMOUNT_MASK) as i32) < flow_amount
}

#[inline]
fn can_flow_down_voxel(v: u8) -> bool {
    (v & VOXEL_AIR) != 0 || ((v & VOXEL_SIMPLE_LIQUID) != 0 && (v & VOXEL_AMOUNT_MASK) < 8)
}

#[inline]
fn voxel_idx(bx: i32, by: i32, bz: i32) -> usize {
    (((by & 15) as usize) << 8) | (((bz & 15) as usize) << 4) | ((bx & 15) as usize)
}

#[inline]
fn pack_pos_key(x: i32, y: i32, z: i32) -> u64 {
    (((x as u64) & 0x3FF_FFFF) << 38)
        | (((z as u64) & 0x3FF_FFFF) << 12)
        | ((y as u64) & 0xFFF)
}

#[inline]
fn next_perm_index(seed: &mut u64) -> usize {
    *seed = seed.wrapping_add(0x9E37_79B9_7F4A_7C15);
    let mut z = *seed;
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^= z >> 31;
    (z % 24) as usize
}

#[derive(Clone, Copy, PartialEq, Eq, Hash)]
struct SectionKey {
    cx: i32,
    sy: i32,
    cz: i32,
    fluid_id: u16,
}

struct SectionSlot {
    key: SectionKey,
    last_epoch: u32,
    last_use: u64,
    slice_ap: [u16; 16],
    slice_fb: [u16; 16],
    slice_sol: [u16; 16],
    voxels: Box<[u8; SECTION_BYTES]>,
}

impl SectionSlot {
    fn recompute_summary(&mut self) {
        self.slice_ap = [0u16; 16];
        self.slice_fb = [0u16; 16];
        self.slice_sol = [0u16; 16];
        for ly in 0..16usize {
            let mut ap = 0u16;
            let mut fb = 0u16;
            let mut sol = 0u16;
            let base = ly << 8;
            for &v in &self.voxels[base..base + 256] {
                if is_fallback(v) {
                    fb += 1;
                } else if is_air_or_partial(v) {
                    ap += 1;
                } else if (v & VOXEL_FULL_SOLID) != 0 {
                    sol += 1;
                }
            }
            self.slice_ap[ly] = ap;
            self.slice_fb[ly] = fb;
            self.slice_sol[ly] = sol;
        }
    }

    #[inline]
    fn patch(&mut self, idx: usize, new_v: u8) {
        let old_v = self.voxels[idx];
        if old_v == new_v {
            return;
        }
        let ly = idx >> 8;
        if is_fallback(old_v) {
            self.slice_fb[ly] = self.slice_fb[ly].saturating_sub(1);
        } else if is_air_or_partial(old_v) {
            self.slice_ap[ly] = self.slice_ap[ly].saturating_sub(1);
        } else if (old_v & VOXEL_FULL_SOLID) != 0 {
            self.slice_sol[ly] = self.slice_sol[ly].saturating_sub(1);
        }

        self.voxels[idx] = new_v;

        if is_fallback(new_v) {
            self.slice_fb[ly] = self.slice_fb[ly].saturating_add(1);
        } else if is_air_or_partial(new_v) {
            self.slice_ap[ly] = self.slice_ap[ly].saturating_add(1);
        } else if (new_v & VOXEL_FULL_SOLID) != 0 {
            self.slice_sol[ly] = self.slice_sol[ly].saturating_add(1);
        }
    }

    #[inline]
    fn y_range_clean(&self, ly_min: usize, ly_max: usize, require_no_solids: bool) -> bool {
        for ly in ly_min..=ly_max {
            if self.slice_ap[ly] > 0 || self.slice_fb[ly] > 0 {
                return false;
            }
            if require_no_solids && self.slice_sol[ly] > 0 {
                return false;
            }
        }
        true
    }
}

struct SeenSet {
    keys: Vec<u64>,
    gens: Vec<u32>,
    mask: usize,
    cur_gen: u32,
}

impl SeenSet {
    fn new(cap_pow2: usize) -> Self {
        let cap = cap_pow2.max(256).next_power_of_two();
        Self {
            keys: vec![0u64; cap],
            gens: vec![0u32; cap],
            mask: cap - 1,
            cur_gen: 1,
        }
    }

    fn reset(&mut self, expected_entries: usize) {
        let needed = (expected_entries.saturating_mul(2)).max(256).next_power_of_two();
        if needed > self.keys.len() {
            self.keys.resize(needed, 0);
            self.gens.fill(0);
            self.gens.resize(needed, 0);
            self.mask = needed - 1;
            self.cur_gen = 1;
            return;
        }
        self.cur_gen = self.cur_gen.wrapping_add(1);
        if self.cur_gen == 0 {
            self.gens.fill(0);
            self.cur_gen = 1;
        }
    }

    #[inline]
    fn hash_slot(&self, key: u64) -> usize {
        ((key.wrapping_mul(0x9E37_79B9_7F4A_7C15) >> 32) as usize) & self.mask
    }

    #[inline]
    fn contains(&self, key: u64) -> bool {
        let mut slot = self.hash_slot(key);
        let g = self.cur_gen;
        while self.gens[slot] == g {
            if self.keys[slot] == key {
                return true;
            }
            slot = (slot + 1) & self.mask;
        }
        false
    }

    #[inline]
    fn insert(&mut self, key: u64) -> bool {
        let mut slot = self.hash_slot(key);
        let g = self.cur_gen;
        while self.gens[slot] == g {
            if self.keys[slot] == key {
                return false;
            }
            slot = (slot + 1) & self.mask;
        }
        self.gens[slot] = g;
        self.keys[slot] = key;
        true
    }
}

struct QueueNode {
    x: i32,
    y: i32,
    z: i32,
    voxel: u8,
    entry_dir: u8,
    new_amount: u8,
    added_amount: u8,
}

pub struct FFWorldCache {
    slots: Vec<Option<SectionSlot>>,
    free_slots: Vec<usize>,
    index: FxHashMap<SectionKey, usize>,
    known_fluids: Vec<u16>,
    live_sections: usize,
    current_epoch: u32,
    epoch_initialized: bool,
    use_clock: u64,
    seen: SeenSet,
    bfs_queue: Vec<QueueNode>,
}

impl FFWorldCache {
    pub fn new() -> Self {
        Self {
            slots: Vec::with_capacity(64),
            free_slots: Vec::with_capacity(32),
            index: FxHashMap::default(),
            known_fluids: Vec::with_capacity(4),
            live_sections: 0,
            current_epoch: 0,
            epoch_initialized: false,
            use_clock: 1,
            seen: SeenSet::new(1024),
            bfs_queue: Vec::with_capacity(128),
        }
    }

    #[inline]
    pub fn estimated_bytes(&self) -> usize {
        self.live_sections * SECTION_BYTES
    }

    pub fn begin_tick(&mut self, tick_epoch: u32) -> i32 {
        self.current_epoch = tick_epoch;
        self.epoch_initialized = true;
        0
    }

    pub fn upload_section(
        &mut self,
        cx: i32,
        sy: i32,
        cz: i32,
        fluid_id: u16,
        tick_epoch: u32,
        voxels4096: &[u8],
    ) -> Result<i32, i32> {
        if voxels4096.len() < SECTION_BYTES {
            return Err(ERR_INVALID_ARGUMENT);
        }
        if !self.epoch_initialized {
            self.current_epoch = tick_epoch;
        }
        if !self.known_fluids.contains(&fluid_id) && self.known_fluids.len() < 64 {
            self.known_fluids.push(fluid_id);
        }
        self.use_clock = self.use_clock.wrapping_add(1);
        let now = self.use_clock;
        let key = SectionKey {
            cx,
            sy,
            cz,
            fluid_id,
        };

        if let Some(&slot_idx) = self.index.get(&key) {
            if let Some(slot) = self.slots[slot_idx].as_mut() {
                slot.last_epoch = tick_epoch;
                slot.last_use = now;
                slot.voxels.copy_from_slice(&voxels4096[..SECTION_BYTES]);
                slot.recompute_summary();
                return Ok(0);
            }
        }

        if self.live_sections >= MAX_SECTIONS {
            let mut victim_idx = None;
            let mut victim_score = (true, u64::MAX);
            for (idx, slot_opt) in self.slots.iter().enumerate() {
                if let Some(slot) = slot_opt {
                    let is_current = slot.last_epoch == self.current_epoch;
                    let score = (is_current, slot.last_use);
                    if score < victim_score {
                        victim_score = score;
                        victim_idx = Some(idx);
                    }
                }
            }
            if let Some(vidx) = victim_idx {
                if let Some(slot) = self.slots[vidx].as_mut() {
                    self.index.remove(&slot.key);
                    slot.key = key;
                    slot.last_epoch = tick_epoch;
                    slot.last_use = now;
                    slot.voxels.copy_from_slice(&voxels4096[..SECTION_BYTES]);
                    slot.recompute_summary();
                    self.index.insert(key, vidx);
                    return Ok(0);
                }
            }
        }

        let mut boxed = Box::new([0u8; SECTION_BYTES]);
        boxed.copy_from_slice(&voxels4096[..SECTION_BYTES]);
        let mut slot = SectionSlot {
            key,
            last_epoch: tick_epoch,
            last_use: now,
            slice_ap: [0; 16],
            slice_fb: [0; 16],
            slice_sol: [0; 16],
            voxels: boxed,
        };
        slot.recompute_summary();

        let slot_idx = if let Some(free_idx) = self.free_slots.pop() {
            self.slots[free_idx] = Some(slot);
            free_idx
        } else {
            let idx = self.slots.len();
            self.slots.push(Some(slot));
            idx
        };
        self.index.insert(key, slot_idx);
        self.live_sections += 1;
        Ok(0)
    }

    pub fn patch_voxel(&mut self, bx: i32, by: i32, bz: i32, fluid_id: u16, encoded: u8) -> i32 {
        let cx = bx >> 4;
        let sy = by >> 4;
        let cz = bz >> 4;
        let vidx = voxel_idx(bx, by, bz);

        if fluid_id == 0 {
            let mut patched = 0i32;
            for i in 0..self.known_fluids.len() {
                let key = SectionKey {
                    cx,
                    sy,
                    cz,
                    fluid_id: self.known_fluids[i],
                };
                if let Some(&slot_idx) = self.index.get(&key) {
                    if let Some(slot) = self.slots[slot_idx].as_mut() {
                        slot.patch(vidx, encoded);
                        patched += 1;
                    }
                }
            }
            return patched;
        }

        let key = SectionKey {
            cx,
            sy,
            cz,
            fluid_id,
        };
        let mut patched = 0i32;
        if let Some(&slot_idx) = self.index.get(&key) {
            if let Some(slot) = self.slots[slot_idx].as_mut() {
                slot.patch(vidx, encoded);
                patched = 1;
            }
        }

        // Propagate fluid-invariant or fallback changes without evicting mixed fluid views
        let other_encoded = if is_simple_liquid(encoded) {
            Some(VOXEL_FALLBACK | VOXEL_FOREIGN_AMOUNT)
        } else if is_air(encoded) || is_solid(encoded) {
            Some(encoded)
        } else if is_fallback(encoded) {
            Some(VOXEL_FALLBACK)
        } else {
            None
        };
        if let Some(other_v) = other_encoded {
            for i in 0..self.known_fluids.len() {
                let other_fid = self.known_fluids[i];
                if other_fid == fluid_id {
                    continue;
                }
                let other_key = SectionKey {
                    cx,
                    sy,
                    cz,
                    fluid_id: other_fid,
                };
                if let Some(&slot_idx) = self.index.get(&other_key) {
                    if let Some(slot) = self.slots[slot_idx].as_mut() {
                        slot.patch(vidx, other_v);
                    }
                }
            }
        }
        patched
    }

    pub fn patch_batch(&mut self, in_buf: &[u8], count: usize) -> Result<i32, i32> {
        let needed = count
            .checked_mul(PATCH_BATCH_RECORD_BYTES)
            .ok_or(ERR_INVALID_ARGUMENT)?;
        if in_buf.len() < needed {
            return Err(ERR_INVALID_ARGUMENT);
        }
        let mut total_patched = 0i32;
        let mut i = 0usize;
        while i < count {
            let off0 = i * PATCH_BATCH_RECORD_BYTES;
            let bx = read_i32_le(in_buf, off0);
            let by = read_i32_le(in_buf, off0 + 4);
            let bz = read_i32_le(in_buf, off0 + 8);
            let fid0 = read_i32_le(in_buf, off0 + 12);
            let enc0 = read_i32_le(in_buf, off0 + 16);
            if !(0..=65_535).contains(&fid0) {
                return Err(ERR_INVALID_ARGUMENT);
            }

            // Group contiguous distinct-fluid updates for the same block so fallback never clobbers own liquid
            let mut end = i + 1;
            let mut run_fids = [0u16; 8];
            run_fids[0] = fid0 as u16;
            let mut run_len = 1usize;
            while end < count && run_len < run_fids.len() {
                let off = end * PATCH_BATCH_RECORD_BYTES;
                if read_i32_le(in_buf, off) != bx
                    || read_i32_le(in_buf, off + 4) != by
                    || read_i32_le(in_buf, off + 8) != bz
                {
                    break;
                }
                let fid = read_i32_le(in_buf, off + 12);
                if !(0..=65_535).contains(&fid) {
                    return Err(ERR_INVALID_ARGUMENT);
                }
                let f16 = fid as u16;
                if run_fids[..run_len].contains(&f16) {
                    break;
                }
                run_fids[run_len] = f16;
                run_len += 1;
                end += 1;
            }

            if run_len == 1 {
                total_patched += self.patch_voxel(bx, by, bz, fid0 as u16, (enc0 & 0xFF) as u8);
            } else {
                for pass in 0..2 {
                    for k in i..end {
                        let off = k * PATCH_BATCH_RECORD_BYTES;
                        let fid = read_i32_le(in_buf, off + 12) as u16;
                        let enc = (read_i32_le(in_buf, off + 16) & 0xFF) as u8;
                        let is_liq = is_simple_liquid(enc);
                        if (pass == 0 && !is_liq) || (pass == 1 && is_liq) {
                            total_patched += self.patch_voxel(bx, by, bz, fid, enc);
                        }
                    }
                }
            }
            i = end;
        }
        Ok(total_patched)
    }

    pub fn evict_section(&mut self, cx: i32, sy: i32, cz: i32) -> i32 {
        let mut removed = 0i32;
        for i in 0..self.known_fluids.len() {
            let key = SectionKey {
                cx,
                sy,
                cz,
                fluid_id: self.known_fluids[i],
            };
            if let Some(slot_idx) = self.index.remove(&key) {
                if self.slots[slot_idx].take().is_some() {
                    self.free_slots.push(slot_idx);
                    self.live_sections -= 1;
                    removed += 1;
                }
            }
        }
        removed
    }

    #[inline]
    fn lookup_slot(&self, cx: i32, sy: i32, cz: i32, fluid_id: u16) -> Option<usize> {
        let key = SectionKey {
            cx,
            sy,
            cz,
            fluid_id,
        };
        let &slot_idx = self.index.get(&key)?;
        self.slots[slot_idx].as_ref()?;
        Some(slot_idx)
    }

    #[inline]
    fn get_voxel_cached(
        &mut self,
        bx: i32,
        by: i32,
        bz: i32,
        fluid_id: u16,
        cache: &mut (i32, i32, i32, usize),
    ) -> Result<u8, (i32, i32, i32)> {
        let cx = bx >> 4;
        let sy = by >> 4;
        let cz = bz >> 4;
        let slot_idx = if cache.3 != usize::MAX && cache.0 == cx && cache.1 == sy && cache.2 == cz {
            cache.3
        } else {
            let Some(idx) = self.lookup_slot(cx, sy, cz, fluid_id) else {
                return Err((cx, sy, cz));
            };
            self.touch_slot(idx);
            *cache = (cx, sy, cz, idx);
            idx
        };
        let slot = self.slots[slot_idx].as_ref().unwrap();
        Ok(slot.voxels[voxel_idx(bx, by, bz)])
    }

    fn touch_slot(&mut self, slot_idx: usize) {
        self.use_clock = self.use_clock.wrapping_add(1);
        if let Some(slot) = self.slots[slot_idx].as_mut() {
            slot.last_use = self.use_clock;
            slot.last_epoch = self.current_epoch;
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn solve_slope_core(
        &mut self,
        ox: i32,
        oy: i32,
        oz: i32,
        fluid_id: u16,
        my_amount: i32,
        max_dist: i32,
        must_find_drop: bool,
        perm_index: i32,
    ) -> Result<i32, (i32, i32, i32)> {
        if !(1..=8).contains(&my_amount) || max_dist > MAX_SLOPE_DIST {
            return Ok(STATUS_FALLBACK_JAVA);
        }

        let mut sec_cache = (0i32, 0i32, 0i32, usize::MAX);
        let origin_v = self.get_voxel_cached(ox, oy, oz, fluid_id, &mut sec_cache)?;
        if is_fallback(origin_v) {
            return Ok(STATUS_FALLBACK_JAVA);
        }

        let perm = HORIZONTAL_PERMUTATIONS[perm_index.rem_euclid(24) as usize];
        let mut sorted_dir = [0u8; 4];
        let mut sorted_vox = [0u8; 4];
        let mut sorted_amt = [0i32; 4];

        for (k, &dir_u8) in perm.iter().enumerate() {
            let d = dir_u8 as usize;
            let nx = ox + HORIZ_DX[d];
            let nz = oz + HORIZ_DZ[d];
            let nv = self.get_voxel_cached(nx, oy, nz, fluid_id, &mut sec_cache)?;
            if is_fallback(nv) {
                return Ok(STATUS_FALLBACK_JAVA);
            }
            let namt = if is_simple_liquid(nv) {
                (nv & VOXEL_AMOUNT_MASK) as i32
            } else {
                0
            };
            let mut ins = k;
            while ins > 0 && sorted_amt[ins - 1] > namt {
                sorted_dir[ins] = sorted_dir[ins - 1];
                sorted_vox[ins] = sorted_vox[ins - 1];
                sorted_amt[ins] = sorted_amt[ins - 1];
                ins -= 1;
            }
            sorted_dir[ins] = dir_u8;
            sorted_vox[ins] = nv;
            sorted_amt[ins] = namt;
        }

        let mut found_steep = must_find_drop;
        let drop_thresh = my_amount - 1;
        let mut valid_dirs = [0u8; 4];
        let mut valid_amt = [0i32; 4];
        let mut valid_len = 0usize;

        for i in 0..4 {
            if can_spread_horiz(sorted_vox[i], my_amount) {
                if !found_steep && sorted_amt[i] < drop_thresh {
                    found_steep = true;
                }
                valid_dirs[valid_len] = sorted_dir[i];
                valid_amt[valid_len] = sorted_amt[i];
                valid_len += 1;
            }
        }

        if valid_len == 0 {
            return Ok(-1);
        }

        let deep_must_find_drop = must_find_drop || !found_steep;
        if max_dist < 1 {
            return Ok(if deep_must_find_drop {
                -1
            } else {
                valid_dirs[0] as i32
            });
        }

        for i in 0..valid_len {
            let d = valid_dirs[i] as usize;
            if valid_amt[i] < drop_thresh {
                return Ok(d as i32);
            }
            let bv = self.get_voxel_cached(
                ox + HORIZ_DX[d],
                oy - 1,
                oz + HORIZ_DZ[d],
                fluid_id,
                &mut sec_cache,
            )?;
            if is_fallback(bv) {
                return Ok(STATUS_FALLBACK_JAVA);
            }
            if can_flow_down_voxel(bv) {
                return Ok(d as i32);
            }
        }

        if max_dist < 2 {
            return Ok(if deep_must_find_drop {
                -1
            } else {
                valid_dirs[0] as i32
            });
        }

        let r = max_dist as usize;
        let side = 2 * r + 1;
        let mut visited = [0u8; 17 * 17];
        let mut queue = [(0i8, 0i8, 0u8, 0u8); 17 * 17];
        let mut head = 0usize;
        let mut tail = 0usize;

        for &d_u8 in valid_dirs.iter().take(valid_len) {
            let d = d_u8 as usize;
            let rx = HORIZ_DX[d] as i8;
            let rz = HORIZ_DZ[d] as i8;
            let idx = (rx as i32 + max_dist) as usize * side + (rz as i32 + max_dist) as usize;
            visited[idx] = 1;
            queue[tail] = (rx, rz, 1, d_u8);
            tail += 1;
        }

        let search_amount = my_amount + 1;
        while head < tail {
            let (rx, rz, depth, root_dir) = queue[head];
            head += 1;
            let next_depth = depth + 1;

            for d2 in 0..4 {
                let nrx = rx + HORIZ_DX[d2] as i8;
                let nrz = rz + HORIZ_DZ[d2] as i8;
                if depth == 1 && nrx == 0 && nrz == 0 {
                    continue;
                }
                let gx = nrx as i32 + max_dist;
                let gz = nrz as i32 + max_dist;
                if gx < 0 || gx >= side as i32 || gz < 0 || gz >= side as i32 {
                    continue;
                }
                let nidx = gx as usize * side + gz as usize;
                if visited[nidx] != 0 {
                    continue;
                }
                let wx = ox + nrx as i32;
                let wz = oz + nrz as i32;
                let nv = self.get_voxel_cached(wx, oy, wz, fluid_id, &mut sec_cache)?;
                if is_fallback(nv) {
                    return Ok(STATUS_FALLBACK_JAVA);
                }
                visited[nidx] = 1;
                if !can_spread_horiz(nv, search_amount) {
                    continue;
                }

                let namt = if is_simple_liquid(nv) {
                    (nv & VOXEL_AMOUNT_MASK) as i32
                } else {
                    0
                };
                let is_drop = if nrx == 0 && nrz == 0 {
                    false
                } else if namt < drop_thresh {
                    true
                } else {
                    let bv = self.get_voxel_cached(wx, oy - 1, wz, fluid_id, &mut sec_cache)?;
                    if is_fallback(bv) {
                        return Ok(STATUS_FALLBACK_JAVA);
                    }
                    can_flow_down_voxel(bv)
                };

                if is_drop {
                    return Ok(root_dir as i32);
                }
                if (next_depth as i32) < max_dist {
                    queue[tail] = (nrx, nrz, next_depth, root_dir);
                    tail += 1;
                }
            }
        }

        Ok(if deep_must_find_drop {
            -1
        } else {
            valid_dirs[0] as i32
        })
    }

    #[allow(clippy::too_many_arguments)]
    pub fn solve_slope(
        &mut self,
        ox: i32,
        oy: i32,
        oz: i32,
        fluid_id: u16,
        my_amount: i32,
        max_dist: i32,
        must_find_drop: bool,
        perm_index: i32,
        out_meta16: &mut [u8],
    ) -> i32 {
        if out_meta16.len() < 16 {
            return STATUS_FALLBACK_JAVA;
        }
        match self.solve_slope_core(
            ox,
            oy,
            oz,
            fluid_id,
            my_amount,
            max_dist,
            must_find_drop,
            perm_index,
        ) {
            Ok(code) => code,
            Err((cx, sy, cz)) => {
                write_need_section(out_meta16, cx, sy, cz);
                STATUS_NEED_SECTION
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn solve_slope_packed(
        &mut self,
        ox: i32,
        oy: i32,
        oz: i32,
        fluid_id: u16,
        my_amount: i32,
        max_dist: i32,
        must_find_drop: bool,
        perm_index: i32,
    ) -> i64 {
        match self.solve_slope_core(
            ox,
            oy,
            oz,
            fluid_id,
            my_amount,
            max_dist,
            must_find_drop,
            perm_index,
        ) {
            Ok(code) => pack_status(code),
            Err((cx, sy, cz)) => pack_need_section(cx, sy, cz),
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn try_fast_reject_connected(
        &self,
        ox: i32,
        oy: i32,
        oz: i32,
        fluid_id: u16,
        max_depth: i32,
        do_up: bool,
        do_down: bool,
    ) -> bool {
        let check_box = |r: i32, require_no_solids: bool| -> bool {
            let min_cx = (ox - r) >> 4;
            let max_cx = (ox + r) >> 4;
            let min_cz = (oz - r) >> 4;
            let max_cz = (oz + r) >> 4;
            let min_y = if do_down { oy - r } else { oy };
            let max_y = if do_up { oy + r } else { oy };
            let min_sy = min_y >> 4;
            let max_sy = max_y >> 4;

            let count_x = (max_cx - min_cx + 1) as i64;
            let count_y = (max_sy - min_sy + 1) as i64;
            let count_z = (max_cz - min_cz + 1) as i64;
            if count_x * count_y * count_z > 27 {
                return false;
            }

            for sy in min_sy..=max_sy {
                let sec_y0 = sy << 4;
                let ly_min = (min_y - sec_y0).clamp(0, 15) as usize;
                let ly_max = (max_y - sec_y0).clamp(0, 15) as usize;
                for cz in min_cz..=max_cz {
                    for cx in min_cx..=max_cx {
                        let Some(slot_idx) = self.lookup_slot(cx, sy, cz, fluid_id) else {
                            return false;
                        };
                        let slot = self.slots[slot_idx].as_ref().unwrap();
                        if !slot.y_range_clean(ly_min, ly_max, require_no_solids) {
                            return false;
                        }
                    }
                }
            }
            true
        };

        if !do_up && !do_down && max_depth <= 40 && check_box(4, true) {
            return true;
        }
        if !do_up && do_down && max_depth <= 40 && check_box(3, true) {
            return true;
        }
        check_box(max_depth, false)
    }

    #[allow(clippy::too_many_arguments)]
    pub fn solve_connected_place(
        &mut self,
        ox: i32,
        oy: i32,
        oz: i32,
        fluid_id: u16,
        amount_to_place: i32,
        max_depth: i32,
        flags: i32,
        rng_seed: u64,
        out_buf: &mut [u8],
        out_capacity: usize,
    ) -> i32 {
        if out_buf.len() < 16 {
            return ERR_OUTPUT_CAPACITY;
        }
        if amount_to_place <= 0 || max_depth <= 0 {
            return 0;
        }
        if max_depth > MAX_CONNECTED_DEPTH {
            return STATUS_FALLBACK_JAVA;
        }

        let do_up = (flags & 1) != 0;
        let do_down = (flags & 2) != 0;
        let ignore_start = (flags & 4) != 0;
        let record_dirs = (flags & 8) != 0;

        let mut sec_cache = (0i32, 0i32, 0i32, usize::MAX);
        let origin_v = match self.get_voxel_cached(ox, oy, oz, fluid_id, &mut sec_cache) {
            Ok(v) => v,
            Err((cx, sy, cz)) => {
                write_need_section(out_buf, cx, sy, cz);
                return STATUS_NEED_SECTION;
            }
        };
        if is_fallback(origin_v) || is_solid(origin_v) {
            return STATUS_FALLBACK_JAVA;
        }

        if self.try_fast_reject_connected(ox, oy, oz, fluid_id, max_depth, do_up, do_down) {
            return 0;
        }

        let depth_u = max_depth as usize;
        self.seen.reset(depth_u.saturating_mul(6).saturating_add(16));
        self.bfs_queue.clear();

        self.seen.insert(pack_pos_key(ox, oy, oz));
        self.bfs_queue.push(QueueNode {
            x: ox,
            y: oy,
            z: oz,
            voxel: origin_v,
            entry_dir: 0,
            new_amount: 0,
            added_amount: 0,
        });

        let mut rng = if rng_seed == 0 {
            0x9E37_79B9_7F4A_7C15
        } else {
            rng_seed
        };

        let status = self.add_surrounding_connected(
            0,
            fluid_id,
            depth_u,
            do_up,
            do_down,
            &mut rng,
            &mut sec_cache,
            out_buf,
        );
        if status != 0 {
            return status;
        }

        let mut remaining = amount_to_place;
        let mut idx = usize::from(ignore_start);
        let mut placement_count = 0usize;

        while idx < self.bfs_queue.len() {
            if self.bfs_queue.len() > depth_u {
                break;
            }
            let pv = self.bfs_queue[idx].voxel;
            if is_simple_liquid(pv) || is_air(pv) {
                let cur_amt = if is_simple_liquid(pv) {
                    (pv & VOXEL_AMOUNT_MASK) as i32
                } else {
                    0
                };
                let space = 8 - cur_amt;
                if space > 0 {
                    if space >= remaining {
                        let new_amt = cur_amt + remaining;
                        self.bfs_queue[idx].new_amount = new_amt as u8;
                        self.bfs_queue[idx].added_amount = remaining as u8;
                        placement_count += 1;
                        remaining = 0;
                        idx += 1;
                        break;
                    } else {
                        self.bfs_queue[idx].new_amount = 8;
                        self.bfs_queue[idx].added_amount = space as u8;
                        placement_count += 1;
                        remaining -= space;
                    }
                }
                if idx > 0 {
                    let st = self.add_surrounding_connected(
                        idx,
                        fluid_id,
                        depth_u,
                        do_up,
                        do_down,
                        &mut rng,
                        &mut sec_cache,
                        out_buf,
                    );
                    if st != 0 {
                        return st;
                    }
                }
            }
            idx += 1;
        }

        if remaining == amount_to_place || placement_count == 0 {
            return 0;
        }

        let visited_count = idx.min(self.bfs_queue.len());
        let record_count = if record_dirs {
            visited_count
        } else {
            placement_count
        };
        if record_count > out_capacity || out_buf.len() < record_count * 16 {
            return ERR_OUTPUT_CAPACITY;
        }

        let mut w = 0usize;
        for node in self.bfs_queue.iter().take(visited_count) {
            if !record_dirs && node.added_amount == 0 {
                continue;
            }
            write_i32_le(out_buf, w, node.x);
            write_i32_le(out_buf, w + 4, node.y);
            write_i32_le(out_buf, w + 8, node.z);
            out_buf[w + 12] = node.new_amount;
            out_buf[w + 13] = node.entry_dir;
            out_buf[w + 14] = node.added_amount;
            out_buf[w + 15] = 0;
            w += 16;
        }
        record_count as i32
    }

    #[allow(clippy::too_many_arguments)]
    fn add_surrounding_connected(
        &mut self,
        node_idx: usize,
        fluid_id: u16,
        depth_u: usize,
        do_up: bool,
        do_down: bool,
        rng: &mut u64,
        sec_cache: &mut (i32, i32, i32, usize),
        out_buf: &mut [u8],
    ) -> i32 {
        let bx = self.bfs_queue[node_idx].x;
        let by = self.bfs_queue[node_idx].y;
        let bz = self.bfs_queue[node_idx].z;
        let perm = HORIZONTAL_PERMUTATIONS[next_perm_index(rng)];

        for &d_u8 in &perm {
            let d = d_u8 as usize;
            let st = self.try_add_connected(
                bx + HORIZ_DX[d],
                by,
                bz + HORIZ_DZ[d],
                HORIZ_TO_MC_DIR[d],
                fluid_id,
                depth_u,
                sec_cache,
                out_buf,
            );
            if st != 0 {
                return if st == 1 { 0 } else { st };
            }
        }
        if do_up {
            let st = self.try_add_connected(
                bx,
                by + 1,
                bz,
                1,
                fluid_id,
                depth_u,
                sec_cache,
                out_buf,
            );
            if st != 0 {
                return if st == 1 { 0 } else { st };
            }
        }
        if do_down {
            let st = self.try_add_connected(
                bx,
                by - 1,
                bz,
                0,
                fluid_id,
                depth_u,
                sec_cache,
                out_buf,
            );
            if st != 0 {
                return if st == 1 { 0 } else { st };
            }
        }
        0
    }

    #[allow(clippy::too_many_arguments)]
    fn try_add_connected(
        &mut self,
        nx: i32,
        ny: i32,
        nz: i32,
        dir_mc: u8,
        fluid_id: u16,
        depth_u: usize,
        sec_cache: &mut (i32, i32, i32, usize),
        out_buf: &mut [u8],
    ) -> i32 {
        let key = pack_pos_key(nx, ny, nz);
        if self.seen.contains(key) {
            return 0;
        }
        let nv = match self.get_voxel_cached(nx, ny, nz, fluid_id, sec_cache) {
            Ok(v) => v,
            Err((cx, sy, cz)) => {
                write_need_section(out_buf, cx, sy, cz);
                return STATUS_NEED_SECTION;
            }
        };
        if is_fallback(nv) {
            return STATUS_FALLBACK_JAVA;
        }
        // walls marked visited too
        self.seen.insert(key);
        if !is_solid(nv) {
            self.bfs_queue.push(QueueNode {
                x: nx,
                y: ny,
                z: nz,
                voxel: nv,
                entry_dir: dir_mc,
                new_amount: 0,
                added_amount: 0,
            });
        }
        if self.bfs_queue.len() > depth_u {
            1
        } else {
            0
        }
    }
}

impl Default for FFWorldCache {
    fn default() -> Self {
        Self::new()
    }
}

#[inline]
fn write_need_section(buf: &mut [u8], cx: i32, sy: i32, cz: i32) {
    write_i32_le(buf, 0, cx);
    write_i32_le(buf, 4, sy);
    write_i32_le(buf, 8, cz);
    if buf.len() >= 16 {
        write_i32_le(buf, 12, 0);
    }
}

pub fn create_world() -> u64 {
    arena::insert(FFWorldCache::new(), 0)
}

pub fn with_world<R, F>(handle: u64, f: F) -> Result<R, i32>
where
    F: FnOnce(&mut FFWorldCache) -> R,
{
    arena::with_mut::<FFWorldCache, R, _>(handle, |w, bytes| {
        let res = f(w);
        *bytes = w.estimated_bytes();
        res
    })
    .ok_or(ERR_INVALID_HANDLE)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::read_i32_le;

    fn fill_section(val: u8) -> Vec<u8> {
        vec![val; SECTION_BYTES]
    }

    fn set_vox(sec: &mut [u8], lx: i32, ly: i32, lz: i32, val: u8) {
        sec[voxel_idx(lx, ly, lz)] = val;
    }

    #[test]
    fn slope_bfs_finds_drop_respects_walls_tie_breaks_and_fallbacks() {
        let mut w = FFWorldCache::new();
        w.begin_tick(1);

        let mut sec = fill_section(VOXEL_FULL_SOLID);
        for z in 4..=12 {
            for x in 4..=12 {
                set_vox(&mut sec, x, 4, z, VOXEL_SIMPLE_LIQUID | 4);
            }
        }
        set_vox(&mut sec, 8, 4, 8, VOXEL_SIMPLE_LIQUID | 5);
        set_vox(&mut sec, 10, 3, 8, VOXEL_AIR);
        set_vox(&mut sec, 8, 4, 9, VOXEL_FULL_SOLID);
        w.upload_section(0, 0, 0, 1, 1, &sec).unwrap();

        let mut meta = [0u8; 16];
        let dir = w.solve_slope(8, 4, 8, 1, 5, 4, false, 0, &mut meta);
        assert_eq!(dir, 1, "Must find drop to EAST");

        set_vox(&mut sec, 8, 3, 7, VOXEL_AIR);
        set_vox(&mut sec, 9, 3, 8, VOXEL_AIR);
        w.upload_section(0, 0, 0, 1, 1, &sec).unwrap();
        assert_eq!(w.solve_slope(8, 4, 8, 1, 5, 4, false, 0, &mut meta), 0);
        assert_eq!(w.solve_slope(8, 4, 8, 1, 5, 4, false, 22, &mut meta), 1);

        set_vox(&mut sec, 7, 4, 8, VOXEL_FALLBACK);
        w.upload_section(0, 0, 0, 1, 1, &sec).unwrap();
        assert_eq!(
            w.solve_slope(8, 4, 8, 1, 5, 4, false, 0, &mut meta),
            STATUS_FALLBACK_JAVA
        );

        let res_need = w.solve_slope(15, 4, 8, 1, 5, 4, false, 0, &mut meta);
        assert_eq!(res_need, STATUS_NEED_SECTION);
        assert_eq!(read_i32_le(&meta, 0), 1);
        assert_eq!(read_i32_le(&meta, 4), 0);
        assert_eq!(read_i32_le(&meta, 8), 0);
    }

    #[test]
    fn connected_place_fast_reject_walls_and_record_dirs() {
        let mut w = FFWorldCache::new();
        w.begin_tick(10);

        let mut full = fill_section(VOXEL_SIMPLE_LIQUID | 8);
        for lz in 0..16 {
            for lx in 0..16 {
                for ly in 0..4 {
                    set_vox(&mut full, lx, ly, lz, VOXEL_FULL_SOLID);
                }
                set_vox(&mut full, lx, 15, lz, VOXEL_AIR);
            }
        }
        w.upload_section(0, 0, 0, 1, 10, &full).unwrap();
        assert!(w.try_fast_reject_connected(8, 10, 8, 1, 40, false, true));
        let mut out = vec![0u8; 64 * 16];
        let rc = w.solve_connected_place(8, 10, 8, 1, 4, 40, 2, 12345, &mut out, 64);
        assert_eq!(rc, 0, "Saturated ocean layers must fast-reject with 0 records");

        let mut sec = fill_section(VOXEL_FULL_SOLID);
        set_vox(&mut sec, 5, 5, 5, VOXEL_SIMPLE_LIQUID | 8);
        set_vox(&mut sec, 6, 5, 5, VOXEL_SIMPLE_LIQUID | 8);
        set_vox(&mut sec, 7, 5, 5, VOXEL_SIMPLE_LIQUID | 5);
        set_vox(&mut sec, 8, 5, 5, VOXEL_AIR);
        w.upload_section(0, 0, 0, 1, 10, &sec).unwrap();

        let count = w.solve_connected_place(5, 5, 5, 1, 6, 40, 0, 42, &mut out, 64);
        assert_eq!(count, 2);
        assert_eq!(read_i32_le(&out, 0), 7);
        assert_eq!(out[12], 8);
        assert_eq!(out[13], 5);
        assert_eq!(out[14], 3);
        assert_eq!(read_i32_le(&out, 16), 8);
        assert_eq!(out[28], 3);
        assert_eq!(out[29], 5);
        assert_eq!(out[30], 3);

        let count_dirs = w.solve_connected_place(5, 5, 5, 1, 6, 40, 8, 42, &mut out, 64);
        assert_eq!(count_dirs, 4);
        assert_eq!(read_i32_le(&out, 0), 5);
        assert_eq!(out[14], 0);
        assert_eq!(read_i32_le(&out, 16), 6);
        assert_eq!(out[30], 0);
        assert_eq!(read_i32_le(&out, 32), 7);
        assert_eq!(out[44], 8);
        assert_eq!(out[46], 3);
        assert_eq!(read_i32_le(&out, 48), 8);
        assert_eq!(out[60], 3);
        assert_eq!(out[62], 3);

        assert_eq!(w.patch_voxel(7, 5, 5, 1, VOXEL_FALLBACK), 1);
        assert_eq!(
            w.solve_connected_place(5, 5, 5, 1, 6, 40, 0, 42, &mut out, 64),
            STATUS_FALLBACK_JAVA
        );

        w.begin_tick(11);
        assert_eq!(
            w.solve_connected_place(5, 5, 5, 1, 6, 40, 0, 42, &mut out, 64),
            STATUS_FALLBACK_JAVA
        );
        assert_eq!(w.evict_section(0, 0, 0), 1);
        assert_eq!(
            w.solve_connected_place(5, 5, 5, 1, 6, 40, 0, 42, &mut out, 64),
            STATUS_NEED_SECTION
        );
    }

    #[test]
    fn lru_cap_enforces_2048_sections_and_persists_across_ticks() {
        let mut w = FFWorldCache::new();
        w.begin_tick(1);
        let empty = fill_section(VOXEL_AIR);
        for i in 0..(MAX_SECTIONS + 32) {
            w.upload_section(i as i32, 0, 0, 1, 1, &empty).unwrap();
        }
        assert_eq!(w.live_sections, MAX_SECTIONS);
        assert!(w.estimated_bytes() <= MAX_SECTIONS * SECTION_BYTES);

        let evicted = w.begin_tick(500);
        assert_eq!(evicted, 0);
        assert_eq!(w.live_sections, MAX_SECTIONS);
        assert!(w.lookup_slot(32, 0, 0, 1).is_some());
        assert!(w.lookup_slot(0, 0, 0, 1).is_none());

        let mut meta = [0u8; 16];
        let _ = w.solve_slope(32 * 16 + 8, 8, 8, 1, 5, 2, false, 0, &mut meta);
        w.upload_section(9999, 0, 0, 1, 500, &empty).unwrap();
        assert_eq!(w.live_sections, MAX_SECTIONS);
        assert!(w.lookup_slot(32, 0, 0, 1).is_some());
        assert!(w.lookup_slot(33, 0, 0, 1).is_none());
    }

    #[test]
    fn cross_tick_persistence_and_multi_fluid_patch_batch() {
        use crate::ffi::unpack_need_section;

        let mut w = FFWorldCache::new();
        w.begin_tick(1);

        let mut water_sec = fill_section(VOXEL_FULL_SOLID);
        let mut lava_sec = fill_section(VOXEL_FULL_SOLID);
        for x in 4..=12 {
            set_vox(&mut water_sec, x, 4, 8, VOXEL_SIMPLE_LIQUID | 4);
            set_vox(&mut lava_sec, x, 8, 8, VOXEL_SIMPLE_LIQUID | 4);
        }
        set_vox(&mut water_sec, 8, 4, 8, VOXEL_SIMPLE_LIQUID | 5);
        set_vox(&mut water_sec, 10, 3, 8, VOXEL_AIR);
        set_vox(&mut lava_sec, 8, 8, 8, VOXEL_SIMPLE_LIQUID | 5);
        set_vox(&mut lava_sec, 6, 7, 8, VOXEL_AIR);

        w.upload_section(0, 0, 0, 1, 1, &water_sec).unwrap();
        w.upload_section(0, 0, 0, 2, 1, &lava_sec).unwrap();
        assert_eq!(w.live_sections, 2);

        w.begin_tick(250);
        assert_eq!(w.solve_slope_packed(8, 4, 8, 1, 5, 4, false, 0), pack_status(1));
        assert_eq!(w.solve_slope_packed(8, 8, 8, 2, 5, 4, false, 0), pack_status(3));

        let mut batch = vec![0u8; 2 * PATCH_BATCH_RECORD_BYTES];
        write_i32_le(&mut batch, 0, 10);
        write_i32_le(&mut batch, 4, 3);
        write_i32_le(&mut batch, 8, 8);
        write_i32_le(&mut batch, 12, 1);
        write_i32_le(&mut batch, 16, VOXEL_FULL_SOLID as i32);

        write_i32_le(&mut batch, 20, 6);
        write_i32_le(&mut batch, 24, 3);
        write_i32_le(&mut batch, 28, 8);
        write_i32_le(&mut batch, 32, 1);
        write_i32_le(&mut batch, 36, VOXEL_AIR as i32);

        assert_eq!(w.patch_batch(&batch, 2).unwrap(), 2);
        assert_eq!(w.live_sections, 2);
        assert_eq!(w.solve_slope_packed(8, 4, 8, 1, 5, 4, false, 0), pack_status(3));
        assert_eq!(w.solve_slope_packed(8, 8, 8, 2, 5, 4, false, 0), pack_status(3));

        let none_packed = w.solve_slope_packed(8, 4, 8, 1, 5, 4, true, 0);
        assert!(none_packed >= 0 && none_packed as i32 == 3);
        w.patch_voxel(6, 3, 8, 1, VOXEL_FULL_SOLID);
        let no_drop = w.solve_slope_packed(8, 4, 8, 1, 5, 4, true, 0);
        assert!(no_drop >= 0);
        assert_eq!(no_drop as i32, -1);

        w.patch_voxel(7, 4, 8, 1, VOXEL_FALLBACK);
        let fb = w.solve_slope_packed(8, 4, 8, 1, 5, 4, false, 0);
        assert!(fb >= 0);
        assert_eq!(fb as i32, STATUS_FALLBACK_JAVA);

        let miss = w.solve_slope_packed(-272, -64, -48, 1, 5, 4, false, 0);
        assert!(miss < 0);
        assert_eq!(unpack_need_section(miss), Some((-17, -4, -3)));

        w.patch_voxel(7, 4, 8, 1, VOXEL_SIMPLE_LIQUID | 4);
        let mut mixed_batch = vec![0u8; 2 * PATCH_BATCH_RECORD_BYTES];
        write_i32_le(&mut mixed_batch, 0, 9);
        write_i32_le(&mut mixed_batch, 4, 4);
        write_i32_le(&mut mixed_batch, 8, 8);
        write_i32_le(&mut mixed_batch, 12, 1);
        write_i32_le(&mut mixed_batch, 16, (VOXEL_SIMPLE_LIQUID | 3) as i32);
        write_i32_le(&mut mixed_batch, 20, 9);
        write_i32_le(&mut mixed_batch, 24, 4);
        write_i32_le(&mut mixed_batch, 28, 8);
        write_i32_le(&mut mixed_batch, 32, 2);
        write_i32_le(&mut mixed_batch, 36, (VOXEL_FALLBACK | VOXEL_FOREIGN_AMOUNT) as i32);
        assert_eq!(w.patch_batch(&mixed_batch, 2).unwrap(), 2);
        assert_eq!(w.solve_slope_packed(8, 4, 8, 1, 5, 4, false, 0), pack_status(1));

        assert_eq!(w.patch_voxel(7, 8, 8, 1, VOXEL_FALLBACK | VOXEL_FOREIGN_AMOUNT), 1);
        assert_eq!(
            w.solve_slope_packed(8, 8, 8, 2, 5, 4, false, 0),
            pack_status(STATUS_FALLBACK_JAVA)
        );
    }

    #[test]
    fn seen_set_clears_stale_gen_on_consecutive_grows() {
        let mut seen = SeenSet::new(256);
        seen.reset(300);
        assert!(seen.insert(12345));
        assert!(seen.contains(12345));

        seen.reset(700);
        assert!(!seen.contains(12345));
        assert!(seen.insert(12345));

        seen.reset(1600);
        assert!(!seen.contains(12345));
        assert!(seen.insert(99999));
    }

    #[test]
    fn negative_coords_and_ignore_start_up_direction() {
        let mut w = FFWorldCache::new();
        w.begin_tick(5);

        let mut sec = fill_section(VOXEL_FULL_SOLID);
        set_vox(&mut sec, 15, 14, 0, VOXEL_SIMPLE_LIQUID | 4);
        set_vox(&mut sec, 15, 15, 0, VOXEL_AIR);
        w.upload_section(-2, -1, -1, 1, 5, &sec).unwrap();

        let mut out = vec![0u8; 16 * 16];
        let rc_need = w.solve_connected_place(-17, -2, -16, 1, 3, 20, 13, 7, &mut out, 16);
        assert_eq!(rc_need, STATUS_NEED_SECTION);
        let solid = fill_section(VOXEL_FULL_SOLID);
        w.upload_section(-1, -1, -1, 1, 5, &solid).unwrap();
        w.upload_section(-2, -1, -2, 1, 5, &solid).unwrap();

        let count = w.solve_connected_place(-17, -2, -16, 1, 3, 20, 13, 7, &mut out, 16);
        assert_eq!(count, 2);
        assert_eq!(read_i32_le(&out, 0), -17);
        assert_eq!(read_i32_le(&out, 4), -2);
        assert_eq!(read_i32_le(&out, 8), -16);
        assert_eq!(out[14], 0);
        assert_eq!(read_i32_le(&out, 16), -17);
        assert_eq!(read_i32_le(&out, 20), -1);
        assert_eq!(read_i32_le(&out, 24), -16);
        assert_eq!(out[28], 3);
        assert_eq!(out[29], 1);
        assert_eq!(out[30], 3);
    }
}
