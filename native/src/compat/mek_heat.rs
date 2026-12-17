use crate::ffi::{
    read_f64_le, read_i32_le, write_f64_le, ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY,
};

pub fn solve_mek_heat_network(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    if input.len() < 8 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let node_count = read_i32_le(input, 0);
    let edge_count = read_i32_le(input, 4);
    if !(1..=16_384).contains(&node_count) || !(0..=65_536).contains(&edge_count) {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let n = node_count as usize;
    let e = edge_count as usize;

    let edges_off = 8usize + n * 40;
    let needed_in = edges_off + e * 8;
    let needed_out = 16usize + n * 8;
    if input.len() < needed_in {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if output.len() < needed_out {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    let mut temps = Vec::with_capacity(n);
    let mut inv_cap = Vec::with_capacity(n);
    let mut inv_cond = Vec::with_capacity(n);
    let mut inv_ins = Vec::with_capacity(n);
    let mut ambient = Vec::with_capacity(n);

    let mut any_non_ambient = false;
    for i in 0..n {
        let off = 8 + i * 40;
        let t = read_f64_le(input, off);
        let ic = read_f64_le(input, off + 8).max(0.0);
        let ik = read_f64_le(input, off + 16).max(1e-6);
        let ii = read_f64_le(input, off + 24).max(0.0);
        let amb = read_f64_le(input, off + 32);
        if !t.is_finite() || !amb.is_finite() {
            return Err(ERR_INVALID_ARGUMENT);
        }
        if (t - amb).abs() > 1e-6 {
            any_non_ambient = true;
        }
        temps.push(t);
        inv_cap.push(ic);
        inv_cond.push(ik);
        inv_ins.push(ii);
        ambient.push(amb);
    }

    if !any_non_ambient {
        write_f64_le(output, 0, 0.0);
        write_f64_le(output, 8, 0.0);
        for (i, &t) in temps.iter().enumerate() {
            write_f64_le(output, 16 + i * 8, t);
        }
        return Ok(0);
    }

    let mut heat_delta = vec![0.0f64; n];
    let mut total_adj = 0.0f64;
    let mut total_env = 0.0f64;

    for k in 0..e {
        let off = edges_off + k * 8;
        let u = read_i32_le(input, off);
        let v = read_i32_le(input, off + 4);
        if u < 0 || v < 0 || (u as usize) >= n || (v as usize) >= n || u == v {
            continue;
        }
        let ui = u as usize;
        let vi = v as usize;
        let dt = temps[ui] - temps[vi];
        if dt.abs() <= 1e-9 {
            continue;
        }
        let inv_r = inv_cond[ui] + inv_cond[vi];
        let q = dt / inv_r;
        let cap_u = if inv_cap[ui] > 0.0 { 1.0 / inv_cap[ui] } else { 0.0 };
        let cap_v = if inv_cap[vi] > 0.0 { 1.0 / inv_cap[vi] } else { 0.0 };
        let max_q = 0.25 * dt.abs() * cap_u.min(cap_v).max(1e-9);
        let q_clamped = q.clamp(-max_q, max_q);
        heat_delta[ui] -= q_clamped;
        heat_delta[vi] += q_clamped;
        total_adj += q_clamped.abs();
    }

    for i in 0..n {
        let dt_env = temps[i] - ambient[i];
        if dt_env.abs() > 1e-9 {
            let denom = inv_cond[i] + inv_ins[i];
            if denom > 1e-9 {
                let cap = if inv_cap[i] > 0.0 { 1.0 / inv_cap[i] } else { 0.0 };
                let q_env = (dt_env / denom).clamp(-0.5 * dt_env.abs() * cap, 0.5 * dt_env.abs() * cap);
                heat_delta[i] -= q_env;
                total_env += q_env.abs();
            }
        }
    }

    let mut active = 0i32;
    write_f64_le(output, 0, total_adj);
    write_f64_le(output, 8, total_env);
    for i in 0..n {
        let next_t = (temps[i] + heat_delta[i] * inv_cap[i]).max(0.0);
        if (next_t - ambient[i]).abs() > 1e-6 {
            active += 1;
        }
        write_f64_le(output, 16 + i * 8, next_t);
    }

    Ok(active)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::write_i32_le;

    #[test]
    fn mek_heat_conserves_insulated_energy_and_skips_ambient() {
        let n = 4usize;
        let e = 3usize;
        let mut inp = vec![0u8; 8 + n * 40 + e * 8];
        write_i32_le(&mut inp, 0, n as i32);
        write_i32_le(&mut inp, 4, e as i32);
        let temps = [600.0, 300.0, 300.0, 300.0];
        for (i, &temp) in temps.iter().enumerate() {
            let off = 8 + i * 40;
            write_f64_le(&mut inp, off, temp);
            write_f64_le(&mut inp, off + 8, 1.0);
            write_f64_le(&mut inp, off + 16, 2.0);
            write_f64_le(&mut inp, off + 24, 1e12);
            write_f64_le(&mut inp, off + 32, 300.0);
        }
        let edges_off = 8 + n * 40;
        for k in 0..e {
            write_i32_le(&mut inp, edges_off + k * 8, k as i32);
            write_i32_le(&mut inp, edges_off + k * 8 + 4, (k + 1) as i32);
        }
        let mut out = vec![0u8; 16 + n * 8];
        let active = solve_mek_heat_network(&inp, &mut out).unwrap();
        assert!(active >= 2);
        let sum_after: f64 = (0..n).map(|i| read_f64_le(&out, 16 + i * 8)).sum();
        assert!((sum_after - 1500.0).abs() < 1e-6, "Insulated total heat must be conserved: {sum_after}");
        assert!(read_f64_le(&out, 16 + 8) > 300.0, "Neighbor node 1 must heat up");
    }
}
