use jni::objects::JByteBuffer;
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicU64, Ordering};

pub const ABI_VERSION: i32 = 2;

pub const ERR_NULL_OR_INVALID_BUFFER: i32 = -1;
pub const ERR_INVALID_ARGUMENT: i32 = -2;
pub const ERR_INVALID_HANDLE: i32 = -3;
pub const ERR_OUTPUT_CAPACITY: i32 = -4;
pub const ERR_PANIC_CAUGHT: i32 = -5;
pub const ERR_CONVERGENCE_OR_SOLVER: i32 = -6;
pub const ERR_ALIASING_OVERLAP: i32 = -7;
pub const STATUS_FALLBACK_JAVA: i32 = -10;
pub const STATUS_NEED_SECTION: i32 = -11;

// bit63=0 => low32 sign-extended status; bit63=1 => [cx:22@34..55 | cz:22@12..33 | sy:12@0..11]
#[inline]
pub const fn pack_status(code: i32) -> i64 {
    (code as u32) as i64
}

#[inline]
pub const fn pack_need_section(cx: i32, sy: i32, cz: i32) -> i64 {
    if cx < -2_097_152
        || cx > 2_097_151
        || cz < -2_097_152
        || cz > 2_097_151
        || sy < -2_048
        || sy > 2_047
    {
        return pack_status(STATUS_FALLBACK_JAVA);
    }
    ((1u64 << 63)
        | (((cx as u64) & 0x3F_FFFF) << 34)
        | (((cz as u64) & 0x3F_FFFF) << 12)
        | ((sy as u64) & 0xFFF)) as i64
}

#[inline]
pub const fn unpack_need_section(packed: i64) -> Option<(i32, i32, i32)> {
    if packed >= 0 {
        return None;
    }
    let cx = ((packed << 8) >> 42) as i32;
    let cz = ((packed << 30) >> 42) as i32;
    let sy = ((packed << 52) >> 52) as i32;
    Some((cx, sy, cz))
}

pub const CPU_FEATURE_SSE42: i32 = 1 << 0;
pub const CPU_FEATURE_AVX2: i32 = 1 << 1;
pub const CPU_FEATURE_FMA: i32 = 1 << 2;
pub const CPU_FEATURE_NEON: i32 = 1 << 3;

static PANIC_COUNT: AtomicU64 = AtomicU64::new(0);

#[inline]
pub fn panic_count() -> u64 {
    PANIC_COUNT.load(Ordering::Relaxed)
}

// catch_unwind boundary: never unwind across JNI
#[inline]
pub fn ffi_guard<T, F>(on_panic: T, f: F) -> T
where
    F: FnOnce() -> T,
{
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(val) => val,
        Err(_) => {
            PANIC_COUNT.fetch_add(1, Ordering::Relaxed);
            on_panic
        }
    }
}

#[derive(Clone, Copy)]
pub struct RawBufSpec {
    pub ptr: *mut u8,
    pub len: usize,
    pub writable: bool,
}

pub fn extract_raw_buf(
    env: &JNIEnv<'_>,
    buf: &JByteBuffer<'_>,
    required_bytes: usize,
    writable: bool,
) -> Result<RawBufSpec, i32> {
    if buf.is_null() {
        return Err(ERR_NULL_OR_INVALID_BUFFER);
    }
    let ptr = env
        .get_direct_buffer_address(buf)
        .map_err(|_| ERR_NULL_OR_INVALID_BUFFER)?;
    if ptr.is_null() {
        return Err(ERR_NULL_OR_INVALID_BUFFER);
    }
    let cap = env
        .get_direct_buffer_capacity(buf)
        .map_err(|_| ERR_NULL_OR_INVALID_BUFFER)?;
    if cap < required_bytes {
        return Err(if writable {
            ERR_OUTPUT_CAPACITY
        } else {
            ERR_NULL_OR_INVALID_BUFFER
        });
    }
    Ok(RawBufSpec {
        ptr,
        len: required_bytes,
        writable,
    })
}

#[inline]
pub fn check_no_overlap(bufs: &[RawBufSpec]) -> Result<(), i32> {
    for i in 0..bufs.len() {
        let a = &bufs[i];
        if a.len == 0 {
            continue;
        }
        let a_start = a.ptr as usize;
        let a_end = a_start
            .checked_add(a.len)
            .ok_or(ERR_NULL_OR_INVALID_BUFFER)?;
        for b in &bufs[(i + 1)..] {
            if b.len == 0 || (!a.writable && !b.writable) {
                continue;
            }
            let b_start = b.ptr as usize;
            let b_end = b_start
                .checked_add(b.len)
                .ok_or(ERR_NULL_OR_INVALID_BUFFER)?;
            if a_start < b_end && b_start < a_end {
                return Err(ERR_ALIASING_OVERLAP);
            }
        }
    }
    Ok(())
}

