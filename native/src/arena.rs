use std::any::Any;
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::{Mutex, OnceLock, RwLock};

struct Slot {
    generation: u32,
    bytes: usize,
    payload: Option<Box<dyn Any + Send>>,
}

struct ShardedArena {
    slots: RwLock<Vec<Mutex<Slot>>>,
    free_list: Mutex<Vec<usize>>,
    active_handles: AtomicUsize,
    estimated_bytes: AtomicU64,
    shutting_down: AtomicBool,
}

#[inline]
fn sub_saturating_u64(atom: &AtomicU64, delta: u64) {
    if delta == 0 {
        return;
    }
    let mut cur = atom.load(Ordering::Relaxed);
    loop {
        let next = cur.saturating_sub(delta);
        match atom.compare_exchange_weak(cur, next, Ordering::Relaxed, Ordering::Relaxed) {
            Ok(_) => break,
            Err(actual) => cur = actual,
        }
    }
}

#[inline]
fn sub_saturating_usize(atom: &AtomicUsize, delta: usize) {
    if delta == 0 {
        return;
    }
    let mut cur = atom.load(Ordering::Relaxed);
    loop {
        let next = cur.saturating_sub(delta);
        match atom.compare_exchange_weak(cur, next, Ordering::Relaxed, Ordering::Relaxed) {
            Ok(_) => break,
            Err(actual) => cur = actual,
        }
    }
}

struct ShutdownGuard<'a>(&'a AtomicBool);
impl Drop for ShutdownGuard<'_> {
    fn drop(&mut self) {
        self.0.store(false, Ordering::Release);
    }
}

impl ShardedArena {
    fn new() -> Self {
        Self {
            slots: RwLock::new(Vec::with_capacity(64)),
            free_list: Mutex::new(Vec::with_capacity(64)),
            active_handles: AtomicUsize::new(0),
            estimated_bytes: AtomicU64::new(0),
            shutting_down: AtomicBool::new(false),
        }
    }

    fn active_handle_count(&self) -> usize {
        self.active_handles.load(Ordering::Relaxed)
    }

    fn estimated_offheap_bytes(&self) -> u64 {
        self.estimated_bytes.load(Ordering::Relaxed)
    }

    fn insert<T: Any + Send + 'static>(&self, value: T, initial_bytes: usize) -> u64 {
        if self.shutting_down.load(Ordering::Acquire) {
            return 0;
        }
        // never nest free_list and slots locks
        let recycled = self
            .free_list
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .pop();

        let (idx, generation) = if let Some(free_idx) = recycled {
            let slots = self.slots.read().unwrap_or_else(|e| e.into_inner());
            if self.shutting_down.load(Ordering::Acquire) {
                drop(slots);
                self.free_list
                    .lock()
                    .unwrap_or_else(|e| e.into_inner())
                    .push(free_idx);
                return 0;
            }
            let mut slot = match slots[free_idx].lock() {
                Ok(g) => g,
                Err(p) => {
                    slots[free_idx].clear_poison();
                    p.into_inner()
                }
            };
            slot.generation = slot.generation.wrapping_add(1).max(1);
            slot.bytes = initial_bytes;
            slot.payload = Some(Box::new(value));
            let gen_id = slot.generation;
            self.active_handles.fetch_add(1, Ordering::Relaxed);
            self.estimated_bytes
                .fetch_add(initial_bytes as u64, Ordering::Relaxed);
            (free_idx, gen_id)
        } else {
            let mut slots = self.slots.write().unwrap_or_else(|e| e.into_inner());
            if self.shutting_down.load(Ordering::Acquire) {
                return 0;
            }
            let idx = slots.len();
            slots.push(Mutex::new(Slot {
                generation: 1,
                bytes: initial_bytes,
                payload: Some(Box::new(value)),
            }));
            self.active_handles.fetch_add(1, Ordering::Relaxed);
            self.estimated_bytes
                .fetch_add(initial_bytes as u64, Ordering::Relaxed);
            (idx, 1)
        };

