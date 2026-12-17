use std::any::Any;
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use std::sync::{Mutex, OnceLock};

struct Slot {
    generation: u32,
    bytes: usize,
    payload: Option<Box<dyn Any + Send>>,
}

struct Registry {
    slots: Vec<Slot>,
    free_list: Vec<usize>,
}

static REGISTRY: OnceLock<Mutex<Registry>> = OnceLock::new();
static ACTIVE_HANDLES: AtomicUsize = AtomicUsize::new(0);
static ESTIMATED_BYTES: AtomicU64 = AtomicU64::new(0);

fn reg() -> &'static Mutex<Registry> {
    REGISTRY.get_or_init(|| {
        Mutex::new(Registry {
            slots: Vec::with_capacity(64),
            free_list: Vec::with_capacity(64),
        })
    })
}

pub fn active_handle_count() -> usize {
    ACTIVE_HANDLES.load(Ordering::Relaxed)
}

pub fn estimated_offheap_bytes() -> u64 {
    ESTIMATED_BYTES.load(Ordering::Relaxed)
}

pub fn insert<T: Any + Send + 'static>(value: T, initial_bytes: usize) -> u64 {
    let mut guard = reg().lock().unwrap_or_else(|e| e.into_inner());
    let idx = if let Some(free_idx) = guard.free_list.pop() {
        let slot = &mut guard.slots[free_idx];
        slot.generation = slot.generation.wrapping_add(1).max(1);
        slot.bytes = initial_bytes;
        slot.payload = Some(Box::new(value));
        free_idx
    } else {
        let idx = guard.slots.len();
        guard.slots.push(Slot {
            generation: 1,
            bytes: initial_bytes,
            payload: Some(Box::new(value)),
        });
        idx
    };
    let generation = guard.slots[idx].generation;
    ACTIVE_HANDLES.fetch_add(1, Ordering::Relaxed);
    ESTIMATED_BYTES.fetch_add(initial_bytes as u64, Ordering::Relaxed);
    // handle: [gen:32 | (idx+1):32], 0 = invalid
    ((generation as u64) << 32) | ((idx as u64) + 1)
}

fn decode(handle: u64) -> Option<(usize, u32)> {
    let raw_idx = (handle & 0xFFFF_FFFF) as usize;
    let generation = (handle >> 32) as u32;
    if raw_idx == 0 || generation == 0 {
        return None;
    }
    Some((raw_idx - 1, generation))
}

pub fn with_mut<T: Any + Send + 'static, R, F>(handle: u64, f: F) -> Option<R>
where
    F: FnOnce(&mut T, &mut usize) -> R,
{
    let (idx, gen_id) = decode(handle)?;
    let mut guard = reg().lock().unwrap_or_else(|e| e.into_inner());
    let slot = guard.slots.get_mut(idx)?;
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
            ESTIMATED_BYTES.fetch_add((new_bytes - old_bytes) as u64, Ordering::Relaxed);
        } else {
            ESTIMATED_BYTES.fetch_sub((old_bytes - new_bytes) as u64, Ordering::Relaxed);
        }
    }
    Some(res)
}

pub fn remove(handle: u64) -> bool {
    let Some((idx, gen_id)) = decode(handle) else {
        return false;
    };
    let mut guard = reg().lock().unwrap_or_else(|e| e.into_inner());
    let Some(slot) = guard.slots.get_mut(idx) else {
        return false;
    };
    if slot.generation != gen_id || slot.payload.is_none() {
        return false;
    }
    let old_bytes = slot.bytes;
    slot.bytes = 0;
    slot.payload = None;
    slot.generation = slot.generation.wrapping_add(1).max(1);
    guard.free_list.push(idx);
    ACTIVE_HANDLES.fetch_sub(1, Ordering::Relaxed);
    ESTIMATED_BYTES.fetch_sub(old_bytes as u64, Ordering::Relaxed);
    true
}

pub fn shutdown_all() -> usize {
    let mut guard = reg().lock().unwrap_or_else(|e| e.into_inner());
    let Registry { slots, free_list } = &mut *guard;
    let mut freed = 0usize;
    for (idx, slot) in slots.iter_mut().enumerate() {
        if slot.payload.is_some() {
            let old_bytes = slot.bytes;
            slot.bytes = 0;
            slot.payload = None;
            slot.generation = slot.generation.wrapping_add(1).max(1);
            free_list.push(idx);
            ACTIVE_HANDLES.fetch_sub(1, Ordering::Relaxed);
            ESTIMATED_BYTES.fetch_sub(old_bytes as u64, Ordering::Relaxed);
            freed += 1;
        }
    }
    freed
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn arena_prevents_double_free_and_uaf() {
        let h = insert(vec![1u64, 2, 3, 4], 32);
        assert_ne!(h, 0);
        let sum = with_mut::<Vec<u64>, _, _>(h, |v, bytes| {
            v.push(5);
            *bytes = 40;
            v.iter().sum::<u64>()
        });
        assert_eq!(sum, Some(15));
        assert!(remove(h));
        assert!(!remove(h));
        assert_eq!(with_mut::<Vec<u64>, _, _>(h, |v, _| v.len()), None);
    }
}
