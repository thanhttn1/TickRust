use crate::arena;
use crate::ffi::{
    read_i64_le, write_f64_le, write_i32_le, write_i64_le, ERR_INVALID_ARGUMENT,
    ERR_INVALID_HANDLE, ERR_OUTPUT_CAPACITY,
};
use rustc_hash::FxHashMap;
use std::sync::atomic::{AtomicU64, Ordering};

pub const HDR_SLOT_COUNT: usize = 64;
pub const HDR_BIN_COUNT: usize = 64;
pub const HDR_EXPORT_RECORD_BYTES: usize = 48;

struct BucketStats {
    ewma_ns: f64,
    peak_ns: i64,
    calls: i64,
}

pub struct TelemetryStore {
    buckets: FxHashMap<i32, BucketStats>,
}

impl TelemetryStore {
    pub fn new() -> Self {
        Self {
            buckets: FxHashMap::with_capacity_and_hasher(128, Default::default()),
        }
    }

    pub fn record_batch(&mut self, samples: &[u8], count: usize) -> Result<usize, i32> {
        let needed = count.checked_mul(16).ok_or(ERR_INVALID_ARGUMENT)?;
        if samples.len() < needed {
            return Err(ERR_INVALID_ARGUMENT);
        }
        const ALPHA: f64 = 0.05;
        for i in 0..count {
            let off = i * 16;
            let key = read_i64_le(samples, off) as i32;
            let ns = read_i64_le(samples, off + 8).max(0);
            let entry = self.buckets.entry(key).or_insert(BucketStats {
                ewma_ns: ns as f64,
                peak_ns: ns,
                calls: 0,
            });
            entry.ewma_ns = entry.ewma_ns * (1.0 - ALPHA) + (ns as f64) * ALPHA;
            if ns > entry.peak_ns {
                entry.peak_ns = ns;
            }
            entry.calls += 1;
        }
        Ok(self.buckets.len())
    }

    pub fn export_top(&self, max_k: usize, out: &mut [u8]) -> Result<i32, i32> {
        let mut entries: Vec<(i32, f64, i64)> = self
            .buckets
            .iter()
            .map(|(&k, v)| (k, v.ewma_ns, v.peak_ns))
            .collect();
        entries.sort_unstable_by(|a, b| b.1.total_cmp(&a.1));
        let k = entries.len().min(max_k);
        let needed = k.checked_mul(24).ok_or(ERR_OUTPUT_CAPACITY)?;
        if out.len() < needed {
            return Err(ERR_OUTPUT_CAPACITY);
        }
        for (i, &(key, ewma, peak)) in entries.iter().take(k).enumerate() {
            let off = i * 24;
            write_i32_le(out, off, key);
            write_i32_le(out, off + 4, 0);
            write_f64_le(out, off + 8, ewma);
            write_i64_le(out, off + 16, peak);
        }
        Ok(k as i32)
    }
}

impl Default for TelemetryStore {
    fn default() -> Self {
        Self::new()
    }
}

pub fn create_store() -> u64 {
    arena::insert(TelemetryStore::new(), 4096)
}

pub fn record_samples(handle: u64, samples: &[u8], count: usize) -> Result<i32, i32> {
    arena::with_mut::<TelemetryStore, _, _>(handle, |store, bytes| {
        let res = store.record_batch(samples, count);
        *bytes = 4096 + store.buckets.len() * 48;
        res
    })
    .ok_or(ERR_INVALID_HANDLE)?
    .map(|n| n as i32)
}

pub fn export_top(handle: u64, max_k: usize, out: &mut [u8]) -> Result<i32, i32> {
    arena::with_mut::<TelemetryStore, _, _>(handle, |store, _| store.export_top(max_k, out))
        .ok_or(ERR_INVALID_HANDLE)?
}

struct HdrSlot {
    count: AtomicU64,
    total_ns: AtomicU64,
    max_ns: AtomicU64,
    bins: [AtomicU64; HDR_BIN_COUNT],
}

impl HdrSlot {
    const fn new() -> Self {
        Self {
            count: AtomicU64::new(0),
            total_ns: AtomicU64::new(0),
            max_ns: AtomicU64::new(0),
            bins: [const { AtomicU64::new(0) }; HDR_BIN_COUNT],
        }
    }

    #[inline]
    fn record(&self, ns: u64) {
        let bin = if ns == 0 {
            0
        } else {
            (64 - ns.leading_zeros() as usize).min(HDR_BIN_COUNT - 1)
        };
        self.count.fetch_add(1, Ordering::Relaxed);
        self.total_ns.fetch_add(ns, Ordering::Relaxed);
        self.max_ns.fetch_max(ns, Ordering::Relaxed);
        self.bins[bin].fetch_add(1, Ordering::Relaxed);
    }

    fn reset(&self) {
        self.count.store(0, Ordering::Relaxed);
        self.total_ns.store(0, Ordering::Relaxed);
        self.max_ns.store(0, Ordering::Relaxed);
        for b in &self.bins {
            b.store(0, Ordering::Relaxed);
        }
    }

