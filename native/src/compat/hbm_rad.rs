use crate::arena;
use crate::ffi::{
    read_u64_le, write_f64_le, write_i32_le, ERR_INVALID_ARGUMENT, ERR_INVALID_HANDLE,
    ERR_OUTPUT_CAPACITY,
};
use crate::pool;
use rayon::prelude::*;
use rustc_hash::{FxHashMap, FxHashSet};

const MAX_POCKETS: usize = 64;
const NO_POCKET: u8 = 255;

#[inline]
fn section_key(cx: i32, sy: i32, cz: i32) -> i64 {
    ((cx as i64 & 0x3F_FFFF) << 42)
        | ((cz as i64 & 0x3F_FFFF) << 20)
        | (sy as i64 & 0xF_FFFF)
}

#[inline]
fn chunk_key(cx: i32, cz: i32) -> i64 {
    ((cx as i64) << 32) | (cz as u32 as i64)
}

pub struct SectionRad {
    pub cx: i32,
    pub sy: i32,
    pub cz: i32,
    pub uniform_open: bool,
    pub pocket_count: u8,
    pub volumes: [u16; MAX_POCKETS],
    pub densities: [f64; MAX_POCKETS],
    pub backup: [f64; MAX_POCKETS],
    pub pocket_of: Option<Box<[u8; 4096]>>,
    pub max_density: f64,
    pub dirty_geometry: bool,
}

impl SectionRad {
    pub fn new_uniform(cx: i32, sy: i32, cz: i32) -> Self {
        let mut volumes = [0u16; MAX_POCKETS];
        volumes[0] = 4096;
        Self {
            cx,
            sy,
            cz,
            uniform_open: true,
            pocket_count: 1,
            volumes,
            densities: [0.0; MAX_POCKETS],
            backup: [0.0; MAX_POCKETS],
            pocket_of: None,
            max_density: 0.0,
            dirty_geometry: false,
        }
    }

    #[inline]
    pub fn pocket_at(&self, lx: usize, ly: usize, lz: usize) -> u8 {
        if self.uniform_open {
            return 0;
        }
        match &self.pocket_of {
            Some(arr) => arr[(ly << 8) | (lz << 4) | lx],
            None => NO_POCKET,
        }
    }

    pub fn recompute_max(&mut self) -> f64 {
        let mut m = 0.0f64;
        for d in self.densities.iter().take(self.pocket_count as usize) {
            if *d > m {
                m = *d;
            }
        }
        self.max_density = m;
        m
    }

