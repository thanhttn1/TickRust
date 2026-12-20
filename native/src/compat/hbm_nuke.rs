use crate::arena;
use crate::ffi::{
    read_f32_le, read_f64_le, read_i32_le, write_i32_le, write_u64_le, ERR_INVALID_ARGUMENT,
    ERR_INVALID_HANDLE, ERR_OUTPUT_CAPACITY,
};
use crate::pool;
use crate::simd;
use rayon::prelude::*;
use std::f64::consts::PI;

const MAX_MK5_RAYS_PER_CALL: usize = 524_288;
const MAX_NUKE_DIM: i32 = 1024;
const MAX_MK5_VOLUME_CELLS: usize = 32_000_000;

pub struct Mk5Volume {
    ox: f64,
    oy: f64,
    oz: f64,
    strength: i32,
    radius: i32,
    min_x: i32,
    min_y: i32,
    min_z: i32,
    sx: i32,
    sy: i32,
    sz: i32,
    total_rays: i32,
    class_count: usize,
    table_len: usize,
    tables: Vec<f64>,
    grid: Vec<u8>,
    carved: Vec<u64>,
    drain_word: usize,
    drain_bit: u32,
}

impl Mk5Volume {
    #[inline]
    pub fn estimated_bytes(&self) -> usize {
        self.grid.len() + self.carved.len() * 8 + self.tables.len() * 8
    }

    pub fn set_tables(
        &mut self,
        class_count: i32,
        table_len: i32,
        tables_buf: &[u8],
    ) -> Result<i32, i32> {
        if class_count <= 0 || class_count > 255 || table_len < self.radius {
            return Err(ERR_INVALID_ARGUMENT);
        }
        let elems = (class_count as usize)
            .checked_mul(table_len as usize)
            .ok_or(ERR_INVALID_ARGUMENT)?;
        let bytes = elems.checked_mul(8).ok_or(ERR_INVALID_ARGUMENT)?;
        if tables_buf.len() < bytes {
            return Err(ERR_INVALID_ARGUMENT);
        }
        let mut tbl = Vec::with_capacity(elems);
        for i in 0..elems {
            let v = read_f64_le(tables_buf, i * 8);
            if !v.is_finite() {
                return Err(ERR_INVALID_ARGUMENT);
            }
            tbl.push(v);
        }
        self.class_count = class_count as usize;
        self.table_len = table_len as usize;
        self.tables = tbl;
        Ok(class_count)
    }

    // Uploads 1 loaded chunk column (16 * chunk_sy * 16 bytes, layout ly*256 + lz*16 + lx) into volume.
    pub fn upload_chunk(
        &mut self,
        cx: i32,
        cz: i32,
        chunk_min_y: i32,
        chunk_sy: i32,
        chunk_classes: &[u8],
    ) -> Result<i32, i32> {
        if chunk_sy <= 0 || chunk_sy > MAX_NUKE_DIM {
            return Err(ERR_INVALID_ARGUMENT);
        }
        let needed = (chunk_sy as usize)
            .checked_mul(256)
            .ok_or(ERR_INVALID_ARGUMENT)?;
        if chunk_classes.len() < needed {
            return Err(ERR_INVALID_ARGUMENT);
        }
        let c_x0 = cx.checked_mul(16).ok_or(ERR_INVALID_ARGUMENT)?;
        let c_z0 = cz.checked_mul(16).ok_or(ERR_INVALID_ARGUMENT)?;
        let x0 = c_x0.max(self.min_x);
        let x1 = (c_x0 + 16).min(self.min_x + self.sx);
        let z0 = c_z0.max(self.min_z);
        let z1 = (c_z0 + 16).min(self.min_z + self.sz);
        let y0 = chunk_min_y.max(self.min_y);
        let y1 = (chunk_min_y + chunk_sy).min(self.min_y + self.sy);
        if x0 >= x1 || y0 >= y1 || z0 >= z1 {
            return Ok(0);
        }

        let ux = self.sx as usize;
        let stride_y = ux * (self.sz as usize);
        let mut copied = 0i32;
        for wy in y0..y1 {
            let cy = (wy - chunk_min_y) as usize;
            let ly = (wy - self.min_y) as usize;
            let dst_y = ly * stride_y;
            let src_y = cy * 256;
            for wz in z0..z1 {
                let cz_l = (wz - c_z0) as usize;
                let lz = (wz - self.min_z) as usize;
                let dst_z = dst_y + lz * ux;
                let src_z = src_y + cz_l * 16;
                let src_x0 = (x0 - c_x0) as usize;
                let dst_x0 = (x0 - self.min_x) as usize;
                let run = (x1 - x0) as usize;
                self.grid[dst_z + dst_x0..dst_z + dst_x0 + run]
                    .copy_from_slice(&chunk_classes[src_z + src_x0..src_z + src_x0 + run]);
                copied = copied.saturating_add(run as i32);
            }
        }
        Ok(copied)
    }

