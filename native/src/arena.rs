use std::any::Any;
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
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
}

impl ShardedArena {
    fn new() -> Self {
        Self {
            slots: RwLock::new(Vec::with_capacity(64)),
            free_list: Mutex::new(Vec::with_capacity(64)),
            active_handles: AtomicUsize::new(0),
            estimated_bytes: AtomicU64::new(0),
        }
    }

    fn active_handle_count(&self) -> usize {
        self.active_handles.load(Ordering::Relaxed)
    }

    fn estimated_offheap_bytes(&self) -> u64 {
        self.estimated_bytes.load(Ordering::Relaxed)
    }

    fn insert<T: Any + Send + 'static>(&self, value: T, initial_bytes: usize) -> u64 {
        // never nest free_list and slots locks
        let recycled = self
            .free_list
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .pop();

        let (idx, generation) = if let Some(free_idx) = recycled {
            let slots = self.slots.read().unwrap_or_else(|e| e.into_inner());
            let mut slot = slots[free_idx].lock().unwrap_or_else(|e| e.into_inner());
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

    fn with_mut<T: Any + Send + 'static, R, F>(&self, handle: u64, f: F) -> Option<R>
    where
        F: FnOnce(&mut T, &mut usize) -> R,
    {
        let (idx, gen_id) = decode(handle)?;
        let slots = self.slots.read().unwrap_or_else(|e| e.into_inner());
        let slot_lock = slots.get(idx)?;
        let mut slot = slot_lock.lock().unwrap_or_else(|e| e.into_inner());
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
                self.estimated_bytes
                    .fetch_sub((old_bytes - new_bytes) as u64, Ordering::Relaxed);
            }
        }
        Some(res)
    }

    fn with_ref<T: Any + Send + 'static, R, F>(&self, handle: u64, f: F) -> Option<R>
    where
        F: FnOnce(&T) -> R,
    {
        let (idx, gen_id) = decode(handle)?;
        let slots = self.slots.read().unwrap_or_else(|e| e.into_inner());
        let slot_lock = slots.get(idx)?;
        let slot = slot_lock.lock().unwrap_or_else(|e| e.into_inner());
        if slot.generation != gen_id {
            return None;
        }
        let payload = slot.payload.as_ref()?.downcast_ref::<T>()?;
        Some(f(payload))
    }

    fn remove(&self, handle: u64) -> bool {
        let Some((idx, gen_id)) = decode(handle) else {
            return false;
        };
        let dropped = {
            let slots = self.slots.read().unwrap_or_else(|e| e.into_inner());
            let Some(slot_lock) = slots.get(idx) else {
                return false;
            };
            let mut slot = slot_lock.lock().unwrap_or_else(|e| e.into_inner());
            if slot.generation != gen_id || slot.payload.is_none() {
                return false;
            }
            let old_bytes = slot.bytes;
            slot.bytes = 0;
            let payload = slot.payload.take();
            slot.generation = slot.generation.wrapping_add(1).max(1);
            self.active_handles.fetch_sub(1, Ordering::Relaxed);
            self.estimated_bytes
                .fetch_sub(old_bytes as u64, Ordering::Relaxed);
            payload
        };
        drop(dropped);
        self.free_list
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .push(idx);
        true
    }

    fn shutdown_all(&self) -> usize {
        let mut freed_indices = Vec::new();
        let mut dropped = Vec::new();
        {
            let mut slots = self.slots.write().unwrap_or_else(|e| e.into_inner());
            for (idx, slot_lock) in slots.iter_mut().enumerate() {
                let slot = slot_lock.get_mut().unwrap_or_else(|e| e.into_inner());
                if let Some(payload) = slot.payload.take() {
                    let old_bytes = slot.bytes;
                    slot.bytes = 0;
                    slot.generation = slot.generation.wrapping_add(1).max(1);
                    self.active_handles.fetch_sub(1, Ordering::Relaxed);
                    self.estimated_bytes
                        .fetch_sub(old_bytes as u64, Ordering::Relaxed);
                    freed_indices.push(idx);
                    dropped.push(payload);
                }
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
    use std::sync::Arc;
    use std::thread;

    #[test]
    fn arena_prevents_double_free_and_uaf() {
        let h = insert(vec![1u64, 2, 3, 4], 32);
        assert_ne!(h, 0);
        assert_eq!(with_ref::<Vec<u64>, _, _>(h, |v| v.len()), Some(4));
        let sum = with_mut::<Vec<u64>, _, _>(h, |v, bytes| {
            v.push(5);
            *bytes = 40;
            v.iter().sum::<u64>()
        });
        assert_eq!(sum, Some(15));
        assert!(remove(h));
        assert!(!remove(h));
        assert_eq!(with_mut::<Vec<u64>, _, _>(h, |v, _| v.len()), None);
        assert_eq!(with_ref::<Vec<u64>, _, _>(h, |v| v.len()), None);
    }

    #[test]
    fn sharded_arena_concurrent_access_and_shutdown() {
        let arena = Arc::new(ShardedArena::new());
        let handles: Vec<u64> = (0..8)
            .map(|i| arena.insert(vec![i as u64], 64))
            .collect();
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
        assert_eq!(arena.with_ref::<Vec<u64>, _, _>(handles[0], |v| v.len()), None);
        assert_eq!(arena.with_ref::<Vec<u64>, _, _>(recycled, |v| v[0]), Some(99));

        let freed = arena.shutdown_all();
        assert_eq!(freed, 8);
        assert_eq!(arena.active_handle_count(), 0);
        assert_eq!(arena.estimated_offheap_bytes(), 0);
        assert_eq!(arena.with_ref::<Vec<u64>, _, _>(recycled, |v| v[0]), None);
    }
}
