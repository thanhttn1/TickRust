use crate::ffi::{read_f64_le, write_i32_le, ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY};

pub fn diff_tracker_visibility(
    entity_count: usize,
    player_count: usize,
    entity_buf: &[u8],
    player_buf: &[u8],
    bitset_buf: &mut [u8],
    out_deltas: &mut [u8],
) -> Result<i32, i32> {
    if entity_count == 0 || player_count == 0 {
        return Ok(0);
    }
    let needed_e = entity_count.checked_mul(24).ok_or(ERR_INVALID_ARGUMENT)?;
    let needed_p = player_count.checked_mul(24).ok_or(ERR_INVALID_ARGUMENT)?;
    let total_bits = entity_count
        .checked_mul(player_count)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    let needed_bits = total_bits.div_ceil(8);
    if entity_buf.len() < needed_e || player_buf.len() < needed_p || bitset_buf.len() < needed_bits {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let max_deltas = out_deltas.len() / 12;
    let mut px = Vec::with_capacity(player_count);
    let mut pz = Vec::with_capacity(player_count);
    let mut pv = Vec::with_capacity(player_count);
    for p in 0..player_count {
        let off = p * 24;
        px.push(read_f64_le(player_buf, off));
        pz.push(read_f64_le(player_buf, off + 8));
        pv.push(read_f64_le(player_buf, off + 16));
    }

    let mut written = 0usize;
    for e in 0..entity_count {
        let eoff = e * 24;
        let ex = read_f64_le(entity_buf, eoff);
        let ez = read_f64_le(entity_buf, eoff + 8);
        let erange_sq = read_f64_le(entity_buf, eoff + 16);
        let bit_base = e * player_count;

        for p in 0..player_count {
            let dx = px[p] - ex;
            let dz = pz[p] - ez;
            let max_sq = erange_sq.min(pv[p]);
            let now_vis = (dx * dx + dz * dz) <= max_sq;

            let bit_idx = bit_base + p;
            let byte_idx = bit_idx >> 3;
            let mask = 1u8 << (bit_idx & 7);
            let prev_vis = (bitset_buf[byte_idx] & mask) != 0;

            if now_vis != prev_vis {
                if written >= max_deltas {
                    return Err(ERR_OUTPUT_CAPACITY);
                }
                if now_vis {
                    bitset_buf[byte_idx] |= mask;
                } else {
                    bitset_buf[byte_idx] &= !mask;
                }
                let doff = written * 12;
                write_i32_le(out_deltas, doff, e as i32);
                write_i32_le(out_deltas, doff + 4, p as i32);
                write_i32_le(out_deltas, doff + 8, if now_vis { 1 } else { 0 });
                written += 1;
            }
        }
    }

    Ok(written as i32)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ffi::write_f64_le;

    #[test]
    fn tracker_diff_emits_only_changes() {
        let mut ebuf = vec![0u8; 48];
        write_f64_le(&mut ebuf, 0, 0.0);
        write_f64_le(&mut ebuf, 8, 0.0);
        write_f64_le(&mut ebuf, 16, 4096.0);
        write_f64_le(&mut ebuf, 24, 500.0);
        write_f64_le(&mut ebuf, 32, 0.0);
        write_f64_le(&mut ebuf, 40, 4096.0);

        let mut pbuf = vec![0u8; 24];
        write_f64_le(&mut pbuf, 0, 10.0);
        write_f64_le(&mut pbuf, 8, 0.0);
        write_f64_le(&mut pbuf, 16, 16384.0);

        let mut bitset = vec![0u8; 1];
        let mut out = vec![0u8; 120];
        let d1 = diff_tracker_visibility(2, 1, &ebuf, &pbuf, &mut bitset, &mut out).unwrap();
        assert_eq!(d1, 1);
        let d2 = diff_tracker_visibility(2, 1, &ebuf, &pbuf, &mut bitset, &mut out).unwrap();
        assert_eq!(d2, 0);
    }
}