    pub fn step_rays(&mut self, start_ray: i32, ray_count: i32) -> Result<i32, i32> {
        if start_ray < 0
            || ray_count < 0
            || ray_count as usize > MAX_MK5_RAYS_PER_CALL
            || self.class_count == 0
            || self.table_len < self.radius as usize
        {
            return Err(ERR_INVALID_ARGUMENT);
        }
        let end_ray = start_ray.saturating_add(ray_count).min(self.total_rays);
        if start_ray >= end_ray {
            return Ok(0);
        }

        let init_energy = (self.strength as f64) * 0.3;
        let golden_angle = PI * (3.0 - 5.0_f64.sqrt());
        let total_f = self.total_rays as f64;
        let ux = self.sx as usize;
        let stride_y = ux * (self.sz as usize);
        let word_count = self.carved.len();

        let use_parallel = pool::configured_threads() > 1 && (end_ray - start_ray) >= 4096;
        let mut newly_set = 0u32;

        if !use_parallel {
            let mut batch_bits = vec![0u64; word_count];
            march_mk5_range_dispatch(
                self.ox,
                self.oy,
                self.oz,
                self.min_x,
                self.min_y,
                self.min_z,
                self.sx,
                self.sy,
                self.sz,
                ux,
                stride_y,
                self.radius,
                init_energy,
                golden_angle,
                total_f,
                self.class_count,
                self.table_len,
                &self.tables,
                &self.grid,
                start_ray,
                end_ray,
                &mut batch_bits,
            );
            for (dst, src) in self.carved.iter_mut().zip(batch_bits.iter()) {
                let added = *src & !*dst;
                newly_set = newly_set.saturating_add(added.count_ones());
                *dst |= *src;
            }
        } else {
            let n_threads = pool::configured_threads();
            let span = (end_ray - start_ray) as usize;
            let chunk = span.div_ceil(n_threads).max(1024) as i32;
            let ranges: Vec<(i32, i32)> = (start_ray..end_ray)
                .step_by(chunk as usize)
                .map(|s| (s, s.saturating_add(chunk).min(end_ray)))
                .collect();
            let (ox, oy, oz) = (self.ox, self.oy, self.oz);
            let (min_x, min_y, min_z) = (self.min_x, self.min_y, self.min_z);
            let (sx, sy, sz) = (self.sx, self.sy, self.sz);
            let (radius, class_count, table_len) = (self.radius, self.class_count, self.table_len);
            let tables = &self.tables;
            let grid = &self.grid;

            let merged = pool::run_burst(|| {
                ranges
                    .par_iter()
                    .fold(
                        || vec![0u64; word_count],
                        |mut acc, &(rs, re)| {
                            march_mk5_range_dispatch(
                                ox,
                                oy,
                                oz,
                                min_x,
                                min_y,
                                min_z,
                                sx,
                                sy,
                                sz,
                                ux,
                                stride_y,
                                radius,
                                init_energy,
                                golden_angle,
                                total_f,
                                class_count,
                                table_len,
                                tables,
                                grid,
                                rs,
                                re,
                                &mut acc,
                            );
                            acc
                        },
                    )
                    .reduce(
                        || vec![0u64; word_count],
                        |mut a, b| {
                            for (wa, wb) in a.iter_mut().zip(b.iter()) {
                                *wa |= *wb;
                            }
                            a
                        },
                    )
            });
            for (dst, src) in self.carved.iter_mut().zip(merged.iter()) {
                let added = *src & !*dst;
                newly_set = newly_set.saturating_add(added.count_ones());
                *dst |= *src;
            }
        }
        Ok(newly_set as i32)
    }

