use crate::ffi::{
    read_f32_le, read_i32_le, write_f32_le, ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY,
};
use rustc_hash::FxHashMap;

pub fn step_smog_2d(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    if input.len() < 20 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let count = read_i32_le(input, 0);
    if count < 0 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let n = count as usize;
    if n == 0 {
        return Ok(0);
    }
    let spread = read_f32_le(input, 4).clamp(0.0, 0.25);
    let wind_x = read_f32_le(input, 8).clamp(-0.25, 0.25);
    let wind_z = read_f32_le(input, 12).clamp(-0.25, 0.25);
    let rain_decay = read_f32_le(input, 16).clamp(0.0, 1.0);

    let needed_in = 20usize
        .checked_add(n.checked_mul(20).ok_or(ERR_INVALID_ARGUMENT)?)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let needed_out = n.checked_mul(4).ok_or(ERR_OUTPUT_CAPACITY)?;
    if input.len() < needed_in {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if output.len() < needed_out {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    let mut coords = Vec::with_capacity(n);
    let mut smog = Vec::with_capacity(n);
    let mut absorb = Vec::with_capacity(n);
    let mut index_map: FxHashMap<i64, usize> = FxHashMap::with_capacity_and_hasher(n * 2, Default::default());

    for i in 0..n {
        let off = 20 + i * 20;
        let cx = read_i32_le(input, off);
        let cz = read_i32_le(input, off + 4);
        let s = read_f32_le(input, off + 8).max(0.0);
        let a = read_f32_le(input, off + 12).max(0.0);
        coords.push((cx, cz));
        smog.push(s);
        absorb.push(a);
        let key = ((cx as i64) << 32) | (cz as u32 as i64);
        index_map.insert(key, i);
    }

    let mut delta = vec![0.0f32; n];
    const DIRS: [(i32, i32); 4] = [(1, 0), (-1, 0), (0, 1), (0, -1)];

    for i in 0..n {
        let s = smog[i];
        if s <= 1e-6 {
            continue;
        }
        let (cx, cz) = coords[i];
        for &(dx, dz) in &DIRS {
            let nk = (((cx + dx) as i64) << 32) | ((cz + dz) as u32 as i64);
            if let Some(&j) = index_map.get(&nk) {
                let diff = (s - smog[j]) * spread * 0.5;
                if diff > 0.0 {
                    delta[i] -= diff;
                    delta[j] += diff;
                }
            }
        }
        if wind_x.abs() > 1e-6 {
            let step = if wind_x > 0.0 { 1 } else { -1 };
            let nk = (((cx + step) as i64) << 32) | (cz as u32 as i64);
            if let Some(&j) = index_map.get(&nk) {
                let adv = s * wind_x.abs();
                delta[i] -= adv;
                delta[j] += adv;
            }
        }
        if wind_z.abs() > 1e-6 {
            let step = if wind_z > 0.0 { 1 } else { -1 };
            let nk = ((cx as i64) << 32) | ((cz + step) as u32 as i64);
            if let Some(&j) = index_map.get(&nk) {
                let adv = s * wind_z.abs();
                delta[i] -= adv;
                delta[j] += adv;
            }
        }
    }

    let mut active = 0i32;
    for i in 0..n {
        let next = ((smog[i] + delta[i]) * (1.0 - rain_decay) - absorb[i]).max(0.0);
        let clean = if next < 1e-5 { 0.0 } else { next };
        if clean > 0.0 {
            active += 1;
        }
        write_f32_le(output, i * 4, clean);
    }
    Ok(active)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::write_i32_le;

    #[test]
    fn smog_spread_conserves_mass_without_decay() {
        let mut inp = vec![0u8; 20 + 2 * 20];
        write_i32_le(&mut inp, 0, 2);
        write_f32_le(&mut inp, 4, 0.2);
        write_f32_le(&mut inp, 8, 0.0);
        write_f32_le(&mut inp, 12, 0.0);
        write_f32_le(&mut inp, 16, 0.0);
        write_i32_le(&mut inp, 20, 0);
        write_i32_le(&mut inp, 24, 0);
        write_f32_le(&mut inp, 28, 100.0);
        write_i32_le(&mut inp, 40, 1);
        write_i32_le(&mut inp, 44, 0);
        write_f32_le(&mut inp, 48, 0.0);
        let mut out = vec![0u8; 8];
        let active = step_smog_2d(&inp, &mut out).unwrap();
        assert_eq!(active, 2);
        let s0 = read_f32_le(&out, 0);
        let s1 = read_f32_le(&out, 4);
        assert!(s1 > 0.0);
        assert!((s0 + s1 - 100.0).abs() < 1e-4);
    }
}