    fn snapshot(&self) -> (i64, i64, i64, i64, i64, i64) {
        let mut counts = [0u64; HDR_BIN_COUNT];
        let mut bin_sum = 0u64;
        for (dst, src) in counts.iter_mut().zip(self.bins.iter()) {
            let c = src.load(Ordering::Relaxed);
            *dst = c;
            bin_sum = bin_sum.saturating_add(c);
        }
        let count = self.count.load(Ordering::Relaxed).max(bin_sum);
        let total = self.total_ns.load(Ordering::Relaxed);
        let max_ns = self.max_ns.load(Ordering::Relaxed);
        if bin_sum == 0 {
            return (count as i64, total as i64, 0, 0, 0, max_ns as i64);
        }
        let p50 = estimate_quantile(&counts, bin_sum, 50, max_ns);
        let p95 = estimate_quantile(&counts, bin_sum, 95, max_ns).max(p50);
        let p99 = estimate_quantile(&counts, bin_sum, 99, max_ns).max(p95);
        (
            count as i64,
            total as i64,
            p50 as i64,
            p95 as i64,
            p99 as i64,
            max_ns as i64,
        )
    }
}

fn estimate_quantile(bins: &[u64; HDR_BIN_COUNT], total: u64, pct: u64, max_ns: u64) -> u64 {
    let target = ((total as u128 * pct as u128).div_ceil(100)).max(1) as u64;
    let mut acc = 0u64;
    for (b, &bc) in bins.iter().enumerate() {
        if bc == 0 {
            continue;
        }
        let prev = acc;
        acc = acc.saturating_add(bc);
        if acc >= target {
            if b == 0 {
                return 0;
            }
            if b == 1 {
                return 1u64.min(max_ns);
            }
            let lo = 1u64 << (b - 1);
            let width = lo;
            let hi = lo.saturating_add(width).saturating_sub(1);
            let in_bin = target.saturating_sub(prev).min(bc);
            let est = lo.saturating_add(((width as u128 * in_bin as u128) / (bc as u128)) as u64);
            return est.min(hi).min(max_ns);
        }
    }
    max_ns
}

pub struct HdrBank {
    slots: [HdrSlot; HDR_SLOT_COUNT],
}

impl HdrBank {
    pub const fn new() -> Self {
        Self {
            slots: [const { HdrSlot::new() }; HDR_SLOT_COUNT],
        }
    }

    #[inline]
    pub fn record(&self, slot_id: i32, duration_ns: i64) {
        if slot_id < 0 || (slot_id as usize) >= HDR_SLOT_COUNT {
            return;
        }
        self.slots[slot_id as usize].record(duration_ns.max(0) as u64);
    }

    pub fn export(&self, out: &mut [u8], max_slots: usize) -> Result<i32, i32> {
        let n = max_slots.min(HDR_SLOT_COUNT);
        let needed = n
            .checked_mul(HDR_EXPORT_RECORD_BYTES)
            .ok_or(ERR_OUTPUT_CAPACITY)?;
        if out.len() < needed {
            return Err(ERR_OUTPUT_CAPACITY);
        }
        for (i, slot) in self.slots.iter().enumerate().take(n) {
            let (count, total, p50, p95, p99, max_ns) = slot.snapshot();
            let off = i * HDR_EXPORT_RECORD_BYTES;
            write_i64_le(out, off, count);
            write_i64_le(out, off + 8, total);
            write_i64_le(out, off + 16, p50);
            write_i64_le(out, off + 24, p95);
            write_i64_le(out, off + 32, p99);
            write_i64_le(out, off + 40, max_ns);
        }
        Ok(n as i32)
    }

    pub fn reset(&self) -> i32 {
        for slot in &self.slots {
            slot.reset();
        }
        0
    }
}

impl Default for HdrBank {
    fn default() -> Self {
        Self::new()
    }
}

static HDR_GLOBAL: HdrBank = HdrBank::new();

pub fn record_hdr(slot_id: i32, duration_ns: i64) {
    HDR_GLOBAL.record(slot_id, duration_ns);
}

pub fn export_hdr(out: &mut [u8], max_slots: usize) -> Result<i32, i32> {
    HDR_GLOBAL.export(out, max_slots)
}

pub fn reset_hdr() -> i32 {
    HDR_GLOBAL.reset()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hdr_histogram_tracks_p50_p95_p99_max_and_resets() {
        let bank = HdrBank::new();
        for _ in 0..50 {
            bank.record(3, 100);
        }
        for _ in 0..45 {
            bank.record(3, 1_000);
        }
        for _ in 0..4 {
            bank.record(3, 10_000);
        }
        bank.record(3, 100_000);
        bank.record(-1, 500);
        bank.record(64, 500);

        let mut out = vec![0u8; 8 * HDR_EXPORT_RECORD_BYTES];
        let written = bank.export(&mut out, 8).unwrap();
        assert_eq!(written, 8);

        let off = 3 * HDR_EXPORT_RECORD_BYTES;
        let count = read_i64_le(&out, off);
        let total = read_i64_le(&out, off + 8);
        let p50 = read_i64_le(&out, off + 16);
        let p95 = read_i64_le(&out, off + 24);
        let p99 = read_i64_le(&out, off + 32);
        let max_ns = read_i64_le(&out, off + 40);

        assert_eq!(count, 100);
        assert_eq!(total, 50 * 100 + 45 * 1_000 + 4 * 10_000 + 100_000);
        assert_eq!(max_ns, 100_000);
        assert!((64..=127).contains(&p50), "p50={p50}");
        assert!((512..=1_023).contains(&p95), "p95={p95}");
        assert!((8_192..=16_383).contains(&p99), "p99={p99}");
        assert!(p50 <= p95 && p95 <= p99 && p99 <= max_ns);

        assert_eq!(read_i64_le(&out, 0), 0);
        assert_eq!(read_i64_le(&out, 40), 0);

        assert_eq!(bank.reset(), 0);
        bank.export(&mut out, 8).unwrap();
        assert_eq!(read_i64_le(&out, off), 0);
        assert_eq!(read_i64_le(&out, off + 40), 0);
    }
}