    pub fn drain_carved(&mut self, max_coords: usize, out: &mut [u8]) -> Result<i32, i32> {
        let needed = max_coords.checked_mul(12).ok_or(ERR_OUTPUT_CAPACITY)?;
        if out.len() < needed {
            return Err(ERR_OUTPUT_CAPACITY);
        }
        let ux = self.sx as usize;
        let stride_y = ux * (self.sz as usize);
        let total_cells = self.grid.len();
        let mut written = 0usize;

        while self.drain_word < self.carved.len() && written < max_coords {
            let mut word = self.carved[self.drain_word];
            if self.drain_bit > 0 {
                if self.drain_bit >= 64 {
                    self.drain_word += 1;
                    self.drain_bit = 0;
                    continue;
                }
                word &= !((1u64 << self.drain_bit) - 1);
            }
            if word == 0 {
                self.drain_word += 1;
                self.drain_bit = 0;
                continue;
            }
            let bit = word.trailing_zeros();
            let idx = (self.drain_word << 6) | (bit as usize);
            if idx >= total_cells {
                self.drain_word = self.carved.len();
                self.drain_bit = 0;
                break;
            }
            let ly = idx / stride_y;
            let rem = idx - ly * stride_y;
            let lz = rem / ux;
            let lx = rem - lz * ux;
            let off = written * 12;
            write_i32_le(out, off, self.min_x + lx as i32);
            write_i32_le(out, off + 4, self.min_y + ly as i32);
            write_i32_le(out, off + 8, self.min_z + lz as i32);
            written += 1;
            self.drain_bit = bit + 1;
            if self.drain_bit >= 64 {
                self.drain_word += 1;
                self.drain_bit = 0;
            }
        }
        Ok(written as i32)
    }
}