        // handle: [gen:32 | (idx+1):32], 0 = invalid
        ((generation as u64) << 32) | ((idx as u64) + 1)
    }

    fn invalidate_poisoned_slot(
        &self,
        idx: usize,
        slot_lock: &Mutex<Slot>,
        mut slot: std::sync::MutexGuard<'_, Slot>,
    ) -> bool {
        let had = slot.payload.take().is_some();
        if had {
            let old_bytes = slot.bytes;
            slot.bytes = 0;
            slot.generation = slot.generation.wrapping_add(1).max(1);
            sub_saturating_usize(&self.active_handles, 1);
            sub_saturating_u64(&self.estimated_bytes, old_bytes as u64);
        }
        drop(slot);
        slot_lock.clear_poison();
        let _ = idx;
        had
    }

    fn with_mut<T: Any + Send + 'static, R, F>(&self, handle: u64, f: F) -> Option<R>
    where
        F: FnOnce(&mut T, &mut usize) -> R,
    {
        let (idx, gen_id) = decode(handle)?;
        let mut recycle_idx = None;
        let out = {
            let slots = self.slots.read().unwrap_or_else(|e| e.into_inner());
            let slot_lock = slots.get(idx)?;
            let mut slot = match slot_lock.lock() {
                Ok(g) => g,
                Err(poisoned) => {
                    if self.invalidate_poisoned_slot(idx, slot_lock, poisoned.into_inner()) {
                        recycle_idx = Some(idx);
                    }
                    None?
                }
            };
            if slot.generation != gen_id {
                return None;
            }
            let old_bytes = slot.bytes;
            let mut new_bytes = old_bytes;
            let payload = slot.payload.as_mut()?.downcast_mut::<T>()?;
            let res = f(payload, &mut new_bytes);
            if new_bytes != old_bytes {
                slot.bytes = new_bytes;
                if new_bytes > old_bytes {
                    self.estimated_bytes
                        .fetch_add((new_bytes - old_bytes) as u64, Ordering::Relaxed);
                } else {
                    sub_saturating_u64(&self.estimated_bytes, (old_bytes - new_bytes) as u64);
                }
            }
            Some(res)
        };
        if let Some(free_idx) = recycle_idx {
            self.free_list
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .push(free_idx);
        }
        out
    }

    fn with_ref<T: Any + Send + 'static, R, F>(&self, handle: u64, f: F) -> Option<R>
    where
        F: FnOnce(&T) -> R,
    {
        let (idx, gen_id) = decode(handle)?;
        let mut recycle_idx = None;
        let out = {
            let slots = self.slots.read().unwrap_or_else(|e| e.into_inner());
            let slot_lock = slots.get(idx)?;
            let slot = match slot_lock.lock() {
                Ok(g) => g,
                Err(poisoned) => {
                    if self.invalidate_poisoned_slot(idx, slot_lock, poisoned.into_inner()) {
                        recycle_idx = Some(idx);
                    }
                    None?
                }
            };
            if slot.generation != gen_id {
                return None;
            }
            let payload = slot.payload.as_ref()?.downcast_ref::<T>()?;
            Some(f(payload))
        };
        if let Some(free_idx) = recycle_idx {
            self.free_list
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .push(free_idx);
        }
        out
    }

    fn remove(&self, handle: u64) -> bool {
        let Some((idx, gen_id)) = decode(handle) else {
            return false;
        };
        let (dropped, should_recycle, removed) = {
            let slots = self.slots.read().unwrap_or_else(|e| e.into_inner());
            let Some(slot_lock) = slots.get(idx) else {
                return false;
            };
            let res = match slot_lock.lock() {
                Ok(mut slot) => {
                    if slot.generation != gen_id || slot.payload.is_none() {
                        (None, false, false)
                    } else {
                        let old_bytes = slot.bytes;
                        slot.bytes = 0;
                        let payload = slot.payload.take();
                        slot.generation = slot.generation.wrapping_add(1).max(1);
                        sub_saturating_usize(&self.active_handles, 1);
                        sub_saturating_u64(&self.estimated_bytes, old_bytes as u64);
                        (payload, true, true)
                    }
                }
                Err(poisoned) => {
                    let had = self.invalidate_poisoned_slot(idx, slot_lock, poisoned.into_inner());
                    (None, had, had)
                }
            };
            res
        };
        drop(dropped);
        if should_recycle {
            self.free_list
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .push(idx);
        }
        removed
    }

    fn shutdown_all(&self) -> usize {
        self.shutting_down.store(true, Ordering::Release);
        let _guard = ShutdownGuard(&self.shutting_down);
        let mut freed_indices = Vec::new();
        let mut dropped = Vec::new();
        {
            let mut slots = self.slots.write().unwrap_or_else(|e| e.into_inner());
            for (idx, slot_lock) in slots.iter_mut().enumerate() {
                let slot = match slot_lock.get_mut() {
                    Ok(s) => s,
                    Err(poisoned) => poisoned.into_inner(),
                };
                if let Some(payload) = slot.payload.take() {
                    let old_bytes = slot.bytes;
                    slot.bytes = 0;
                    slot.generation = slot.generation.wrapping_add(1).max(1);
                    sub_saturating_usize(&self.active_handles, 1);
                    sub_saturating_u64(&self.estimated_bytes, old_bytes as u64);
                    freed_indices.push(idx);
                    dropped.push(payload);
                }
                slot_lock.clear_poison();
            }
        }
        let freed = freed_indices.len();
        drop(dropped);
        if !freed_indices.is_empty() {
            self.free_list
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .extend(freed_indices);
        }
        freed
    }
}

