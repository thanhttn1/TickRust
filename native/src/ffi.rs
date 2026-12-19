use jni::objects::JByteBuffer;
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicU64, Ordering};

pub const ABI_VERSION: i32 = 1;

pub const ERR_NULL_OR_INVALID_BUFFER: i32 = -1;
pub const ERR_INVALID_ARGUMENT: i32 = -2;
pub const ERR_INVALID_HANDLE: i32 = -3;
pub const ERR_OUTPUT_CAPACITY: i32 = -4;
pub const ERR_PANIC_CAUGHT: i32 = -5;
pub const ERR_CONVERGENCE_OR_SOLVER: i32 = -6;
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

/// # Safety
/// Caller must keep the JNI DirectByteBuffer live for the call lifetime.
pub unsafe fn direct_buffer_read<'a>(
    env: &JNIEnv<'_>,
    buf: &JByteBuffer<'_>,
    required_bytes: usize,
) -> Result<&'a [u8], i32> {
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
        return Err(ERR_NULL_OR_INVALID_BUFFER);
    }
    Ok(std::slice::from_raw_parts(ptr as *const u8, required_bytes))
}

/// # Safety
/// Caller must keep the JNI DirectByteBuffer live and exclusively borrowed for the call lifetime.
pub unsafe fn direct_buffer_write<'a>(
    env: &JNIEnv<'_>,
    buf: &JByteBuffer<'_>,
    required_bytes: usize,
) -> Result<&'a mut [u8], i32> {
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
        return Err(ERR_OUTPUT_CAPACITY);
    }
    Ok(std::slice::from_raw_parts_mut(ptr, required_bytes))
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
    fn packed_section_and_status_roundtrip() {
        for code in [0, 1, 2, 3, -1, -3, -5, -10, i32::MIN, i32::MAX] {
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
        assert_eq!(pack_need_section(2_097_152, 0, 0), pack_status(STATUS_FALLBACK_JAVA));
        assert_eq!(pack_need_section(0, 2_048, 0), pack_status(STATUS_FALLBACK_JAVA));
    }
}