    pub fn rebuild_from_wall_bitset(&mut self, wall_bytes: &[u8]) -> Result<(), i32> {
        if wall_bytes.len() < 512 {
            return Err(ERR_INVALID_ARGUMENT);
        }
        let mut walls = [0u64; 64];
        let mut any_wall = false;
        let mut all_wall = true;
        for (i, w) in walls.iter_mut().enumerate() {
            let v = read_u64_le(wall_bytes, i * 8);
            *w = v;
            if v != 0 {
                any_wall = true;
            }
            if v != u64::MAX {
                all_wall = false;
            }
        }

        let mut old_voxel_rad = if self.max_density > 0.0 {
            let mut v = vec![0.0f64; 4096];
            for idx in 0..4096 {
                let p = if self.uniform_open {
                    0
                } else {
                    self.pocket_of.as_ref().map_or(NO_POCKET, |a| a[idx])
                };
                if p != NO_POCKET && (p as usize) < self.pocket_count as usize {
                    v[idx] = self.densities[p as usize];
                }
            }
            Some(v)
        } else {
            None
        };

        self.volumes = [0u16; MAX_POCKETS];
        self.densities = [0.0; MAX_POCKETS];
        self.backup = [0.0; MAX_POCKETS];
        self.dirty_geometry = false;

        if !any_wall {
            self.uniform_open = true;
            self.pocket_count = 1;
            self.volumes[0] = 4096;
            self.pocket_of = None;
            if let Some(ref old) = old_voxel_rad {
                let total: f64 = old.iter().sum();
                self.densities[0] = total / 4096.0;
            }
            self.recompute_max();
            return Ok(());
        }

        if all_wall {
            self.uniform_open = false;
            self.pocket_count = 0;
            self.pocket_of = None;
            self.max_density = 0.0;
            return Ok(());
        }

        let mut map = Box::new([NO_POCKET; 4096]);
        let mut queue = [0u16; 4096];
        let mut pocket_id = 0usize;
        let mut mass_acc = [0.0f64; MAX_POCKETS];

        let is_wall = |idx: usize| -> bool { (walls[idx >> 6] & (1u64 << (idx & 63))) != 0 };

        for start in 0..4096 {
            if map[start] != NO_POCKET || is_wall(start) {
                continue;
            }
            let pid = if pocket_id < MAX_POCKETS {
                pocket_id
            } else {
                MAX_POCKETS - 1
            };
            let mut head = 0usize;
            let mut tail = 0usize;
            map[start] = pid as u8;
            queue[tail] = start as u16;
            tail += 1;

            while head < tail {
                let cur = queue[head] as usize;
                head += 1;
                self.volumes[pid] = self.volumes[pid].saturating_add(1);
                if let Some(ref old) = old_voxel_rad {
                    mass_acc[pid] += old[cur];
                }

                let lx = cur & 15;
                let lz = (cur >> 4) & 15;
                let ly = cur >> 8;

                if lx > 0 {
                    let n = cur - 1;
                    if map[n] == NO_POCKET && !is_wall(n) {
                        map[n] = pid as u8;
                        queue[tail] = n as u16;
                        tail += 1;
                    }
                }
                if lx < 15 {
                    let n = cur + 1;
                    if map[n] == NO_POCKET && !is_wall(n) {
                        map[n] = pid as u8;
                        queue[tail] = n as u16;
                        tail += 1;
                    }
                }
                if lz > 0 {
                    let n = cur - 16;
                    if map[n] == NO_POCKET && !is_wall(n) {
                        map[n] = pid as u8;
                        queue[tail] = n as u16;
                        tail += 1;
                    }
                }
                if lz < 15 {
                    let n = cur + 16;
                    if map[n] == NO_POCKET && !is_wall(n) {
                        map[n] = pid as u8;
                        queue[tail] = n as u16;
                        tail += 1;
                    }
                }
                if ly > 0 {
                    let n = cur - 256;
                    if map[n] == NO_POCKET && !is_wall(n) {
                        map[n] = pid as u8;
                        queue[tail] = n as u16;
                        tail += 1;
                    }
                }
                if ly < 15 {
                    let n = cur + 256;
                    if map[n] == NO_POCKET && !is_wall(n) {
                        map[n] = pid as u8;
                        queue[tail] = n as u16;
                        tail += 1;
                    }
                }
            }
            if pocket_id < MAX_POCKETS {
                pocket_id += 1;
            }
        }

        let _ = old_voxel_rad.take();
        self.uniform_open = false;
        self.pocket_count = pocket_id as u8;
        for p in 0..pocket_id {
            let vol = self.volumes[p] as f64;
            if vol > 0.0 {
                self.densities[p] = mass_acc[p] / vol;
            }
        }
        self.pocket_of = Some(map);
        self.recompute_max();
        Ok(())
    }

    fn memory_bytes(&self) -> usize {
        std::mem::size_of::<Self>() + if self.pocket_of.is_some() { 4096 } else { 0 }
    }
}

pub struct HbmRadiationWorld {
    sections: FxHashMap<i64, SectionRad>,
    active_sections: FxHashSet<i64>,
    loaded_chunks: FxHashSet<i64>,
}

impl HbmRadiationWorld {
    pub fn new() -> Self {
        Self {
            sections: FxHashMap::with_capacity_and_hasher(256, Default::default()),
            active_sections: FxHashSet::with_capacity_and_hasher(64, Default::default()),
            loaded_chunks: FxHashSet::with_capacity_and_hasher(128, Default::default()),
        }
    }

    pub fn memory_bytes(&self) -> usize {
        let mut total = 4096 + self.sections.len() * 64 + self.active_sections.len() * 16;
        for s in self.sections.values() {
            total += s.memory_bytes();
        }
        total
    }

    pub fn load_chunk(&mut self, cx: i32, cz: i32) {
        self.loaded_chunks.insert(chunk_key(cx, cz));
    }