static ARENA: OnceLock<ShardedArena> = OnceLock::new();

#[inline]
fn global() -> &'static ShardedArena {
    ARENA.get_or_init(ShardedArena::new)
}

#[inline]
fn decode(handle: u64) -> Option<(usize, u32)> {
    let raw_idx = (handle & 0xFFFF_FFFF) as usize;
    let generation = (handle >> 32) as u32;
    if raw_idx == 0 || generation == 0 {
        return None;
    }
    Some((raw_idx - 1, generation))
}

pub fn active_handle_count() -> usize {
    global().active_handle_count()
}

pub fn estimated_offheap_bytes() -> u64 {
    global().estimated_offheap_bytes()
}

pub fn insert<T: Any + Send + 'static>(value: T, initial_bytes: usize) -> u64 {
    global().insert(value, initial_bytes)
}

pub fn with_mut<T: Any + Send + 'static, R, F>(handle: u64, f: F) -> Option<R>
where
    F: FnOnce(&mut T, &mut usize) -> R,
{
    global().with_mut(handle, f)
}

pub fn with_ref<T: Any + Send + 'static, R, F>(handle: u64, f: F) -> Option<R>
where
    F: FnOnce(&T) -> R,
{
    global().with_ref(handle, f)
}

pub fn remove(handle: u64) -> bool {
    global().remove(handle)
}

