use crate::core::bit_voxel::{
    BitSection, BitVoxelWorld, SectionKey, HAZARD_DANGER_OTHER, HAZARD_FIRE, HAZARD_LAVA,
    HAZARD_WATER, NONE,
};
use crate::ffi::{
    pack_need_section, pack_status, read_i32_le, write_i32_le, ERR_INVALID_ARGUMENT,
    ERR_OUTPUT_CAPACITY, STATUS_FALLBACK_JAVA,
};
use std::cell::RefCell;

pub const MOB_CAN_OPEN_DOORS: i32 = 1 << 0;
pub const MOB_CAN_FLOAT: i32 = 1 << 1;
pub const MOB_CAN_FLY: i32 = 1 << 2;
pub const MOB_CAN_SWIM: i32 = 1 << 3;
pub const MOB_TALL_2: i32 = 1 << 4;
pub const MOB_FIRE_IMMUNE: i32 = 1 << 5;

pub const NODE_TYPE_WALKABLE: u8 = 0;
pub const NODE_TYPE_WATER: u8 = 1;
pub const NODE_TYPE_DANGER_FIRE: u8 = 2;
pub const NODE_TYPE_OPEN: u8 = 3;

pub const REACHED_FLAG: i32 = 1 << 30;
pub const MAX_ASTAR_RANGE: i32 = 64;
pub const MAX_ASTAR_DY: i32 = 32;
pub const MAX_ASTAR_TARGETS: usize = 8;
pub const MAX_ASTAR_NODES: usize = 16_384;
pub const MAX_OUTPUT_NODES: usize = 1_024;

const MAX_WIN_W: i32 = 129;
const MAX_WIN_H: i32 = 33;
const SHRINK_CELL_THRESHOLD: usize = 65_536;
const SHRINK_IDLE_STREAK: u32 = 128;

const CLOSED_BIT: u32 = 1 << 31;
const PARENT_MASK: u32 = !CLOSED_BIT;

// Fixed-point 1/16th block cost units: 1.0 = 16, SQRT_2 = 23, 0.25 = 4, 8.0 = 128
const COST_CARDINAL: u16 = 16;
const COST_DIAGONAL: u16 = 23;
const COST_STEP_UP: u16 = 23;
const COST_DROP_PER_BLOCK: u16 = 4;
const MALUS_WATER_FLOAT: u16 = 128;
const MALUS_DANGER_FIRE: u16 = 128;

const CARD: [(i32, i32); 4] = [(1, 0), (-1, 0), (0, 1), (0, -1)];
const DIAG: [(i32, i32); 4] = [(1, 1), (1, -1), (-1, 1), (-1, -1)];

#[derive(Clone, Copy)]
struct HeapItem {
    f: u32,
    idx: u32,
}

struct Heap4 {
    items: Vec<HeapItem>,
}

impl Heap4 {
    fn new(cap: usize) -> Self {
        Self {
            items: Vec::with_capacity(cap),
        }
    }

    #[inline(always)]
    fn clear(&mut self) {
        self.items.clear();
    }

    #[inline(always)]
    fn is_empty(&self) -> bool {
        self.items.is_empty()
    }

    #[inline(always)]
    fn len(&self) -> usize {
        self.items.len()
    }

    #[inline(always)]
    fn push(&mut self, item: HeapItem) {
        let mut i = self.items.len();
        self.items.push(item);
        while i > 0 {
            let p = (i - 1) >> 2;
            if self.items[p].f <= item.f {
                break;
            }
            self.items[i] = self.items[p];
            i = p;
        }
        self.items[i] = item;
    }

    #[inline(always)]
    fn pop(&mut self) -> Option<HeapItem> {
        let len = self.items.len();
        if len == 0 {
            return None;
        }
        let top = self.items[0];
        let last = self.items.pop().unwrap();
        let nl = len - 1;
        if nl == 0 {
            return Some(top);
        }
        let mut i = 0usize;
        loop {
            let c0 = (i << 2) + 1;
            if c0 >= nl {
                break;
            }
            let ce = (c0 + 4).min(nl);
            let mut best = c0;
            let mut bf = self.items[c0].f;
            for (c, item) in self.items.iter().enumerate().take(ce).skip(c0 + 1) {
                if item.f < bf {
                    bf = item.f;
                    best = c;
                }
            }
            if last.f <= bf {
                break;
            }
            self.items[i] = self.items[best];
            i = best;
        }
        self.items[i] = last;
        Some(top)
    }
}

struct FlatPathArena {
    gen_f: Vec<u16>,
    g_f: Vec<u16>,
    par_f: Vec<u32>,
    gen_b: Vec<u16>,
    g_b: Vec<u16>,
    par_b: Vec<u32>,
    stand_gen: Vec<u16>,
    // bit0=ok, bits1..2=nodeType, bits4..15=malus(1/16)
    stand_val: Vec<u16>,
    cur_gen: u16,
    small_streak: u32,
    open_f: Heap4,
    open_b: Heap4,
    path_tmp: Vec<u32>,
    last_expanded: usize,
}

impl FlatPathArena {
    fn new() -> Self {
        Self {
            gen_f: Vec::new(),
            g_f: Vec::new(),
            par_f: Vec::new(),
            gen_b: Vec::new(),
            g_b: Vec::new(),
            par_b: Vec::new(),
            stand_gen: Vec::new(),
            stand_val: Vec::new(),
            cur_gen: 1,
            small_streak: 0,
            open_f: Heap4::new(512),
            open_b: Heap4::new(512),
            path_tmp: Vec::with_capacity(128),
            last_expanded: 0,
        }
    }

    fn prepare(&mut self, vol: usize, need_bwd: bool) -> u16 {
        if vol <= SHRINK_CELL_THRESHOLD {
            self.small_streak = self.small_streak.saturating_add(1);
            if self.small_streak >= SHRINK_IDLE_STREAK
                && (self.gen_f.capacity() > SHRINK_CELL_THRESHOLD
                    || self.gen_b.capacity() > SHRINK_CELL_THRESHOLD)
            {
                self.shrink_to_cap(SHRINK_CELL_THRESHOLD);
                self.small_streak = 0;
            }
        } else {
            self.small_streak = 0;
        }

        let mut cleared_gens = false;
        if self.gen_f.len() < vol {
            self.gen_f.resize(vol, 0);
            self.g_f.resize(vol, 0);
            self.par_f.resize(vol, NONE & PARENT_MASK);
            self.stand_gen.resize(vol, 0);
            self.stand_val.resize(vol, 0);
            self.gen_f.fill(0);
            self.stand_gen.fill(0);
            if !self.gen_b.is_empty() {
                self.gen_b.fill(0);
            }
            self.cur_gen = 1;
            cleared_gens = true;
        }
        if need_bwd && self.gen_b.len() < vol {
            self.gen_b.resize(vol, 0);
            self.g_b.resize(vol, 0);
            self.par_b.resize(vol, NONE & PARENT_MASK);
            self.gen_b.fill(0);
        }

        if !cleared_gens {
            self.cur_gen = self.cur_gen.wrapping_add(1);
            if self.cur_gen == 0 {
                self.gen_f.fill(0);
                self.gen_b.fill(0);
                self.stand_gen.fill(0);
                self.cur_gen = 1;
            }
        }
        self.open_f.clear();
        self.open_b.clear();
        self.path_tmp.clear();
        self.cur_gen
    }

    fn shrink_to_cap(&mut self, target: usize) {
        for v in [
            &mut self.gen_f,
            &mut self.g_f,
            &mut self.stand_gen,
            &mut self.stand_val,
        ] {
            v.truncate(target);
            v.shrink_to(target);
        }
        self.par_f.truncate(target);
        self.par_f.shrink_to(target);
        self.gen_b.clear();
        self.gen_b.shrink_to_fit();
        self.g_b.clear();
        self.g_b.shrink_to_fit();
        self.par_b.clear();
        self.par_b.shrink_to_fit();
        self.gen_f.fill(0);
        self.stand_gen.fill(0);
        self.cur_gen = 1;
    }

    fn shrink_all(&mut self) {
        self.gen_f = Vec::new();
        self.g_f = Vec::new();
        self.par_f = Vec::new();
        self.gen_b = Vec::new();
        self.g_b = Vec::new();
        self.par_b = Vec::new();
        self.stand_gen = Vec::new();
        self.stand_val = Vec::new();
        self.open_f.items = Vec::new();
        self.open_b.items = Vec::new();
        self.path_tmp = Vec::new();
        self.cur_gen = 1;
        self.small_streak = 0;
    }
}

thread_local! {
    static FLAT_ARENA: RefCell<FlatPathArena> = RefCell::new(FlatPathArena::new());
}

pub fn shrink_tls_scratch() {
    FLAT_ARENA.with(|c| c.borrow_mut().shrink_all());
}

#[cfg(test)]
pub(crate) fn last_expanded_nodes() -> usize {
    FLAT_ARENA.with(|c| c.borrow().last_expanded)
}

#[derive(Clone, Copy)]
struct Window {
    min_x: i32,
    min_y: i32,
    min_z: i32,
    wx: usize,
    wy: usize,
    wz: usize,
    plane: usize,
}

impl Window {
    #[inline(always)]
    fn contains(&self, rx: i32, ry: i32, rz: i32) -> bool {
        let ux = rx - self.min_x;
        let uy = ry - self.min_y;
        let uz = rz - self.min_z;
        ux >= 0
            && (ux as usize) < self.wx
            && uy >= 0
            && (uy as usize) < self.wy
            && uz >= 0
            && (uz as usize) < self.wz
    }

