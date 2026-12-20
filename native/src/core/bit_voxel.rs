use crate::arena;
use crate::ffi::{
    read_f64_le, read_i32_le, read_u64_le, write_i32_le, ERR_INVALID_ARGUMENT, ERR_INVALID_HANDLE,
    ERR_OUTPUT_CAPACITY,
};
use crate::simd;
use rustc_hash::FxHashMap;

pub const BIT_SECTION_BASE_BYTES: usize = 2_048;
pub const BIT_SECTION_HAZARD_BYTES: usize = 2_048;
pub const BIT_SECTION_FULL_BYTES: usize = 4_096;
pub const MAX_SECTIONS: usize = 4_096;
pub const PATCH_RECORD_BYTES: usize = 16;

pub const HAZARD_NONE: u8 = 0;
pub const HAZARD_WATER: u8 = 1;
pub const HAZARD_LAVA: u8 = 2;
pub const HAZARD_FIRE: u8 = 3;
pub const HAZARD_DANGER_OTHER: u8 = 4;
pub const HAZARD_LEAVES: u8 = 5;

pub const SPAWN_FLAG_HAS_COMPLEX: i32 = 1 << 30;
pub const SPAWN_FLAG_MISSING_SECTION: i32 = i32::MIN;

pub const NONE: u32 = u32::MAX;

#[derive(Clone, Copy, PartialEq, Eq, Hash, Debug)]
pub struct SectionKey {
    pub cx: i32,
    pub sy: i32,
    pub cz: i32,
}

#[repr(align(32))]
pub struct BitSection {
    // 256-bit Y-slices (4 x u64 = 1 AVX2 __m256i): word = (y<<2)|(z>>2), bit = ((z&3)<<4)|x
    pub solid: [u64; 64],
    pub complex: [u64; 64],
    pub fluid: [u64; 64],
    pub random_tick: [u64; 64],
    pub hazard_mask: Option<Box<[u8; BIT_SECTION_HAZARD_BYTES]>>,
    pub key: SectionKey,
    pub prev: u32,
    pub next: u32,
    pub solid_count: u16,
    pub complex_count: u16,
    pub fluid_count: u16,
    pub rtick_count: u16,
    pub mutation_epoch: u32,
}

impl BitSection {
    pub fn new(key: SectionKey) -> Box<Self> {
        Box::new(Self {
            solid: [0u64; 64],
            complex: [0u64; 64],
            fluid: [0u64; 64],
            random_tick: [0u64; 64],
            hazard_mask: None,
            key,
            prev: NONE,
            next: NONE,
            solid_count: 0,
            complex_count: 0,
            fluid_count: 0,
            rtick_count: 0,
            mutation_epoch: 1,
        })
    }

    #[inline(always)]
    pub fn word_bit(lx: usize, ly: usize, lz: usize) -> (usize, u64) {
        let w = (ly << 2) | (lz >> 2);
        let b = 1u64 << (((lz & 3) << 4) | lx);
        (w, b)
    }

    #[inline(always)]
    pub fn nibble_idx(lx: usize, ly: usize, lz: usize) -> usize {
        (ly << 8) | (lz << 4) | lx
    }

    #[inline(always)]
    pub fn has_solid(&self, lx: usize, ly: usize, lz: usize) -> bool {
        let (w, b) = Self::word_bit(lx, ly, lz);
        (self.solid[w] & b) != 0
    }

    #[inline(always)]
    pub fn has_complex(&self, lx: usize, ly: usize, lz: usize) -> bool {
        let (w, b) = Self::word_bit(lx, ly, lz);
        (self.complex[w] & b) != 0
    }

    #[inline(always)]
    pub fn has_fluid(&self, lx: usize, ly: usize, lz: usize) -> bool {
        let (w, b) = Self::word_bit(lx, ly, lz);
        (self.fluid[w] & b) != 0
    }

    #[inline(always)]
    pub fn hazard_at(&self, lx: usize, ly: usize, lz: usize) -> u8 {
        match &self.hazard_mask {
            Some(buf) => {
                let idx = Self::nibble_idx(lx, ly, lz);
                let byte = buf[idx >> 1];
                if (idx & 1) == 0 {
                    byte & 0x0F
                } else {
                    (byte >> 4) & 0x0F
                }
            }
            None => HAZARD_NONE,
        }
    }

    #[inline(always)]
    fn write_hazard_nibble(buf: &mut [u8; BIT_SECTION_HAZARD_BYTES], idx: usize, code: u8) {
        let slot = &mut buf[idx >> 1];
        let c = code & 0x0F;
        if (idx & 1) == 0 {
            *slot = (*slot & 0xF0) | c;
        } else {
            *slot = (*slot & 0x0F) | (c << 4);
        }
    }

    #[inline]
    pub fn memory_bytes(&self) -> usize {
        BIT_SECTION_BASE_BYTES
            + if self.hazard_mask.is_some() {
                BIT_SECTION_HAZARD_BYTES
            } else {
                0
            }
    }

