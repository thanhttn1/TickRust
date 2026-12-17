use crate::arena;
use crate::ffi::{read_i64_le, write_f64_le, write_i32_le, write_i64_le, ERR_INVALID_ARGUMENT, ERR_INVALID_HANDLE, ERR_OUTPUT_CAPACITY};
use rustc_hash::FxHashMap;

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