    #[inline(always)]
    fn idx(&self, rx: i32, ry: i32, rz: i32) -> usize {
        let ux = (rx - self.min_x) as usize;
        let uy = (ry - self.min_y) as usize;
        let uz = (rz - self.min_z) as usize;
        uy * self.plane + uz * self.wx + ux
    }

    #[inline(always)]
    fn unpack(&self, idx: usize) -> (i32, i32, i32) {
        let uy = idx / self.plane;
        let rem = idx - uy * self.plane;
        let uz = rem / self.wx;
        let ux = rem - uz * self.wx;
        (
            ux as i32 + self.min_x,
            uy as i32 + self.min_y,
            uz as i32 + self.min_z,
        )
    }
}

#[derive(Clone, Copy)]
struct MobParams {
    can_float: bool,
    can_fly: bool,
    can_swim: bool,
    is_tall: bool,
    fire_immune: bool,
    max_fall: i32,
    range_sq: i32,
}

#[derive(Clone, Copy)]
struct VoxelCell {
    solid: bool,
    complex: bool,
    fluid: bool,
    hazard: u8,
}

#[inline(always)]
fn pack_stand(ok: bool, node_type: u8, malus: u16) -> u16 {
    if !ok {
        return 0;
    }
    let m = malus.min(4095);
    1u16 | (((node_type as u16) & 3) << 1) | (m << 4)
}

#[inline(always)]
fn stand_ok(v: u16) -> bool {
    (v & 1) != 0
}

#[inline(always)]
fn stand_node_type(v: u16) -> u8 {
    ((v >> 1) & 3) as u8
}

#[inline(always)]
fn stand_malus(v: u16) -> u16 {
    v >> 4
}

#[inline(always)]
fn manhattan_dist(ax: i32, ay: i32, az: i32, bx: i32, by: i32, bz: i32) -> i32 {
    (ax - bx).abs() + (ay - by).abs() + (az - bz).abs()
}

#[inline(always)]
fn heuristic_to(ax: i32, ay: i32, az: i32, bx: i32, by: i32, bz: i32) -> u32 {
    let dx = (ax - bx).abs();
    let dy = (ay - by).abs();
    let dz = (az - bz).abs();
    let (mn, mx) = if dx < dz { (dx, dz) } else { (dz, dx) };
    // Weighted octile in 1/16th units (x1.25 inflation matching Vanilla speed)
    let base = (mx as u32) * 16 + (mn as u32) * 7 + (dy as u32) * 20;
    base + (base >> 2)
}

#[inline(always)]
fn min_target_h(rx: i32, ry: i32, rz: i32, targets: &[(i32, i32, i32)]) -> (u32, i32, usize) {
    let mut best_h = u32::MAX;
    let mut best_manh = i32::MAX;
    let mut best_ti = 0usize;
    for (ti, &(tx, ty, tz)) in targets.iter().enumerate() {
        let m = manhattan_dist(rx, ry, rz, tx, ty, tz);
        if m < best_manh {
            best_manh = m;
            best_ti = ti;
        }
        let h = heuristic_to(rx, ry, rz, tx, ty, tz);
        if h < best_h {
            best_h = h;
        }
    }
    (best_h, best_manh, best_ti)
}

#[inline(always)]
fn lookup_section<'a>(
    world: &'a BitVoxelWorld,
    cx: i32,
    sy: i32,
    cz: i32,
    cache: &mut (i32, i32, i32, *const BitSection),
) -> Result<&'a BitSection, i64> {
    if !cache.3.is_null() && cache.0 == cx && cache.1 == sy && cache.2 == cz {
        // Safety: world is immutably borrowed for the entire solve call; slots never move.
        return Ok(unsafe { &*cache.3 });
    }
    match world.index.get(&SectionKey { cx, sy, cz }) {
        Some(&slot_idx) => {
            let sec = world.slots[slot_idx as usize].as_deref().unwrap();
            *cache = (cx, sy, cz, sec as *const BitSection);
            Ok(sec)
        }
        None => Err(pack_need_section(cx, sy, cz)),
    }
}

#[inline(always)]
fn read_cell(
    world: &BitVoxelWorld,
    bx: i32,
    by: i32,
    bz: i32,
    cache: &mut (i32, i32, i32, *const BitSection),
) -> Result<VoxelCell, i64> {
    let sec = lookup_section(world, bx >> 4, by >> 4, bz >> 4, cache)?;
    let lx = (bx & 15) as usize;
    let ly = (by & 15) as usize;
    let lz = (bz & 15) as usize;
    let (w, b) = BitSection::word_bit(lx, ly, lz);
    Ok(VoxelCell {
        solid: (sec.solid[w] & b) != 0,
        complex: (sec.complex[w] & b) != 0,
        fluid: (sec.fluid[w] & b) != 0,
        hazard: sec.hazard_at(lx, ly, lz),
    })
}

#[inline(always)]
fn read_hazard_only(
    world: &BitVoxelWorld,
    bx: i32,
    by: i32,
    bz: i32,
    cache: &mut (i32, i32, i32, *const BitSection),
) -> Result<u8, i64> {
    let sec = lookup_section(world, bx >> 4, by >> 4, bz >> 4, cache)?;
    if sec.hazard_mask.is_none() {
        return Ok(0);
    }
    Ok(sec.hazard_at((bx & 15) as usize, (by & 15) as usize, (bz & 15) as usize))
}

#[inline]
fn eval_passable(
    world: &BitVoxelWorld,
    bx: i32,
    by: i32,
    bz: i32,
    mob: &MobParams,
    cache: &mut (i32, i32, i32, *const BitSection),
) -> Result<(bool, u16), i64> {
    let c = read_cell(world, bx, by, bz, cache)?;
    if c.complex || c.hazard == HAZARD_DANGER_OTHER {
        return Err(pack_status(STATUS_FALLBACK_JAVA));
    }
    if c.solid || c.hazard == HAZARD_FIRE {
        return Ok((false, 0));
    }
    if c.fluid {
        return match c.hazard {
            HAZARD_WATER => {
                if mob.can_swim {
                    Ok((true, 0))
                } else if mob.can_float {
                    Ok((true, MALUS_WATER_FLOAT))
                } else {
                    Ok((false, 0))
                }
            }
            HAZARD_LAVA => {
                if mob.fire_immune && (mob.can_fly || mob.can_swim) {
                    Ok((true, MALUS_DANGER_FIRE))
                } else {
                    Ok((false, 0))
                }
            }
            _ => Err(pack_status(STATUS_FALLBACK_JAVA)),
        };
    }
    Ok((true, 0))
}

#[inline]
fn eval_body_passable(
    world: &BitVoxelWorld,
    bx: i32,
    by: i32,
    bz: i32,
    mob: &MobParams,
    cache: &mut (i32, i32, i32, *const BitSection),
) -> Result<bool, i64> {
    let (ok0, _) = eval_passable(world, bx, by, bz, mob, cache)?;
    if !ok0 {
        return Ok(false);
    }
    if mob.is_tall {
        let (ok1, _) = eval_passable(world, bx, by + 1, bz, mob, cache)?;
        return Ok(ok1);
    }
    Ok(true)
}

#[inline]
#[allow(clippy::too_many_arguments)]
fn eval_standable_cached(
    world: &BitVoxelWorld,
    arena: &mut FlatPathArena,
    gen_id: u16,
    win: &Window,
    sx: i32,
    sy: i32,
    sz: i32,
    rx: i32,
    ry: i32,
    rz: i32,
    mob: &MobParams,
    cache: &mut (i32, i32, i32, *const BitSection),
) -> Result<u16, i64> {
    let idx = win.idx(rx, ry, rz);
    if arena.stand_gen[idx] == gen_id {
        return Ok(arena.stand_val[idx]);
    }
    let val = eval_standable_uncached(world, sx + rx, sy + ry, sz + rz, mob, cache)?;
    arena.stand_gen[idx] = gen_id;
    arena.stand_val[idx] = val;
    Ok(val)
}

