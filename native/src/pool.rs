use rayon::{ThreadPool, ThreadPoolBuilder};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, OnceLock, RwLock};

struct PoolState {
    pool: Option<Arc<ThreadPool>>,
    threads: usize,
}

static POOL_STATE: OnceLock<RwLock<PoolState>> = OnceLock::new();
static CONFIGURED_THREADS: AtomicUsize = AtomicUsize::new(0);

fn state() -> &'static RwLock<PoolState> {
    POOL_STATE.get_or_init(|| {
        RwLock::new(PoolState {
            pool: None,
            threads: default_worker_threads(),
        })
    })
}

// Keep <=4C CPUs inline (T=1) to avoid Rayon contention/P99 jitter (TR-AUD-102).
pub fn default_worker_threads() -> usize {
    let cores = std::thread::available_parallelism()
        .map(|n| n.get())
        .unwrap_or(4);
    if cores <= 4 {
        1
    } else if cores <= 8 {
        2
    } else {
        (cores.saturating_sub(4)).clamp(2, 4)
    }
}

pub fn configured_threads() -> usize {
    let v = CONFIGURED_THREADS.load(Ordering::Acquire);
    if v == 0 {
        default_worker_threads()
    } else {
        v
    }
}

pub fn configure_worker_threads(requested: usize) -> usize {
    let effective = if requested == 0 {
        default_worker_threads()
    } else {
        let cores = std::thread::available_parallelism()
            .map(|n| n.get())
            .unwrap_or(4);
        requested.clamp(1, cores.clamp(1, 8))
    };
    if let Ok(mut guard) = state().write() {
        if guard.threads != effective {
            guard.threads = effective;
            guard.pool = None;
        }
    }
    CONFIGURED_THREADS.store(effective, Ordering::Release);
    effective
}

pub fn run_burst<R, F>(f: F) -> R
where
    R: Send,
    F: FnOnce() -> R + Send,
{
    let n = configured_threads();
    if n <= 1 {
        return f();
    }
    let pool_arc = {
        let read = state().read().ok();
        if let Some(ref g) = read {
            if g.threads <= 1 {
                return f();
            }
            g.pool.as_ref().map(Arc::clone)
        } else {
            None
        }
    };
    let pool = match pool_arc {
        Some(p) => p,
        None => {
            if let Ok(mut w) = state().write() {
                if w.threads <= 1 {
                    return f();
                }
                if w.pool.is_none() {
                    let built = ThreadPoolBuilder::new()
                        .num_threads(w.threads)
                        .thread_name(|i| format!("TickRust-Burst-{i}"))
                        .build()
                        .ok()
                        .map(Arc::new);
                    w.pool = built;
                }
                match w.pool.as_ref() {
                    Some(p) => Arc::clone(p),
                    None => return f(),
                }
            } else {
                return f();
            }
        }
    };
    pool.install(f)
}

pub fn shutdown_pool() {
    if let Ok(mut w) = state().write() {
        w.pool = None;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pool_runs_inline_and_multi() {
        configure_worker_threads(1);
        assert_eq!(configured_threads(), 1);
        assert_eq!(run_burst(|| 21 + 21), 42);
        let eff = configure_worker_threads(2);
        assert!(eff >= 1);
        assert_eq!(run_burst(|| 100 + 23), 123);
        shutdown_pool();
    }
}
