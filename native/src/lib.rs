pub mod arena;
pub mod compat;
pub mod core;
pub mod ffi;
pub mod pool;
pub mod simd;

use crate::ffi::{
    check_no_overlap, direct_buffer_read, direct_buffer_write, extract_raw_buf, ffi_guard,
    pack_need_section, pack_status, spec_as_mut_slice, spec_as_slice, write_i32_le, ABI_VERSION,
    ERR_INVALID_ARGUMENT, ERR_INVALID_HANDLE, ERR_OUTPUT_CAPACITY, ERR_PANIC_CAUGHT,
    STATUS_FALLBACK_JAVA,
};
use jni::objects::{JByteBuffer, JClass};
use jni::sys::{jdouble, jint, jlong};
use jni::JNIEnv;

// ============================================================================
// 1. Lifecycle / Arena (11)
// ============================================================================

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeAbiVersion(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || ABI_VERSION)
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCpuFeatures(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, ffi::detect_cpu_features)
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeConfigurePool(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    requested_threads: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        let req = requested_threads.max(0) as usize;
        pool::configure_worker_threads(req) as jint
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeActiveHandles(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || arena::active_handle_count() as jint)
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeEstimatedOffheapBytes(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    ffi_guard(ERR_PANIC_CAUGHT as jlong, || {
        arena::estimated_offheap_bytes() as jlong
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativePanicCount(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    ffi_guard(ERR_PANIC_CAUGHT as jlong, || ffi::panic_count() as jlong)
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeShutdownAll(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        let freed = arena::shutdown_all();
        core::explosion::shrink_tls_scratch();
        core::bit_astar::shrink_tls_scratch();
        pool::shutdown_pool();
        freed as jint
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeSelfTestAdd(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    a: jint,
    b: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || a.wrapping_add(b))
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeSelfTestPanicFirewall(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        panic!("tickrust synthetic JNI panic firewall verification");
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeArenaCreateDummy(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    bytes: jint,
) -> jlong {
    ffi_guard(0, || {
        let sz = bytes.clamp(0, 1024 * 1024) as usize;
        let payload = vec![0u8; sz];
        arena::insert(payload, sz) as jlong
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeArenaFree(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if arena::remove(handle as u64) {
            0
        } else {
            ERR_INVALID_HANDLE
        }
    })
}

// ============================================================================
// 2. Core Kernels (9)
// ============================================================================

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreExplosionDda(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    input_buf: JByteBuffer<'_>,
    input_bytes: jint,
    output_buf: JByteBuffer<'_>,
    output_bytes: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if input_bytes <= 0 || output_bytes <= 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let in_spec = match extract_raw_buf(&env, &input_buf, input_bytes as usize, false) {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out_spec = match extract_raw_buf(&env, &output_buf, output_bytes as usize, true) {
            Ok(s) => s,
            Err(e) => return e,
        };
        if let Err(e) = check_no_overlap(&[in_spec, out_spec]) {
            return e;
        }
        let inp = unsafe { spec_as_slice(&input_buf, in_spec) };
        let out = unsafe { spec_as_mut_slice(&output_buf, out_spec) };
        match core::explosion::march_explosion_rays(inp, out) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCorePotentialEvalSoa(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    charge_count: jint,
    stride_cap: jint,
    qx: jdouble,
    qy: jdouble,
    qz: jdouble,
    query_charge: jdouble,
    soa_buf: JByteBuffer<'_>,
) -> jdouble {
    ffi_guard(f64::NAN, || {
        if charge_count < 0 || stride_cap < charge_count {
            return f64::NAN;
        }
        if !qx.is_finite() || !qy.is_finite() || !qz.is_finite() || !query_charge.is_finite() {
            return f64::NAN;
        }
        let cc = charge_count as usize;
        let sc = stride_cap as usize;
        if cc == 0 || query_charge == 0.0 {
            return 0.0;
        }
        let Some(bytes) = sc.checked_mul(32) else {
            return f64::NAN;
        };
        let slice = match unsafe { direct_buffer_read(&env, &soa_buf, bytes) } {
            Ok(s) => s,
            Err(_) => return f64::NAN,
        };
        core::potential::eval_potential_soa(cc, sc, qx, qy, qz, query_charge, slice)
            .unwrap_or(f64::NAN)
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreBitVoxelCreateWorld(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    ffi_guard(0, || core::bit_voxel::create_world() as jlong)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreBitVoxelUploadSection(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    cx: jint,
    sy: jint,
    cz: jint,
    has_hazard: jint,
    section_buf: JByteBuffer<'_>,
) -> jlong {
    ffi_guard(pack_status(ERR_PANIC_CAUGHT), || {
        if handle <= 0 {
            return pack_status(ERR_INVALID_HANDLE);
        }
        let has_h = has_hazard != 0;
        let needed = if has_h {
            core::bit_voxel::BIT_SECTION_FULL_BYTES
        } else {
            core::bit_voxel::BIT_SECTION_BASE_BYTES
        };
        let slice = match unsafe { direct_buffer_read(&env, &section_buf, needed) } {
            Ok(s) => s,
            Err(e) => return pack_status(e),
        };
        match core::bit_voxel::with_world(handle as u64, |w| {
            w.upload_section(cx, sy, cz, has_h, slice)
        }) {
            Ok(Ok(Some((ecx, esy, ecz)))) => pack_need_section(ecx, esy, ecz),
            Ok(Ok(None)) => pack_status(0),
            Ok(Err(e)) => pack_status(e),
            Err(e) => pack_status(e),
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreBitVoxelPatchBatch(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    in_buf: JByteBuffer<'_>,
    count: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if count < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        if count == 0 {
            return core::bit_voxel::with_world(handle as u64, |_| 0).unwrap_or(ERR_INVALID_HANDLE);
        }
        let c = count as usize;
        let Some(bytes) = c.checked_mul(core::bit_voxel::PATCH_RECORD_BYTES) else {
            return ERR_INVALID_ARGUMENT;
        };
        let slice = match unsafe { direct_buffer_read(&env, &in_buf, bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match core::bit_voxel::with_world(handle as u64, |w| w.patch_batch(slice, c)) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreBitVoxelEvictSection(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    cx: jint,
    sy: jint,
    cz: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        core::bit_voxel::with_world(handle as u64, |w| w.evict_section(cx, sy, cz))
            .unwrap_or(ERR_INVALID_HANDLE)
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreBitVoxelEvictChunk(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    cx: jint,
    cz: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        core::bit_voxel::with_world(handle as u64, |w| w.evict_chunk(cx, cz))
            .unwrap_or(ERR_INVALID_HANDLE)
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreNaturalSpawnBatch(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    in_sections_buf: JByteBuffer<'_>,
    section_count: jint,
    player_buf: JByteBuffer<'_>,
    player_count: jint,
    max_per_section: jint,
    out_candidates_buf: JByteBuffer<'_>,
    max_candidates: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if section_count < 0 || player_count < 0 || max_candidates < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        if section_count == 0 || max_candidates == 0 {
            return core::bit_voxel::with_world_ref(handle as u64, |_| 0)
                .unwrap_or(ERR_INVALID_HANDLE);
        }
        let sc = section_count as usize;
        let pc = player_count as usize;
        let mc = max_candidates as usize;
        let Some(sec_bytes) = sc.checked_mul(12) else {
            return ERR_INVALID_ARGUMENT;
        };
        let Some(player_bytes) = pc.checked_mul(24) else {
            return ERR_INVALID_ARGUMENT;
        };
        let Some(out_bytes) = mc.checked_mul(16) else {
            return ERR_OUTPUT_CAPACITY;
        };
        let in_spec = match extract_raw_buf(&env, &in_sections_buf, sec_bytes, false) {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out_spec = match extract_raw_buf(&env, &out_candidates_buf, out_bytes, true) {
            Ok(s) => s,
            Err(e) => return e,
        };
        let p_spec = if pc > 0 {
            match extract_raw_buf(&env, &player_buf, player_bytes, false) {
                Ok(s) => Some(s),
                Err(e) => return e,
            }
        } else {
            None
        };
        if let Some(ps) = p_spec {
            if let Err(e) = check_no_overlap(&[in_spec, ps, out_spec]) {
                return e;
            }
        } else if let Err(e) = check_no_overlap(&[in_spec, out_spec]) {
            return e;
        }
        let in_slice = unsafe { spec_as_slice(&in_sections_buf, in_spec) };
        let p_slice = match p_spec {
            Some(ps) => unsafe { spec_as_slice(&player_buf, ps) },
            None => &[],
        };
        let out_slice = unsafe { spec_as_mut_slice(&out_candidates_buf, out_spec) };
        let mps = if max_per_section <= 0 {
            0
        } else {
            max_per_section as usize
        };
        match core::bit_voxel::with_world_ref(handle as u64, |w| {
            w.natural_spawn_batch(in_slice, sc, p_slice, pc, mps, out_slice, mc)
        }) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreBitAStarSolve(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    sx: jint,
    sy: jint,
    sz: jint,
    targets_buf: JByteBuffer<'_>,
    target_count: jint,
    max_nodes: jint,
    max_range: jint,
    accuracy: jint,
    max_fall_dist: jint,
    mob_flags: jint,
    out_buf: JByteBuffer<'_>,
    out_bytes: jint,
) -> jlong {
    ffi_guard(pack_status(ERR_PANIC_CAUGHT), || {
        if handle <= 0 {
            return pack_status(ERR_INVALID_HANDLE);
        }
        if target_count <= 0
            || target_count as usize > core::bit_astar::MAX_ASTAR_TARGETS
            || out_bytes <= 0
        {
            return pack_status(ERR_INVALID_ARGUMENT);
        }
        let tc = target_count as usize;
        let Some(t_bytes) = tc.checked_mul(12) else {
            return pack_status(ERR_INVALID_ARGUMENT);
        };
        let t_spec = match extract_raw_buf(&env, &targets_buf, t_bytes, false) {
            Ok(s) => s,
            Err(e) => return pack_status(e),
        };
        let o_spec = match extract_raw_buf(&env, &out_buf, out_bytes as usize, true) {
            Ok(s) => s,
            Err(e) => return pack_status(e),
        };
        if let Err(e) = check_no_overlap(&[t_spec, o_spec]) {
            return pack_status(e);
        }
        let t_slice = unsafe { spec_as_slice(&targets_buf, t_spec) };
        let o_slice = unsafe { spec_as_mut_slice(&out_buf, o_spec) };
        core::bit_voxel::with_world_ref(handle as u64, |w| {
            core::bit_astar::solve_bit_astar(
                w,
                sx,
                sy,
                sz,
                t_slice,
                tc,
                max_nodes,
                max_range,
                accuracy,
                max_fall_dist,
                mob_flags,
                o_slice,
            )
        })
        .unwrap_or_else(pack_status)
    })
}

// ============================================================================
// 3. Compat HBM Radiation (15)
// ============================================================================

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadCreateWorld(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    ffi_guard(0, || compat::hbm_rad::create_world() as jlong)
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadLoadChunk(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    cx: jint,
    cz: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        compat::hbm_rad::with_world(handle as u64, |w| {
            w.load_chunk(cx, cz);
            0
        })
        .unwrap_or(ERR_INVALID_HANDLE)
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadUnloadChunk(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    cx: jint,
    cz: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        compat::hbm_rad::with_world(handle as u64, |w| {
            w.unload_chunk(cx, cz);
            0
        })
        .unwrap_or(ERR_INVALID_HANDLE)
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadGet(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    bx: jint,
    by: jint,
    bz: jint,
) -> jdouble {
    ffi_guard(0.0, || {
        if handle <= 0 {
            return 0.0;
        }
        compat::hbm_rad::with_world_ref(handle as u64, |w| w.get_rad(bx, by, bz)).unwrap_or(0.0)
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadSet(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    bx: jint,
    by: jint,
    bz: jint,
    value: jdouble,
    max_rad: jdouble,
    epsilon: jdouble,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        compat::hbm_rad::with_world(handle as u64, |w| {
            w.set_rad(bx, by, bz, value, max_rad, epsilon);
            0
        })
        .unwrap_or(ERR_INVALID_HANDLE)
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadIncrement(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    bx: jint,
    by: jint,
    bz: jint,
    delta: jdouble,
    cap: jdouble,
    max_rad: jdouble,
    epsilon: jdouble,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        compat::hbm_rad::with_world(handle as u64, |w| {
            w.increment_rad(bx, by, bz, delta, cap, max_rad, epsilon);
            0
        })
        .unwrap_or(ERR_INVALID_HANDLE)
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadDecrement(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    bx: jint,
    by: jint,
    bz: jint,
    delta: jdouble,
    max_rad: jdouble,
    epsilon: jdouble,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        compat::hbm_rad::with_world(handle as u64, |w| {
            w.decrement_rad(bx, by, bz, delta, max_rad, epsilon);
            0
        })
        .unwrap_or(ERR_INVALID_HANDLE)
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadRebuildSection(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    cx: jint,
    sy: jint,
    cz: jint,
    wall_bitset_buf: JByteBuffer<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        let slice = match unsafe { direct_buffer_read(&env, &wall_bitset_buf, 512) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::hbm_rad::with_world(handle as u64, |w| w.rebuild_section(cx, sy, cz, slice)) {
            Ok(Ok(())) => 0,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadStepTick(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    retention_dt: jdouble,
    diffusion_dt: jdouble,
    epsilon: jdouble,
    max_rad: jdouble,
    min_sy: jint,
    max_sy: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        compat::hbm_rad::with_world(handle as u64, |w| {
            w.step_tick(retention_dt, diffusion_dt, epsilon, max_rad, min_sy, max_sy) as jint
        })
        .unwrap_or(ERR_INVALID_HANDLE)
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadClear(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        compat::hbm_rad::with_world(handle as u64, |w| {
            w.clear();
            0
        })
        .unwrap_or(ERR_INVALID_HANDLE)
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadExportChunkMaxima(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    out_buf: JByteBuffer<'_>,
    out_bytes: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if out_bytes < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let slice = if out_bytes == 0 {
            &mut []
        } else {
            match unsafe { direct_buffer_write(&env, &out_buf, out_bytes as usize) } {
                Ok(s) => s,
                Err(e) => return e,
            }
        };
        match compat::hbm_rad::with_world_ref(handle as u64, |w| w.export_chunk_maxima(slice)) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadExportActiveSections(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    out_buf: JByteBuffer<'_>,
    out_bytes: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if out_bytes < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let slice = if out_bytes == 0 {
            &mut []
        } else {
            match unsafe { direct_buffer_write(&env, &out_buf, out_bytes as usize) } {
                Ok(s) => s,
                Err(e) => return e,
            }
        };
        match compat::hbm_rad::with_world_ref(handle as u64, |w| w.export_active_sections(slice)) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadExportPockets(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    filter_chunk: jint,
    cx: jint,
    cz: jint,
    out_buf: JByteBuffer<'_>,
    out_bytes: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if out_bytes < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let slice = if out_bytes == 0 {
            &mut []
        } else {
            match unsafe { direct_buffer_write(&env, &out_buf, out_bytes as usize) } {
                Ok(s) => s,
                Err(e) => return e,
            }
        };
        match compat::hbm_rad::with_world_ref(handle as u64, |w| {
            w.export_pockets(filter_chunk != 0, cx, cz, slice)
        }) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadDrainDirtySections(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    out_buf: JByteBuffer<'_>,
    max_count: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if max_count < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        if max_count == 0 {
            return compat::hbm_rad::with_world(handle as u64, |_| 0).unwrap_or(ERR_INVALID_HANDLE);
        }
        let mc = max_count as usize;
        let Some(bytes) = mc.checked_mul(12) else {
            return ERR_OUTPUT_CAPACITY;
        };
        let slice = match unsafe { direct_buffer_write(&env, &out_buf, bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::hbm_rad::with_world(handle as u64, |w| w.drain_dirty_sections(slice, mc)) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRadMarkAllDirty(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        compat::hbm_rad::with_world(handle as u64, |w| w.mark_all_dirty())
            .unwrap_or(ERR_INVALID_HANDLE)
    })
}

// ============================================================================
// 4. Compat HBM Nuke & VNT (7)
// ============================================================================

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmVntMarch(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    input_buf: JByteBuffer<'_>,
    input_bytes: jint,
    output_buf: JByteBuffer<'_>,
    output_bytes: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if input_bytes <= 0 || output_bytes <= 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let in_spec = match extract_raw_buf(&env, &input_buf, input_bytes as usize, false) {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out_spec = match extract_raw_buf(&env, &output_buf, output_bytes as usize, true) {
            Ok(s) => s,
            Err(e) => return e,
        };
        if let Err(e) = check_no_overlap(&[in_spec, out_spec]) {
            return e;
        }
        let inp = unsafe { spec_as_slice(&input_buf, in_spec) };
        let out = unsafe { spec_as_mut_slice(&output_buf, out_spec) };
        match compat::hbm_nuke::march_vnt_rays(inp, out) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmNukeMk5March(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    input_buf: JByteBuffer<'_>,
    input_bytes: jint,
    output_buf: JByteBuffer<'_>,
    output_bytes: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if input_bytes <= 0 || output_bytes <= 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let in_spec = match extract_raw_buf(&env, &input_buf, input_bytes as usize, false) {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out_spec = match extract_raw_buf(&env, &output_buf, output_bytes as usize, true) {
            Ok(s) => s,
            Err(e) => return e,
        };
        if let Err(e) = check_no_overlap(&[in_spec, out_spec]) {
            return e;
        }
        let inp = unsafe { spec_as_slice(&input_buf, in_spec) };
        let out = unsafe { spec_as_mut_slice(&output_buf, out_spec) };
        match compat::hbm_nuke::march_mk5_rays(inp, out) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmNukeMk5Create(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    ox: jint,
    oy: jint,
    oz: jint,
    strength: jint,
    radius: jint,
    min_x: jint,
    min_y: jint,
    min_z: jint,
    sx: jint,
    sy: jint,
    sz: jint,
    total_rays: jint,
    class_count: jint,
    table_len: jint,
    tables_buf: JByteBuffer<'_>,
) -> jlong {
    ffi_guard(ERR_PANIC_CAUGHT as jlong, || {
        let tables_slice = if class_count > 0 {
            if table_len <= 0 {
                return ERR_INVALID_ARGUMENT as jlong;
            }
            let Some(bytes) = (class_count as usize)
                .checked_mul(table_len as usize)
                .and_then(|v| v.checked_mul(8))
            else {
                return ERR_INVALID_ARGUMENT as jlong;
            };
            match unsafe { direct_buffer_read(&env, &tables_buf, bytes) } {
                Ok(s) => Some(s),
                Err(e) => return e as jlong,
            }
        } else {
            None
        };
        match compat::hbm_nuke::create_mk5_volume(
            ox,
            oy,
            oz,
            strength,
            radius,
            min_x,
            min_y,
            min_z,
            sx,
            sy,
            sz,
            total_rays,
            class_count,
            table_len,
            tables_slice,
        ) {
            Ok(h) => h as jlong,
            Err(e) => e as jlong,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmNukeMk5SetTables(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    class_count: jint,
    table_len: jint,
    tables_buf: JByteBuffer<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if class_count <= 0 || table_len <= 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let Some(bytes) = (class_count as usize)
            .checked_mul(table_len as usize)
            .and_then(|v| v.checked_mul(8))
        else {
            return ERR_INVALID_ARGUMENT;
        };
        let slice = match unsafe { direct_buffer_read(&env, &tables_buf, bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::hbm_nuke::with_mk5(handle as u64, |v| {
            v.set_tables(class_count, table_len, slice)
        }) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmNukeMk5UploadChunk(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    cx: jint,
    cz: jint,
    chunk_min_y: jint,
    chunk_sy: jint,
    chunk_classes_buf: JByteBuffer<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if chunk_sy <= 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let Some(bytes) = (chunk_sy as usize).checked_mul(256) else {
            return ERR_INVALID_ARGUMENT;
        };
        let slice = match unsafe { direct_buffer_read(&env, &chunk_classes_buf, bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::hbm_nuke::with_mk5(handle as u64, |v| {
            v.upload_chunk(cx, cz, chunk_min_y, chunk_sy, slice)
        }) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmNukeMk5StepRays(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    start_ray: jint,
    ray_count: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        match compat::hbm_nuke::with_mk5(handle as u64, |v| v.step_rays(start_ray, ray_count)) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmNukeMk5DrainCarved(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    max_coords: jint,
    out_coords_buf: JByteBuffer<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if max_coords < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        if max_coords == 0 {
            return compat::hbm_nuke::with_mk5(handle as u64, |_| 0).unwrap_or(ERR_INVALID_HANDLE);
        }
        let mc = max_coords as usize;
        let Some(bytes) = mc.checked_mul(12) else {
            return ERR_OUTPUT_CAPACITY;
        };
        let slice = match unsafe { direct_buffer_write(&env, &out_coords_buf, bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::hbm_nuke::with_mk5(handle as u64, |v| v.drain_carved(mc, slice)) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

// ============================================================================
// 5. Compat PipesNPhysics (2), Create OBB (1), FlowingFluids (7)
// ============================================================================

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatPipesGaussianSolve(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    n: jint,
    a_buf: JByteBuffer<'_>,
    b_buf: JByteBuffer<'_>,
    out_x_buf: JByteBuffer<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if n <= 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let nu = n as usize;
        let Some(ab) = nu.checked_mul(nu).and_then(|v| v.checked_mul(8)) else {
            return ERR_INVALID_ARGUMENT;
        };
        let Some(bb) = nu.checked_mul(8) else {
            return ERR_INVALID_ARGUMENT;
        };
        let a_spec = match extract_raw_buf(&env, &a_buf, ab, false) {
            Ok(s) => s,
            Err(e) => return e,
        };
        let b_spec = match extract_raw_buf(&env, &b_buf, bb, false) {
            Ok(s) => s,
            Err(e) => return e,
        };
        let x_spec = match extract_raw_buf(&env, &out_x_buf, bb, true) {
            Ok(s) => s,
            Err(e) => return e,
        };
        if let Err(e) = check_no_overlap(&[a_spec, b_spec, x_spec]) {
            return e;
        }
        let a_slice = unsafe { spec_as_slice(&a_buf, a_spec) };
        let b_slice = unsafe { spec_as_slice(&b_buf, b_spec) };
        let x_slice = unsafe { spec_as_mut_slice(&out_x_buf, x_spec) };
        match compat::pipes_solver::solve_dense_gaussian(nu, a_slice, b_slice, x_slice) {
            Ok(k) => k,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatPipesSolveNetwork(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    in_buf: JByteBuffer<'_>,
    in_bytes: jint,
    out_buf: JByteBuffer<'_>,
    out_bytes: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if in_bytes <= 0 || out_bytes < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let in_spec = match extract_raw_buf(&env, &in_buf, in_bytes as usize, false) {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out_spec = match extract_raw_buf(&env, &out_buf, out_bytes as usize, true) {
            Ok(s) => s,
            Err(e) => return e,
        };
        if let Err(e) = check_no_overlap(&[in_spec, out_spec]) {
            return e;
        }
        let inp = unsafe { spec_as_slice(&in_buf, in_spec) };
        let out = unsafe { spec_as_mut_slice(&out_buf, out_spec) };
        match compat::pipes_solver::solve_network(inp, out) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatCreateCollideMany(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    in_buf: JByteBuffer<'_>,
    in_bytes: jint,
    out_buf: JByteBuffer<'_>,
    out_bytes: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if in_bytes <= 0 || out_bytes <= 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let in_spec = match extract_raw_buf(&env, &in_buf, in_bytes as usize, false) {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out_spec = match extract_raw_buf(&env, &out_buf, out_bytes as usize, true) {
            Ok(s) => s,
            Err(e) => return e,
        };
        if let Err(e) = check_no_overlap(&[in_spec, out_spec]) {
            return e;
        }
        let inp = unsafe { spec_as_slice(&in_buf, in_spec) };
        let out = unsafe { spec_as_mut_slice(&out_buf, out_spec) };
        match compat::obb_voxel::create_collide_many(inp, out) {
            Ok(hit) => hit,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatFFCreateWorld(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    ffi_guard(0, || compat::flowing_fluids::create_world() as jlong)
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatFFBeginTick(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    tick_epoch: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        compat::flowing_fluids::with_world(handle as u64, |w| w.begin_tick(tick_epoch as u32))
            .unwrap_or(ERR_INVALID_HANDLE)
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatFFUploadSection(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    cx: jint,
    sy: jint,
    cz: jint,
    fluid_id: jint,
    tick_epoch: jint,
    voxels_buf: JByteBuffer<'_>,
    out_evicted16: JByteBuffer<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if !(0..=65_535).contains(&fluid_id) {
            return ERR_INVALID_ARGUMENT;
        }
        let v_spec = match extract_raw_buf(&env, &voxels_buf, 4096, false) {
            Ok(s) => s,
            Err(e) => return e,
        };
        let o_spec = match extract_raw_buf(&env, &out_evicted16, 16, true) {
            Ok(s) => s,
            Err(e) => return e,
        };
        if let Err(e) = check_no_overlap(&[v_spec, o_spec]) {
            return e;
        }
        let v_slice = unsafe { spec_as_slice(&voxels_buf, v_spec) };
        let o_slice = unsafe { spec_as_mut_slice(&out_evicted16, o_spec) };
        match compat::flowing_fluids::with_world(handle as u64, |w| {
            w.upload_section(cx, sy, cz, fluid_id as u16, tick_epoch as u32, v_slice)
        }) {
            Ok(Ok(Some((ecx, esy, ecz, efid)))) => {
                write_i32_le(o_slice, 0, ecx);
                write_i32_le(o_slice, 4, esy);
                write_i32_le(o_slice, 8, ecz);
                write_i32_le(o_slice, 12, efid as i32);
                1
            }
            Ok(Ok(None)) => 0,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatFFPatchBatch(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    in_buf: JByteBuffer<'_>,
    count: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if count < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        if count == 0 {
            return compat::flowing_fluids::with_world(handle as u64, |_| 0)
                .unwrap_or(ERR_INVALID_HANDLE);
        }
        let c = count as usize;
        let Some(bytes) = c.checked_mul(compat::flowing_fluids::PATCH_BATCH_RECORD_BYTES) else {
            return ERR_INVALID_ARGUMENT;
        };
        let slice = match unsafe { direct_buffer_read(&env, &in_buf, bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::flowing_fluids::with_world(handle as u64, |w| w.patch_batch(slice, c)) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatFFEvictSection(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    cx: jint,
    sy: jint,
    cz: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        compat::flowing_fluids::with_world(handle as u64, |w| w.evict_section(cx, sy, cz))
            .unwrap_or(ERR_INVALID_HANDLE)
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatFFSolveSlopePacked(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    ox: jint,
    oy: jint,
    oz: jint,
    fluid_id: jint,
    my_amount: jint,
    max_dist: jint,
    must_find_drop: jint,
    perm_index: jint,
) -> jlong {
    ffi_guard(pack_status(ERR_PANIC_CAUGHT), || {
        if handle <= 0 {
            return pack_status(ERR_INVALID_HANDLE);
        }
        if !(0..=65_535).contains(&fluid_id) {
            return pack_status(STATUS_FALLBACK_JAVA);
        }
        compat::flowing_fluids::with_world(handle as u64, |w| {
            w.solve_slope_packed(
                ox,
                oy,
                oz,
                fluid_id as u16,
                my_amount,
                max_dist,
                must_find_drop != 0,
                perm_index,
            )
        })
        .unwrap_or_else(pack_status)
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatFFSolveConnectedPlace(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    ox: jint,
    oy: jint,
    oz: jint,
    fluid_id: jint,
    amount_to_place: jint,
    max_depth: jint,
    flags: jint,
    rng_seed: jlong,
    out_buf: JByteBuffer<'_>,
    out_capacity: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if !(0..=65_535).contains(&fluid_id) || out_capacity < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let cap_recs = out_capacity as usize;
        let Some(buf_bytes) = cap_recs.checked_mul(16).map(|b| b.max(16)) else {
            return ERR_INVALID_ARGUMENT;
        };
        let out = match unsafe { direct_buffer_write(&env, &out_buf, buf_bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        compat::flowing_fluids::with_world(handle as u64, |w| {
            w.solve_connected_place(
                ox,
                oy,
                oz,
                fluid_id as u16,
                amount_to_place,
                max_depth,
                flags,
                rng_seed as u64,
                out,
                cap_recs,
            )
        })
        .unwrap_or(ERR_INVALID_HANDLE)
    })
}