fn eval_standable_uncached(
    world: &BitVoxelWorld,
    bx: i32,
    by: i32,
    bz: i32,
    mob: &MobParams,
    cache: &mut (i32, i32, i32, *const BitSection),
) -> Result<u16, i64> {
    let body = read_cell(world, bx, by, bz, cache)?;
    if body.complex || body.hazard == HAZARD_DANGER_OTHER {
        return Err(pack_status(STATUS_FALLBACK_JAVA));
    }
    if body.solid || body.hazard == HAZARD_FIRE {
        return Ok(0);
    }

    let (mut malus, mut node_type, in_water) = if body.fluid {
        match body.hazard {
            HAZARD_WATER => {
                if mob.can_swim {
                    (0u16, NODE_TYPE_WATER, true)
                } else if mob.can_float {
                    (MALUS_WATER_FLOAT, NODE_TYPE_WATER, true)
                } else {
                    return Ok(0);
                }
            }
            HAZARD_LAVA => {
                if mob.fire_immune && (mob.can_fly || mob.can_swim) {
                    (MALUS_DANGER_FIRE, NODE_TYPE_OPEN, false)
                } else {
                    return Ok(0);
                }
            }
            _ => return Err(pack_status(STATUS_FALLBACK_JAVA)),
        }
    } else {
        (
            0u16,
            if mob.can_fly {
                NODE_TYPE_OPEN
            } else {
                NODE_TYPE_WALKABLE
            },
            false,
        )
    };

    if mob.is_tall {
        let (ok1, m1) = eval_passable(world, bx, by + 1, bz, mob, cache)?;
        if !ok1 {
            return Ok(0);
        }
        malus = malus.max(m1);
    }

    let self_supported = mob.can_fly
        || (mob.can_swim && (in_water || (mob.fire_immune && body.hazard == HAZARD_LAVA)))
        || (in_water && mob.can_float);

    if !self_supported {
        let below = read_cell(world, bx, by - 1, bz, cache)?;
        if below.complex || below.hazard == HAZARD_DANGER_OTHER {
            return Err(pack_status(STATUS_FALLBACK_JAVA));
        }
        // PARITY-1.4: body==OPEN && below==WATER is NEVER standable (no air-walking over water).
        if !below.solid || below.hazard == HAZARD_FIRE {
            return Ok(0);
        }
    }

    // PARITY-1.3: 3-layer 24-neighbor DANGER_FIRE / lava adjacency check (matches WalkNodeEvaluator.checkNeighbourBlocks).
    if !mob.fire_immune {
        let lx = bx & 15;
        let ly = by & 15;
        let lz = bz & 15;
        let interior = (1..=14).contains(&lx) && (1..=14).contains(&ly) && (1..=14).contains(&lz);
        let need_scan = if interior {
            let sec = lookup_section(world, bx >> 4, by >> 4, bz >> 4, cache)?;
            sec.hazard_mask.is_some()
        } else {
            true
        };
        if need_scan {
            let mut danger_fire = false;
            'hazard_scan: for dy in -1..=1 {
                for dz in -1..=1 {
                    for dx in -1..=1 {
                        if dx == 0 && dz == 0 {
                            continue;
                        }
                        let hz = read_hazard_only(world, bx + dx, by + dy, bz + dz, cache)?;
                        if hz == HAZARD_LAVA || hz == HAZARD_FIRE {
                            danger_fire = true;
                            break 'hazard_scan;
                        } else if hz == HAZARD_DANGER_OTHER {
                            malus = malus.max(MALUS_DANGER_FIRE);
                        }
                    }
                }
            }
            if danger_fire {
                malus = malus.max(MALUS_DANGER_FIRE);
                if node_type == NODE_TYPE_WALKABLE {
                    node_type = NODE_TYPE_DANGER_FIRE;
                }
            }
        }
    }

    Ok(pack_stand(true, node_type, malus))
}

#[allow(clippy::too_many_arguments)]
pub fn solve_bit_astar(
    world: &BitVoxelWorld,
    sx: i32,
    sy: i32,
    sz: i32,
    targets_buf: &[u8],
    target_count: usize,
    max_nodes: i32,
    max_range: i32,
    accuracy: i32,
    max_fall_dist: i32,
    mob_flags: i32,
    out_buf: &mut [u8],
) -> i64 {
    if target_count == 0
        || target_count > MAX_ASTAR_TARGETS
        || max_nodes <= 0
        || max_range <= 0
        || accuracy < 0
    {
        return pack_status(ERR_INVALID_ARGUMENT);
    }
    if targets_buf.len() < target_count * 12 {
        return pack_status(ERR_INVALID_ARGUMENT);
    }
    if out_buf.len() < 16 {
        return pack_status(ERR_OUTPUT_CAPACITY);
    }
    if max_range > MAX_ASTAR_RANGE {
        return pack_status(STATUS_FALLBACK_JAVA);
    }

    let max_visited = (max_nodes as usize).min(MAX_ASTAR_NODES);
    let acc = accuracy.clamp(0, 64);
    let mob = MobParams {
        can_float: (mob_flags & MOB_CAN_FLOAT) != 0,
        can_fly: (mob_flags & MOB_CAN_FLY) != 0,
        can_swim: (mob_flags & MOB_CAN_SWIM) != 0,
        is_tall: (mob_flags & MOB_TALL_2) != 0,
        fire_immune: (mob_flags & MOB_FIRE_IMMUNE) != 0,
        max_fall: max_fall_dist.clamp(0, 16),
        range_sq: max_range * max_range,
    };

    let mut cache = (0i32, 0i32, 0i32, std::ptr::null());
    let start_cell = match read_cell(world, sx, sy, sz, &mut cache) {
        Ok(c) => c,
        Err(ret) => return ret,
    };
    if start_cell.complex || start_cell.hazard == HAZARD_DANGER_OTHER {
        return pack_status(STATUS_FALLBACK_JAVA);
    }
    let start_type = if start_cell.fluid && start_cell.hazard == HAZARD_WATER {
        NODE_TYPE_WATER
    } else if mob.can_fly {
        NODE_TYPE_OPEN
    } else {
        NODE_TYPE_WALKABLE
    };

    let mut rel_targets = [(0i32, 0i32, 0i32); MAX_ASTAR_TARGETS];
    let mut valid_targets = 0usize;
    let mut any_dy_overflow = false;
    let r64 = max_range as i64;
    let r_acc64 = (max_range + acc) as i64;

    for t in 0..target_count {
        let off = t * 12;
        let tx = read_i32_le(targets_buf, off);
        let ty = read_i32_le(targets_buf, off + 4);
        let tz = read_i32_le(targets_buf, off + 8);
        let dx = (tx as i64) - (sx as i64);
        let dy = (ty as i64) - (sy as i64);
        let dz = (tz as i64) - (sz as i64);
        if dx.abs() + dy.abs() + dz.abs() <= acc as i64 {
            write_node(out_buf, 0, sx, sy, sz, start_type);
            return pack_status(1 | ((t as i32) << 24) | REACHED_FLAG);
        }
        if dx.abs() > r_acc64 || dz.abs() > r_acc64 {
            continue;
        }
        if dy.abs() > MAX_ASTAR_DY as i64 {
            if dy.abs() <= r64 {
                any_dy_overflow = true;
            }
            continue;
        }
        if dx * dx + dy * dy + dz * dz > r_acc64 * r_acc64 {
            continue;
        }
        rel_targets[valid_targets] = (dx as i32, dy as i32, dz as i32);
        valid_targets += 1;
    }

    if valid_targets == 0 {
        return pack_status(if any_dy_overflow {
            STATUS_FALLBACK_JAVA
        } else {
            -1
        });
    }
    let targets = &rel_targets[..valid_targets];

    // Check target cells for complex blocks if loaded
    for &(dxt, dyt, dzt) in targets {
        if let Some(sec) = world.get_section((sx + dxt) >> 4, (sy + dyt) >> 4, (sz + dzt) >> 4) {
            let lx = ((sx + dxt) & 15) as usize;
            let ly = ((sy + dyt) & 15) as usize;
            let lz = ((sz + dzt) & 15) as usize;
            if sec.has_complex(lx, ly, lz) {
                return pack_status(STATUS_FALLBACK_JAVA);
            }
        }
    }

    // Dynamic bounding window clamped to 129 x 33 x 129
    let mut min_dx = 0i32;
    let mut max_dx = 0i32;
    let mut min_dy = 0i32;
    let mut max_dy = 0i32;
    let mut min_dz = 0i32;
    let mut max_dz = 0i32;
    for &(dx, dy, dz) in targets {
        min_dx = min_dx.min(dx);
        max_dx = max_dx.max(dx);
        min_dy = min_dy.min(dy);
        max_dy = max_dy.max(dy);
        min_dz = min_dz.min(dz);
        max_dz = max_dz.max(dz);
    }
    let span_y = max_dy - min_dy + 1;
    if span_y > MAX_WIN_H {
        return pack_status(STATUS_FALLBACK_JAVA);
    }

    let pad_xz = max_range.min(20);
    let w_min_x = (min_dx - pad_xz).max(-max_range);
    let w_max_x = (max_dx + pad_xz).min(max_range);
    let w_min_z = (min_dz - pad_xz).max(-max_range);
    let w_max_z = (max_dz + pad_xz).min(max_range);
    let wx = ((w_max_x - w_min_x + 1).clamp(1, MAX_WIN_W)) as usize;
    let wz = ((w_max_z - w_min_z + 1).clamp(1, MAX_WIN_W)) as usize;

    let wy_i = (span_y + 8).clamp(17, MAX_WIN_H);
    let extra_y = wy_i - span_y;
    let w_min_y = min_dy - (extra_y / 2);
    let wy = wy_i as usize;

    let win = Window {
        min_x: w_min_x,
        min_y: w_min_y,
        min_z: w_min_z,
        wx,
        wy,
        wz,
        plane: wx * wz,
    };
    let vol = win.plane * win.wy;

    let use_bidir = valid_targets == 1 && {
        let (dx, dy, dz) = targets[0];
        dx.abs() + dy.abs() + dz.abs() > 10
    };

    FLAT_ARENA.with(|cell| {
        let mut arena = cell.borrow_mut();
        if use_bidir {
            let (dxt, dyt, dzt) = targets[0];
            let gen_id = arena.prepare(vol, true);
            match run_flat_bidir(
                world,
                &mut arena,
                gen_id,
                &win,
                sx,
                sy,
                sz,
                dxt,
                dyt,
                dzt,
                acc,
                max_visited,
                &mob,
                start_type,
                &mut cache,
                out_buf,
            ) {
                BidirOutcome::Done(res) => return res,
                BidirOutcome::FallbackUni => {
                    // Target neighborhood has no standable seed (e.g. buried block); run FlatUni for partial best-node path.
                }
            }
        }
        let gen_id = arena.prepare(vol, false);
        run_flat_uni(
            world,
            &mut arena,
            gen_id,
            &win,
            sx,
            sy,
            sz,
            targets,
            acc,
            max_visited,
            &mob,
            start_type,
            &mut cache,
            out_buf,
        )
    })
}

enum BidirOutcome {
    Done(i64),
    FallbackUni,
}

#[inline(always)]
fn write_node(out_buf: &mut [u8], slot: usize, x: i32, y: i32, z: i32, node_type: u8) {
    let off = slot * 16;
    write_i32_le(out_buf, off, x);
    write_i32_le(out_buf, off + 4, y);
    write_i32_le(out_buf, off + 8, z);
    write_i32_le(out_buf, off + 12, node_type as i32);
}

