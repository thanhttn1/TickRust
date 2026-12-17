use crate::ffi::{read_f64_le, ERR_INVALID_ARGUMENT};

pub fn eval_potential_energy(
    charge_count: usize,
    qx: f64,
    qy: f64,
    qz: f64,
    query_charge: f64,
    charges_buf: &[u8],
) -> Result<f64, i32> {
    if query_charge == 0.0 || charge_count == 0 {
        return Ok(0.0);
    }
    let needed = charge_count.checked_mul(32).ok_or(ERR_INVALID_ARGUMENT)?;
    if charges_buf.len() < needed {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let mut acc = 0.0f64;
    for i in 0..charge_count {
        let off = i * 32;
        let cx = read_f64_le(charges_buf, off);
        let cy = read_f64_le(charges_buf, off + 8);
        let cz = read_f64_le(charges_buf, off + 16);
        let c = read_f64_le(charges_buf, off + 24);
        let dx = cx - qx;
        let dy = cy - qy;
        let dz = cz - qz;
        let dist_sq = dx * dx + dy * dy + dz * dz;
        if dist_sq == 0.0 {
            acc += c;
        } else {
            acc += c / dist_sq.sqrt();
        }
    }
    Ok(acc * query_charge)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::write_f64_le;

    #[test]
    fn potential_matches_vanilla_formula() {
        let mut buf = vec![0u8; 64];
        write_f64_le(&mut buf, 0, 3.0);
        write_f64_le(&mut buf, 8, 4.0);
        write_f64_le(&mut buf, 16, 0.0);
        write_f64_le(&mut buf, 24, 10.0);
        write_f64_le(&mut buf, 32, 0.0);
        write_f64_le(&mut buf, 40, 0.0);
        write_f64_le(&mut buf, 48, 0.0);
        write_f64_le(&mut buf, 56, 2.0);
        let val = eval_potential_energy(2, 0.0, 0.0, 0.0, 3.0, &buf).unwrap();
        assert!((val - 12.0).abs() < 1e-12);
    }
}