    pub fn unload_chunk(&mut self, cx: i32, cz: i32) {
        self.loaded_chunks.remove(&chunk_key(cx, cz));
        let keys: Vec<i64> = self
            .sections
            .iter()
            .filter(|(_, s)| s.cx == cx && s.cz == cz)
            .map(|(&k, _)| k)
            .collect();
        for k in keys {
            self.sections.remove(&k);
            self.active_sections.remove(&k);
        }
    }

    pub fn get_rad(&self, bx: i32, by: i32, bz: i32) -> f64 {
        let key = section_key(bx >> 4, by >> 4, bz >> 4);
        let Some(sec) = self.sections.get(&key) else {
            return 0.0;
        };
        if sec.max_density <= 0.0 {
            return 0.0;
        }
        let pid = sec.pocket_at((bx & 15) as usize, (by & 15) as usize, (bz & 15) as usize);
        if pid == NO_POCKET || (pid as usize) >= sec.pocket_count as usize {
            return 0.0;
        }
        sec.densities[pid as usize]
    }

    pub fn set_rad(&mut self, bx: i32, by: i32, bz: i32, value: f64, max_rad: f64, epsilon: f64) {
        let clamped = if value.is_finite() {
            value.clamp(0.0, max_rad)
        } else {
            0.0
        };
        let (cx, sy, cz) = (bx >> 4, by >> 4, bz >> 4);
        let key = section_key(cx, sy, cz);
        if clamped <= epsilon && !self.sections.contains_key(&key) {
            return;
        }
        let sec = self
            .sections
            .entry(key)
            .or_insert_with(|| SectionRad::new_uniform(cx, sy, cz));
        let pid = sec.pocket_at((bx & 15) as usize, (by & 15) as usize, (bz & 15) as usize);
        if pid == NO_POCKET || (pid as usize) >= sec.pocket_count as usize {
            return;
        }
        sec.densities[pid as usize] = clamped;
        let m = sec.recompute_max();
        if m > epsilon {
            self.active_sections.insert(key);
        } else {
            self.active_sections.remove(&key);
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn increment_rad(
        &mut self,
        bx: i32,
        by: i32,
        bz: i32,
        delta: f64,
        cap: f64,
        max_rad: f64,
        epsilon: f64,
    ) {
        if !delta.is_finite() || delta <= 0.0 {
            return;
        }
        let cur = self.get_rad(bx, by, bz);
        let limit = if cap > 0.0 && cap.is_finite() {
            cap.min(max_rad)
        } else {
            max_rad
        };
        let next = (cur + delta).min(limit);
        if next != cur {
            self.set_rad(bx, by, bz, next, max_rad, epsilon);
        }
    }

    pub fn decrement_rad(&mut self, bx: i32, by: i32, bz: i32, delta: f64, max_rad: f64, epsilon: f64) {
        if !delta.is_finite() || delta <= 0.0 {
            return;
        }
        let cur = self.get_rad(bx, by, bz);
        if cur <= 0.0 {
            return;
        }
        let next = (cur - delta).max(0.0);
        self.set_rad(bx, by, bz, next, max_rad, epsilon);
    }

    pub fn mark_rebuild(&mut self, cx: i32, sy: i32, cz: i32) {
        let key = section_key(cx, sy, cz);
        if let Some(sec) = self.sections.get_mut(&key) {
            sec.dirty_geometry = true;
        }
    }

    pub fn mark_all_rebuild(&mut self) {
        for sec in self.sections.values_mut() {
            sec.dirty_geometry = true;
        }
    }

    pub fn rebuild_section(&mut self, cx: i32, sy: i32, cz: i32, wall_bytes: &[u8]) -> Result<(), i32> {
        let key = section_key(cx, sy, cz);
        let sec = self
            .sections
            .entry(key)
            .or_insert_with(|| SectionRad::new_uniform(cx, sy, cz));
        sec.rebuild_from_wall_bitset(wall_bytes)?;
        if sec.max_density > 1e-5 {
            self.active_sections.insert(key);
        } else {
            self.active_sections.remove(&key);
        }
        Ok(())
    }

    pub fn clear(&mut self) {
        self.sections.clear();
        self.active_sections.clear();
    }

    pub fn step_tick(
        &mut self,
        retention_dt: f64,
        diffusion_dt: f64,
        epsilon: f64,
        max_rad: f64,
        min_sy: i32,
        max_sy: i32,
    ) -> usize {
        if self.active_sections.is_empty() {
            return 0;
        }

        let active_snapshot: Vec<i64> = self.active_sections.iter().copied().collect();
        let mut neighbor_creates: Vec<(i32, i32, i32)> = Vec::new();
        for &key in &active_snapshot {
            if let Some(sec) = self.sections.get(&key) {
                let (cx, sy, cz) = (sec.cx, sec.sy, sec.cz);
                let neighbors = [
                    (cx + 1, sy, cz),
                    (cx - 1, sy, cz),
                    (cx, sy, cz + 1),
                    (cx, sy, cz - 1),
                    (cx, sy + 1, cz),
                    (cx, sy - 1, cz),
                ];
                for (nx, nsy, nz) in neighbors {
                    if nsy < min_sy || nsy > max_sy {
                        continue;
                    }
                    if !self.loaded_chunks.is_empty() && !self.loaded_chunks.contains(&chunk_key(nx, nz)) {
                        continue;
                    }
                    let nk = section_key(nx, nsy, nz);
                    if !self.sections.contains_key(&nk) {
                        neighbor_creates.push((nx, nsy, nz));
                    }
                }
            }
        }
        for (nx, nsy, nz) in neighbor_creates {
            self.sections
                .entry(section_key(nx, nsy, nz))
                .or_insert_with(|| SectionRad::new_uniform(nx, nsy, nz));
        }

        let mut work_set: FxHashSet<i64> = FxHashSet::with_capacity_and_hasher(active_snapshot.len() * 4, Default::default());
        for &key in &active_snapshot {
            work_set.insert(key);
            if let Some(sec) = self.sections.get(&key) {
                let (cx, sy, cz) = (sec.cx, sec.sy, sec.cz);
                for (nx, nsy, nz) in [
                    (cx + 1, sy, cz),
                    (cx - 1, sy, cz),
                    (cx, sy, cz + 1),
                    (cx, sy, cz - 1),
                    (cx, sy + 1, cz),
                    (cx, sy - 1, cz),
                ] {
                    let nk = section_key(nx, nsy, nz);
                    if self.sections.contains_key(&nk) {
                        work_set.insert(nk);
                    }
                }
            }
        }
        let work_keys: Vec<i64> = work_set.into_iter().collect();

        let pairs_x_even = self.collect_pairs(&work_keys, 0, 0);
        let pairs_x_odd = self.collect_pairs(&work_keys, 0, 1);
        let pairs_z_even = self.collect_pairs(&work_keys, 2, 0);
        let pairs_z_odd = self.collect_pairs(&work_keys, 2, 1);
        let pairs_y_even = self.collect_pairs(&work_keys, 1, 0);
        let pairs_y_odd = self.collect_pairs(&work_keys, 1, 1);

        self.apply_pair_sweep(&pairs_x_even, 0, diffusion_dt, epsilon, max_rad);
        self.apply_pair_sweep(&pairs_x_odd, 0, diffusion_dt, epsilon, max_rad);
        self.apply_pair_sweep(&pairs_z_even, 2, diffusion_dt, epsilon, max_rad);
        self.apply_pair_sweep(&pairs_z_odd, 2, diffusion_dt, epsilon, max_rad);
        self.apply_pair_sweep(&pairs_y_even, 1, diffusion_dt, epsilon, max_rad);
        self.apply_pair_sweep(&pairs_y_odd, 1, diffusion_dt, epsilon, max_rad);

        self.active_sections.clear();
        for &k in &work_keys {
            if let Some(sec) = self.sections.get_mut(&k) {
                let mut m = 0.0f64;
                for d in sec.densities.iter_mut().take(sec.pocket_count as usize) {
                    let next = (*d * retention_dt).clamp(0.0, max_rad);
                    let clean = if next <= epsilon { 0.0 } else { next };
                    *d = clean;
                    if clean > m {
                        m = clean;
                    }
                }
                sec.max_density = m;
                if m > epsilon {
                    self.active_sections.insert(k);
                }
            }
        }

        self.active_sections.len()
    }

    fn collect_pairs(&self, work_keys: &[i64], axis: u8, parity: i32) -> Vec<(i64, i64)> {
        let mut pairs = Vec::with_capacity(work_keys.len() / 2 + 1);
        for &k in work_keys {
            let Some(sec) = self.sections.get(&k) else {
                continue;
            };
            let coord = match axis {
                0 => sec.cx,
                1 => sec.sy,
                _ => sec.cz,
            };
            if (coord & 1) != parity {
                continue;
            }
            let nk = match axis {
                0 => section_key(sec.cx + 1, sec.sy, sec.cz),
                1 => section_key(sec.cx, sec.sy + 1, sec.cz),
                _ => section_key(sec.cx, sec.sy, sec.cz + 1),
            };
            if self.sections.contains_key(&nk) {
                pairs.push((k, nk));
            }
        }
        pairs
    }

    fn apply_pair_sweep(
        &mut self,
        pairs: &[(i64, i64)],
        axis: u8,
        diffusion_dt: f64,
        epsilon: f64,
        max_rad: f64,
    ) {
        if pairs.is_empty() {
            return;
        }
        type PairDelta = (i64, i64, Vec<(u8, u8, f64, f64)>);
        let compute_pair = |(ka, kb): (i64, i64)| -> Option<PairDelta> {
            let a = self.sections.get(&ka)?;
            let b = self.sections.get(&kb)?;
            if a.max_density <= epsilon && b.max_density <= epsilon {
                return None;
            }
            if a.pocket_count == 0 || b.pocket_count == 0 {
                return None;
            }
            let mut updates: Vec<(u8, u8, f64, f64)> = Vec::new();
            if a.uniform_open && b.uniform_open {
                let da = a.densities[0];
                let db = b.densities[0];
                let (na, nb) = exchange_pair_densities(da, db, 4096.0, 4096.0, 256.0, diffusion_dt, max_rad);
                updates.push((0, 0, na - da, nb - db));
                return Some((ka, kb, updates));
            }

            let mut contacts: FxHashMap<u16, u16> = FxHashMap::default();
            for u in 0..16usize {
                for v in 0..16usize {
                    let (pa, pb) = match axis {
                        0 => (a.pocket_at(15, u, v), b.pocket_at(0, u, v)),
                        1 => (a.pocket_at(u, 15, v), b.pocket_at(u, 0, v)),
                        _ => (a.pocket_at(u, v, 15), b.pocket_at(u, v, 0)),
                    };
                    if pa != NO_POCKET && pb != NO_POCKET {
                        let pk = ((pa as u16) << 8) | (pb as u16);
                        *contacts.entry(pk).or_insert(0) += 1;
                    }
                }
            }
            for (pk, area) in contacts {
                let pa = (pk >> 8) as u8;
                let pb = (pk & 0xFF) as u8;
                let da = a.densities[pa as usize];
                let db = b.densities[pb as usize];
                if da <= epsilon && db <= epsilon {
                    continue;
                }
                let va = a.volumes[pa as usize] as f64;
                let vb = b.volumes[pb as usize] as f64;
                let (na, nb) = exchange_pair_densities(da, db, va, vb, area as f64, diffusion_dt, max_rad);
                updates.push((pa, pb, na - da, nb - db));
            }
            if updates.is_empty() {
                None
            } else {
                Some((ka, kb, updates))
            }
        };

        let results: Vec<_> = if pairs.len() > 64 {
            pool::run_burst(|| pairs.par_iter().copied().filter_map(compute_pair).collect())
        } else {
            pairs.iter().copied().filter_map(compute_pair).collect()
        };

        for (ka, kb, updates) in results {
            for (pa, pb, delta_a, delta_b) in updates {
                if let Some(a) = self.sections.get_mut(&ka) {
                    a.densities[pa as usize] = (a.densities[pa as usize] + delta_a).clamp(0.0, max_rad);
                    a.recompute_max();
                }
                if let Some(b) = self.sections.get_mut(&kb) {
                    b.densities[pb as usize] = (b.densities[pb as usize] + delta_b).clamp(0.0, max_rad);
                    b.recompute_max();
                }
            }
        }
    }

    pub fn export_chunk_maxima(&self, out: &mut [u8]) -> Result<i32, i32> {
        let mut by_chunk: FxHashMap<i64, (i32, i32, f64)> = FxHashMap::default();
        for &k in &self.active_sections {
            if let Some(sec) = self.sections.get(&k) {
                if sec.max_density > 0.0 {
                    let ck = chunk_key(sec.cx, sec.cz);
                    let entry = by_chunk.entry(ck).or_insert((sec.cx, sec.cz, 0.0));
                    if sec.max_density > entry.2 {
                        entry.2 = sec.max_density;
                    }
                }
            }
        }
        let needed = by_chunk.len().checked_mul(16).ok_or(ERR_OUTPUT_CAPACITY)?;
        if out.len() < needed {
            return Err(ERR_OUTPUT_CAPACITY);
        }
        for (i, (_, (cx, cz, max_d))) in by_chunk.into_iter().enumerate() {
            let off = i * 16;
            write_i32_le(out, off, cx);
            write_i32_le(out, off + 4, cz);
            write_f64_le(out, off + 8, max_d);
        }
        Ok((needed / 16) as i32)
    }

    pub fn export_active_sections(&self, out: &mut [u8]) -> Result<i32, i32> {
        let needed = self
            .active_sections
            .len()
            .checked_mul(24)
            .ok_or(ERR_OUTPUT_CAPACITY)?;
        if out.len() < needed {
            return Err(ERR_OUTPUT_CAPACITY);
        }
        let mut written = 0usize;
        for &k in &self.active_sections {
            if let Some(sec) = self.sections.get(&k) {
                let off = written * 24;
                write_i32_le(out, off, sec.cx);
                write_i32_le(out, off + 4, sec.sy);
                write_i32_le(out, off + 8, sec.cz);
                write_i32_le(out, off + 12, sec.pocket_count as i32);
                write_f64_le(out, off + 16, sec.max_density);
                written += 1;
            }
        }
        Ok(written as i32)
    }
}

impl Default for HbmRadiationWorld {
    fn default() -> Self {
        Self::new()
    }
}

#[inline]
pub fn exchange_pair_densities(
    da: f64,
    db: f64,
    va: f64,
    vb: f64,
    area: f64,
    diffusion_dt: f64,
    max_rad: f64,
) -> (f64, f64) {
    if va <= 0.0 || vb <= 0.0 || area <= 0.0 || (da - db).abs() <= 1e-12 {
        return (da, db);
    }
    let v_sum = va + vb;
    let eq = (va * da + vb * db) / v_sum;
    let conductance = diffusion_dt * (area / 16.0) * ((1.0 / va) + (1.0 / vb));
    let factor = (-conductance).exp();
    let na = (eq + (da - eq) * factor).clamp(0.0, max_rad);
    let nb = (eq + (db - eq) * factor).clamp(0.0, max_rad);
    (na, nb)
}

pub fn create_world() -> u64 {
    arena::insert(HbmRadiationWorld::new(), 4096)
}

pub fn with_world<R, F>(handle: u64, f: F) -> Result<R, i32>
where
    F: FnOnce(&mut HbmRadiationWorld) -> R,
{
    arena::with_mut::<HbmRadiationWorld, _, _>(handle, |w, bytes| {
        let r = f(w);
        *bytes = w.memory_bytes();
        r
    })
    .ok_or(ERR_INVALID_HANDLE)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn clean_world_is_zero_cost_and_wall_blocks_diffusion() {
        let mut world = HbmRadiationWorld::new();
        assert_eq!(world.step_tick(0.999, 0.5, 1e-5, 200_000.0, -4, 19), 0);

        let mut walls = [0u8; 512];
        for ly in 0..16 {
            for lz in 0..16 {
                let idx = (ly << 8) | (lz << 4) | 8;
                walls[idx >> 3] |= 1u8 << (idx & 7);
            }
        }
        world.load_chunk(0, 0);
        world.rebuild_section(0, 4, 0, &walls).unwrap();
        world.set_rad(2, 66, 2, 100.0, 200_000.0, 1e-5);
        assert!((world.get_rad(2, 66, 2) - 100.0).abs() < 1e-9);
        assert_eq!(world.get_rad(12, 66, 2), 0.0, "Sealed wall must isolate right pocket");

        world.load_chunk(-1, 0);
        let active = world.step_tick(0.9997, 0.5, 1e-5, 200_000.0, -4, 19);
        assert!(active >= 2);
        assert!(world.get_rad(-1, 66, 2) > 0.0, "Open neighbor chunk must receive diffused rad");
        assert_eq!(world.get_rad(12, 66, 2), 0.0, "Isolated pocket across solid wall stays 0");
    }
}
