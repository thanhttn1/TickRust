use crate::ffi::{
    read_f64_le, read_i32_le, write_f64_le, ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY,
};

pub fn solve_rbmk_heat_2d(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    if input.len() < 16 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let sx = read_i32_le(input, 0);
    let sz = read_i32_le(input, 4);
    let diff = read_f64_le(input, 8);
    if sx <= 0 || sz <= 0 || sx > 64 || sz > 64 || !diff.is_finite() || diff < 0.0 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let (ux, uz) = (sx as usize, sz as usize);
    let n = ux * uz;
    if input.len() < 16 + n * 8 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if output.len() < n * 8 {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    let mut heat = Vec::with_capacity(n);
    for i in 0..n {
        heat.push(read_f64_le(input, 16 + i * 8));
    }

    let mut changed = 0i32;
    let mut delta = vec![0.0f64; n];
    // symmetric pairwise flux preserves total heat
    let k = diff.min(1.0) * 0.25;
    for z in 0..uz {
        for x in 0..ux {
            let idx = z * ux + x;
            let h = heat[idx];
            if !h.is_finite() || h < 0.0 {
                continue;
            }
            if x + 1 < ux {
                let right = idx + 1;
                let hr = heat[right];
                if hr.is_finite() && hr >= 0.0 {
                    let flux = (hr - h) * k;
                    delta[idx] += flux;
                    delta[right] -= flux;
                }
            }
            if z + 1 < uz {
                let down = idx + ux;
                let hd = heat[down];
                if hd.is_finite() && hd >= 0.0 {
                    let flux = (hd - h) * k;
                    delta[idx] += flux;
                    delta[down] -= flux;
                }
            }
        }
    }

    for i in 0..n {
        let h = heat[i];
        let next = if h.is_finite() && h >= 0.0 {
            if delta[i].abs() > 1e-9 {
                changed += 1;
            }
            h + delta[i]
        } else {
            h
        };
        write_f64_le(output, i * 8, next);
    }
    Ok(changed)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::write_i32_le;

    #[test]
    fn rbmk_heat_conserves_total_energy_and_skips_ambient() {
        let mut inp = vec![0u8; 16 + 9 * 8];
        write_i32_le(&mut inp, 0, 3);
        write_i32_le(&mut inp, 4, 3);
        write_f64_le(&mut inp, 8, 0.5);
        for i in 0..9 {
            write_f64_le(&mut inp, 16 + i * 8, 20.0);
        }
        let mut out = vec![0u8; 9 * 8];
        assert_eq!(solve_rbmk_heat_2d(&inp, &mut out).unwrap(), 0);

        write_f64_le(&mut inp, 16 + 4 * 8, 500.0);
        let changed = solve_rbmk_heat_2d(&inp, &mut out).unwrap();
        assert_eq!(changed, 5);
        let mut sum = 0.0;
        for i in 0..9 {
            sum += read_f64_le(&out, i * 8);
        }
        assert!((sum - (8.0 * 20.0 + 500.0)).abs() < 1e-6);
    }
}
