pub mod arena;
pub mod compat;
pub mod core;
pub mod ffi;
pub mod pool;

use crate::ffi::{
    direct_buffer_read, direct_buffer_write, ffi_guard, pack_status, ABI_VERSION,
    ERR_INVALID_ARGUMENT, ERR_INVALID_HANDLE, ERR_PANIC_CAUGHT, STATUS_FALLBACK_JAVA,
};
use jni::objects::{JByteBuffer, JClass};
use jni::sys::{jdouble, jint, jlong};
use jni::JNIEnv;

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
        core::governor::reset();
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

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreSolveAStar(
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
        let inp = match unsafe { direct_buffer_read(&env, &input_buf, input_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &output_buf, output_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match core::astar::solve_astar(inp, out) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreEntitySpatialPush(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    entity_count: jint,
    input_buf: JByteBuffer<'_>,
    output_buf: JByteBuffer<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if entity_count < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let n = entity_count as usize;
        let Some(in_bytes) = n.checked_mul(core::spatial::ENTITY_RECORD_BYTES) else {
            return ERR_INVALID_ARGUMENT;
        };
        let Some(out_bytes) = n.checked_mul(core::spatial::PUSH_RESULT_BYTES) else {
            return ERR_INVALID_ARGUMENT;
        };
        let inp = match unsafe { direct_buffer_read(&env, &input_buf, in_bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &output_buf, out_bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match core::spatial::solve_entity_push_batch(n, inp, out) {
            Ok(solved) => solved,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreTrackerDiff(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    entity_count: jint,
    player_count: jint,
    entity_buf: JByteBuffer<'_>,
    player_buf: JByteBuffer<'_>,
    bitset_buf: JByteBuffer<'_>,
    out_deltas_buf: JByteBuffer<'_>,
    out_deltas_bytes: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if entity_count < 0 || player_count < 0 || out_deltas_bytes < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let ec = entity_count as usize;
        let pc = player_count as usize;
        let Some(eb) = ec.checked_mul(24) else {
            return ERR_INVALID_ARGUMENT;
        };
        let Some(pb) = pc.checked_mul(24) else {
            return ERR_INVALID_ARGUMENT;
        };
        let Some(bits) = ec.checked_mul(pc).map(|t| t.div_ceil(8)) else {
            return ERR_INVALID_ARGUMENT;
        };
        let e_slice = match unsafe { direct_buffer_read(&env, &entity_buf, eb) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let p_slice = match unsafe { direct_buffer_read(&env, &player_buf, pb) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let bit_slice = match unsafe { direct_buffer_write(&env, &bitset_buf, bits) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out_slice = match unsafe {
            direct_buffer_write(&env, &out_deltas_buf, out_deltas_bytes as usize)
        } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match core::tracker::diff_tracker_visibility(ec, pc, e_slice, p_slice, bit_slice, out_slice)
        {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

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
        let inp = match unsafe { direct_buffer_read(&env, &input_buf, input_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &output_buf, output_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match core::explosion::march_explosion_rays(inp, out) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCorePotentialEval(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    charge_count: jint,
    qx: jdouble,
    qy: jdouble,
    qz: jdouble,
    query_charge: jdouble,
    charges_buf: JByteBuffer<'_>,
) -> jdouble {
    ffi_guard(f64::NAN, || {
        if charge_count < 0 {
            return f64::NAN;
        }
        let cc = charge_count as usize;
        let Some(bytes) = cc.checked_mul(32) else {
            return f64::NAN;
        };
        let slice = match unsafe { direct_buffer_read(&env, &charges_buf, bytes) } {
            Ok(s) => s,
            Err(_) => return f64::NAN,
        };
        core::potential::eval_potential_energy(cc, qx, qy, qz, query_charge, slice)
            .unwrap_or(f64::NAN)
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeTelemetryCreate(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    ffi_guard(0, || core::telemetry::create_store() as jlong)
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeTelemetryRecord(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    samples_buf: JByteBuffer<'_>,
    sample_count: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 || sample_count < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let sc = sample_count as usize;
        let Some(bytes) = sc.checked_mul(16) else {
            return ERR_INVALID_ARGUMENT;
        };
        let slice = match unsafe { direct_buffer_read(&env, &samples_buf, bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match core::telemetry::record_samples(handle as u64, slice, sc) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeTelemetryExportTop(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    max_k: jint,
    out_buf: JByteBuffer<'_>,
    out_bytes: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 || max_k <= 0 || out_bytes <= 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let slice = match unsafe { direct_buffer_write(&env, &out_buf, out_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match core::telemetry::export_top(handle as u64, max_k as usize, slice) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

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
        compat::hbm_rad::with_world(handle as u64, |w| w.get_rad(bx, by, bz)).unwrap_or(0.0)
    })
}

#[no_mangle]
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
        if handle <= 0 || out_bytes <= 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let slice = match unsafe { direct_buffer_write(&env, &out_buf, out_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::hbm_rad::with_world(handle as u64, |w| w.export_chunk_maxima(slice)) {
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
        if handle <= 0 || out_bytes <= 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let slice = match unsafe { direct_buffer_write(&env, &out_buf, out_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::hbm_rad::with_world(handle as u64, |w| w.export_active_sections(slice)) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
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
        let inp = match unsafe { direct_buffer_read(&env, &input_buf, input_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &output_buf, output_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::hbm_nuke::march_mk5_rays(inp, out) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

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
        let inp = match unsafe { direct_buffer_read(&env, &input_buf, input_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &output_buf, output_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::hbm_nuke::march_vnt_rays(inp, out) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmWeightedShareU128(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    amount: jlong,
    share: jlong,
    total: jlong,
    cap: jlong,
) -> jlong {
    ffi_guard(0, || compat::hbm_net::weighted_share_u128(amount, share, total, cap))
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmSolveDebitBatch(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    count: jint,
    total_to_distribute: jlong,
    total_weight: jlong,
    start_cursor: jint,
    shares_buf: JByteBuffer<'_>,
    out_debits_buf: JByteBuffer<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if count < 0 || start_cursor < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let c = count as usize;
        let Some(ib) = c.checked_mul(16) else {
            return ERR_INVALID_ARGUMENT;
        };
        let Some(ob) = c.checked_mul(8) else {
            return ERR_INVALID_ARGUMENT;
        };
        let inp = match unsafe { direct_buffer_read(&env, &shares_buf, ib) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &out_debits_buf, ob) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::hbm_net::solve_debit_batch(
            c,
            total_to_distribute,
            total_weight,
            start_cursor as usize,
            inp,
            out,
        ) {
            Ok(cur) => cur,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeHbmRbmkHeat2D(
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
        let inp = match unsafe { direct_buffer_read(&env, &input_buf, input_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &output_buf, output_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::hbm_rbmk::solve_rbmk_heat_2d(inp, out) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatFloodFill3D(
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
        let inp = match unsafe { direct_buffer_read(&env, &input_buf, input_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &output_buf, output_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::floodfill3d::run_floodfill_3d(inp, out) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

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
        let a_slice = match unsafe { direct_buffer_read(&env, &a_buf, ab) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let b_slice = match unsafe { direct_buffer_read(&env, &b_buf, bb) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let x_slice = match unsafe { direct_buffer_write(&env, &out_x_buf, bb) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::pipes_solver::solve_dense_gaussian(nu, a_slice, b_slice, x_slice) {
            Ok(k) => k,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatPipesSparseCg(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    input_buf: JByteBuffer<'_>,
    input_bytes: jint,
    out_x_buf: JByteBuffer<'_>,
    out_x_bytes: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if input_bytes <= 0 || out_x_bytes <= 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let inp = match unsafe { direct_buffer_read(&env, &input_buf, input_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &out_x_buf, out_x_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::pipes_solver::solve_sparse_cg(inp, out) {
            Ok(iters) => iters,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatNrBatchDda(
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
        let inp = match unsafe { direct_buffer_read(&env, &input_buf, input_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &output_buf, output_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::nr_dda::batch_shielding_dda(inp, out) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatSmogStep2D(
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
        let inp = match unsafe { direct_buffer_read(&env, &input_buf, input_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &output_buf, output_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::smog_stencil::step_smog_2d(inp, out) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatSweptAabbVoxels(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    box_count: jint,
    entity_buf: JByteBuffer<'_>,
    boxes_buf: JByteBuffer<'_>,
    out_buf: JByteBuffer<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if box_count < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        let bc = box_count as usize;
        let Some(bb) = bc.checked_mul(48) else {
            return ERR_INVALID_ARGUMENT;
        };
        let e_slice = match unsafe { direct_buffer_read(&env, &entity_buf, 72) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let b_slice = match unsafe { direct_buffer_read(&env, &boxes_buf, bb) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let o_slice = match unsafe { direct_buffer_write(&env, &out_buf, 24) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::obb_voxel::solve_swept_aabb_voxels(bc, e_slice, b_slice, o_slice) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatMekHeatStep(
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
        let inp = match unsafe { direct_buffer_read(&env, &input_buf, input_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &output_buf, output_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::mek_heat::solve_mek_heat_network(inp, out) {
            Ok(active) => active,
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
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if !(0..=65_535).contains(&fluid_id) {
            return ERR_INVALID_ARGUMENT;
        }
        let slice = match unsafe { direct_buffer_read(&env, &voxels_buf, 4096) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::flowing_fluids::with_world(handle as u64, |w| {
            w.upload_section(cx, sy, cz, fluid_id as u16, tick_epoch as u32, slice)
        }) {
            Ok(Ok(rc)) => rc,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatFFPatchVoxel(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    bx: jint,
    by: jint,
    bz: jint,
    fluid_id: jint,
    encoded_voxel: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if !(0..=65_535).contains(&fluid_id) {
            return ERR_INVALID_ARGUMENT;
        }
        compat::flowing_fluids::with_world(handle as u64, |w| {
            w.patch_voxel(bx, by, bz, fluid_id as u16, (encoded_voxel & 0xFF) as u8)
        })
        .unwrap_or(ERR_INVALID_HANDLE)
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
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCompatFFSolveSlope(
    env: JNIEnv<'_>,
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
    out_meta16: JByteBuffer<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        if !(0..=65_535).contains(&fluid_id) {
            return compat::flowing_fluids::STATUS_FALLBACK_JAVA;
        }
        // Map buffer error away from -1 (which means "no slope direction")
        let meta = match unsafe { direct_buffer_write(&env, &out_meta16, 16) } {
            Ok(s) => s,
            Err(_) => return compat::flowing_fluids::STATUS_FALLBACK_JAVA,
        };
        compat::flowing_fluids::with_world(handle as u64, |w| {
            w.solve_slope(
                ox,
                oy,
                oz,
                fluid_id as u16,
                my_amount,
                max_dist,
                must_find_drop != 0,
                perm_index,
                meta,
            )
        })
        .unwrap_or(ERR_INVALID_HANDLE)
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
        let inp = match unsafe { direct_buffer_read(&env, &in_buf, in_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &out_buf, out_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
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
        let inp = match unsafe { direct_buffer_read(&env, &in_buf, in_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &out_buf, out_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match compat::obb_voxel::create_collide_many(inp, out) {
            Ok(hit) => hit,
            Err(e) => e,
        }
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
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreVoxelCreateWorld(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    ffi_guard(0, || core::voxel_grid::create_world() as jlong)
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreVoxelUploadSection(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    cx: jint,
    sy: jint,
    cz: jint,
    nibbles_buf: JByteBuffer<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if handle <= 0 {
            return ERR_INVALID_HANDLE;
        }
        let slice =
            match unsafe { direct_buffer_read(&env, &nibbles_buf, core::voxel_grid::SECTION_BYTES) }
            {
                Ok(s) => s,
                Err(e) => return e,
            };
        match core::voxel_grid::with_world(handle as u64, |w| w.upload_section(cx, sy, cz, slice)) {
            Ok(Ok(mask)) => mask,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreVoxelPatchBatch(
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
            return core::voxel_grid::with_world(handle as u64, |_| 0)
                .unwrap_or(ERR_INVALID_HANDLE);
        }
        let c = count as usize;
        let Some(bytes) = c.checked_mul(core::voxel_grid::PATCH_RECORD_BYTES) else {
            return ERR_INVALID_ARGUMENT;
        };
        let slice = match unsafe { direct_buffer_read(&env, &in_buf, bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match core::voxel_grid::with_world(handle as u64, |w| w.patch_batch(slice, c)) {
            Ok(Ok(n)) => n,
            Ok(Err(e)) => e,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreVoxelEvictSection(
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
        core::voxel_grid::with_world(handle as u64, |w| w.evict_section(cx, sy, cz))
            .unwrap_or(ERR_INVALID_HANDLE)
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreVoxelRaycastLos(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    x0: jdouble,
    y0: jdouble,
    z0: jdouble,
    x1: jdouble,
    y1: jdouble,
    z1: jdouble,
) -> jlong {
    ffi_guard(pack_status(ERR_PANIC_CAUGHT), || {
        if handle <= 0 {
            return pack_status(ERR_INVALID_HANDLE);
        }
        core::voxel_grid::with_world(handle as u64, |w| w.raycast_los(x0, y0, z0, x1, y1, z1))
            .unwrap_or_else(pack_status)
    })
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreVoxelSolveAStar(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    sx: jint,
    sy: jint,
    sz: jint,
    tx: jint,
    ty: jint,
    tz: jint,
    max_nodes: jint,
    max_range: jint,
    mob_flags: jint,
    out_buf: JByteBuffer<'_>,
    out_bytes: jint,
) -> jlong {
    ffi_guard(pack_status(ERR_PANIC_CAUGHT), || {
        if handle <= 0 {
            return pack_status(ERR_INVALID_HANDLE);
        }
        if out_bytes <= 0 {
            return pack_status(ERR_INVALID_ARGUMENT);
        }
        let out = match unsafe { direct_buffer_write(&env, &out_buf, out_bytes as usize) } {
            Ok(s) => s,
            Err(e) => return pack_status(e),
        };
        core::voxel_grid::with_world(handle as u64, |w| {
            w.solve_astar_grid(sx, sy, sz, tx, ty, tz, max_nodes, max_range, mob_flags, out)
        })
        .unwrap_or_else(pack_status)
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreEntitySpatialMerge(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    in_buf: JByteBuffer<'_>,
    count: jint,
    radius_xz: jdouble,
    radius_y: jdouble,
    out_pairs_buf: JByteBuffer<'_>,
    max_pairs: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if count < 0 || max_pairs < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        if !radius_xz.is_finite() || !radius_y.is_finite() || radius_xz < 0.0 || radius_y < 0.0 {
            return ERR_INVALID_ARGUMENT;
        }
        if count < 2 || max_pairs == 0 {
            return 0;
        }
        let c = count as usize;
        let mp = max_pairs as usize;
        let Some(in_bytes) = c.checked_mul(core::spatial::MERGE_RECORD_BYTES) else {
            return ERR_INVALID_ARGUMENT;
        };
        let Some(out_bytes) = mp.checked_mul(core::spatial::MERGE_PAIR_BYTES) else {
            return ERR_INVALID_ARGUMENT;
        };
        let inp = match unsafe { direct_buffer_read(&env, &in_buf, in_bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        let out = match unsafe { direct_buffer_write(&env, &out_pairs_buf, out_bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match core::spatial::solve_entity_spatial_merge(inp, c, radius_xz, radius_y, out, mp) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreGovernorRecordTick(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    tick_duration_ns: jlong,
    target_mspt: jdouble,
    tier2_start_ms: jdouble,
    tier3_start_ms: jdouble,
    hard_cap_ms: jdouble,
    max_stride: jint,
) -> jlong {
    ffi_guard(core::governor::calm_default_packed(), || {
        core::governor::record_tick(
            tick_duration_ns,
            target_mspt,
            tier2_start_ms,
            tier3_start_ms,
            hard_cap_ms,
            max_stride,
        )
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreGovernorReset(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, core::governor::reset)
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreTelemetryRecordHdr(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    slot_id: jint,
    duration_ns: jlong,
) {
    ffi_guard((), || core::telemetry::record_hdr(slot_id, duration_ns));
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreTelemetryExportHdr(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    out_buf: JByteBuffer<'_>,
    max_slots: jint,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, || {
        if max_slots < 0 {
            return ERR_INVALID_ARGUMENT;
        }
        if max_slots == 0 {
            return 0;
        }
        let slots = (max_slots as usize).min(core::telemetry::HDR_SLOT_COUNT);
        let Some(bytes) = slots.checked_mul(core::telemetry::HDR_EXPORT_RECORD_BYTES) else {
            return ERR_INVALID_ARGUMENT;
        };
        let out = match unsafe { direct_buffer_write(&env, &out_buf, bytes) } {
            Ok(s) => s,
            Err(e) => return e,
        };
        match core::telemetry::export_hdr(out, slots) {
            Ok(n) => n,
            Err(e) => e,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_me_thanhtnt2_tickrust_nativebridge_TickRustNative_nativeCoreTelemetryResetHdr(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jint {
    ffi_guard(ERR_PANIC_CAUGHT, core::telemetry::reset_hdr)
}
