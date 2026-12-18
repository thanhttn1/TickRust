use crate::ffi::{
    read_f64_le, read_i32_le, write_f64_le, write_i32_le, ERR_CONVERGENCE_OR_SOLVER,
    ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY,
};
use std::collections::VecDeque;

const MAX_DENSE_N: usize = 256;
const MAX_SPARSE_N: usize = 16_384;
const MAX_BRANCHES: usize = 262_144;

const FLOW_TOLERANCE: f64 = 1.0e-7;
const SATURATION_TOLERANCE: f64 = 1.0e-6;
const DIRECT_SOLVE_LIMIT: usize = 128;
const CREST_TAPER_FRACTION: f64 = 0.25;
const NO_SUPPLY: f64 = -1.0e9;
const PIVOT_EPS: f64 = 1.0e-12;

fn gaussian_solve_flat(n: usize, a: &mut [f64], b: &mut [f64]) {
    // skip |pivot| < 1e-12 -> x[i] = 0.0
    for col in 0..n {
        let mut pivot_row = col;
        let mut max_abs = a[col * n + col].abs();
        for row in (col + 1)..n {
            let v = a[row * n + col].abs();
            if v > max_abs {
                max_abs = v;
                pivot_row = row;
            }
        }
        if max_abs < PIVOT_EPS {
            continue;
        }
        if pivot_row != col {
            for k in col..n {
                a.swap(col * n + k, pivot_row * n + k);
            }
            b.swap(col, pivot_row);
        }

        let diag = a[col * n + col];
        let pivot_base = col * n;
        let b_col = b[col];
        for (row, b_row) in b.iter_mut().enumerate().skip(col + 1) {
            let row_base = row * n;
            let factor = a[row_base + col] / diag;
            if factor == 0.0 {
                continue;
            }
            a[row_base + col] = 0.0;
            for k in (col + 1)..n {
                a[row_base + k] -= factor * a[pivot_base + k];
            }
            *b_row -= factor * b_col;
        }
    }

    for i in (0..n).rev() {
        let mut sum = b[i];
        let row_base = i * n;
        for k in (i + 1)..n {
            sum -= a[row_base + k] * b[k];
        }
        let diag = a[row_base + i];
        b[i] = if diag.abs() < PIVOT_EPS {
            0.0
        } else {
            sum / diag
        };
    }
}