/// # Safety
/// Caller must validate non-overlap via `check_no_overlap` and keep `_owner` live for `'a`.
#[inline]
pub unsafe fn spec_as_slice<'a>(_owner: &'a JByteBuffer<'_>, spec: RawBufSpec) -> &'a [u8] {
    if spec.len == 0 {
        &[]
    } else {
        std::slice::from_raw_parts(spec.ptr as *const u8, spec.len)
    }
}

/// # Safety
/// Caller must validate non-overlap via `check_no_overlap` and keep `_owner` live for `'a`.
#[inline]
#[allow(clippy::mut_from_ref)]
pub unsafe fn spec_as_mut_slice<'a>(_owner: &'a JByteBuffer<'_>, spec: RawBufSpec) -> &'a mut [u8] {
    if spec.len == 0 {
        &mut []
    } else {
        std::slice::from_raw_parts_mut(spec.ptr, spec.len)
    }
}

/// # Safety
/// Caller must ensure no overlapping writable buffer aliases `buf` during `'a`.
pub unsafe fn direct_buffer_read<'a>(
    env: &JNIEnv<'_>,
    buf: &'a JByteBuffer<'_>,
    required_bytes: usize,
) -> Result<&'a [u8], i32> {
    let spec = extract_raw_buf(env, buf, required_bytes, false)?;
    Ok(spec_as_slice(buf, spec))
}

/// # Safety
/// Caller must ensure exclusive access to `buf` (no overlapping read or write buffers) during `'a`.
#[allow(clippy::mut_from_ref)]
pub unsafe fn direct_buffer_write<'a>(
    env: &JNIEnv<'_>,
    buf: &'a JByteBuffer<'_>,
    required_bytes: usize,
) -> Result<&'a mut [u8], i32> {
    let spec = extract_raw_buf(env, buf, required_bytes, true)?;
    Ok(spec_as_mut_slice(buf, spec))
}

#[inline]
pub fn read_i32_le(bytes: &[u8], offset: usize) -> i32 {
    let arr: [u8; 4] = bytes[offset..offset + 4].try_into().unwrap();
    i32::from_le_bytes(arr)
}

#[inline]
pub fn read_u32_le(bytes: &[u8], offset: usize) -> u32 {
    let arr: [u8; 4] = bytes[offset..offset + 4].try_into().unwrap();
    u32::from_le_bytes(arr)
}

#[inline]
pub fn read_i64_le(bytes: &[u8], offset: usize) -> i64 {
    let arr: [u8; 8] = bytes[offset..offset + 8].try_into().unwrap();
    i64::from_le_bytes(arr)
}

#[inline]
pub fn read_u64_le(bytes: &[u8], offset: usize) -> u64 {
    let arr: [u8; 8] = bytes[offset..offset + 8].try_into().unwrap();
    u64::from_le_bytes(arr)
}

#[inline]
pub fn read_f32_le(bytes: &[u8], offset: usize) -> f32 {
    let arr: [u8; 4] = bytes[offset..offset + 4].try_into().unwrap();
    f32::from_le_bytes(arr)
}

#[inline]
pub fn read_f64_le(bytes: &[u8], offset: usize) -> f64 {
    let arr: [u8; 8] = bytes[offset..offset + 8].try_into().unwrap();
    f64::from_le_bytes(arr)
}

#[inline]
pub fn write_i32_le(bytes: &mut [u8], offset: usize, val: i32) {
    bytes[offset..offset + 4].copy_from_slice(&val.to_le_bytes());
}

#[inline]
pub fn write_u32_le(bytes: &mut [u8], offset: usize, val: u32) {
    bytes[offset..offset + 4].copy_from_slice(&val.to_le_bytes());
}

#[inline]
pub fn write_i64_le(bytes: &mut [u8], offset: usize, val: i64) {
    bytes[offset..offset + 8].copy_from_slice(&val.to_le_bytes());
}

#[inline]
pub fn write_u64_le(bytes: &mut [u8], offset: usize, val: u64) {
    bytes[offset..offset + 8].copy_from_slice(&val.to_le_bytes());
}

#[inline]
pub fn write_f32_le(bytes: &mut [u8], offset: usize, val: f32) {
    bytes[offset..offset + 4].copy_from_slice(&val.to_le_bytes());
}

#[inline]
pub fn write_f64_le(bytes: &mut [u8], offset: usize, val: f64) {
    bytes[offset..offset + 8].copy_from_slice(&val.to_le_bytes());
}

