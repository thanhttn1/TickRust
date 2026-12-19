use std::sync::atomic::{AtomicU64, Ordering};

pub const PRESSURE_CALM: u8 = 0;
pub const PRESSURE_ELEVATED: u8 = 1;
pub const PRESSURE_THROTTLING: u8 = 2;
pub const PRESSURE_EMERGENCY: u8 = 3;

const WINDOW: usize = 64;
const EWMA_ALPHA: f64 = 0.15;
const UNINIT_EWMA: u64 = u64::MAX;
const MAX_U20: u32 = 0xF_FFFF;

pub struct GovernorState {
    ring_ns: [AtomicU64; WINDOW],
    sample_count: AtomicU64,
    ewma_ms_bits: AtomicU64,
}

impl GovernorState {
    pub const fn new() -> Self {
        Self {
            ring_ns: [const { AtomicU64::new(0) }; WINDOW],
            sample_count: AtomicU64::new(0),
            ewma_ms_bits: AtomicU64::new(UNINIT_EWMA),
        }
    }

    pub fn reset(&self) -> i32 {
        for slot in &self.ring_ns {
            slot.store(0, Ordering::Relaxed);
        }
        self.sample_count.store(0, Ordering::Release);
        self.ewma_ms_bits.store(UNINIT_EWMA, Ordering::Release);
        0
    }

    pub fn record_tick(
        &self,
        tick_duration_ns: i64,
        target_mspt: f64,
        tier2_start_ms: f64,
        tier3_start_ms: f64,
        hard_cap_ms: f64,
        max_stride: i32,
    ) -> i64 {
        let dur_ns = tick_duration_ns.max(0) as u64;
        let dur_ms = (dur_ns as f64) / 1_000_000.0;

        let seq = self.sample_count.fetch_add(1, Ordering::AcqRel);
        self.ring_ns[(seq as usize) & (WINDOW - 1)].store(dur_ns, Ordering::Release);

        let ewma_ms = self.update_ewma(dur_ms);

        let populated = ((seq.saturating_add(1)) as usize).min(WINDOW);
        let mut scratch = [0u64; WINDOW];
        for (dst, src) in scratch.iter_mut().take(populated).zip(self.ring_ns.iter()) {
            *dst = src.load(Ordering::Acquire);
        }
        let slice = &mut scratch[..populated];
        slice.sort_unstable();
        let p95_idx = ((populated * 95).div_ceil(100))
            .saturating_sub(1)
            .min(populated - 1);
        let p95_ns = slice[p95_idx];
        let p95_ms = (p95_ns as f64) / 1_000_000.0;

        let target = if target_mspt.is_finite() && target_mspt > 1.0 {
            target_mspt
        } else {
            44.0
        };
        let t2 = if tier2_start_ms.is_finite() && tier2_start_ms > 0.0 {
            tier2_start_ms
        } else {
            target * 0.85
        };
        let t3 = if tier3_start_ms.is_finite() && tier3_start_ms >= t2 {
            tier3_start_ms
        } else {
            target.max(t2 + 1.0)
        };
        let cap = if hard_cap_ms.is_finite() && hard_cap_ms >= t3 {
            hard_cap_ms
        } else {
            (t3 + 2.0).max(48.0)
        };
        let max_s = max_stride.clamp(1, 16) as u8;

        let load_ms = ewma_ms.max(p95_ms * 0.90);
        let (pressure, t2_stride, t3_stride) = if load_ms >= cap {
            (PRESSURE_EMERGENCY, max_s, max_s)
        } else if load_ms >= t3 {
            let s2 = ramp_stride(load_ms, t2, cap, max_s);
            let s3 = ramp_stride(load_ms, t3, cap, max_s);
            (PRESSURE_THROTTLING, s2, s3)
        } else if load_ms >= t2 {
            let s2 = ramp_stride(load_ms, t2, cap, max_s);
            (PRESSURE_ELEVATED, s2, 1)
        } else {
            (PRESSURE_CALM, 1, 1)
        };

        let ewma_us = ((ewma_ms * 1000.0).round().clamp(0.0, MAX_U20 as f64)) as u32;
        let p95_us = (p95_ns / 1000).min(MAX_U20 as u64) as u32;
        pack_result(pressure, t2_stride, t3_stride, ewma_us, p95_us)
    }

    fn update_ewma(&self, sample_ms: f64) -> f64 {
        let mut prev_bits = self.ewma_ms_bits.load(Ordering::Acquire);
        loop {
            let next_ms = if prev_bits == UNINIT_EWMA {
                sample_ms
            } else {
                let prev = f64::from_bits(prev_bits);
                prev * (1.0 - EWMA_ALPHA) + sample_ms * EWMA_ALPHA
            };
            let next_bits = next_ms.to_bits();
            match self.ewma_ms_bits.compare_exchange_weak(
                prev_bits,
                next_bits,
                Ordering::AcqRel,
                Ordering::Acquire,
            ) {
                Ok(_) => return next_ms,
                Err(actual) => prev_bits = actual,
            }
        }
    }
}

impl Default for GovernorState {
    fn default() -> Self {
        Self::new()
    }
}