    fn load_from_bytes(&mut self, buf: &[u8], has_hazard: bool) {
        for i in 0..64 {
            self.solid[i] = read_u64_le(buf, i * 8);
            self.complex[i] = read_u64_le(buf, 512 + i * 8);
            self.fluid[i] = read_u64_le(buf, 1024 + i * 8);
            self.random_tick[i] = read_u64_le(buf, 1536 + i * 8);
        }
        let mut sc = 0u32;
        let mut cc = 0u32;
        let mut fc = 0u32;
        let mut rc = 0u32;
        for i in 0..64 {
            sc += self.solid[i].count_ones();
            cc += self.complex[i].count_ones();
            fc += self.fluid[i].count_ones();
            rc += self.random_tick[i].count_ones();
        }
        self.solid_count = sc as u16;
        self.complex_count = cc as u16;
        self.fluid_count = fc as u16;
        self.rtick_count = rc as u16;

        if has_hazard {
            let h_slice = &buf[BIT_SECTION_BASE_BYTES..BIT_SECTION_FULL_BYTES];
            let any_hz = h_slice.iter().any(|&b| b != 0);
            if any_hz {
                let dst = self
                    .hazard_mask
                    .get_or_insert_with(|| Box::new([0u8; BIT_SECTION_HAZARD_BYTES]));
                dst.copy_from_slice(h_slice);
            } else {
                self.hazard_mask = None;
            }
        } else {
            self.hazard_mask = None;
        }
        self.mutation_epoch = self.mutation_epoch.wrapping_add(1);
    }

    fn patch_voxel(&mut self, lx: usize, ly: usize, lz: usize, packed: i32) {
        let (w, b) = Self::word_bit(lx, ly, lz);
        let new_solid = (packed & 1) != 0;
        let new_complex = (packed & 2) != 0;
        let new_fluid = (packed & 4) != 0;
        let new_rtick = (packed & 8) != 0;
        let new_hazard = ((packed >> 4) & 0x0F) as u8;

        let had_s = (self.solid[w] & b) != 0;
        if new_solid != had_s {
            if new_solid {
                self.solid[w] |= b;
                self.solid_count = self.solid_count.saturating_add(1);
            } else {
                self.solid[w] &= !b;
                self.solid_count = self.solid_count.saturating_sub(1);
            }
        }
        let had_c = (self.complex[w] & b) != 0;
        if new_complex != had_c {
            if new_complex {
                self.complex[w] |= b;
                self.complex_count = self.complex_count.saturating_add(1);
            } else {
                self.complex[w] &= !b;
                self.complex_count = self.complex_count.saturating_sub(1);
            }
        }
        let had_f = (self.fluid[w] & b) != 0;
        if new_fluid != had_f {
            if new_fluid {
                self.fluid[w] |= b;
                self.fluid_count = self.fluid_count.saturating_add(1);
            } else {
                self.fluid[w] &= !b;
                self.fluid_count = self.fluid_count.saturating_sub(1);
            }
        }
        let had_r = (self.random_tick[w] & b) != 0;
        if new_rtick != had_r {
            if new_rtick {
                self.random_tick[w] |= b;
                self.rtick_count = self.rtick_count.saturating_add(1);
            } else {
                self.random_tick[w] &= !b;
                self.rtick_count = self.rtick_count.saturating_sub(1);
            }
        }

        let nidx = Self::nibble_idx(lx, ly, lz);
        if new_hazard != HAZARD_NONE {
            let dst = self
                .hazard_mask
                .get_or_insert_with(|| Box::new([0u8; BIT_SECTION_HAZARD_BYTES]));
            Self::write_hazard_nibble(dst, nidx, new_hazard);
        } else if let Some(dst) = self.hazard_mask.as_mut() {
            Self::write_hazard_nibble(dst, nidx, HAZARD_NONE);
        }
        self.mutation_epoch = self.mutation_epoch.wrapping_add(1);
    }

    #[inline(always)]
    fn slice_blocked_scalar(&self, y: usize) -> [u64; 4] {
        let base = y << 2;
        [
            self.solid[base] | self.complex[base] | self.fluid[base],
            self.solid[base + 1] | self.complex[base + 1] | self.fluid[base + 1],
            self.solid[base + 2] | self.complex[base + 2] | self.fluid[base + 2],
            self.solid[base + 3] | self.complex[base + 3] | self.fluid[base + 3],
        ]
    }
}

pub struct BitVoxelWorld {
    pub(crate) slots: Vec<Option<Box<BitSection>>>,
    free_slots: Vec<u32>,
    pub(crate) index: FxHashMap<SectionKey, u32>,
    chunk_index: FxHashMap<(i32, i32), Vec<i32>>,
    lru_head: u32,
    lru_tail: u32,
    live_sections: usize,
    cached_bytes: usize,
}

impl BitVoxelWorld {
    pub fn new() -> Self {
        Self {
            slots: Vec::with_capacity(64),
            free_slots: Vec::with_capacity(32),
            index: FxHashMap::default(),
            chunk_index: FxHashMap::default(),
            lru_head: NONE,
            lru_tail: NONE,
            live_sections: 0,
            cached_bytes: 0,
        }
    }