pub fn detect_cpu_features() -> i32 {
    let mut mask = 0i32;
    #[cfg(any(target_arch = "x86", target_arch = "x86_64"))]
    {
        if std::arch::is_x86_feature_detected!("sse4.2") {
            mask |= CPU_FEATURE_SSE42;
        }
        if std::arch::is_x86_feature_detected!("avx2") {
            mask |= CPU_FEATURE_AVX2;
        }
        if std::arch::is_x86_feature_detected!("fma") {
            mask |= CPU_FEATURE_FMA;
        }
    }
    #[cfg(target_arch = "aarch64")]
    {
        mask |= CPU_FEATURE_NEON;
    }
    mask
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn panic_firewall_catches_unwind() {
        let before = panic_count();
        let res = ffi_guard(ERR_PANIC_CAUGHT, || {
            panic!("synthetic panic test");
        });
        assert_eq!(res, ERR_PANIC_CAUGHT);
        assert!(panic_count() > before);
    }

    #[test]
    fn little_endian_roundtrip() {
        let mut buf = [0u8; 32];
        write_i32_le(&mut buf, 0, -42);
        write_i64_le(&mut buf, 8, i64::MAX - 7);
        write_f32_le(&mut buf, 16, 3.25);
        write_f64_le(&mut buf, 24, -123.456789);
        assert_eq!(read_i32_le(&buf, 0), -42);
        assert_eq!(read_i64_le(&buf, 8), i64::MAX - 7);
        assert_eq!(read_f32_le(&buf, 16), 3.25);
        assert_eq!(read_f64_le(&buf, 24), -123.456789);
    }

    #[test]
    fn overlap_guard_rejects_aliasing_and_allows_disjoint_or_shared_reads() {
        let mut mem = [0u8; 128];
        let base = mem.as_mut_ptr();
        let r0 = RawBufSpec {
            ptr: base,
            len: 64,
            writable: false,
        };
        let w0 = RawBufSpec {
            ptr: base,
            len: 64,
            writable: true,
        };
        let w_partial = RawBufSpec {
            ptr: unsafe { base.add(32) },
            len: 64,
            writable: true,
        };
        let w_disjoint = RawBufSpec {
            ptr: unsafe { base.add(64) },
            len: 64,
            writable: true,
        };
        let r_overlap = RawBufSpec {
            ptr: unsafe { base.add(16) },
            len: 32,
            writable: false,
        };
        let w_empty = RawBufSpec {
            ptr: base,
            len: 0,
            writable: true,
        };

        assert_eq!(check_no_overlap(&[r0, w0]), Err(ERR_ALIASING_OVERLAP));
        assert_eq!(
            check_no_overlap(&[r0, w_partial]),
            Err(ERR_ALIASING_OVERLAP)
        );
        assert_eq!(
            check_no_overlap(&[w0, w_partial]),
            Err(ERR_ALIASING_OVERLAP)
        );
        assert_eq!(
            check_no_overlap(&[r_overlap, w_partial]),
            Err(ERR_ALIASING_OVERLAP)
        );
        assert_eq!(check_no_overlap(&[r0, r_overlap, w_disjoint]), Ok(()));
        assert_eq!(check_no_overlap(&[r0, w_empty]), Ok(()));
        assert_eq!(
            check_no_overlap(&[
                RawBufSpec {
                    ptr: (usize::MAX - 4) as *mut u8,
                    len: 16,
                    writable: true,
                },
                r0,
            ]),
            Err(ERR_NULL_OR_INVALID_BUFFER)
        );
    }

    #[test]
    fn packed_section_and_status_roundtrip() {
        for code in [0, 1, 2, 3, -1, -3, -5, -7, -10, i32::MIN, i32::MAX] {
            let p = pack_status(code);
            assert!(p >= 0, "status {code} must have bit63=0");
            assert_eq!(unpack_need_section(p), None);
            assert_eq!(p as i32, code);
        }
        let cases = [
            (0, 0, 0),
            (1, -4, -1),
            (-1, -1, -1),
            (-2_097_152, -2_048, -2_097_152),
            (2_097_151, 2_047, 2_097_151),
            (-1875000, -4, 1875000),
        ];
        for &(cx, sy, cz) in &cases {
            let p = pack_need_section(cx, sy, cz);
            assert!(p < 0, "need_section ({cx},{sy},{cz}) must have bit63=1");
            assert_eq!(unpack_need_section(p), Some((cx, sy, cz)));
        }
        assert_eq!(
            pack_need_section(2_097_152, 0, 0),
            pack_status(STATUS_FALLBACK_JAVA)
        );
        assert_eq!(
            pack_need_section(0, 2_048, 0),
            pack_status(STATUS_FALLBACK_JAVA)
        );
    }
}