pub fn solve_dense_gaussian(
    n: usize,
    a_buf: &[u8],
    b_buf: &[u8],
    out_x: &mut [u8],
) -> Result<i32, i32> {
    if n == 0 || n > MAX_DENSE_N {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let a_bytes = n
        .checked_mul(n)
        .and_then(|v| v.checked_mul(8))
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let b_bytes = n.checked_mul(8).ok_or(ERR_INVALID_ARGUMENT)?;
    if a_buf.len() < a_bytes || b_buf.len() < b_bytes {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if out_x.len() < b_bytes {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    let mut a = Vec::with_capacity(n * n);
    for i in 0..(n * n) {
        let v = read_f64_le(a_buf, i * 8);
        if !v.is_finite() {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        a.push(v);
    }
    let mut b = Vec::with_capacity(n);
    for i in 0..n {
        let v = read_f64_le(b_buf, i * 8);
        if !v.is_finite() {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        b.push(v);
    }

    gaussian_solve_flat(n, &mut a, &mut b);

    for (i, &val) in b.iter().enumerate() {
        if !val.is_finite() {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        write_f64_le(out_x, i * 8, val);
    }
    Ok(n as i32)
}

#[derive(Clone, Copy)]
struct NodeSpec {
    cap: f64,
    head: f64,
    floor: f64,
    ceil: f64,
    reach_head: f64,
}

#[derive(Clone, Copy)]
struct BranchSpec {
    a: i32,
    b: i32,
    allowed_sign: i32,
    crest_wet: bool,
    conductance: f64,
    emf: f64,
    crest_height: f64,
    crest_floor: f64,
    crest_pos: f64,
    prime_allowance: f64,
}

impl BranchSpec {
    #[inline]
    fn is_structurally_valid(&self, n: usize) -> bool {
        self.conductance > 0.0
            && self.a != self.b
            && self.a >= 0
            && (self.a as usize) < n
            && self.b >= 0
            && (self.b as usize) < n
    }
}

#[inline]
fn induced_sign(sat: i32, is_a: bool) -> i32 {
    if sat == 0 {
        return 0;
    }
    let base = if is_a { 1 } else { -1 };
    if sat > 0 {
        base
    } else {
        -base
    }
}

#[inline]
fn combine_sign(s0: i32, s1: i32) -> i32 {
    if s1 == 0 {
        return s0;
    }
    if s0 == 0 || s0 == s1 {
        return s1;
    }
    i32::MIN
}

#[inline]
fn effective_sign(allowed: i32, sat_a: i32, sat_b: i32) -> i32 {
    let s = combine_sign(allowed, induced_sign(sat_a, true));
    combine_sign(s, induced_sign(sat_b, false))
}

#[inline]
fn violates_direction(sign: i32, flow: f64) -> bool {
    sign != 0 && flow * (sign as f64) < -FLOW_TOLERANCE
}

#[inline]
fn clears_crest(br: &BranchSpec, pot: f64, gravity: f64) -> bool {
    br.crest_height.is_nan() || pot >= br.crest_height - gravity
}

fn crest_factor(br: &BranchSpec, flow: f64, potentials: &[f64], gravity: f64) -> f64 {
    if br.crest_height.is_nan() || flow.abs() <= FLOW_TOLERANCE {
        return 1.0;
    }
    let p_a = potentials[br.a as usize];
    let p_b = potentials[br.b as usize];
    let head_at_crest = if br.emf >= 0.0 {
        (p_a + br.emf) + (p_b - p_a - br.emf) * br.crest_pos
    } else {
        p_a + (p_b - br.emf - p_a) * br.crest_pos
    };
    let deficit = br.crest_height - head_at_crest;
    if deficit <= 0.0 {
        return 1.0;
    }
    if !br.crest_wet {
        let supply = if flow >= 0.0 {
            p_a + br.emf.max(0.0)
        } else {
            p_b + (-br.emf).max(0.0)
        };
        let prime = br.prime_allowance.min(gravity);
        if supply + prime < br.crest_floor {
            return 0.0;
        }
    }
    let taper = 0.5_f64.max(gravity * CREST_TAPER_FRACTION);
    ((gravity - deficit) / taper).clamp(0.0, 1.0)
}

fn uf_find(parent: &mut [usize], mut x: usize) -> usize {
    while parent[x] != x {
        parent[x] = parent[parent[x]];
        x = parent[x];
    }
    x
}

fn prune_capacitance_free_components(
    nodes: &[NodeSpec],
    branches: &[BranchSpec],
    active: &mut [bool],
    parent: &mut [usize],
    comp_cap: &mut [f64],
) {
    let n = nodes.len();
    for (i, p) in parent.iter_mut().enumerate().take(n) {
        *p = i;
    }
    for (j, br) in branches.iter().enumerate() {
        if !active[j] {
            continue;
        }
        let ra = uf_find(parent, br.a as usize);
        let rb = uf_find(parent, br.b as usize);
        if ra != rb {
            parent[rb] = ra;
        }
    }
    comp_cap[..n].fill(0.0);
    for (i, nd) in nodes.iter().enumerate() {
        let r = uf_find(parent, i);
        comp_cap[r] += nd.cap;
    }
    for (j, br) in branches.iter().enumerate() {
        if !active[j] {
            continue;
        }
        let r = uf_find(parent, br.a as usize);
        if comp_cap[r] <= 0.0 {
            active[j] = false;
        }
    }
}

fn solve_heads_dense(
    nodes: &[NodeSpec],
    branches: &[BranchSpec],
    active: &[bool],
    eff_scale: &[f64],
    dt: f64,
    a_mat: &mut [f64],
    rhs: &mut [f64],
) {
    let n = nodes.len();
    a_mat[..n * n].fill(0.0);
    for i in 0..n {
        let d = nodes[i].cap / dt;
        a_mat[i * n + i] = d;
        rhs[i] = d * nodes[i].head;
    }
    for (j, br) in branches.iter().enumerate() {
        if !active[j] {
            continue;
        }
        let g = eff_scale[j] * br.conductance;
        if g == 0.0 {
            continue;
        }
        let a = br.a as usize;
        let b = br.b as usize;
        a_mat[a * n + a] += g;
        a_mat[b * n + b] += g;
        a_mat[a * n + b] -= g;
        a_mat[b * n + a] -= g;
        let ge = g * br.emf;
        rhs[a] -= ge;
        rhs[b] += ge;
    }
    for (i, nd) in nodes.iter().enumerate() {
        if a_mat[i * n + i] == 0.0 {
            a_mat[i * n + i] = 1.0;
            rhs[i] = nd.head;
        }
    }
    gaussian_solve_flat(n, &mut a_mat[..n * n], &mut rhs[..n]);
}

fn solve_heads_pcg(
    nodes: &[NodeSpec],
    branches: &[BranchSpec],
    active: &[bool],
    eff_scale: &[f64],
    dt: f64,
    out_x: &mut [f64],
) {
    let n = nodes.len();
    let mut diag = vec![0.0f64; n];
    let mut rhs = vec![0.0f64; n];
    for (i, nd) in nodes.iter().enumerate() {
        let d = nd.cap / dt;
        diag[i] = d;
        rhs[i] = d * nd.head;
    }
    let mut edges: Vec<(usize, usize, f64)> = Vec::with_capacity(branches.len());
    for (j, br) in branches.iter().enumerate() {
        if !active[j] {
            continue;
        }
        let g = eff_scale[j] * br.conductance;
        if g == 0.0 {
            continue;
        }
        let a = br.a as usize;
        let b = br.b as usize;
        diag[a] += g;
        diag[b] += g;
        let ge = g * br.emf;
        rhs[a] -= ge;
        rhs[b] += ge;
        edges.push((a, b, g));
    }
    for (i, nd) in nodes.iter().enumerate() {
        if diag[i] == 0.0 {
            diag[i] = 1.0;
            rhs[i] = nd.head;
        }
    }

    out_x[..n].fill(0.0);
    let mut r = rhs;
    let mut z = vec![0.0f64; n];
    let mut p = vec![0.0f64; n];
    let mut ap = vec![0.0f64; n];
    let mut rz_old = 0.0f64;
    for i in 0..n {
        let zi = r[i] / diag[i];
        z[i] = zi;
        p[i] = zi;
        rz_old += r[i] * zi;
    }

    let max_iters = 20 * n;
    for _ in 0..max_iters {
        if !rz_old.is_finite() || rz_old <= 0.0 {
            break;
        }
        for i in 0..n {
            ap[i] = diag[i] * p[i];
        }
        for &(a, b, g) in &edges {
            ap[a] -= g * p[b];
            ap[b] -= g * p[a];
        }
        let mut pap = 0.0f64;
        for i in 0..n {
            pap += p[i] * ap[i];
        }
        if !pap.is_finite() || pap <= 0.0 {
            break;
        }
        let alpha = rz_old / pap;
        let mut max_dx = 0.0f64;
        for i in 0..n {
            let dx = alpha * p[i];
            out_x[i] += dx;
            r[i] -= alpha * ap[i];
            let adx = dx.abs();
            if adx > max_dx {
                max_dx = adx;
            }
        }
        if max_dx < SATURATION_TOLERANCE {
            break;
        }
        let mut rz_new = 0.0f64;
        for i in 0..n {
            let zi = r[i] / diag[i];
            z[i] = zi;
            rz_new += r[i] * zi;
        }
        let beta = rz_new / rz_old;
        for i in 0..n {
            p[i] = z[i] + beta * p[i];
        }
        rz_old = rz_new;
    }
}

fn friction_free_potentials(
    nodes: &[NodeSpec],
    branches: &[BranchSpec],
    active: &[bool],
    gravity: f64,
) -> Vec<f64> {
    let n = nodes.len();
    let mut pot = vec![NO_SUPPLY; n];
    for (i, nd) in nodes.iter().enumerate() {
        if nd.cap > 0.0 {
            pot[i] = nd.reach_head;
        }
    }
    if n == 0 {
        return pot;
    }

    let mut deg = vec![0usize; n];
    let mut total_dir_edges = 0usize;
    for (j, br) in branches.iter().enumerate() {
        if !active[j] {
            continue;
        }
        if br.allowed_sign >= 0 {
            deg[br.a as usize] += 1;
            total_dir_edges += 1;
        }
        if br.allowed_sign <= 0 {
            deg[br.b as usize] += 1;
            total_dir_edges += 1;
        }
    }
    let mut head = vec![0usize; n + 1];
    for i in 0..n {
        head[i + 1] = head[i] + deg[i];
    }
    let mut cursor = head[..n].to_vec();
    let mut adj: Vec<(usize, usize, f64)> = vec![(0, 0, 0.0); total_dir_edges];
    for (j, br) in branches.iter().enumerate() {
        if !active[j] {
            continue;
        }
        if br.allowed_sign >= 0 {
            let u = br.a as usize;
            adj[cursor[u]] = (br.b as usize, j, br.emf.max(0.0));
            cursor[u] += 1;
        }
        if br.allowed_sign <= 0 {
            let u = br.b as usize;
            adj[cursor[u]] = (br.a as usize, j, (-br.emf).max(0.0));
            cursor[u] += 1;
        }
    }

    let mut queue = VecDeque::with_capacity(n);
    let mut in_queue = vec![false; n];
    let mut push_count = vec![0usize; n];
    for (j, br) in branches.iter().enumerate() {
        if !active[j] {
            continue;
        }
        if br.allowed_sign >= 0 {
            let a = br.a as usize;
            let b = br.b as usize;
            let cand = pot[a] + br.emf.max(0.0);
            if clears_crest(br, cand, gravity) && cand > pot[b] + 1.0e-9 {
                pot[b] = cand;
                if !in_queue[b] {
                    in_queue[b] = true;
                    push_count[b] = 1;
                    queue.push_back(b);
                }
            }
        }
        if br.allowed_sign <= 0 {
            let a = br.a as usize;
            let b = br.b as usize;
            let cand = pot[b] + (-br.emf).max(0.0);
            if clears_crest(br, cand, gravity) && cand > pot[a] + 1.0e-9 {
                pot[a] = cand;
                if !in_queue[a] {
                    in_queue[a] = true;
                    push_count[a] = 1;
                    queue.push_back(a);
                }
            }
        }
    }

    while let Some(u) = queue.pop_front() {
        in_queue[u] = false;
        let pu = pot[u];
        for &(v, br_idx, boost) in &adj[head[u]..head[u + 1]] {
            let cand = pu + boost;
            if clears_crest(&branches[br_idx], cand, gravity) && cand > pot[v] + 1.0e-9 {
                pot[v] = cand;
                if !in_queue[v] && push_count[v] < n {
                    in_queue[v] = true;
                    push_count[v] += 1;
                    queue.push_back(v);
                }
            }
        }
    }
    pot
}

#[allow(clippy::too_many_arguments)]
fn run_active_set(
    nodes: &[NodeSpec],
    branches: &[BranchSpec],
    active: &mut [bool],
    scale: &[f64],
    saturation: &mut [i32],
    flows: &mut [f64],
    backflow_blocked: &mut [bool],
    dt: f64,
) -> Vec<f64> {
    let n = nodes.len();
    let m = branches.len();
    let mut heads = vec![0.0f64; n];
    if n == 0 {
        flows.fill(0.0);
        return heads;
    }

    for (i, nd) in nodes.iter().enumerate() {
        if nd.cap <= 0.0 {
            continue;
        }
        if nd.head >= nd.ceil - SATURATION_TOLERANCE {
            saturation[i] = 1;
        } else if nd.head <= nd.floor + SATURATION_TOLERANCE {
            saturation[i] = -1;
        }
    }

    let mut eff_scale = vec![0.0f64; m];
    let mut eff_sign = vec![0i32; m];
    let mut uf_parent = vec![0usize; n];
    let mut comp_cap = vec![0.0f64; n];
    let mut dense_a = if n <= DIRECT_SOLVE_LIMIT {
        vec![0.0f64; n * n]
    } else {
        Vec::new()
    };

    for _ in 0..=m {
        for (j, br) in branches.iter().enumerate() {
            if !active[j] {
                eff_scale[j] = 0.0;
                eff_sign[j] = 0;
                continue;
            }
            let s = effective_sign(
                br.allowed_sign,
                saturation[br.a as usize],
                saturation[br.b as usize],
            );
            if s == i32::MIN {
                eff_scale[j] = 0.0;
                eff_sign[j] = 0;
            } else {
                eff_scale[j] = scale[j];
                eff_sign[j] = s;
            }
        }

        prune_capacitance_free_components(nodes, branches, active, &mut uf_parent, &mut comp_cap);

        if n <= DIRECT_SOLVE_LIMIT {
            solve_heads_dense(nodes, branches, active, &eff_scale, dt, &mut dense_a, &mut heads);
        } else {
            solve_heads_pcg(nodes, branches, active, &eff_scale, dt, &mut heads);
        }

        let mut changed = false;
        for (j, br) in branches.iter().enumerate() {
            if !active[j] || eff_scale[j] == 0.0 {
                flows[j] = 0.0;
                continue;
            }
            let q = eff_scale[j]
                * br.conductance
                * (heads[br.a as usize] - heads[br.b as usize] + br.emf);
            flows[j] = q;
            if violates_direction(eff_sign[j], q) {
                active[j] = false;
                backflow_blocked[j] = true;
                flows[j] = 0.0;
                changed = true;
            }
        }
        if !changed {
            break;
        }
    }

    heads
}

pub fn solve_network(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    if input.len() < 24 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let n_i32 = read_i32_le(input, 0);
    let m_i32 = read_i32_le(input, 4);
    let dt = read_f64_le(input, 8);
    let gravity = read_f64_le(input, 16);
    if n_i32 < 0 || m_i32 < 0 || !dt.is_finite() || dt <= 0.0 || !gravity.is_finite() {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let n = n_i32 as usize;
    let m = m_i32 as usize;
    if n > MAX_SPARSE_N || m > MAX_BRANCHES {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let nodes_bytes = n.checked_mul(40).ok_or(ERR_INVALID_ARGUMENT)?;
    let branches_bytes = m.checked_mul(64).ok_or(ERR_INVALID_ARGUMENT)?;
    let in_needed = 24usize
        .checked_add(nodes_bytes)
        .and_then(|v| v.checked_add(branches_bytes))
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if input.len() < in_needed {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let out_needed = n
        .checked_mul(20)
        .and_then(|v| v.checked_add(m.checked_mul(11)?))
        .ok_or(ERR_OUTPUT_CAPACITY)?;
    if output.len() < out_needed {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    let mut nodes = Vec::with_capacity(n);
    let mut off = 24usize;
    for _ in 0..n {
        let cap = read_f64_le(input, off);
        let head = read_f64_le(input, off + 8);
        let floor = read_f64_le(input, off + 16);
        let ceil = read_f64_le(input, off + 24);
        let reach_head = read_f64_le(input, off + 32);
        if !cap.is_finite() || !head.is_finite() || !reach_head.is_finite() {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        nodes.push(NodeSpec {
            cap,
            head,
            floor,
            ceil,
            reach_head,
        });
        off += 40;
    }

    let mut branches = Vec::with_capacity(m);
    for _ in 0..m {
        let a = read_i32_le(input, off);
        let b = read_i32_le(input, off + 4);
        let allowed_sign = read_i32_le(input, off + 8);
        let crest_wet = read_i32_le(input, off + 12) != 0;
        let conductance = read_f64_le(input, off + 16);
        let emf = read_f64_le(input, off + 24);
        let crest_height = read_f64_le(input, off + 32);
        let crest_floor = read_f64_le(input, off + 40);
        let crest_pos = read_f64_le(input, off + 48);
        let prime_allowance = read_f64_le(input, off + 56);
        if !conductance.is_finite() || !emf.is_finite() {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        branches.push(BranchSpec {
            a,
            b,
            allowed_sign,
            crest_wet,
            conductance,
            emf,
            crest_height,
            crest_floor,
            crest_pos,
            prime_allowance,
        });
        off += 64;
    }

    let mut active: Vec<bool> = branches.iter().map(|br| br.is_structurally_valid(n)).collect();
    let mut scale = vec![1.0f64; m];
    let mut flows = vec![0.0f64; m];
    let mut backflow_blocked = vec![false; m];
    let mut saturation = vec![0i32; n];

    let mut heads = run_active_set(
        &nodes,
        &branches,
        &mut active,
        &scale,
        &mut saturation,
        &mut flows,
        &mut backflow_blocked,
        dt,
    );

    let mut crest_blocked = vec![false; m];
    let mut any_crest_changed = false;
    let has_crest = branches
        .iter()
        .enumerate()
        .any(|(j, br)| active[j] && !br.crest_height.is_nan());

    let ff_potentials = if has_crest {
        Some(friction_free_potentials(&nodes, &branches, &active, gravity))
    } else {
        None
    };
    let potentials: &[f64] = match &ff_potentials {
        Some(p) => p,
        None => &heads,
    };

    for (j, br) in branches.iter().enumerate() {
        if !active[j] {
            continue;
        }
        let cf = crest_factor(br, flows[j], potentials, gravity);
        if cf <= 0.0 {
            active[j] = false;
            crest_blocked[j] = true;
            any_crest_changed = true;
        } else if cf < 1.0 {
            scale[j] = cf;
            any_crest_changed = true;
        }
    }

    if any_crest_changed {
        for (j, br) in branches.iter().enumerate() {
            active[j] = br.is_structurally_valid(n) && !crest_blocked[j];
        }
        backflow_blocked.fill(false);
        saturation.fill(0);
        heads = run_active_set(
            &nodes,
            &branches,
            &mut active,
            &scale,
            &mut saturation,
            &mut flows,
            &mut backflow_blocked,
            dt,
        );
    }

    let mut net_inflow = vec![0.0f64; n];
    for (j, br) in branches.iter().enumerate() {
        let q = flows[j];
        if q != 0.0 {
            let vol = q * dt;
            net_inflow[br.a as usize] -= vol;
            net_inflow[br.b as usize] += vol;
        }
    }

    for &h in &heads {
        if !h.is_finite() {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
    }

    let mut w = 0usize;
    for &h in &heads {
        write_f64_le(output, w, h);
        w += 8;
    }
    for &q in &flows {
        write_f64_le(output, w, q);
        w += 8;
    }
    for &ni in &net_inflow {
        write_f64_le(output, w, ni);
        w += 8;
    }
    for &sat in &saturation {
        write_i32_le(output, w, sat);
        w += 4;
    }
    for &act in &active {
        output[w] = u8::from(act);
        w += 1;
    }
    for &cb in &crest_blocked {
        output[w] = u8::from(cb);
        w += 1;
    }
    for &bb in &backflow_blocked {
        output[w] = u8::from(bb);
        w += 1;
    }

    Ok(n as i32)
}

pub fn solve_sparse_cg(input: &[u8], out_x: &mut [u8]) -> Result<i32, i32> {
    if input.len() < 20 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let n = read_i32_le(input, 0) as usize;
    let nnz = read_i32_le(input, 4) as usize;
    let max_iters = read_i32_le(input, 8).clamp(1, 20_000) as usize;
    let tol = read_f64_le(input, 12);
    if n == 0 || n > MAX_SPARSE_N || nnz == 0 || !tol.is_finite() || tol <= 0.0 {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let row_ptr_off = 20usize;
    let col_idx_off = row_ptr_off + (n + 1) * 4;
    let val_off = col_idx_off + nnz * 4;
    let b_off = val_off + nnz * 8;
    let total_in = b_off + n * 8;
    if input.len() < total_in {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if out_x.len() < n * 8 {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    let mut row_ptr = Vec::with_capacity(n + 1);
    for i in 0..=n {
        let p = read_i32_le(input, row_ptr_off + i * 4);
        if p < 0 || (p as usize) > nnz {
            return Err(ERR_INVALID_ARGUMENT);
        }
        row_ptr.push(p as usize);
    }
    let mut col_idx = Vec::with_capacity(nnz);
    let mut vals = Vec::with_capacity(nnz);
    for i in 0..nnz {
        let c = read_i32_le(input, col_idx_off + i * 4);
        if c < 0 || (c as usize) >= n {
            return Err(ERR_INVALID_ARGUMENT);
        }
        col_idx.push(c as usize);
        vals.push(read_f64_le(input, val_off + i * 8));
    }
    let mut b = Vec::with_capacity(n);
    for i in 0..n {
        b.push(read_f64_le(input, b_off + i * 8));
    }

    let mut inv_diag = vec![1.0f64; n];
    for r in 0..n {
        for idx in row_ptr[r]..row_ptr[r + 1] {
            if col_idx[idx] == r && vals[idx].abs() > 1e-14 {
                inv_diag[r] = 1.0 / vals[idx];
                break;
            }
        }
    }

    let mut x = vec![0.0f64; n];
    let mut r = b;
    let mut z: Vec<f64> = (0..n).map(|i| r[i] * inv_diag[i]).collect();
    let mut p = z.clone();
    let mut ap = vec![0.0f64; n];

    let mut rz_old: f64 = r.iter().zip(z.iter()).map(|(ri, zi)| ri * zi).sum();
    let tol_sq = tol * tol;

    let mut iters = 0usize;
    while iters < max_iters {
        let r_norm_sq: f64 = r.iter().map(|v| v * v).sum();
        if r_norm_sq <= tol_sq {
            break;
        }
        for row in 0..n {
            let mut sum = 0.0f64;
            for idx in row_ptr[row]..row_ptr[row + 1] {
                sum += vals[idx] * p[col_idx[idx]];
            }
            ap[row] = sum;
        }
        let pap: f64 = p.iter().zip(ap.iter()).map(|(pi, api)| pi * api).sum();
        if !pap.is_finite() || pap < 0.0 {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        // guard near-zero pAp on singular subgraphs
        if pap <= 1e-30 {
            if r_norm_sq <= 1e-14 {
                break;
            }
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        let alpha = rz_old / pap;
        let mut rz_new = 0.0f64;
        for i in 0..n {
            x[i] += alpha * p[i];
            r[i] -= alpha * ap[i];
            z[i] = r[i] * inv_diag[i];
            rz_new += r[i] * z[i];
        }
        let beta = if rz_old.abs() > 1e-30 { rz_new / rz_old } else { 0.0 };
        for i in 0..n {
            p[i] = z[i] + beta * p[i];
        }
        rz_old = rz_new;
        iters += 1;
    }

    for (i, &val) in x.iter().enumerate() {
        if !val.is_finite() {
            return Err(ERR_CONVERGENCE_OR_SOLVER);
        }
        write_f64_le(out_x, i * 8, val);
    }
    Ok(iters as i32)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::write_i32_le;

    type TestNode = (f64, f64, f64, f64, f64);
    type TestBranch = (i32, i32, i32, bool, f64, f64, f64, f64, f64, f64);

    fn pack_network(
        dt: f64,
        gravity: f64,
        nodes: &[TestNode],
        branches: &[TestBranch],
    ) -> Vec<u8> {
        let mut buf = vec![0u8; 24 + nodes.len() * 40 + branches.len() * 64];
        write_i32_le(&mut buf, 0, nodes.len() as i32);
        write_i32_le(&mut buf, 4, branches.len() as i32);
        write_f64_le(&mut buf, 8, dt);
        write_f64_le(&mut buf, 16, gravity);
        let mut off = 24;
        for &(cap, head, floor, ceil, reach) in nodes {
            write_f64_le(&mut buf, off, cap);
            write_f64_le(&mut buf, off + 8, head);
            write_f64_le(&mut buf, off + 16, floor);
            write_f64_le(&mut buf, off + 24, ceil);
            write_f64_le(&mut buf, off + 32, reach);
            off += 40;
        }
        for &(a, b, sign, wet, cond, emf, ch, cf, cp, pa) in branches {
            write_i32_le(&mut buf, off, a);
            write_i32_le(&mut buf, off + 4, b);
            write_i32_le(&mut buf, off + 8, sign);
            write_i32_le(&mut buf, off + 12, i32::from(wet));
            write_f64_le(&mut buf, off + 16, cond);
            write_f64_le(&mut buf, off + 24, emf);
            write_f64_le(&mut buf, off + 32, ch);
            write_f64_le(&mut buf, off + 40, cf);
            write_f64_le(&mut buf, off + 48, cp);
            write_f64_le(&mut buf, off + 56, pa);
            off += 64;
        }
        buf
    }

    #[test]
    fn dense_gaussian_solves_3x3_and_singular_rows() {
        let a_vals = [4.0, 1.0, 0.0, 1.0, 3.0, 1.0, 0.0, 1.0, 2.0];
        let b_vals = [7.0, 2.0, 5.0];
        let mut a_buf = vec![0u8; 9 * 8];
        let mut b_buf = vec![0u8; 3 * 8];
        for (i, &v) in a_vals.iter().enumerate() {
            write_f64_le(&mut a_buf, i * 8, v);
        }
        for (i, &v) in b_vals.iter().enumerate() {
            write_f64_le(&mut b_buf, i * 8, v);
        }
        let mut out = vec![0u8; 3 * 8];
        assert_eq!(solve_dense_gaussian(3, &a_buf, &b_buf, &mut out).unwrap(), 3);
        assert!((read_f64_le(&out, 0) - 2.0).abs() < 1e-12);
        assert!((read_f64_le(&out, 8) - (-1.0)).abs() < 1e-12);
        assert!((read_f64_le(&out, 16) - 3.0).abs() < 1e-12);

        let sing_a = [2.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 5.0];
        let sing_b = [6.0, 99.0, 15.0];
        for (i, &v) in sing_a.iter().enumerate() {
            write_f64_le(&mut a_buf, i * 8, v);
        }
        for (i, &v) in sing_b.iter().enumerate() {
            write_f64_le(&mut b_buf, i * 8, v);
        }
        assert_eq!(solve_dense_gaussian(3, &a_buf, &b_buf, &mut out).unwrap(), 3);
        assert!((read_f64_le(&out, 0) - 3.0).abs() < 1e-12);
        assert_eq!(read_f64_le(&out, 8), 0.0);
        assert!((read_f64_le(&out, 16) - 3.0).abs() < 1e-12);

        let row_ptr = [0i32, 2, 5, 7];
        let col_idx = [0i32, 1, 0, 1, 2, 1, 2];
        let vals = [4.0, 1.0, 1.0, 3.0, 1.0, 1.0, 2.0];
        let mut cg_in = vec![0u8; 20 + 4 * 4 + 7 * 4 + 7 * 8 + 3 * 8];
        write_i32_le(&mut cg_in, 0, 3);
        write_i32_le(&mut cg_in, 4, 7);
        write_i32_le(&mut cg_in, 8, 100);
        write_f64_le(&mut cg_in, 12, 1e-12);
        let mut off = 20;
        for &rp in &row_ptr {
            write_i32_le(&mut cg_in, off, rp);
            off += 4;
        }
        for &ci in &col_idx {
            write_i32_le(&mut cg_in, off, ci);
            off += 4;
        }
        for &v in &vals {
            write_f64_le(&mut cg_in, off, v);
            off += 8;
        }
        for &bv in &b_vals {
            write_f64_le(&mut cg_in, off, bv);
            off += 8;
        }
        let mut out_cg = vec![0u8; 3 * 8];
        solve_sparse_cg(&cg_in, &mut out_cg).unwrap();
        assert!((read_f64_le(&out_cg, 0) - 2.0).abs() < 1e-9);
        assert!((read_f64_le(&out_cg, 8) - (-1.0)).abs() < 1e-9);
        assert!((read_f64_le(&out_cg, 16) - 3.0).abs() < 1e-9);
    }

    #[test]
    fn solve_network_equalizes_and_blocks_backflow_and_crest() {
        let nodes = [
            (1.0, 10.0, f64::NEG_INFINITY, f64::INFINITY, 10.0),
            (1.0, 2.0, f64::NEG_INFINITY, f64::INFINITY, 2.0),
        ];
        let branches = [(0, 1, 0, true, 1.0, 0.0, f64::NAN, 0.0, 0.0, 0.0)];
        let inp = pack_network(1.0, 9.8, &nodes, &branches);
        let mut out = vec![0u8; 2 * 20 + 11];
        assert_eq!(solve_network(&inp, &mut out).unwrap(), 2);
        let h0 = read_f64_le(&out, 0);
        let h1 = read_f64_le(&out, 8);
        let q0 = read_f64_le(&out, 16);
        let ni0 = read_f64_le(&out, 24);
        let ni1 = read_f64_le(&out, 32);
        assert!((h0 - 22.0 / 3.0).abs() < 1e-12);
        assert!((h1 - 14.0 / 3.0).abs() < 1e-12);
        assert!((q0 - 8.0 / 3.0).abs() < 1e-12);
        assert!((ni0 + ni1).abs() < 1e-12);
        assert_eq!(out[48], 1);
        assert_eq!(out[49], 0);
        assert_eq!(out[50], 0);

        let branches_chk = [(0, 1, -1, true, 1.0, 0.0, f64::NAN, 0.0, 0.0, 0.0)];
        let inp_chk = pack_network(1.0, 9.8, &nodes, &branches_chk);
        assert_eq!(solve_network(&inp_chk, &mut out).unwrap(), 2);
        assert_eq!(read_f64_le(&out, 16), 0.0);
        assert_eq!(out[48], 0);
        assert_eq!(out[50], 1);

        let branches_crest = [(0, 1, 0, false, 1.0, 0.0, 30.0, 25.0, 0.5, 1.0)];
        let inp_crest = pack_network(1.0, 9.8, &nodes, &branches_crest);
        assert_eq!(solve_network(&inp_crest, &mut out).unwrap(), 2);
        assert_eq!(read_f64_le(&out, 16), 0.0);
        assert_eq!(out[48], 0);
        assert_eq!(out[49], 1);
    }

    #[test]
    fn solve_network_large_pcg_and_cap_free_pruning() {
        let n = 140usize;
        let mut nodes = Vec::with_capacity(n);
        for i in 0..n {
            let cap = if i >= 136 { 0.0 } else { 2.0 };
            let head = if i == 0 { 20.0 } else { 5.0 };
            nodes.push((cap, head, 0.0, 100.0, head));
        }
        let mut branches = Vec::new();
        for i in 0..135i32 {
            branches.push((i, i + 1, 0, true, 1.5, 0.0, f64::NAN, 0.0, 0.0, 0.0));
        }
        branches.push((136, 137, 0, true, 1.0, 5.0, f64::NAN, 0.0, 0.0, 0.0));
        let m = branches.len();
        let inp = pack_network(0.5, 9.8, &nodes, &branches);
        let mut out = vec![0u8; n * 20 + m * 11];
        assert_eq!(solve_network(&inp, &mut out).unwrap(), n as i32);
        let h0 = read_f64_le(&out, 0);
        let h1 = read_f64_le(&out, 8);
        assert!(h0 > h1 && h1 > 5.0);
        let last_flow = read_f64_le(&out, n * 8 + (m - 1) * 8);
        assert_eq!(last_flow, 0.0);
        let active_off = n * 20 + m * 8;
        assert_eq!(out[active_off + m - 1], 0);
    }

    #[test]
    fn solve_network_positive_emf_cycle_terminates() {
        let nodes = [
            (1.0, 10.0, 0.0, 100.0, 10.0),
            (0.0, 10.0, 0.0, 100.0, 10.0),
            (1.0, 5.0, 0.0, 100.0, 5.0),
        ];
        let branches = [
            (0, 1, 1, true, 1.0, 4.0, 12.0, 12.0, 0.5, 0.0),
            (1, 0, 1, true, 1.0, 4.0, 12.0, 12.0, 0.5, 0.0),
            (1, 2, 0, true, 1.0, 0.0, 12.0, 12.0, 0.5, 0.0),
        ];
        let inp = pack_network(0.5, 9.8, &nodes, &branches);
        let mut out = vec![0u8; 3 * 20 + 3 * 11];
        assert_eq!(solve_network(&inp, &mut out).unwrap(), 3);
    }

    #[test]
    fn solve_network_crest_taper_pass2_and_saturation() {
        let nodes = [
            (1.0, 0.0, 0.0, 10.0, 0.0),
            (1.0, 10.0, 0.0, 10.0, 10.0),
            (1.0, 2.0, 0.0, 10.0, 2.0),
        ];
        let branches = [
            (0, 1, 0, true, 1.0, 0.0, f64::NAN, 0.0, 0.0, 0.0),
            (1, 2, 0, true, 1.0, 0.0, 19.0, 19.0, 0.5, 0.0),
        ];
        let inp = pack_network(1.0, 10.0, &nodes, &branches);
        let mut out = vec![0u8; 3 * 20 + 2 * 11];
        assert_eq!(solve_network(&inp, &mut out).unwrap(), 3);
        let sat_off = 3 * 16 + 2 * 8;
        assert_eq!(read_i32_le(&out, sat_off), -1);
        assert_eq!(read_i32_le(&out, sat_off + 4), 1);
        assert_eq!(read_i32_le(&out, sat_off + 8), 0);
        let q1 = read_f64_le(&out, 3 * 8 + 8);
        assert!(q1 > 0.5 && q1 < 2.5, "expected tapered flow, got {q1}");
    }
}