    #[inline]
    pub fn estimated_bytes(&self) -> usize {
        self.cached_bytes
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
    pub(crate) fn touch(&mut self, idx: u32) {
        if self.lru_head == idx {
            return;
        }
        self.unlink(idx);
        self.push_front(idx);
    }

    fn chunk_index_insert(&mut self, key: SectionKey) {
        let list = self.chunk_index.entry((key.cx, key.cz)).or_default();
        if !list.contains(&key.sy) {
            list.push(key.sy);
        }
    }

    fn chunk_index_remove(&mut self, key: SectionKey) {
        if let Some(list) = self.chunk_index.get_mut(&(key.cx, key.cz)) {
            if let Some(pos) = list.iter().position(|&sy| sy == key.sy) {
                list.swap_remove(pos);
            }
            if list.is_empty() {
                self.chunk_index.remove(&(key.cx, key.cz));
            }
        }
    }

    pub fn upload_section(
        &mut self,
        cx: i32,
        sy: i32,
        cz: i32,
        has_hazard: bool,
        buf: &[u8],
    ) -> Result<Option<(i32, i32, i32)>, i32> {
        let needed = if has_hazard {
            BIT_SECTION_FULL_BYTES
        } else {
            BIT_SECTION_BASE_BYTES
        };
        if buf.len() < needed {
            return Err(ERR_INVALID_ARGUMENT);
        }
        let key = SectionKey { cx, sy, cz };

        if let Some(&slot_idx) = self.index.get(&key) {
            if let Some(slot) = self.slots[slot_idx as usize].as_mut() {
                let old_bytes = slot.memory_bytes();
                slot.load_from_bytes(buf, has_hazard);
                let new_bytes = slot.memory_bytes();
                self.cached_bytes = self
                    .cached_bytes
                    .saturating_sub(old_bytes)
                    .saturating_add(new_bytes);
                self.touch(slot_idx);
                return Ok(None);
            }
        }

        if self.live_sections >= MAX_SECTIONS && self.lru_tail != NONE {
            let victim = self.lru_tail;
            self.unlink(victim);
            let old_key = self.slots[victim as usize].as_ref().unwrap().key;
            self.index.remove(&old_key);
            self.chunk_index_remove(old_key);
            {
                let slot = self.slots[victim as usize].as_mut().unwrap();
                let old_bytes = slot.memory_bytes();
                slot.key = key;
                slot.load_from_bytes(buf, has_hazard);
                let new_bytes = slot.memory_bytes();
                self.cached_bytes = self
                    .cached_bytes
                    .saturating_sub(old_bytes)
                    .saturating_add(new_bytes);
            }
            self.index.insert(key, victim);
            self.chunk_index_insert(key);
            self.push_front(victim);
            return Ok(Some((old_key.cx, old_key.sy, old_key.cz)));
        }

        let mut sec = BitSection::new(key);
        sec.load_from_bytes(buf, has_hazard);
        let add_bytes = sec.memory_bytes();

        let slot_idx = if let Some(free_idx) = self.free_slots.pop() {
            self.slots[free_idx as usize] = Some(sec);
            free_idx
        } else {
            let idx = self.slots.len() as u32;
            self.slots.push(Some(sec));
            idx
        };
        self.index.insert(key, slot_idx);
        self.chunk_index_insert(key);
        self.push_front(slot_idx);
        self.live_sections += 1;
        self.cached_bytes = self.cached_bytes.saturating_add(add_bytes);
        Ok(None)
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
            let packed = read_i32_le(in_buf, off + 12);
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
                let old_bytes = slot.memory_bytes();
                slot.patch_voxel(
                    (bx & 15) as usize,
                    (by & 15) as usize,
                    (bz & 15) as usize,
                    packed,
                );
                let new_bytes = slot.memory_bytes();
                if new_bytes != old_bytes {
                    self.cached_bytes = self
                        .cached_bytes
                        .saturating_sub(old_bytes)
                        .saturating_add(new_bytes);
                }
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
        self.chunk_index_remove(key);
        self.unlink(slot_idx);
        if let Some(old) = self.slots[slot_idx as usize].take() {
            self.cached_bytes = self.cached_bytes.saturating_sub(old.memory_bytes());
        }
        self.free_slots.push(slot_idx);
        self.live_sections = self.live_sections.saturating_sub(1);
        1
    }

    pub fn evict_chunk(&mut self, cx: i32, cz: i32) -> i32 {
        let Some(sys) = self.chunk_index.remove(&(cx, cz)) else {
            return 0;
        };
        let mut removed = 0i32;
        for sy in sys {
            let key = SectionKey { cx, sy, cz };
            if let Some(slot_idx) = self.index.remove(&key) {
                self.unlink(slot_idx);
                if let Some(old) = self.slots[slot_idx as usize].take() {
                    self.cached_bytes = self.cached_bytes.saturating_sub(old.memory_bytes());
                }
                self.free_slots.push(slot_idx);
                self.live_sections = self.live_sections.saturating_sub(1);
                removed += 1;
            }
        }
        removed
    }

    #[inline]
    pub(crate) fn get_section(&self, cx: i32, sy: i32, cz: i32) -> Option<&BitSection> {
        let &idx = self.index.get(&SectionKey { cx, sy, cz })?;
        self.slots[idx as usize].as_deref()
    }

    #[allow(clippy::too_many_arguments)]
    pub fn natural_spawn_batch(
        &self,
        in_sections_buf: &[u8],
        section_count: usize,
        player_buf: &[u8],
        player_count: usize,
        max_per_section: usize,
        out_buf: &mut [u8],
        max_candidates: usize,
    ) -> Result<i32, i32> {
        let sec_bytes = section_count.checked_mul(12).ok_or(ERR_INVALID_ARGUMENT)?;
        if in_sections_buf.len() < sec_bytes {
            return Err(ERR_INVALID_ARGUMENT);
        }
        let player_bytes = player_count.checked_mul(24).ok_or(ERR_INVALID_ARGUMENT)?;
        if player_buf.len() < player_bytes {
            return Err(ERR_INVALID_ARGUMENT);
        }
        let out_bytes = max_candidates.checked_mul(16).ok_or(ERR_OUTPUT_CAPACITY)?;
        if out_buf.len() < out_bytes {
            return Err(ERR_OUTPUT_CAPACITY);
        }
        if section_count == 0 || max_candidates == 0 {
            return Ok(0);
        }

        let mut px = Vec::with_capacity(player_count);
        let mut py = Vec::with_capacity(player_count);
        let mut pz = Vec::with_capacity(player_count);
        for p in 0..player_count {
            let off = p * 24;
            let x = read_f64_le(player_buf, off);
            let y = read_f64_le(player_buf, off + 8);
            let z = read_f64_le(player_buf, off + 16);
            if !x.is_finite() || !y.is_finite() || !z.is_finite() {
                return Err(ERR_INVALID_ARGUMENT);
            }
            px.push(x);
            py.push(y);
            pz.push(z);
        }

        let per_sec = if max_per_section == 0 {
            4
        } else {
            max_per_section
        };

        #[cfg(target_arch = "x86_64")]
        if simd::has_avx2_fma() {
            return Ok(unsafe {
                self.natural_spawn_batch_avx2(
                    in_sections_buf,
                    section_count,
                    &px,
                    &py,
                    &pz,
                    per_sec,
                    out_buf,
                    max_candidates,
                )
            });
        }
        Ok(self.natural_spawn_batch_sse2(
            in_sections_buf,
            section_count,
            &px,
            &py,
            &pz,
            per_sec,
            out_buf,
            max_candidates,
        ))
    }

    #[allow(clippy::too_many_arguments)]
    fn natural_spawn_batch_sse2(
        &self,
        in_sections_buf: &[u8],
        section_count: usize,
        px: &[f64],
        py: &[f64],
        pz: &[f64],
        per_sec: usize,
        out_buf: &mut [u8],
        max_candidates: usize,
    ) -> i32 {
        let mut written = 0usize;
        let mut planes = [[0u64; 4]; 16];

        for s_idx in 0..section_count {
            if written >= max_candidates {
                break;
            }
            let off = s_idx * 12;
            let cx = read_i32_le(in_sections_buf, off);
            let sy = read_i32_le(in_sections_buf, off + 4);
            let cz = read_i32_le(in_sections_buf, off + 8);
            let sec_tag = (s_idx as i32) & 0x00FF_FFFF;

            let Some(sec) = self.get_section(cx, sy, cz) else {
                emit_candidate(
                    out_buf,
                    &mut written,
                    cx << 4,
                    sy << 4,
                    cz << 4,
                    sec_tag | SPAWN_FLAG_MISSING_SECTION,
                );
                continue;
            };
            if sec.complex_count > 0 {
                emit_candidate(
                    out_buf,
                    &mut written,
                    cx << 4,
                    sy << 4,
                    cz << 4,
                    sec_tag | SPAWN_FLAG_HAS_COMPLEX,
                );
                continue;
            }

            let below_sec = self.get_section(cx, sy - 1, cz);
            let above_sec = self.get_section(cx, sy + 1, cz);

            let (total_bits, boundary_missing) =
                extract_spawn_planes_scalar(sec, below_sec, above_sec, &mut planes);
            if boundary_missing {
                emit_candidate(
                    out_buf,
                    &mut written,
                    cx << 4,
                    sy << 4,
                    cz << 4,
                    sec_tag | SPAWN_FLAG_MISSING_SECTION,
                );
                continue;
            }
            if total_bits == 0 {
                continue;
            }

            let ox = cx << 4;
            let oy = sy << 4;
            let oz = cz << 4;
            let mut taken = 0usize;
            'layers: for (ly, plane) in planes.iter().enumerate() {
                for (q, &word0) in plane.iter().enumerate() {
                    let mut word = word0;
                    while word != 0 {
                        let bit = word.trailing_zeros() as usize;
                        word &= word - 1;
                        let lx = bit & 15;
                        let lz = (q << 2) | (bit >> 4);
                        let wx = ox + lx as i32;
                        let wy = oy + ly as i32;
                        let wz = oz + lz as i32;
                        if player_distance_ok_scalar(
                            wx as f64 + 0.5,
                            wy as f64,
                            wz as f64 + 0.5,
                            px,
                            py,
                            pz,
                        ) {
                            emit_candidate(out_buf, &mut written, wx, wy, wz, sec_tag);
                            taken += 1;
                            if taken >= per_sec || written >= max_candidates {
                                break 'layers;
                            }
                        }
                    }
                }
            }
        }
        written as i32
    }