#[inline]
fn ramp_stride(load_ms: f64, start_ms: f64, cap_ms: f64, max_s: u8) -> u8 {
    if max_s <= 1 {
        return 1;
    }
    if max_s == 2 {
        return 2;
    }
    let span = (cap_ms - start_ms).max(0.5);
    let frac = ((load_ms - start_ms) / span).clamp(0.0, 1.0);
    let step = (frac * ((max_s - 2) as f64)).floor() as u8;
    (2 + step).clamp(2, max_s)
}

// [0..7]=pressure, [8..15]=t2Stride, [16..23]=t3Stride, [24..43]=ewmaUs(u20), [44..63]=p95Us(u20)
#[inline]
pub const fn pack_result(
    pressure: u8,
    tier2_stride: u8,
    tier3_stride: u8,
    ewma_us: u32,
    p95_us: u32,
) -> i64 {
    let e = if ewma_us > MAX_U20 { MAX_U20 } else { ewma_us } as u64;
    let p = if p95_us > MAX_U20 { MAX_U20 } else { p95_us } as u64;
    ((pressure as u64)
        | ((tier2_stride as u64) << 8)
        | ((tier3_stride as u64) << 16)
        | (e << 24)
        | (p << 44)) as i64
}

#[inline]
pub const fn calm_default_packed() -> i64 {
    pack_result(PRESSURE_CALM, 1, 1, 0, 0)
}

static GLOBAL: GovernorState = GovernorState::new();

pub fn record_tick(
    tick_duration_ns: i64,
    target_mspt: f64,
    tier2_start_ms: f64,
    tier3_start_ms: f64,
    hard_cap_ms: f64,
    max_stride: i32,
) -> i64 {
    GLOBAL.record_tick(
        tick_duration_ns,
        target_mspt,
        tier2_start_ms,
        tier3_start_ms,
        hard_cap_ms,
        max_stride,
    )
}

pub fn reset() -> i32 {
    GLOBAL.reset()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn unpack(packed: i64) -> (u8, u8, u8, u32, u32) {
        let u = packed as u64;
        (
            (u & 0xFF) as u8,
            ((u >> 8) & 0xFF) as u8,
            ((u >> 16) & 0xFF) as u8,
            ((u >> 24) & 0xF_FFFF) as u32,
            ((u >> 44) & 0xF_FFFF) as u32,
        )
    }

    #[test]
    fn pressure_transitions_strides_and_p95_window() {
        let gov = GovernorState::new();
        let (target, t2, t3, cap, max_s) = (44.0, 38.0, 46.0, 48.0, 3);

        let mut last = 0i64;
        for _ in 0..64 {
            last = gov.record_tick(20_000_000, target, t2, t3, cap, max_s);
        }
        let (p, s2, s3, ewma_us, p95_us) = unpack(last);
        assert_eq!(p, PRESSURE_CALM);
        assert_eq!((s2, s3), (1, 1));
        assert_eq!(ewma_us, 20_000);
        assert_eq!(p95_us, 20_000);

        let spike = gov.record_tick(55_000_000, target, t2, t3, cap, max_s);
        let (sp, ss2, ss3, _, sp95) = unpack(spike);
        assert_eq!(sp, PRESSURE_CALM);
        assert_eq!((ss2, ss3), (1, 1));
        assert_eq!(sp95, 20_000);

        for _ in 0..64 {
            last = gov.record_tick(41_000_000, target, t2, t3, cap, max_s);
        }
        let (p, s2, s3, ewma_us, p95_us) = unpack(last);
        assert_eq!(p, PRESSURE_ELEVATED);
        assert!(s2 >= 2 && s2 <= max_s as u8);
        assert_eq!(s3, 1);
        assert!((ewma_us as i32 - 41_000).abs() < 200);
        assert_eq!(p95_us, 41_000);

        for _ in 0..64 {
            last = gov.record_tick(47_000_000, target, t2, t3, cap, max_s);
        }
        let (p, s2, s3, _, p95_us) = unpack(last);
        assert_eq!(p, PRESSURE_THROTTLING);
        assert!(s2 >= 2 && s3 >= 2);
        assert_eq!(p95_us, 47_000);

        for _ in 0..64 {
            last = gov.record_tick(52_000_000, target, t2, t3, cap, max_s);
        }
        let (p, s2, s3, _, p95_us) = unpack(last);
        assert_eq!(p, PRESSURE_EMERGENCY);
        assert_eq!((s2, s3), (3, 3));
        assert_eq!(p95_us, 52_000);

        assert_eq!(gov.reset(), 0);
        let after = gov.record_tick(12_000_000, target, t2, t3, cap, max_s);
        let (p, s2, s3, ewma_us, p95_us) = unpack(after);
        assert_eq!(p, PRESSURE_CALM);
        assert_eq!((s2, s3), (1, 1));
        assert_eq!(ewma_us, 12_000);
        assert_eq!(p95_us, 12_000);
    }

    #[test]
    fn high_bit_p95_packs_and_unpacks_unsigned() {
        let packed = pack_result(PRESSURE_EMERGENCY, 4, 4, 800_000, 950_000);
        let (p, s2, s3, e, p95) = unpack(packed);
        assert_eq!((p, s2, s3, e, p95), (3, 4, 4, 800_000, 950_000));
    }
}