#[allow(clippy::too_many_arguments)]
fn run_flat_uni(
    world: &BitVoxelWorld,
    a: &mut FlatPathArena,
    gen_id: u16,
    win: &Window,
    sx: i32,
    sy: i32,
    sz: i32,
    targets: &[(i32, i32, i32)],
    accuracy: i32,
    max_visited: usize,
    mob: &MobParams,
    start_type: u8,
    cache: &mut (i32, i32, i32, *const BitSection),
    out_buf: &mut [u8],
) -> i64 {
    let s_idx = win.idx(0, 0, 0);
    a.gen_f[s_idx] = gen_id;
    a.g_f[s_idx] = 0;
    a.par_f[s_idx] = NONE & PARENT_MASK;
    a.stand_gen[s_idx] = gen_id;
    a.stand_val[s_idx] = pack_stand(true, start_type, 0);

    let (start_h, mut best_manh, mut best_ti) = min_target_h(0, 0, 0, targets);
    let mut best_id = s_idx as u32;
    a.open_f.push(HeapItem {
        f: start_h,
        idx: s_idx as u32,
    });

    let mut expanded = 0usize;
    let mut goal_id = NONE;
    let mut goal_ti = 0usize;

    while let Some(cur) = a.open_f.pop() {
        let cid = cur.idx as usize;
        if (a.par_f[cid] & CLOSED_BIT) != 0 {
            continue;
        }
        a.par_f[cid] |= CLOSED_BIT;
        expanded += 1;

        let (rx, ry, rz) = win.unpack(cid);
        let (_, cm, cti) = min_target_h(rx, ry, rz, targets);
        if cm < best_manh {
            best_manh = cm;
            best_id = cur.idx;
            best_ti = cti;
        }
        if cm <= accuracy {
            goal_id = cur.idx;
            goal_ti = cti;
            break;
        }
        if expanded >= max_visited {
            break;
        }

        let cg = a.g_f[cid];
        let cx = sx + rx;
        let cy = sy + ry;
        let cz = sz + rz;

        let mut card_ok = [false; 4];
        for (ci, &(ox, oz)) in CARD.iter().enumerate() {
            let nrx = rx + ox;
            let nrz = rz + oz;
            if !win.contains(nrx, ry, nrz) {
                continue;
            }
            let st_same = match eval_standable_cached(
                world, a, gen_id, win, sx, sy, sz, nrx, ry, nrz, mob, cache,
            ) {
                Ok(v) => v,
                Err(ret) => return ret,
            };
            if stand_ok(st_same) {
                card_ok[ci] = true;
                if nrx * nrx + ry * ry + nrz * nrz <= mob.range_sq {
                    let nid = win.idx(nrx, ry, nrz);
                    let tg = cg
                        .saturating_add(COST_CARDINAL)
                        .saturating_add(stand_malus(st_same));
                    relax_fwd(a, gen_id, cid as u32, nid, nrx, ry, nrz, tg, targets);
                }
            } else if !mob.can_fly {
                // Step up +1
                let nry_up = ry + 1;
                if win.contains(nrx, nry_up, nrz)
                    && nrx * nrx + nry_up * nry_up + nrz * nrz <= mob.range_sq
                {
                    let head_y = cy + if mob.is_tall { 2 } else { 1 };
                    let head_ok = match eval_passable(world, cx, head_y, cz, mob, cache) {
                        Ok((ok, _)) => ok,
                        Err(ret) => return ret,
                    };
                    if head_ok {
                        let st_up = match eval_standable_cached(
                            world, a, gen_id, win, sx, sy, sz, nrx, nry_up, nrz, mob, cache,
                        ) {
                            Ok(v) => v,
                            Err(ret) => return ret,
                        };
                        if stand_ok(st_up) {
                            let nid = win.idx(nrx, nry_up, nrz);
                            let tg = cg
                                .saturating_add(COST_STEP_UP)
                                .saturating_add(stand_malus(st_up));
                            relax_fwd(a, gen_id, cid as u32, nid, nrx, nry_up, nrz, tg, targets);
                            continue;
                        }
                    }
                }

                // Drop 1..=max_fall
                if mob.max_fall > 0 {
                    let horz_ok = match eval_body_passable(world, cx + ox, cy, cz + oz, mob, cache)
                    {
                        Ok(ok) => ok,
                        Err(ret) => return ret,
                    };
                    if horz_ok {
                        for drop in 1..=mob.max_fall {
                            let nry_dn = ry - drop;
                            if !win.contains(nrx, nry_dn, nrz) {
                                break;
                            }
                            let st_dn = match eval_standable_cached(
                                world, a, gen_id, win, sx, sy, sz, nrx, nry_dn, nrz, mob, cache,
                            ) {
                                Ok(v) => v,
                                Err(ret) => return ret,
                            };
                            if stand_ok(st_dn) {
                                if nrx * nrx + nry_dn * nry_dn + nrz * nrz <= mob.range_sq {
                                    let nid = win.idx(nrx, nry_dn, nrz);
                                    let tg = cg
                                        .saturating_add(COST_CARDINAL)
                                        .saturating_add(COST_DROP_PER_BLOCK * (drop as u16))
                                        .saturating_add(stand_malus(st_dn));
                                    relax_fwd(
                                        a, gen_id, cid as u32, nid, nrx, nry_dn, nrz, tg, targets,
                                    );
                                }
                                break;
                            }
                            let mid_ok =
                                match eval_passable(world, cx + ox, cy - drop, cz + oz, mob, cache)
                                {
                                    Ok((ok, _)) => ok,
                                    Err(ret) => return ret,
                                };
                            if !mid_ok {
                                break;
                            }
                        }
                    }
                }
            }
        }

        if mob.can_fly || mob.can_swim {
            for dy in [-1, 1] {
                let nry = ry + dy;
                if !win.contains(rx, nry, rz) || rx * rx + nry * nry + rz * rz > mob.range_sq {
                    continue;
                }
                let st = match eval_standable_cached(
                    world, a, gen_id, win, sx, sy, sz, rx, nry, rz, mob, cache,
                ) {
                    Ok(v) => v,
                    Err(ret) => return ret,
                };
                if stand_ok(st) {
                    let nid = win.idx(rx, nry, rz);
                    let tg = cg
                        .saturating_add(COST_CARDINAL)
                        .saturating_add(stand_malus(st));
                    relax_fwd(a, gen_id, cid as u32, nid, rx, nry, rz, tg, targets);
                }
            }
        }

        for &(ox, oz) in &DIAG {
            let okx = if ox > 0 { card_ok[0] } else { card_ok[1] };
            let okz = if oz > 0 { card_ok[2] } else { card_ok[3] };
            if !(okx && okz) {
                continue;
            }
            let nrx = rx + ox;
            let nrz = rz + oz;
            if !win.contains(nrx, ry, nrz) || nrx * nrx + ry * ry + nrz * nrz > mob.range_sq {
                continue;
            }
            let st = match eval_standable_cached(
                world, a, gen_id, win, sx, sy, sz, nrx, ry, nrz, mob, cache,
            ) {
                Ok(v) => v,
                Err(ret) => return ret,
            };
            if stand_ok(st) {
                let nid = win.idx(nrx, ry, nrz);
                let tg = cg
                    .saturating_add(COST_DIAGONAL)
                    .saturating_add(stand_malus(st));
                relax_fwd(a, gen_id, cid as u32, nid, nrx, ry, nrz, tg, targets);
            }
        }
    }

    a.last_expanded = expanded;

    let (end_id, reached, ti) = if goal_id != NONE {
        (goal_id, true, goal_ti)
    } else if best_id != s_idx as u32 {
        (best_id, false, best_ti)
    } else {
        return pack_status(-1);
    };

    reconstruct_fwd_only(
        a,
        win,
        sx,
        sy,
        sz,
        s_idx as u32,
        end_id,
        reached,
        ti,
        out_buf,
    )
}

#[allow(clippy::too_many_arguments)]
#[inline(always)]
fn relax_fwd(
    a: &mut FlatPathArena,
    gen_id: u16,
    parent_id: u32,
    nid: usize,
    nrx: i32,
    nry: i32,
    nrz: i32,
    tg: u16,
    targets: &[(i32, i32, i32)],
) {
    if a.gen_f[nid] == gen_id {
        if (a.par_f[nid] & CLOSED_BIT) != 0 || tg >= a.g_f[nid] {
            return;
        }
    } else {
        a.gen_f[nid] = gen_id;
    }
    a.g_f[nid] = tg;
    a.par_f[nid] = parent_id & PARENT_MASK;
    let (h, _, _) = min_target_h(nrx, nry, nrz, targets);
    a.open_f.push(HeapItem {
        f: (tg as u32) + h,
        idx: nid as u32,
    });
}

#[allow(clippy::too_many_arguments)]
#[inline(always)]
fn relax_bwd(
    a: &mut FlatPathArena,
    gen_id: u16,
    parent_id: u32,
    nid: usize,
    nrx: i32,
    nry: i32,
    nrz: i32,
    tg: u16,
) {
    if a.gen_b[nid] == gen_id {
        if (a.par_b[nid] & CLOSED_BIT) != 0 || tg >= a.g_b[nid] {
            return;
        }
    } else {
        a.gen_b[nid] = gen_id;
    }
    a.g_b[nid] = tg;
    a.par_b[nid] = parent_id & PARENT_MASK;
    let h = heuristic_to(nrx, nry, nrz, 0, 0, 0);
    a.open_b.push(HeapItem {
        f: (tg as u32) + h,
        idx: nid as u32,
    });
}