#[allow(clippy::too_many_arguments)]
pub fn create_mk5_volume(
    ox: i32,
    oy: i32,
    oz: i32,
    strength: i32,
    radius: i32,
    min_x: i32,
    min_y: i32,
    min_z: i32,
    sx: i32,
    sy: i32,
    sz: i32,
    total_rays: i32,
    class_count: i32,
    table_len: i32,
    tables_buf: Option<&[u8]>,
) -> Result<u64, i32> {
    if strength <= 0
        || radius <= 0
        || sx <= 0
        || sy <= 0
        || sz <= 0
        || sx > MAX_NUKE_DIM
        || sy > MAX_NUKE_DIM
        || sz > MAX_NUKE_DIM
        || total_rays <= 0
        || !(0..=255).contains(&class_count)
    {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let total_cells = (sx as usize)
        .checked_mul(sy as usize)
        .and_then(|v| v.checked_mul(sz as usize))
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if total_cells == 0 || total_cells > MAX_MK5_VOLUME_CELLS {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let mut vol = Mk5Volume {
        ox: ox as f64 + 0.5,
        oy: oy as f64 + 0.5,
        oz: oz as f64 + 0.5,
        strength,
        radius,
        min_x,
        min_y,
        min_z,
        sx,
        sy,
        sz,
        total_rays,
        class_count: 0,
        table_len: 0,
        tables: Vec::new(),
        grid: vec![0u8; total_cells],
        carved: vec![0u64; total_cells.div_ceil(64)],
        drain_word: 0,
        drain_bit: 0,
    };
    if class_count > 0 {
        let tb = tables_buf.ok_or(ERR_INVALID_ARGUMENT)?;
        vol.set_tables(class_count, table_len, tb)?;
    }
    let bytes = vol.estimated_bytes();
    let h = arena::insert(vol, bytes);
    if h == 0 {
        return Err(ERR_INVALID_HANDLE);
    }
    Ok(h)
}

pub fn with_mk5<R, F>(handle: u64, f: F) -> Result<R, i32>
where
    F: FnOnce(&mut Mk5Volume) -> R,
{
    arena::with_mut::<Mk5Volume, _, _>(handle, |v, bytes| {
        let r = f(v);
        *bytes = v.estimated_bytes();
        r
    })
    .ok_or(ERR_INVALID_HANDLE)
}

#[allow(clippy::too_many_arguments)]
#[inline]
fn march_mk5_range_dispatch(
    ox: f64,
    oy: f64,
    oz: f64,
    min_x: i32,
    min_y: i32,
    min_z: i32,
    sx: i32,
    sy: i32,
    sz: i32,
    ux: usize,
    stride_y: usize,
    radius: i32,
    init_energy: f64,
    golden_angle: f64,
    total_f: f64,
    class_count: usize,
    tlen: usize,
    tables: &[f64],
    grid: &[u8],
    r_start: i32,
    r_end: i32,
    local_bits: &mut [u64],
) {
    #[cfg(target_arch = "x86_64")]
    if simd::has_avx2_fma() {
        unsafe {
            march_mk5_range_avx2(
                ox,
                oy,
                oz,
                min_x,
                min_y,
                min_z,
                sx,
                sy,
                sz,
                ux,
                stride_y,
                radius,
                init_energy,
                golden_angle,
                total_f,
                class_count,
                tlen,
                tables,
                grid,
                r_start,
                r_end,
                local_bits,
            );
        }
        return;
    }
    march_mk5_range_sse2(
        ox,
        oy,
        oz,
        min_x,
        min_y,
        min_z,
        sx,
        sy,
        sz,
        ux,
        stride_y,
        radius,
        init_energy,
        golden_angle,
        total_f,
        class_count,
        tlen,
        tables,
        grid,
        r_start,
        r_end,
        local_bits,
    );
}

#[allow(clippy::too_many_arguments)]
fn march_mk5_range_sse2(
    ox: f64,
    oy: f64,
    oz: f64,
    min_x: i32,
    min_y: i32,
    min_z: i32,
    sx: i32,
    sy: i32,
    sz: i32,
    ux: usize,
    stride_y: usize,
    radius: i32,
    init_energy: f64,
    golden_angle: f64,
    total_f: f64,
    class_count: usize,
    tlen: usize,
    tables: &[f64],
    grid: &[u8],
    r_start: i32,
    r_end: i32,
    local_bits: &mut [u64],
) {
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
            let Some(lx) = simd::floor_to_i32_sse2(px).checked_sub(min_x) else {
                break;
            };
            let Some(ly) = simd::floor_to_i32_sse2(py).checked_sub(min_y) else {
                break;
            };
            let Some(lz) = simd::floor_to_i32_sse2(pz).checked_sub(min_z) else {
                break;
            };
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
                if cls_u < class_count {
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
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2", enable = "fma")]
#[allow(clippy::too_many_arguments)]
unsafe fn march_mk5_range_avx2(
    ox: f64,
    oy: f64,
    oz: f64,
    min_x: i32,
    min_y: i32,
    min_z: i32,
    sx: i32,
    sy: i32,
    sz: i32,
    ux: usize,
    stride_y: usize,
    radius: i32,
    init_energy: f64,
    golden_angle: f64,
    total_f: f64,
    class_count: usize,
    tlen: usize,
    tables: &[f64],
    grid: &[u8],
    r_start: i32,
    r_end: i32,
    local_bits: &mut [u64],
) {
    let grid_ptr = grid.as_ptr();
    let tbl_ptr = tables.as_ptr();
    let bits_ptr = local_bits.as_mut_ptr();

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
            let Some(lx) = simd::floor_to_i32_avx2(px).checked_sub(min_x) else {
                break;
            };
            let Some(ly) = simd::floor_to_i32_avx2(py).checked_sub(min_y) else {
                break;
            };
            let Some(lz) = simd::floor_to_i32_avx2(pz).checked_sub(min_z) else {
                break;
            };
            if (lx as u32) >= (sx as u32)
                || (ly as u32) >= (sy as u32)
                || (lz as u32) >= (sz as u32)
            {
                break;
            }
            let idx = (lx as usize) + ux * (lz as usize) + stride_y * (ly as usize);
            let cls = *grid_ptr.add(idx);
            if cls == 255 {
                break;
            }
            if cls != 0 {
                let cls_u = cls as usize;
                if cls_u < class_count {
                    let loss = *tbl_ptr.add(cls_u * tlen + (dist as usize));
                    energy -= loss;
                    if energy <= 0.0 {
                        break;
                    }
                    *bits_ptr.add(idx >> 6) |= 1u64 << (idx & 63);
                }
            }
            px += x_dir;
            py += y_dir;
            pz += z_dir;
        }
    }
}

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
        || sx > MAX_NUKE_DIM
        || sy > MAX_NUKE_DIM
        || sz > MAX_NUKE_DIM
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
    if total_cells == 0 || total_cells > MAX_MK5_VOLUME_CELLS {
        return Err(ERR_INVALID_ARGUMENT);
    }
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
        let v = read_f64_le(input, 64 + i * 8);
        if !v.is_finite() {
            return Err(ERR_INVALID_ARGUMENT);
        }
        tables.push(v);
    }
    let grid = &input[grid_off..grid_off + total_cells];
    let tlen = table_len as usize;
    let stride_y = ux * uz;
    let init_energy = (strength as f64) * 0.3;
    let golden_angle = PI * (3.0 - 5.0_f64.sqrt());
    let total_f = total_rays as f64;
    let end_ray = start_ray.saturating_add(ray_count).min(total_rays);

    let merged_bits = if pool::configured_threads() > 1 && end_ray.saturating_sub(start_ray) >= 4096
    {
        let n_threads = pool::configured_threads();
        let chunk_sz = ((end_ray - start_ray) as usize)
            .div_ceil(n_threads)
            .max(1024) as i32;
        let ranges: Vec<(i32, i32)> = (start_ray..end_ray)
            .step_by(chunk_sz as usize)
            .map(|s| (s, s.saturating_add(chunk_sz).min(end_ray)))
            .collect();
        pool::run_burst(|| {
            ranges
                .par_iter()
                .fold(
                    || vec![0u64; word_count],
                    |mut acc, &(s, e)| {
                        march_mk5_range_dispatch(
                            ox,
                            oy,
                            oz,
                            min_x,
                            min_y,
                            min_z,
                            sx,
                            sy,
                            sz,
                            ux,
                            stride_y,
                            radius,
                            init_energy,
                            golden_angle,
                            total_f,
                            class_count as usize,
                            tlen,
                            &tables,
                            grid,
                            s,
                            e,
                            &mut acc,
                        );
                        acc
                    },
                )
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
        let mut bits = vec![0u64; word_count];
        march_mk5_range_dispatch(
            ox,
            oy,
            oz,
            min_x,
            min_y,
            min_z,
            sx,
            sy,
            sz,
            ux,
            stride_y,
            radius,
            init_energy,
            golden_angle,
            total_f,
            class_count as usize,
            tlen,
            &tables,
            grid,
            start_ray,
            end_ray,
            &mut bits,
        );
        bits
    };

    let mut total_set = 0u32;
    for (i, &w) in merged_bits.iter().enumerate() {
        write_u64_le(output, i * 8, w);
        total_set = total_set.saturating_add(w.count_ones());
    }
    Ok(total_set as i32)
}

pub fn march_vnt_rays(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    #[cfg(target_arch = "x86_64")]
    if simd::has_avx2_fma() {
        return unsafe { march_vnt_rays_avx2(input, output) };
    }
    march_vnt_rays_sse2(input, output)
}

type VntHeader = (
    f64,
    f64,
    f64,
    i32,
    i32,
    i32,
    i32,
    i32,
    i32,
    i32,
    usize,
    usize,
    usize,
);

#[inline(always)]
fn parse_vnt_header(input: &[u8]) -> Result<VntHeader, i32> {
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

    if !ox.is_finite()
        || !oy.is_finite()
        || !oz.is_finite()
        || sx <= 0
        || sy <= 0
        || sz <= 0
        || sx > MAX_NUKE_DIM
        || sy > MAX_NUKE_DIM
        || sz > MAX_NUKE_DIM
        || !(2..=64).contains(&resolution)
        || ray_count <= 0
    {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let (ux, uy, uz) = (sx as usize, sy as usize, sz as usize);
    let total = ux
        .checked_mul(uy)
        .and_then(|v| v.checked_mul(uz))
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if total == 0 || total > MAX_MK5_VOLUME_CELLS {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let rc = ray_count as usize;
    let res_off = 56usize
        .checked_add(rc.checked_mul(4).ok_or(ERR_INVALID_ARGUMENT)?)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let needed_in = res_off
        .checked_add(total.checked_mul(4).ok_or(ERR_INVALID_ARGUMENT)?)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if input.len() < needed_in {
        return Err(ERR_INVALID_ARGUMENT);
    }
    for i in 0..rc {
        if !read_f32_le(input, 56 + i * 4).is_finite() {
            return Err(ERR_INVALID_ARGUMENT);
        }
    }
    Ok((
        ox, oy, oz, min_x, min_y, min_z, sx, sy, sz, resolution, rc, total, res_off,
    ))
}

fn emit_vnt_hits(
    bits: &[u64],
    total: usize,
    ux: usize,
    stride_y: usize,
    output: &mut [u8],
) -> Result<i32, i32> {
    let max_out = output.len() / 4;
    let mut written = 0usize;
    for (wi, &word0) in bits.iter().enumerate() {
        let mut word = word0;
        while word != 0 {
            let bit = word.trailing_zeros() as usize;
            word &= word - 1;
            let idx = (wi << 6) | bit;
            if idx >= total {
                break;
            }
            if written >= max_out {
                return Err(ERR_OUTPUT_CAPACITY);
            }
            let ly = idx / stride_y;
            let rem = idx - ly * stride_y;
            let lz = rem / ux;
            let lx = rem - lz * ux;
            let packed = (lx as i32) | ((ly as i32) << 10) | ((lz as i32) << 20);
            write_i32_le(output, written * 4, packed);
            written += 1;
        }
    }
    Ok(written as i32)
}

fn march_vnt_rays_sse2(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    let (ox, oy, oz, min_x, min_y, min_z, sx, sy, sz, resolution, rc, total, res_off) =
        parse_vnt_header(input)?;
    let (ux, uz) = (sx as usize, sz as usize);
    let stride_y = ux * uz;
    let mut hit_bits = vec![0u64; total.div_ceil(64)];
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
                if r_idx >= rc {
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
                    let Some(lx) = simd::floor_to_i32_sse2(px).checked_sub(min_x) else {
                        break;
                    };
                    let Some(ly) = simd::floor_to_i32_sse2(py).checked_sub(min_y) else {
                        break;
                    };
                    let Some(lz) = simd::floor_to_i32_sse2(pz).checked_sub(min_z) else {
                        break;
                    };
                    if lx < 0 || lx >= sx || ly < 0 || ly >= sy || lz < 0 || lz >= sz {
                        break;
                    }
                    let idx = (lx as usize) + ux * (lz as usize) + stride_y * (ly as usize);
                    let a = read_f32_le(input, res_off + idx * 4);
                    if !a.is_nan() && a >= 0.0 {
                        if a.is_infinite() {
                            break;
                        }
                        energy -= a;
                        if energy > 0.0 {
                            hit_bits[idx >> 6] |= 1u64 << (idx & 63);
                        }
                    } else if a.is_infinite() && a.is_sign_negative() {
                        return Err(ERR_INVALID_ARGUMENT);
                    }
                    px += dx * 0.3;
                    py += dy * 0.3;
                    pz += dz * 0.3;
                    energy -= 0.225_000_01f32;
                }
            }
        }
    }
    emit_vnt_hits(&hit_bits, total, ux, stride_y, output)
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2", enable = "fma")]
unsafe fn march_vnt_rays_avx2(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    let (ox, oy, oz, min_x, min_y, min_z, sx, sy, sz, resolution, rc, total, res_off) =
        parse_vnt_header(input)?;
    let (ux, uz) = (sx as usize, sz as usize);
    let stride_y = ux * uz;
    let mut hit_bits = vec![0u64; total.div_ceil(64)];
    let denom = (resolution - 1) as f64;
    let mut r_idx = 0usize;
    let atten_ptr = input.as_ptr().add(res_off);
    let bits_ptr = hit_bits.as_mut_ptr();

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
                if r_idx >= rc {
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
                    let Some(lx) = simd::floor_to_i32_avx2(px).checked_sub(min_x) else {
                        break;
                    };
                    let Some(ly) = simd::floor_to_i32_avx2(py).checked_sub(min_y) else {
                        break;
                    };
                    let Some(lz) = simd::floor_to_i32_avx2(pz).checked_sub(min_z) else {
                        break;
                    };
                    if (lx as u32) >= (sx as u32)
                        || (ly as u32) >= (sy as u32)
                        || (lz as u32) >= (sz as u32)
                    {
                        break;
                    }
                    let idx = (lx as usize) + ux * (lz as usize) + stride_y * (ly as usize);
                    let a = f32::from_le_bytes(*(atten_ptr.add(idx * 4) as *const [u8; 4]));
                    if !a.is_nan() && a >= 0.0 {
                        if a.is_infinite() {
                            break;
                        }
                        energy -= a;
                        if energy > 0.0 {
                            *bits_ptr.add(idx >> 6) |= 1u64 << (idx & 63);
                        }
                    } else if a.is_infinite() && a.is_sign_negative() {
                        return Err(ERR_INVALID_ARGUMENT);
                    }
                    px += dx * 0.3;
                    py += dy * 0.3;
                    pz += dz * 0.3;
                    energy -= 0.225_000_01f32;
                }
            }
        }
    }
    emit_vnt_hits(&hit_bits, total, ux, stride_y, output)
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

    #[test]
    fn mk5_persistent_chunked_volume_carves_fluid_and_drains_cleanly() {
        let mut tables = vec![0u8; 3 * 9 * 8];
        // class 1 = diggable fluid (very low attenuation 0.2), class 2 = stone (1.2)
        for d in 0..9 {
            write_f64_le(&mut tables, (9 + d) * 8, 0.2);
            write_f64_le(&mut tables, (18 + d) * 8, 1.2);
        }
        let h = create_mk5_volume(8, 8, 8, 20, 8, 0, 0, 0, 16, 16, 16, 2000, 0, 0, None).unwrap();
        with_mk5(h, |v| v.set_tables(3, 9, &tables).unwrap()).unwrap();

        let mut chunk = vec![2u8; 16 * 16 * 16];
        for lz in 0..16 {
            for lx in 0..16 {
                chunk[5 * 256 + lz * 16 + lx] = 255; // bedrock floor
                chunk[9 * 256 + lz * 16 + lx] = 1; // fluid layer (diggable!)
            }
        }
        let copied = with_mk5(h, |v| v.upload_chunk(0, 0, 0, 16, &chunk).unwrap()).unwrap();
        assert_eq!(copied, 4096);

        let newly = with_mk5(h, |v| v.step_rays(0, 2000).unwrap()).unwrap();
        assert!(newly > 100);

        let mut out_coords = vec![0u8; 64 * 12];
        let mut drained_total = 0i32;
        let mut carved_fluid = false;
        loop {
            let n = with_mk5(h, |v| v.drain_carved(64, &mut out_coords).unwrap()).unwrap();
            if n == 0 {
                break;
            }
            for i in 0..(n as usize) {
                let wy = read_i32_le(&out_coords, i * 12 + 4);
                assert_ne!(wy, 5, "Bedrock must stay intact");
                if wy == 9 {
                    carved_fluid = true;
                }
            }
            drained_total += n;
        }
        assert_eq!(drained_total, newly);
        assert!(carved_fluid, "Diggable fluid class must be carved");
        assert!(arena::remove(h));
    }
}