    #[cfg(target_arch = "x86_64")]
    #[target_feature(enable = "avx2", enable = "fma")]
    #[allow(clippy::too_many_arguments)]
    unsafe fn natural_spawn_batch_avx2(
        &self,
        in_sections_buf: &[u8],
        section_count: usize,
        px: &[f64],
        py: &[f64],
        pz: &[f64],
        per_sec: usize,
        out_buf: &mut [u8],
        max_candidates: usize,
    ) -> i32 {
        let mut written = 0usize;
        let mut planes = [[0u64; 4]; 16];

        for s_idx in 0..section_count {
            if written >= max_candidates {
                break;
            }
            let off = s_idx * 12;
            let cx = read_i32_le(in_sections_buf, off);
            let sy = read_i32_le(in_sections_buf, off + 4);
            let cz = read_i32_le(in_sections_buf, off + 8);
            let sec_tag = (s_idx as i32) & 0x00FF_FFFF;

            let Some(sec) = self.get_section(cx, sy, cz) else {
                emit_candidate(
                    out_buf,
                    &mut written,
                    cx << 4,
                    sy << 4,
                    cz << 4,
                    sec_tag | SPAWN_FLAG_MISSING_SECTION,
                );
                continue;
            };
            if sec.complex_count > 0 {
                emit_candidate(
                    out_buf,
                    &mut written,
                    cx << 4,
                    sy << 4,
                    cz << 4,
                    sec_tag | SPAWN_FLAG_HAS_COMPLEX,
                );
                continue;
            }

            let below_sec = self.get_section(cx, sy - 1, cz);
            let above_sec = self.get_section(cx, sy + 1, cz);

            let (total_bits, boundary_missing) =
                extract_spawn_planes_avx2(sec, below_sec, above_sec, &mut planes);
            if boundary_missing {
                emit_candidate(
                    out_buf,
                    &mut written,
                    cx << 4,
                    sy << 4,
                    cz << 4,
                    sec_tag | SPAWN_FLAG_MISSING_SECTION,
                );
                continue;
            }
            if total_bits == 0 {
                continue;
            }

            let ox = cx << 4;
            let oy = sy << 4;
            let oz = cz << 4;
            let mut taken = 0usize;
            'layers: for (ly, plane) in planes.iter().enumerate() {
                for (q, &word0) in plane.iter().enumerate() {
                    let mut word = word0;
                    while word != 0 {
                        let bit = word.trailing_zeros() as usize;
                        word &= word - 1;
                        let lx = bit & 15;
                        let lz = (q << 2) | (bit >> 4);
                        let wx = ox + lx as i32;
                        let wy = oy + ly as i32;
                        let wz = oz + lz as i32;
                        if player_distance_ok_avx2(
                            wx as f64 + 0.5,
                            wy as f64,
                            wz as f64 + 0.5,
                            px,
                            py,
                            pz,
                        ) {
                            emit_candidate(out_buf, &mut written, wx, wy, wz, sec_tag);
                            taken += 1;
                            if taken >= per_sec || written >= max_candidates {
                                break 'layers;
                            }
                        }
                    }
                }
            }
        }
        written as i32
    }
}