#[allow(clippy::too_many_arguments)]
fn run_flat_bidir(
    world: &BitVoxelWorld,
    a: &mut FlatPathArena,
    gen_id: u16,
    win: &Window,
    sx: i32,
    sy: i32,
    sz: i32,
    dxt: i32,
    dyt: i32,
    dzt: i32,
    accuracy: i32,
    max_visited: usize,
    mob: &MobParams,
    start_type: u8,
    cache: &mut (i32, i32, i32, *const BitSection),
    out_buf: &mut [u8],
) -> BidirOutcome {
    // Seed backward frontier with standable cells within accuracy of target
    let seed_r = accuracy.min(2);
    let mut bwd_seeds = 0usize;
    let st_exact =
        match eval_standable_cached(world, a, gen_id, win, sx, sy, sz, dxt, dyt, dzt, mob, cache) {
            Ok(v) => v,
            Err(ret) => return BidirOutcome::Done(ret),
        };
    if stand_ok(st_exact) {
        let tid = win.idx(dxt, dyt, dzt);
        a.gen_b[tid] = gen_id;
        a.g_b[tid] = 0;
        a.par_b[tid] = NONE & PARENT_MASK;
        a.open_b.push(HeapItem {
            f: heuristic_to(dxt, dyt, dzt, 0, 0, 0),
            idx: tid as u32,
        });
        bwd_seeds += 1;
    } else if seed_r > 0 {
        for dy in -seed_r..=seed_r {
            for dz in -seed_r..=seed_r {
                for dx in -seed_r..=seed_r {
                    if dx.abs() + dy.abs() + dz.abs() > seed_r {
                        continue;
                    }
                    let rx = dxt + dx;
                    let ry = dyt + dy;
                    let rz = dzt + dz;
                    if !win.contains(rx, ry, rz) || rx * rx + ry * ry + rz * rz > mob.range_sq {
                        continue;
                    }
                    let st = match eval_standable_cached(
                        world, a, gen_id, win, sx, sy, sz, rx, ry, rz, mob, cache,
                    ) {
                        Ok(v) => v,
                        Err(ret) => return BidirOutcome::Done(ret),
                    };
                    if stand_ok(st) {
                        let tid = win.idx(rx, ry, rz);
                        a.gen_b[tid] = gen_id;
                        a.g_b[tid] = 0;
                        a.par_b[tid] = NONE & PARENT_MASK;
                        a.open_b.push(HeapItem {
                            f: heuristic_to(rx, ry, rz, 0, 0, 0),
                            idx: tid as u32,
                        });
                        bwd_seeds += 1;
                    }
                }
            }
        }
    }
    if bwd_seeds == 0 {
        return BidirOutcome::FallbackUni;
    }

    let s_idx = win.idx(0, 0, 0);
    a.gen_f[s_idx] = gen_id;
    a.g_f[s_idx] = 0;
    a.par_f[s_idx] = NONE & PARENT_MASK;
    a.stand_gen[s_idx] = gen_id;
    a.stand_val[s_idx] = pack_stand(true, start_type, 0);
    a.open_f.push(HeapItem {
        f: heuristic_to(0, 0, 0, dxt, dyt, dzt),
        idx: s_idx as u32,
    });

    let single_target = [(dxt, dyt, dzt)];
    let mut best_fwd_id = s_idx as u32;
    let mut best_fwd_manh = manhattan_dist(0, 0, 0, dxt, dyt, dzt);
    let mut expanded = 0usize;
    let mut meet = NONE;
    let mut best_meet_cost = u32::MAX;

    while !a.open_f.is_empty() && !a.open_b.is_empty() && expanded < max_visited {
        let expand_fwd = a.open_f.len() <= a.open_b.len();
        if expand_fwd {
            let Some(cur) = a.open_f.pop() else { break };
            let cid = cur.idx as usize;
            if (a.par_f[cid] & CLOSED_BIT) != 0 {
                continue;
            }
            a.par_f[cid] |= CLOSED_BIT;
            expanded += 1;

            let (rx, ry, rz) = win.unpack(cid);
            let cm = manhattan_dist(rx, ry, rz, dxt, dyt, dzt);
            if cm < best_fwd_manh {
                best_fwd_manh = cm;
                best_fwd_id = cur.idx;
            }

            if a.gen_b[cid] == gen_id {
                let total = (a.g_f[cid] as u32) + (a.g_b[cid] as u32);
                if total < best_meet_cost {
                    meet = cur.idx;
                }
                break;
            }

            let cg = a.g_f[cid];
            let cx = sx + rx;
            let cy = sy + ry;
            let cz = sz + rz;
            let mut card_ok = [false; 4];

            for (ci, &(ox, oz)) in CARD.iter().enumerate() {
                let nrx = rx + ox;
                let nrz = rz + oz;
                if !win.contains(nrx, ry, nrz) {
                    continue;
                }
                let st_same = match eval_standable_cached(
                    world, a, gen_id, win, sx, sy, sz, nrx, ry, nrz, mob, cache,
                ) {
                    Ok(v) => v,
                    Err(ret) => return BidirOutcome::Done(ret),
                };
                if stand_ok(st_same) {
                    card_ok[ci] = true;
                    if nrx * nrx + ry * ry + nrz * nrz <= mob.range_sq {
                        let nid = win.idx(nrx, ry, nrz);
                        let tg = cg
                            .saturating_add(COST_CARDINAL)
                            .saturating_add(stand_malus(st_same));
                        relax_fwd(a, gen_id, cid as u32, nid, nrx, ry, nrz, tg, &single_target);
                        if a.gen_b[nid] == gen_id && (a.par_b[nid] & CLOSED_BIT) != 0 {
                            let tot = (a.g_f[nid] as u32) + (a.g_b[nid] as u32);
                            if tot < best_meet_cost {
                                best_meet_cost = tot;
                                meet = nid as u32;
                            }
                        }
                    }
                } else if !mob.can_fly {
                    let nry_up = ry + 1;
                    if win.contains(nrx, nry_up, nrz)
                        && nrx * nrx + nry_up * nry_up + nrz * nrz <= mob.range_sq
                    {
                        let head_y = cy + if mob.is_tall { 2 } else { 1 };
                        let head_ok = match eval_passable(world, cx, head_y, cz, mob, cache) {
                            Ok((ok, _)) => ok,
                            Err(ret) => return BidirOutcome::Done(ret),
                        };
                        if head_ok {
                            let st_up = match eval_standable_cached(
                                world, a, gen_id, win, sx, sy, sz, nrx, nry_up, nrz, mob, cache,
                            ) {
                                Ok(v) => v,
                                Err(ret) => return BidirOutcome::Done(ret),
                            };
                            if stand_ok(st_up) {
                                let nid = win.idx(nrx, nry_up, nrz);
                                let tg = cg
                                    .saturating_add(COST_STEP_UP)
                                    .saturating_add(stand_malus(st_up));
                                relax_fwd(
                                    a,
                                    gen_id,
                                    cid as u32,
                                    nid,
                                    nrx,
                                    nry_up,
                                    nrz,
                                    tg,
                                    &single_target,
                                );
                                if a.gen_b[nid] == gen_id && (a.par_b[nid] & CLOSED_BIT) != 0 {
                                    let tot = (a.g_f[nid] as u32) + (a.g_b[nid] as u32);
                                    if tot < best_meet_cost {
                                        best_meet_cost = tot;
                                        meet = nid as u32;
                                    }
                                }
                                continue;
                            }
                        }
                    }
                    if mob.max_fall > 0 {
                        let horz_ok =
                            match eval_body_passable(world, cx + ox, cy, cz + oz, mob, cache) {
                                Ok(ok) => ok,
                                Err(ret) => return BidirOutcome::Done(ret),
                            };
                        if horz_ok {
                            for drop in 1..=mob.max_fall {
                                let nry_dn = ry - drop;
                                if !win.contains(nrx, nry_dn, nrz) {
                                    break;
                                }
                                let st_dn = match eval_standable_cached(
                                    world, a, gen_id, win, sx, sy, sz, nrx, nry_dn, nrz, mob, cache,
                                ) {
                                    Ok(v) => v,
                                    Err(ret) => return BidirOutcome::Done(ret),
                                };
                                if stand_ok(st_dn) {
                                    if nrx * nrx + nry_dn * nry_dn + nrz * nrz <= mob.range_sq {
                                        let nid = win.idx(nrx, nry_dn, nrz);
                                        let tg = cg
                                            .saturating_add(COST_CARDINAL)
                                            .saturating_add(COST_DROP_PER_BLOCK * (drop as u16))
                                            .saturating_add(stand_malus(st_dn));
                                        relax_fwd(
                                            a,
                                            gen_id,
                                            cid as u32,
                                            nid,
                                            nrx,
                                            nry_dn,
                                            nrz,
                                            tg,
                                            &single_target,
                                        );
                                        if a.gen_b[nid] == gen_id
                                            && (a.par_b[nid] & CLOSED_BIT) != 0
                                        {
                                            let tot = (a.g_f[nid] as u32) + (a.g_b[nid] as u32);
                                            if tot < best_meet_cost {
                                                best_meet_cost = tot;
                                                meet = nid as u32;
                                            }
                                        }
                                    }
                                    break;
                                }
                                let mid_ok = match eval_passable(
                                    world,
                                    cx + ox,
                                    cy - drop,
                                    cz + oz,
                                    mob,
                                    cache,
                                ) {
                                    Ok((ok, _)) => ok,
                                    Err(ret) => return BidirOutcome::Done(ret),
                                };
                                if !mid_ok {
                                    break;
                                }
                            }
                        }
                    }
                }
            }
            if meet != NONE {
                break;
            }
            if mob.can_fly || mob.can_swim {
                for dy in [-1, 1] {
                    let nry = ry + dy;
                    if !win.contains(rx, nry, rz) || rx * rx + nry * nry + rz * rz > mob.range_sq {
                        continue;
                    }
                    let st = match eval_standable_cached(
                        world, a, gen_id, win, sx, sy, sz, rx, nry, rz, mob, cache,
                    ) {
                        Ok(v) => v,
                        Err(ret) => return BidirOutcome::Done(ret),
                    };
                    if stand_ok(st) {
                        let nid = win.idx(rx, nry, rz);
                        let tg = cg
                            .saturating_add(COST_CARDINAL)
                            .saturating_add(stand_malus(st));
                        relax_fwd(a, gen_id, cid as u32, nid, rx, nry, rz, tg, &single_target);
                        if a.gen_b[nid] == gen_id && (a.par_b[nid] & CLOSED_BIT) != 0 {
                            meet = nid as u32;
                            break;
                        }
                    }
                }
            }
            if meet != NONE {
                break;
            }
            for &(ox, oz) in &DIAG {
                let okx = if ox > 0 { card_ok[0] } else { card_ok[1] };
                let okz = if oz > 0 { card_ok[2] } else { card_ok[3] };
                if !(okx && okz) {
                    continue;
                }
                let nrx = rx + ox;
                let nrz = rz + oz;
                if !win.contains(nrx, ry, nrz) || nrx * nrx + ry * ry + nrz * nrz > mob.range_sq {
                    continue;
                }
                let st = match eval_standable_cached(
                    world, a, gen_id, win, sx, sy, sz, nrx, ry, nrz, mob, cache,
                ) {
                    Ok(v) => v,
                    Err(ret) => return BidirOutcome::Done(ret),
                };
                if stand_ok(st) {
                    let nid = win.idx(nrx, ry, nrz);
                    let tg = cg
                        .saturating_add(COST_DIAGONAL)
                        .saturating_add(stand_malus(st));
                    relax_fwd(a, gen_id, cid as u32, nid, nrx, ry, nrz, tg, &single_target);
                    if a.gen_b[nid] == gen_id && (a.par_b[nid] & CLOSED_BIT) != 0 {
                        let tot = (a.g_f[nid] as u32) + (a.g_b[nid] as u32);
                        if tot < best_meet_cost {
                            best_meet_cost = tot;
                            meet = nid as u32;
                        }
                    }
                }
            }
            if meet != NONE {
                break;
            }
        } else {
            // Backward expansion: follow exact reversed directed edges u -> cid (cost uses cid's malus).
            let Some(cur) = a.open_b.pop() else { break };
            let cid = cur.idx as usize;
            if (a.par_b[cid] & CLOSED_BIT) != 0 {
                continue;
            }
            a.par_b[cid] |= CLOSED_BIT;
            expanded += 1;

            if a.gen_f[cid] == gen_id {
                let total = (a.g_f[cid] as u32) + (a.g_b[cid] as u32);
                if total < best_meet_cost {
                    meet = cur.idx;
                }
                break;
            }

            let (rx, ry, rz) = win.unpack(cid);
            let cg = a.g_b[cid];
            let cur_malus = stand_malus(a.stand_val[cid]);
            let cx = sx + rx;
            let cy = sy + ry;
            let cz = sz + rz;
            let mut card_ok = [false; 4];

            for (ci, &(ox, oz)) in CARD.iter().enumerate() {
                let prx = rx + ox;
                let prz = rz + oz;
                if !win.contains(prx, ry, prz) {
                    continue;
                }
                let st_same = match eval_standable_cached(
                    world, a, gen_id, win, sx, sy, sz, prx, ry, prz, mob, cache,
                ) {
                    Ok(v) => v,
                    Err(ret) => return BidirOutcome::Done(ret),
                };
                if stand_ok(st_same) {
                    card_ok[ci] = true;
                    if prx * prx + ry * ry + prz * prz <= mob.range_sq {
                        let pid = win.idx(prx, ry, prz);
                        let tg = cg.saturating_add(COST_CARDINAL).saturating_add(cur_malus);
                        relax_bwd(a, gen_id, cid as u32, pid, prx, ry, prz, tg);
                        if a.gen_f[pid] == gen_id && (a.par_f[pid] & CLOSED_BIT) != 0 {
                            meet = pid as u32;
                            break;
                        }
                    }
                } else if !mob.can_fly {
                    // Reverse of forward step-up (prx, ry-1, prz) -> (rx, ry, rz):
                    let pry_dn = ry - 1;
                    if win.contains(prx, pry_dn, prz)
                        && prx * prx + pry_dn * pry_dn + prz * prz <= mob.range_sq
                    {
                        let head_y = (cy - 1) + if mob.is_tall { 2 } else { 1 };
                        let head_ok =
                            match eval_passable(world, cx + ox, head_y, cz + oz, mob, cache) {
                                Ok((ok, _)) => ok,
                                Err(ret) => return BidirOutcome::Done(ret),
                            };
                        if head_ok {
                            let st_dn = match eval_standable_cached(
                                world, a, gen_id, win, sx, sy, sz, prx, pry_dn, prz, mob, cache,
                            ) {
                                Ok(v) => v,
                                Err(ret) => return BidirOutcome::Done(ret),
                            };
                            if stand_ok(st_dn) {
                                // Forward checks (rx, ry-1, rz) is NOT standable before stepping up
                                let below_cur = match eval_standable_cached(
                                    world, a, gen_id, win, sx, sy, sz, rx, pry_dn, rz, mob, cache,
                                ) {
                                    Ok(v) => v,
                                    Err(ret) => return BidirOutcome::Done(ret),
                                };
                                if !stand_ok(below_cur) {
                                    let pid = win.idx(prx, pry_dn, prz);
                                    let tg =
                                        cg.saturating_add(COST_STEP_UP).saturating_add(cur_malus);
                                    relax_bwd(a, gen_id, cid as u32, pid, prx, pry_dn, prz, tg);
                                    if a.gen_f[pid] == gen_id && (a.par_f[pid] & CLOSED_BIT) != 0 {
                                        meet = pid as u32;
                                        break;
                                    }
                                }
                            }
                        }
                    }

                    // Reverse of forward drop (prx, ry+drop, prz) -> (rx, ry, rz) for drop in 1..=max_fall:
                    if mob.max_fall > 0 {
                        for drop in 1..=mob.max_fall {
                            let pry_up = ry + drop;
                            if !win.contains(prx, pry_up, prz) {
                                break;
                            }
                            // Shaft above cid at (rx, ry + k, rz) must be passable to fall down
                            let shaft_ok = match eval_passable(world, cx, cy + drop, cz, mob, cache)
                            {
                                Ok((ok, _)) => ok,
                                Err(ret) => return BidirOutcome::Done(ret),
                            };
                            if !shaft_ok {
                                break;
                            }
                            if mob.is_tall {
                                let head_ok =
                                    match eval_passable(world, cx, cy + drop + 1, cz, mob, cache) {
                                        Ok((ok, _)) => ok,
                                        Err(ret) => return BidirOutcome::Done(ret),
                                    };
                                if !head_ok {
                                    continue;
                                }
                            }
                            if prx * prx + pry_up * pry_up + prz * prz > mob.range_sq {
                                continue;
                            }
                            let st_up = match eval_standable_cached(
                                world, a, gen_id, win, sx, sy, sz, prx, pry_up, prz, mob, cache,
                            ) {
                                Ok(v) => v,
                                Err(ret) => return BidirOutcome::Done(ret),
                            };
                            if stand_ok(st_up) {
                                // Ensure no intermediate standable ledge at (rx, pry_up, rz)
                                let cur_at_up = match eval_standable_cached(
                                    world, a, gen_id, win, sx, sy, sz, rx, pry_up, rz, mob, cache,
                                ) {
                                    Ok(v) => v,
                                    Err(ret) => return BidirOutcome::Done(ret),
                                };
                                if !stand_ok(cur_at_up) {
                                    let pid = win.idx(prx, pry_up, prz);
                                    let tg = cg
                                        .saturating_add(COST_CARDINAL)
                                        .saturating_add(COST_DROP_PER_BLOCK * (drop as u16))
                                        .saturating_add(cur_malus);
                                    relax_bwd(a, gen_id, cid as u32, pid, prx, pry_up, prz, tg);
                                    if a.gen_f[pid] == gen_id && (a.par_f[pid] & CLOSED_BIT) != 0 {
                                        meet = pid as u32;
                                        break;
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if meet != NONE {
                break;
            }
            if mob.can_fly || mob.can_swim {
                for dy in [-1, 1] {
                    let pry = ry + dy;
                    if !win.contains(rx, pry, rz) || rx * rx + pry * pry + rz * rz > mob.range_sq {
                        continue;
                    }
                    let st = match eval_standable_cached(
                        world, a, gen_id, win, sx, sy, sz, rx, pry, rz, mob, cache,
                    ) {
                        Ok(v) => v,
                        Err(ret) => return BidirOutcome::Done(ret),
                    };
                    if stand_ok(st) {
                        let pid = win.idx(rx, pry, rz);
                        let tg = cg.saturating_add(COST_CARDINAL).saturating_add(cur_malus);
                        relax_bwd(a, gen_id, cid as u32, pid, rx, pry, rz, tg);
                        if a.gen_f[pid] == gen_id && (a.par_f[pid] & CLOSED_BIT) != 0 {
                            meet = pid as u32;
                            break;
                        }
                    }
                }
            }
            if meet != NONE {
                break;
            }
            for &(ox, oz) in &DIAG {
                let okx = if ox > 0 { card_ok[0] } else { card_ok[1] };
                let okz = if oz > 0 { card_ok[2] } else { card_ok[3] };
                if !(okx && okz) {
                    continue;
                }
                let prx = rx + ox;
                let prz = rz + oz;
                if !win.contains(prx, ry, prz) || prx * prx + ry * ry + prz * prz > mob.range_sq {
                    continue;
                }
                let st = match eval_standable_cached(
                    world, a, gen_id, win, sx, sy, sz, prx, ry, prz, mob, cache,
                ) {
                    Ok(v) => v,
                    Err(ret) => return BidirOutcome::Done(ret),
                };
                if stand_ok(st) {
                    let pid = win.idx(prx, ry, prz);
                    let tg = cg.saturating_add(COST_DIAGONAL).saturating_add(cur_malus);
                    relax_bwd(a, gen_id, cid as u32, pid, prx, ry, prz, tg);
                    if a.gen_f[pid] == gen_id && (a.par_f[pid] & CLOSED_BIT) != 0 {
                        meet = pid as u32;
                        break;
                    }
                }
            }
            if meet != NONE {
                break;
            }
        }
    }

    a.last_expanded = expanded;

    if meet == NONE {
        // Unreachable target detected quickly (e.g. target inside sealed box)!
        if best_fwd_id != s_idx as u32 {
            return BidirOutcome::Done(reconstruct_fwd_only(
                a,
                win,
                sx,
                sy,
                sz,
                s_idx as u32,
                best_fwd_id,
                false,
                0,
                out_buf,
            ));
        }
        return BidirOutcome::Done(pack_status(-1));
    }

    // Reconstruct start -> ... -> meet -> ... -> target
    a.path_tmp.clear();
    let mut p = meet;
    let mut guard = 0usize;
    while p != (NONE & PARENT_MASK) && guard < MAX_OUTPUT_NODES {
        a.path_tmp.push(p);
        if p == s_idx as u32 {
            break;
        }
        p = a.par_f[p as usize] & PARENT_MASK;
        guard += 1;
    }
    a.path_tmp.reverse();

    let mut q = a.par_b[meet as usize] & PARENT_MASK;
    while q != (NONE & PARENT_MASK) && a.path_tmp.len() < MAX_OUTPUT_NODES {
        a.path_tmp.push(q);
        q = a.par_b[q as usize] & PARENT_MASK;
    }

    let count = a.path_tmp.len();
    let Some(needed) = count.checked_mul(16) else {
        return BidirOutcome::Done(pack_status(ERR_OUTPUT_CAPACITY));
    };
    if out_buf.len() < needed {
        return BidirOutcome::Done(pack_status(ERR_OUTPUT_CAPACITY));
    }
    for (i, &nid) in a.path_tmp.iter().enumerate() {
        let (rx, ry, rz) = win.unpack(nid as usize);
        let nt = stand_node_type(a.stand_val[nid as usize]);
        write_node(out_buf, i, sx + rx, sy + ry, sz + rz, nt);
    }
    BidirOutcome::Done(pack_status((count as i32) | REACHED_FLAG))
}

#[allow(clippy::too_many_arguments)]
fn reconstruct_fwd_only(
    a: &mut FlatPathArena,
    win: &Window,
    sx: i32,
    sy: i32,
    sz: i32,
    start_id: u32,
    end_id: u32,
    reached: bool,
    target_idx: usize,
    out_buf: &mut [u8],
) -> i64 {
    a.path_tmp.clear();
    let mut p = end_id;
    let mut guard = 0usize;
    while p != (NONE & PARENT_MASK) && guard < MAX_OUTPUT_NODES {
        a.path_tmp.push(p);
        if p == start_id {
            break;
        }
        p = a.par_f[p as usize] & PARENT_MASK;
        guard += 1;
    }
    a.path_tmp.reverse();

    let count = a.path_tmp.len();
    let Some(needed) = count.checked_mul(16) else {
        return pack_status(ERR_OUTPUT_CAPACITY);
    };
    if out_buf.len() < needed {
        return pack_status(ERR_OUTPUT_CAPACITY);
    }
    for (i, &nid) in a.path_tmp.iter().enumerate() {
        let (rx, ry, rz) = win.unpack(nid as usize);
        let nt = stand_node_type(a.stand_val[nid as usize]);
        write_node(out_buf, i, sx + rx, sy + ry, sz + rz, nt);
    }
    let flags = ((target_idx as i32 & 7) << 24) | if reached { REACHED_FLAG } else { 0 };
    pack_status((count as i32) | flags)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::core::bit_voxel::test_helpers::*;
    use crate::core::bit_voxel::{BIT_SECTION_HAZARD_BYTES, HAZARD_LAVA, HAZARD_WATER};

    fn pack_targets(ts: &[(i32, i32, i32)]) -> Vec<u8> {
        let mut buf = vec![0u8; ts.len() * 12];
        for (i, &(x, y, z)) in ts.iter().enumerate() {
            write_i32_le(&mut buf, i * 12, x);
            write_i32_le(&mut buf, i * 12 + 4, y);
            write_i32_le(&mut buf, i * 12 + 8, z);
        }
        buf
    }

    fn upload_flat_floor(
        w: &mut BitVoxelWorld,
        cx0: i32,
        cx1: i32,
        cz0: i32,
        cz1: i32,
        floor_y: usize,
    ) {
        let mut solid = [0u64; 64];
        for lz in 0..16 {
            for lx in 0..16 {
                set_bit(&mut solid, lx, floor_y, lz);
            }
        }
        let sec = make_section_buf(&solid, &[0; 64], &[0; 64], &[0; 64], None);
        for cz in cz0..=cz1 {
            for cx in cx0..=cx1 {
                w.upload_section(cx, 0, cz, false, &sec).unwrap();
            }
        }
    }

    #[test]
    fn astar_long_range_64_and_dy_32_staircase() {
        let mut w = BitVoxelWorld::new();
        // Flat floor across 5 chunks (x = 0..80), test R=64 path
        upload_flat_floor(&mut w, 0, 5, 0, 1, 1);
        let tbuf = pack_targets(&[(62, 2, 8)]);
        let mut out = vec![0u8; MAX_OUTPUT_NODES * 16];
        let res = solve_bit_astar(&w, 2, 2, 8, &tbuf, 1, 4096, 64, 0, 3, MOB_TALL_2, &mut out);
        assert!(res >= 0);
        let st = res as i32;
        assert_ne!(st & REACHED_FLAG, 0, "Must reach R=64 target");
        let cnt = (st & 0xFFFF) as usize;
        assert!(cnt >= 60);
        assert_eq!(read_i32_le(&out, 0), 2);
        assert_eq!(read_i32_le(&out, (cnt - 1) * 16), 62);

        // Staircase climbing dy = +32 across sy = 0, 1, 2
        let mut w2 = BitVoxelWorld::new();
        for sy in 0..=3 {
            let mut s0 = [0u64; 64];
            let mut s1 = [0u64; 64];
            let mut s2 = [0u64; 64];
            for step in 0..=34i32 {
                let bx = 2 + step;
                let by = 1 + step;
                if (by >> 4) == sy {
                    let ly = (by & 15) as usize;
                    let lx = (bx & 15) as usize;
                    match bx >> 4 {
                        0 => set_bit(&mut s0, lx, ly, 8),
                        1 => set_bit(&mut s1, lx, ly, 8),
                        2 => set_bit(&mut s2, lx, ly, 8),
                        _ => {}
                    }
                }
            }
            w2.upload_section(
                0,
                sy,
                0,
                false,
                &make_section_buf(&s0, &[0; 64], &[0; 64], &[0; 64], None),
            )
            .unwrap();
            w2.upload_section(
                1,
                sy,
                0,
                false,
                &make_section_buf(&s1, &[0; 64], &[0; 64], &[0; 64], None),
            )
            .unwrap();
            w2.upload_section(
                2,
                sy,
                0,
                false,
                &make_section_buf(&s2, &[0; 64], &[0; 64], &[0; 64], None),
            )
            .unwrap();
        }
        let t_dy = pack_targets(&[(34, 34, 8)]);
        let res_dy = solve_bit_astar(&w2, 2, 2, 8, &t_dy, 1, 4096, 64, 0, 3, MOB_TALL_2, &mut out);
        assert!(res_dy >= 0);
        let st_dy = res_dy as i32;
        assert_ne!(st_dy & REACHED_FLAG, 0, "Must climb dy=+32 staircase");
        let cnt_dy = (st_dy & 0xFFFF) as usize;
        assert_eq!(read_i32_le(&out, (cnt_dy - 1) * 16 + 4), 34);
    }

    #[test]
    fn astar_water_canal_no_air_walking_over_water() {
        let mut w = BitVoxelWorld::new();
        let mut solid = [0u64; 64];
        let mut fluid = [0u64; 64];
        let mut haz = [0u8; BIT_SECTION_HAZARD_BYTES];
        for lz in 0..16 {
            for lx in 0..16 {
                set_bit(&mut solid, lx, 0, lz);
                if lx == 0 || lx == 15 || lz == 0 || lz == 15 {
                    for ly in 1..=5 {
                        set_bit(&mut solid, lx, ly, lz);
                    }
                } else if (6..=9).contains(&lx) {
                    // Water canal at y=1; y=2 is air ABOVE water!
                    set_bit(&mut fluid, lx, 1, lz);
                    set_hazard(&mut haz, lx, 1, lz, HAZARD_WATER);
                } else {
                    set_bit(&mut solid, lx, 1, lz);
                }
            }
        }
        let sec = make_section_buf(&solid, &[0; 64], &fluid, &[0; 64], Some(&haz));
        w.upload_section(0, 0, 0, true, &sec).unwrap();

        let tbuf = pack_targets(&[(12, 2, 8)]);
        let mut out = vec![0u8; MAX_OUTPUT_NODES * 16];
        let res = solve_bit_astar(
            &w,
            2,
            2,
            8,
            &tbuf,
            1,
            2048,
            32,
            0,
            3,
            MOB_TALL_2 | MOB_CAN_FLOAT,
            &mut out,
        );
        assert!(res >= 0);
        let st = res as i32;
        assert_ne!(st & REACHED_FLAG, 0);
        let cnt = (st & 0xFFFF) as usize;
        let mut air_over_water = 0;
        let mut in_water_nodes = 0;
        for i in 0..cnt {
            let x = read_i32_le(&out, i * 16);
            let y = read_i32_le(&out, i * 16 + 4);
            let nt = read_i32_le(&out, i * 16 + 12);
            if (6..=9).contains(&x) && y == 2 {
                air_over_water += 1;
            }
            if (6..=9).contains(&x) && y == 1 {
                assert_eq!(
                    nt, NODE_TYPE_WATER as i32,
                    "Swimming node must have WATER type"
                );
                in_water_nodes += 1;
            }
        }
        assert_eq!(
            air_over_water, 0,
            "PARITY-1.4: must never walk on air above water"
        );
        assert!(in_water_nodes >= 4, "Must swim through water at y=1");
    }

    #[test]
    fn astar_avoids_lava_adjacent_and_enforces_max_fall_distance() {
        // Lava pit at x=7, y=2, z=7..=9; corridor wide enough to detour at z=2 or z=13
        let mut w = BitVoxelWorld::new();
        let mut solid = [0u64; 64];
        let mut fluid = [0u64; 64];
        let mut haz = [0u8; BIT_SECTION_HAZARD_BYTES];
        for lz in 0..16 {
            for lx in 0..16 {
                set_bit(&mut solid, lx, 1, lz);
            }
        }
        set_bit(&mut fluid, 7, 2, 8);
        set_hazard(&mut haz, 7, 2, 8, HAZARD_LAVA);
        let sec = make_section_buf(&solid, &[0; 64], &fluid, &[0; 64], Some(&haz));
        w.upload_section(0, 0, 0, true, &sec).unwrap();

        let tbuf = pack_targets(&[(12, 2, 8)]);
        let mut out = vec![0u8; MAX_OUTPUT_NODES * 16];
        let res = solve_bit_astar(&w, 2, 2, 8, &tbuf, 1, 2048, 32, 0, 3, MOB_TALL_2, &mut out);
        let st = res as i32;
        assert_ne!(st & REACHED_FLAG, 0);
        let cnt = (st & 0xFFFF) as usize;
        let mut adj_lava = 0;
        for i in 0..cnt {
            let x = read_i32_le(&out, i * 16);
            let z = read_i32_le(&out, i * 16 + 8);
            if (x - 7).abs() <= 1 && (z - 8).abs() <= 1 {
                adj_lava += 1;
            }
        }
        assert_eq!(
            adj_lava, 0,
            "PARITY-1.3: must detour around 8-neighbor DANGER_FIRE cells"
        );

        // Sunken lava pit flush with floor at y=63 (by-1 across sy=3/sy=4 boundary) while mob walks at y=64
        let mut sunken_w = BitVoxelWorld::new();
        let mut s3_solid = [0u64; 64];
        let mut s3_fluid = [0u64; 64];
        let mut s3_haz = [0u8; BIT_SECTION_HAZARD_BYTES];
        let mut s4_solid = [0u64; 64];
        for lz in 0..16 {
            for lx in 0..16 {
                set_bit(&mut s3_solid, lx, 14, lz);
                if lx == 7 && lz == 8 {
                    // y=63 (sy=3, ly=15): sunken lava flush with floor
                    set_bit(&mut s3_fluid, lx, 15, lz);
                    set_hazard(&mut s3_haz, lx, 15, lz, HAZARD_LAVA);
                } else {
                    set_bit(&mut s3_solid, lx, 15, lz);
                }
                if lx == 0 || lx == 15 || lz == 0 || lz == 15 {
                    for ly in 0..=4 {
                        set_bit(&mut s4_solid, lx, ly, lz);
                    }
                }
            }
        }
        sunken_w
            .upload_section(
                0,
                3,
                0,
                true,
                &make_section_buf(&s3_solid, &[0; 64], &s3_fluid, &[0; 64], Some(&s3_haz)),
            )
            .unwrap();
        sunken_w
            .upload_section(
                0,
                4,
                0,
                false,
                &make_section_buf(&s4_solid, &[0; 64], &[0; 64], &[0; 64], None),
            )
            .unwrap();
        let t_sunken = pack_targets(&[(12, 64, 8)]);
        let res_sunken = solve_bit_astar(
            &sunken_w, 2, 64, 8, &t_sunken, 1, 2048, 32, 0, 3, MOB_TALL_2, &mut out,
        );
        assert!(res_sunken >= 0, "Sunken lava path must resolve cleanly");
        let st_sunken = res_sunken as i32;
        assert_ne!(st_sunken & REACHED_FLAG, 0);
        let cnt_sunken = (st_sunken & 0xFFFF) as usize;
        let mut adj_sunken_lava = 0;
        for i in 0..cnt_sunken {
            let x = read_i32_le(&out, i * 16);
            let z = read_i32_le(&out, i * 16 + 8);
            if (x - 7).abs() <= 1 && (z - 8).abs() <= 1 {
                adj_sunken_lava += 1;
            }
        }
        assert_eq!(
            adj_sunken_lava, 0,
            "PARITY-1.3: must detour around sunken lava pit at y=63 (by-1)"
        );

        // Cliff drop of 3 blocks with maxFallDistance = 1 => cannot reach bottom
        let mut cliff_w = BitVoxelWorld::new();
        let mut csolid = [0u64; 64];
        for lz in 0..16 {
            for lx in 0..8 {
                set_bit(&mut csolid, lx, 5, lz);
            }
            for lx in 8..16 {
                set_bit(&mut csolid, lx, 2, lz);
            }
        }
        cliff_w
            .upload_section(
                0,
                0,
                0,
                false,
                &make_section_buf(&csolid, &[0; 64], &[0; 64], &[0; 64], None),
            )
            .unwrap();
        let t_drop = pack_targets(&[(12, 3, 8)]);
        let res_no_drop = solve_bit_astar(
            &cliff_w, 2, 6, 8, &t_drop, 1, 1024, 32, 0, 1, MOB_TALL_2, &mut out,
        );
        assert_eq!(
            (res_no_drop as i32) & REACHED_FLAG,
            0,
            "PARITY-1.5: maxFall=1 cannot drop 3"
        );
        let res_ok_drop = solve_bit_astar(
            &cliff_w, 2, 6, 8, &t_drop, 1, 1024, 32, 0, 3, MOB_TALL_2, &mut out,
        );
        assert_ne!(
            (res_ok_drop as i32) & REACHED_FLAG,
            0,
            "maxFall=3 can drop 3"
        );
    }

    #[test]
    fn astar_trapped_target_box_terminates_fast_and_supports_multi_target_and_accuracy() {
        let mut w = BitVoxelWorld::new();
        upload_flat_floor(&mut w, 0, 3, 0, 1, 1);
        // Build sealed 7x7 box around target (40, 2, 8) in chunk (2, 0, 0)
        let mut box_sec = [0u64; 64];
        for lz in 0..16 {
            for lx in 0..16 {
                set_bit(&mut box_sec, lx, 1, lz);
            }
        }
        for ly in 2..=5 {
            for d in 5..=11 {
                set_bit(&mut box_sec, 5, ly, d);
                set_bit(&mut box_sec, 11, ly, d);
                set_bit(&mut box_sec, d, ly, 5);
                set_bit(&mut box_sec, d, ly, 11);
            }
        }
        for lz in 5..=11 {
            for lx in 5..=11 {
                set_bit(&mut box_sec, lx, 5, lz);
            }
        }
        w.upload_section(
            2,
            0,
            0,
            false,
            &make_section_buf(&box_sec, &[0; 64], &[0; 64], &[0; 64], None),
        )
        .unwrap();

        let tbuf = pack_targets(&[(40, 2, 8)]);
        let mut out = vec![0u8; MAX_OUTPUT_NODES * 16];
        let res = solve_bit_astar(&w, 2, 2, 8, &tbuf, 1, 4096, 48, 0, 3, MOB_TALL_2, &mut out);
        assert!(res >= 0);
        let st = res as i32;
        assert_eq!(st & REACHED_FLAG, 0, "Trapped box must not report reached");
        assert!(
            last_expanded_nodes() <= 128,
            "FlatBiDir must exit trapped target in <=128 nodes, expanded {}",
            last_expanded_nodes()
        );

        // Multi-target + Manhattan accuracy
        let multi_t = pack_targets(&[(40, 2, 8), (12, 2, 8)]);
        let res_m = solve_bit_astar(
            &w, 2, 2, 8, &multi_t, 2, 2048, 48, 2, 3, MOB_TALL_2, &mut out,
        );
        let stm = res_m as i32;
        assert_ne!(stm & REACHED_FLAG, 0);
        assert_eq!((stm >> 24) & 7, 1, "Must pick reachable target #1");
        let cnt = (stm & 0xFFFF) as usize;
        let last_x = read_i32_le(&out, (cnt - 1) * 16);
        let last_y = read_i32_le(&out, (cnt - 1) * 16 + 4);
        let last_z = read_i32_le(&out, (cnt - 1) * 16 + 8);
        assert!((last_x - 12).abs() + (last_y - 2).abs() + (last_z - 8).abs() <= 2);
    }
}