pub fn shutdown_all() -> usize {
    global().shutdown_all()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::panic::{catch_unwind, AssertUnwindSafe};
    use std::sync::Arc;
    use std::thread;

    #[test]
    fn arena_prevents_double_free_and_uaf() {
        let arena = ShardedArena::new();
        let h = arena.insert(vec![1u64, 2, 3, 4], 32);
        assert_ne!(h, 0);
        assert_eq!(arena.with_ref::<Vec<u64>, _, _>(h, |v| v.len()), Some(4));
        let sum = arena.with_mut::<Vec<u64>, _, _>(h, |v, bytes| {
            v.push(5);
            *bytes = 40;
            v.iter().sum::<u64>()
        });
        assert_eq!(sum, Some(15));
        assert!(arena.remove(h));
        assert!(!arena.remove(h));
        assert_eq!(arena.with_mut::<Vec<u64>, _, _>(h, |v, _| v.len()), None);
        assert_eq!(arena.with_ref::<Vec<u64>, _, _>(h, |v| v.len()), None);
    }

    #[test]
    fn arena_invalidates_poisoned_slot_and_saturates_bytes() {
        let arena = ShardedArena::new();
        let h = arena.insert(vec![1u8; 64], 64);
        assert_eq!(arena.active_handle_count(), 1);
        assert_eq!(arena.estimated_offheap_bytes(), 64);

        let panicked = catch_unwind(AssertUnwindSafe(|| {
            let _ = arena.with_mut::<Vec<u8>, _, _>(h, |v, _| {
                v.push(9);
                panic!("poison slot");
            });
        }));
        assert!(panicked.is_err());

        // Next access invalidates the poisoned slot cleanly
        assert_eq!(arena.with_ref::<Vec<u8>, _, _>(h, |v| v.len()), None);
        assert_eq!(arena.active_handle_count(), 0);
        assert_eq!(arena.estimated_offheap_bytes(), 0);

        // Slot can be safely recycled with new generation
        let h2 = arena.insert(vec![2u8; 32], 32);
        assert_ne!(h2, 0);
        assert_ne!(h2, h);
        assert_eq!(arena.with_ref::<Vec<u8>, _, _>(h2, |v| v.len()), Some(32));
        assert_eq!(arena.shutdown_all(), 1);
        assert_eq!(arena.estimated_offheap_bytes(), 0);
    }

    #[test]
    fn sharded_arena_concurrent_access_and_shutdown() {
        let arena = Arc::new(ShardedArena::new());
        let handles: Vec<u64> = (0..8).map(|i| arena.insert(vec![i as u64], 64)).collect();
        assert_eq!(arena.active_handle_count(), 8);
        assert_eq!(arena.estimated_offheap_bytes(), 8 * 64);

        let mut workers = Vec::new();
        for (t, &h) in handles.iter().enumerate() {
            let a = Arc::clone(&arena);
            workers.push(thread::spawn(move || {
                for step in 0..200u64 {
                    let len = a
                        .with_mut::<Vec<u64>, _, _>(h, |v, bytes| {
                            v.push(step + t as u64);
                            *bytes = v.len() * 8;
                            v.len()
                        })
                        .unwrap();
                    assert_eq!(len, (step + 2) as usize);
                    let last = a.with_ref::<Vec<u64>, _, _>(h, |v| *v.last().unwrap());
                    assert_eq!(last, Some(step + t as u64));
                }
            }));
        }
        for w in workers {
            w.join().unwrap();
        }

        assert_eq!(arena.active_handle_count(), 8);
        assert_eq!(arena.estimated_offheap_bytes(), 8 * 201 * 8);

        assert!(arena.remove(handles[0]));
        assert!(!arena.remove(handles[0]));
        assert_eq!(arena.active_handle_count(), 7);

        let recycled = arena.insert(vec![99u64], 16);
        assert_ne!(recycled, handles[0]);
        assert_eq!(recycled & 0xFFFF_FFFF, handles[0] & 0xFFFF_FFFF);
        assert_eq!(
            arena.with_ref::<Vec<u64>, _, _>(handles[0], |v| v.len()),
            None
        );
        assert_eq!(
            arena.with_ref::<Vec<u64>, _, _>(recycled, |v| v[0]),
            Some(99)
        );

        let freed = arena.shutdown_all();
        assert_eq!(freed, 8);
        assert_eq!(arena.active_handle_count(), 0);
        assert_eq!(arena.estimated_offheap_bytes(), 0);
        assert_eq!(arena.with_ref::<Vec<u64>, _, _>(recycled, |v| v[0]), None);
    }
}
