use crate::ffi::{read_i64_le, write_i64_le, ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY};

#[inline]
pub fn weighted_share_u128(amount: i64, share: i64, total: i64, cap: i64) -> i64 {
    if amount <= 0 || share <= 0 || total <= 0 || cap <= 0 {
        return 0;
    }
    let prod = (amount as u128) * (share as u128);
    let q = prod / (total as u128);
    let capped = q.min(cap as u128).min(i64::MAX as u128);
    capped as i64
}

pub fn solve_debit_batch(
    count: usize,
    total_to_distribute: i64,
    total_weight: i64,
    start_cursor: usize,
    shares_buf: &[u8],
    out_debits: &mut [u8],
) -> Result<i32, i32> {
    if count == 0 || total_to_distribute <= 0 || total_weight <= 0 {
        return Ok(0);
    }
    let needed_in = count.checked_mul(16).ok_or(ERR_INVALID_ARGUMENT)?;
    let needed_out = count.checked_mul(8).ok_or(ERR_OUTPUT_CAPACITY)?;
    if shares_buf.len() < needed_in {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if out_debits.len() < needed_out {
        return Err(ERR_OUTPUT_CAPACITY);
    }

    let cursor = start_cursor % count;
    let mut debits = vec![0i64; count];
    let mut caps = Vec::with_capacity(count);
    let mut distributed = 0i64;

    for (i, slot) in debits.iter_mut().enumerate().take(count) {
        let off = i * 16;
        let weight = read_i64_le(shares_buf, off).max(0);
        let cap = read_i64_le(shares_buf, off + 8).max(0);
        caps.push(cap);
        let d = weighted_share_u128(total_to_distribute, weight, total_weight, cap);
        *slot = d;
        distributed = distributed.saturating_add(d);
    }

    let mut rem = (total_to_distribute - distributed).max(0);
    let mut next_cursor = cursor;
    if rem > 0 {
        for step in 0..count {
            let idx = (cursor + step) % count;
            let room = caps[idx] - debits[idx];
            if room > 0 {
                let take = rem.min(room);
                debits[idx] += take;
                rem -= take;
                next_cursor = (idx + 1) % count;
                if rem == 0 {
                    break;
                }
            }
        }
    }

    for (i, &d) in debits.iter().enumerate() {
        write_i64_le(out_debits, i * 8, d);
    }
    Ok(next_cursor as i32)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn weighted_share_handles_i64_overflow_without_precision_loss() {
        let a = 1_000_000_000_000_000i64;
        let s = 3_000_000_000_000_000i64;
        let t = 4_000_000_000_000_000i64;
        let got = weighted_share_u128(a, s, t, i64::MAX);
        assert_eq!(got, 750_000_000_000_000i64);
    }
}