impl Default for BitVoxelWorld {
    fn default() -> Self {
        Self::new()
    }
}

#[inline(always)]
fn emit_candidate(out_buf: &mut [u8], written: &mut usize, wx: i32, wy: i32, wz: i32, tag: i32) {
    let o = *written * 16;
    write_i32_le(out_buf, o, wx);
    write_i32_le(out_buf, o + 4, wy);
    write_i32_le(out_buf, o + 8, wz);
    write_i32_le(out_buf, o + 12, tag);
    *written += 1;
}

#[inline(always)]
fn player_distance_ok_scalar(
    wx: f64,
    wy: f64,
    wz: f64,
    px: &[f64],
    py: &[f64],
    pz: &[f64],
) -> bool {
    if px.is_empty() {
        return true;
    }
    let mut in_range = false;
    for i in 0..px.len() {
        let dx = wx - px[i];
        let dy = wy - py[i];
        let dz = wz - pz[i];
        let d2 = dx * dx + dy * dy + dz * dz;
        if d2 < 576.0 {
            return false;
        }
        if d2 <= 16_384.0 {
            in_range = true;
        }
    }
    in_range
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2", enable = "fma")]
#[inline]
unsafe fn player_distance_ok_avx2(
    wx: f64,
    wy: f64,
    wz: f64,
    px: &[f64],
    py: &[f64],
    pz: &[f64],
) -> bool {
    use std::arch::x86_64::*;
    let n = px.len();
    if n == 0 {
        return true;
    }
    let mut in_range = false;
    let mut i = 0usize;
    if n >= 4 {
        let vwx = _mm256_set1_pd(wx);
        let vwy = _mm256_set1_pd(wy);
        let vwz = _mm256_set1_pd(wz);
        let v_min = _mm256_set1_pd(576.0);
        let v_max = _mm256_set1_pd(16_384.0);
        while i + 4 <= n {
            let dx = _mm256_sub_pd(vwx, _mm256_loadu_pd(px.as_ptr().add(i)));
            let dy = _mm256_sub_pd(vwy, _mm256_loadu_pd(py.as_ptr().add(i)));
            let dz = _mm256_sub_pd(vwz, _mm256_loadu_pd(pz.as_ptr().add(i)));
            let d2 = _mm256_fmadd_pd(dx, dx, _mm256_fmadd_pd(dy, dy, _mm256_mul_pd(dz, dz)));
            let close = _mm256_cmp_pd::<_CMP_LT_OQ>(d2, v_min);
            if _mm256_movemask_pd(close) != 0 {
                return false;
            }
            let near = _mm256_cmp_pd::<_CMP_LE_OQ>(d2, v_max);
            if _mm256_movemask_pd(near) != 0 {
                in_range = true;
            }
            i += 4;
        }
    }
    while i < n {
        let dx = wx - *px.get_unchecked(i);
        let dy = wy - *py.get_unchecked(i);
        let dz = wz - *pz.get_unchecked(i);
        let d2 = dx * dx + dy * dy + dz * dz;
        if d2 < 576.0 {
            return false;
        }
        if d2 <= 16_384.0 {
            in_range = true;
        }
        i += 1;
    }
    in_range
}

// Extracts all 16 Y-slices. If boundary neighbor is missing and could affect ly=0 or ly=15, returns missing=true.
fn extract_spawn_planes_scalar(
    sec: &BitSection,
    below_sec: Option<&BitSection>,
    above_sec: Option<&BitSection>,
    out_planes: &mut [[u64; 4]; 16],
) -> (u32, bool) {
    let mut total = 0u32;

    // ly = 0 uses below_sec ly=15 as floor
    let b0 = sec.slice_blocked_scalar(0);
    let b1 = sec.slice_blocked_scalar(1);
    let mut open0 = [0u64; 4];
    let mut any_open0 = 0u64;
    for k in 0..4 {
        open0[k] = !(b0[k] | b1[k]);
        any_open0 |= open0[k];
    }
    if let Some(below) = below_sec {
        let fb = 15usize << 2;
        for k in 0..4 {
            let v = below.solid[fb + k] & open0[k];
            out_planes[0][k] = v;
            total += v.count_ones();
        }
    } else if any_open0 != 0 {
        return (0, true);
    } else {
        out_planes[0] = [0; 4];
    }

    // ly = 1..=14 strictly internal
    for (ly, plane) in out_planes.iter_mut().enumerate().take(15).skip(1) {
        let bf = (ly - 1) << 2;
        let feet = sec.slice_blocked_scalar(ly);
        let head = sec.slice_blocked_scalar(ly + 1);
        for k in 0..4 {
            let v = sec.solid[bf + k] & !(feet[k] | head[k]);
            plane[k] = v;
            total += v.count_ones();
        }
    }

    // ly = 15 uses above_sec ly=0 as head
    let bf15 = 14usize << 2;
    let feet15 = sec.slice_blocked_scalar(15);
    let mut cand15 = [0u64; 4];
    let mut any_cand15 = 0u64;
    for k in 0..4 {
        cand15[k] = sec.solid[bf15 + k] & !feet15[k];
        any_cand15 |= cand15[k];
    }
    if let Some(above) = above_sec {
        let head15 = above.slice_blocked_scalar(0);
        for k in 0..4 {
            let v = cand15[k] & !head15[k];
            out_planes[15][k] = v;
            total += v.count_ones();
        }
    } else if any_cand15 != 0 {
        return (0, true);
    } else {
        out_planes[15] = [0; 4];
    }

    (total, false)
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2")]
unsafe fn extract_spawn_planes_avx2(
    sec: &BitSection,
    below_sec: Option<&BitSection>,
    above_sec: Option<&BitSection>,
    out_planes: &mut [[u64; 4]; 16],
) -> (u32, bool) {
    use std::arch::x86_64::*;
    let mut total = 0u32;

    let load_blocked = |s: &BitSection, y: usize| -> __m256i {
        let base = y << 2;
        let sol = _mm256_load_si256(s.solid.as_ptr().add(base) as *const __m256i);
        let cpl = _mm256_load_si256(s.complex.as_ptr().add(base) as *const __m256i);
        let flu = _mm256_load_si256(s.fluid.as_ptr().add(base) as *const __m256i);
        _mm256_or_si256(_mm256_or_si256(sol, cpl), flu)
    };

    // ly = 0
    let mut prev_feet = load_blocked(sec, 0);
    let mut prev_head = load_blocked(sec, 1);
    let blk0 = _mm256_or_si256(prev_feet, prev_head);
    if let Some(below) = below_sec {
        let floor0 = _mm256_load_si256(below.solid.as_ptr().add(15 << 2) as *const __m256i);
        let valid = _mm256_andnot_si256(blk0, floor0);
        _mm256_storeu_si256(out_planes[0].as_mut_ptr() as *mut __m256i, valid);
        if _mm256_testz_si256(valid, valid) == 0 {
            let p = &out_planes[0];
            total += p[0].count_ones() + p[1].count_ones() + p[2].count_ones() + p[3].count_ones();
        }
    } else {
        let all_ones = _mm256_set1_epi64x(-1);
        let open0 = _mm256_andnot_si256(blk0, all_ones);
        if _mm256_testz_si256(open0, open0) == 0 {
            return (0, true);
        }
        out_planes[0] = [0; 4];
    }

    // ly = 1..=14
    for (ly, plane) in out_planes.iter_mut().enumerate().take(15).skip(1) {
        prev_feet = prev_head;
        prev_head = load_blocked(sec, ly + 1);
        let floor = _mm256_load_si256(sec.solid.as_ptr().add((ly - 1) << 2) as *const __m256i);
        let blocked = _mm256_or_si256(prev_feet, prev_head);
        let valid = _mm256_andnot_si256(blocked, floor);
        _mm256_storeu_si256(plane.as_mut_ptr() as *mut __m256i, valid);
        if _mm256_testz_si256(valid, valid) == 0 {
            total += plane[0].count_ones()
                + plane[1].count_ones()
                + plane[2].count_ones()
                + plane[3].count_ones();
        }
    }

    // ly = 15
    let floor15 = _mm256_load_si256(sec.solid.as_ptr().add(14 << 2) as *const __m256i);
    let cand15 = _mm256_andnot_si256(prev_head, floor15);
    if let Some(above) = above_sec {
        let head15 = load_blocked(above, 0);
        let valid = _mm256_andnot_si256(head15, cand15);
        _mm256_storeu_si256(out_planes[15].as_mut_ptr() as *mut __m256i, valid);
        if _mm256_testz_si256(valid, valid) == 0 {
            let p = &out_planes[15];
            total += p[0].count_ones() + p[1].count_ones() + p[2].count_ones() + p[3].count_ones();
        }
    } else if _mm256_testz_si256(cand15, cand15) == 0 {
        return (0, true);
    } else {
        out_planes[15] = [0; 4];
    }

    (total, false)
}

pub fn create_world() -> u64 {
    arena::insert(BitVoxelWorld::new(), 0)
}

pub fn with_world<R, F>(handle: u64, f: F) -> Result<R, i32>
where
    F: FnOnce(&mut BitVoxelWorld) -> R,
{
    arena::with_mut::<BitVoxelWorld, R, _>(handle, |w, bytes| {
        let res = f(w);
        *bytes = w.estimated_bytes();
        res
    })
    .ok_or(ERR_INVALID_HANDLE)
}

pub fn with_world_ref<R, F>(handle: u64, f: F) -> Result<R, i32>
where
    F: FnOnce(&BitVoxelWorld) -> R,
{
    arena::with_ref::<BitVoxelWorld, R, _>(handle, f).ok_or(ERR_INVALID_HANDLE)
}

#[cfg(test)]
pub(crate) mod test_helpers {
    use super::*;
    use crate::ffi::write_u64_le;

    pub fn make_section_buf(
        solid: &[u64; 64],
        complex: &[u64; 64],
        fluid: &[u64; 64],
        rtick: &[u64; 64],
        hazards: Option<&[u8; BIT_SECTION_HAZARD_BYTES]>,
    ) -> Vec<u8> {
        let len = if hazards.is_some() {
            BIT_SECTION_FULL_BYTES
        } else {
            BIT_SECTION_BASE_BYTES
        };
        let mut out = vec![0u8; len];
        for i in 0..64 {
            write_u64_le(&mut out, i * 8, solid[i]);
            write_u64_le(&mut out, 512 + i * 8, complex[i]);
            write_u64_le(&mut out, 1024 + i * 8, fluid[i]);
            write_u64_le(&mut out, 1536 + i * 8, rtick[i]);
        }
        if let Some(h) = hazards {
            out[BIT_SECTION_BASE_BYTES..BIT_SECTION_FULL_BYTES].copy_from_slice(h);
        }
        out
    }

    pub fn set_bit(arr: &mut [u64; 64], lx: usize, ly: usize, lz: usize) {
        let (w, b) = BitSection::word_bit(lx, ly, lz);
        arr[w] |= b;
    }

    pub fn set_hazard(
        buf: &mut [u8; BIT_SECTION_HAZARD_BYTES],
        lx: usize,
        ly: usize,
        lz: usize,
        code: u8,
    ) {
        let idx = BitSection::nibble_idx(lx, ly, lz);
        BitSection::write_hazard_nibble(buf, idx, code);
    }
}

#[cfg(test)]
mod tests {
    use super::test_helpers::*;
    use super::*;
    use crate::ffi::write_f64_le;

    #[test]
    fn bit_voxel_lru_eviction_and_evict_chunk() {
        let mut w = BitVoxelWorld::new();
        let empty = vec![0u8; BIT_SECTION_BASE_BYTES];
        for i in 0..MAX_SECTIONS {
            assert_eq!(
                w.upload_section(i as i32, 0, 0, false, &empty).unwrap(),
                None
            );
        }
        assert_eq!(w.live_sections(), MAX_SECTIONS);
        assert_eq!(w.estimated_bytes(), MAX_SECTIONS * BIT_SECTION_BASE_BYTES);

        let ev = w.upload_section(9999, 0, 0, false, &empty).unwrap();
        assert_eq!(ev, Some((0, 0, 0)));
        assert_eq!(w.live_sections(), MAX_SECTIONS);

        // Multi-section column eviction in 1 call
        for sy in 1..=5 {
            w.upload_section(100, sy, 0, false, &empty).unwrap();
        }
        let evicted_col = w.evict_chunk(100, 0);
        assert_eq!(evicted_col, 6);
        assert!(w.get_section(100, 0, 0).is_none());
        assert!(w.get_section(100, 5, 0).is_none());
    }

    #[test]
    fn bit_voxel_patch_lazily_allocates_hazard_mask() {
        let mut w = BitVoxelWorld::new();
        let empty = vec![0u8; BIT_SECTION_BASE_BYTES];
        w.upload_section(0, 0, 0, false, &empty).unwrap();
        assert_eq!(w.estimated_bytes(), BIT_SECTION_BASE_BYTES);
        assert!(w.get_section(0, 0, 0).unwrap().hazard_mask.is_none());

        let mut patch = vec![0u8; PATCH_RECORD_BYTES];
        write_i32_le(&mut patch, 0, 3);
        write_i32_le(&mut patch, 4, 4);
        write_i32_le(&mut patch, 8, 5);
        // fluid=1, hazard=HAZARD_LAVA (2)
        write_i32_le(&mut patch, 12, 4 | ((HAZARD_LAVA as i32) << 4));
        assert_eq!(w.patch_batch(&patch, 1).unwrap(), 1);
        assert_eq!(w.estimated_bytes(), BIT_SECTION_FULL_BYTES);
        let sec = w.get_section(0, 0, 0).unwrap();
        assert!(sec.has_fluid(3, 4, 5));
        assert_eq!(sec.hazard_at(3, 4, 5), HAZARD_LAVA);
    }

    #[test]
    fn natural_spawn_boundary_and_avx2_vs_sse2_exact_parity() {
        let mut w = BitVoxelWorld::new();
        let mut floor_solid = [0u64; 64];
        for lz in 0..16 {
            for lx in 0..16 {
                set_bit(&mut floor_solid, lx, 15, lz);
            }
        }
        let below_buf = make_section_buf(&floor_solid, &[0; 64], &[0; 64], &[0; 64], None);
        let open_buf = vec![0u8; BIT_SECTION_BASE_BYTES];
        w.upload_section(2, 0, 0, false, &open_buf).unwrap();

        let mut in_sec = vec![0u8; 12];
        write_i32_le(&mut in_sec, 0, 2);
        write_i32_le(&mut in_sec, 4, 0);
        write_i32_le(&mut in_sec, 8, 0);
        let mut out_sse = vec![0u8; 64 * 16];

        // Neighbor below (2,-1,0) missing while ly=0..1 is open => MUST emit FLAG_MISSING_SECTION
        let n_miss = w
            .natural_spawn_batch(&in_sec, 1, &[], 0, 4, &mut out_sse, 64)
            .unwrap();
        assert_eq!(n_miss, 1);
        assert_ne!(read_i32_le(&out_sse, 12) & SPAWN_FLAG_MISSING_SECTION, 0);

        // Upload below (solid roof at ly=15) and above (open)
        w.upload_section(2, -1, 0, false, &below_buf).unwrap();
        w.upload_section(2, 1, 0, false, &open_buf).unwrap();

        let mut players = vec![0u8; 5 * 24];
        for p in 0..5 {
            write_f64_le(&mut players, p * 24, 0.0);
            write_f64_le(&mut players, p * 24 + 8, 0.0);
            write_f64_le(&mut players, p * 24 + 16, (p as f64) * 5.0);
        }

        let px = [0.0; 5];
        let py = [0.0; 5];
        let pz = [0.0, 5.0, 10.0, 15.0, 20.0];
        let mut out_a = vec![0u8; 64 * 16];
        let n_sse = w.natural_spawn_batch_sse2(&in_sec, 1, &px, &py, &pz, 8, &mut out_sse, 64);
        assert_eq!(n_sse, 8);
        assert_eq!(
            read_i32_le(&out_sse, 4),
            0,
            "Spawnable surface at ly=0 from below_sec roof"
        );
        #[cfg(target_arch = "x86_64")]
        if simd::has_avx2_fma() {
            let n_avx =
                unsafe { w.natural_spawn_batch_avx2(&in_sec, 1, &px, &py, &pz, 8, &mut out_a, 64) };
            assert_eq!(n_avx, n_sse);
            assert_eq!(
                &out_a[..(n_avx as usize) * 16],
                &out_sse[..(n_sse as usize) * 16]
            );
        }
    }
}
