use criterion::{black_box, criterion_group, criterion_main, Criterion};
use tickrust_native::{compat, core, ffi};

fn bench_core_and_compat_kernels(c: &mut Criterion) {
    c.bench_function("ffi_cpu_features", |b| {
        b.iter(|| black_box(ffi::detect_cpu_features()))
    });

    let stride_cap = 256usize;
    let mut charges_soa = vec![0u8; stride_cap * 32];
    let plane = stride_cap * 8;
    for i in 0..stride_cap {
        ffi::write_f64_le(&mut charges_soa, i * 8, (i as f64) * 1.5);
        ffi::write_f64_le(&mut charges_soa, plane + i * 8, 64.0);
        ffi::write_f64_le(&mut charges_soa, plane * 2 + i * 8, ((i * 7) % 64) as f64);
        ffi::write_f64_le(&mut charges_soa, plane * 3 + i * 8, 1.25);
    }
    c.bench_function("core_potential_soa_256", |b| {
        b.iter(|| {
            black_box(core::potential::eval_potential_soa(
                256,
                stride_cap,
                12.5,
                64.0,
                12.5,
                1.0,
                black_box(&charges_soa),
            ))
        })
    });

    let mut bit_world = core::bit_voxel::BitVoxelWorld::new();
    let mut sec_buf = vec![0u8; core::bit_voxel::BIT_SECTION_BASE_BYTES];
    for lx in 0..16usize {
        for lz in 0..16usize {
            let (w, bit) = core::bit_voxel::BitSection::word_bit(lx, 4, lz);
            let cur = ffi::read_u64_le(&sec_buf, w * 8);
            ffi::write_u64_le(&mut sec_buf, w * 8, cur | bit);
        }
    }
    for cx in -2..=2 {
        for cz in -2..=2 {
            bit_world
                .upload_section(cx, 0, cz, false, &sec_buf)
                .unwrap();
        }
    }
    let mut targets = [0u8; 12];
    ffi::write_i32_le(&mut targets, 0, 24);
    ffi::write_i32_le(&mut targets, 4, 5);
    ffi::write_i32_le(&mut targets, 8, 24);
    let mut astar_out = vec![0u8; 16_384];
    c.bench_function("core_bit_astar_flat_bidir_34", |b| {
        b.iter(|| {
            black_box(core::bit_astar::solve_bit_astar(
                &bit_world,
                0,
                5,
                0,
                black_box(&targets),
                1,
                2048,
                48,
                0,
                3,
                core::bit_astar::MOB_TALL_2,
                &mut astar_out,
            ))
        })
    });

    let mut spawn_secs = [0u8; 12];
    let mut spawn_out = vec![0u8; 16 * 16];
    let mut players = [0u8; 24];
    ffi::write_f64_le(&mut players, 0, 48.0);
    ffi::write_f64_le(&mut players, 8, 5.0);
    ffi::write_f64_le(&mut players, 16, 8.0);
    c.bench_function("core_natural_spawn_section", |b| {
        b.iter(|| {
            black_box(bit_world.natural_spawn_batch(
                black_box(&spawn_secs),
                1,
                black_box(&players),
                1,
                4,
                &mut spawn_out,
                16,
            ))
        })
    });
    let _ = &mut spawn_secs;

    let n = 32usize;
    let mut a_buf = vec![0u8; n * n * 8];
    let mut b_buf = vec![0u8; n * 8];
    let mut x_buf = vec![0u8; n * 8];
    for i in 0..n {
        ffi::write_f64_le(&mut a_buf, (i * n + i) * 8, 10.0);
        if i > 0 {
            ffi::write_f64_le(&mut a_buf, (i * n + i - 1) * 8, -2.0);
        }
        if i + 1 < n {
            ffi::write_f64_le(&mut a_buf, (i * n + i + 1) * 8, -2.0);
        }
        ffi::write_f64_le(&mut b_buf, i * 8, (i + 1) as f64);
    }
    c.bench_function("pipes_gaussian_32x32", |b| {
        b.iter(|| {
            black_box(compat::pipes_solver::solve_dense_gaussian(
                n,
                black_box(&a_buf),
                black_box(&b_buf),
                &mut x_buf,
            ))
        })
    });

    let mut ff_world = compat::flowing_fluids::FFWorldCache::new();
    ff_world.begin_tick(1);
    let mut sec = vec![compat::flowing_fluids::VOXEL_FULL_SOLID; 4096];
    for z in 4..=12 {
        for x in 4..=12 {
            sec[(4 << 8) | (z << 4) | x] = compat::flowing_fluids::VOXEL_SIMPLE_LIQUID | 4;
        }
    }
    sec[(4 << 8) | (8 << 4) | 8] = compat::flowing_fluids::VOXEL_SIMPLE_LIQUID | 5;
    sec[(3 << 8) | (8 << 4) | 11] = compat::flowing_fluids::VOXEL_AIR;
    ff_world.upload_section(0, 0, 0, 1, 1, &sec).unwrap();
    c.bench_function("ff_solve_slope_packed_r4", |b| {
        b.iter(|| black_box(ff_world.solve_slope_packed(8, 4, 8, 1, 5, 4, false, 0)))
    });

    let pn = 64usize;
    let pm = 63usize;
    let mut pn_in = vec![0u8; 24 + pn * 40 + pm * 64];
    let mut pn_out = vec![0u8; pn * 20 + pm * 11];
    ffi::write_i32_le(&mut pn_in, 0, pn as i32);
    ffi::write_i32_le(&mut pn_in, 4, pm as i32);
    ffi::write_f64_le(&mut pn_in, 8, 0.05);
    ffi::write_f64_le(&mut pn_in, 16, 9.8);
    for i in 0..pn {
        let off = 24 + i * 40;
        let h = if i == 0 { 12.0 } else { 2.0 };
        ffi::write_f64_le(&mut pn_in, off, 1.0);
        ffi::write_f64_le(&mut pn_in, off + 8, h);
        ffi::write_f64_le(&mut pn_in, off + 16, 0.0);
        ffi::write_f64_le(&mut pn_in, off + 24, 20.0);
        ffi::write_f64_le(&mut pn_in, off + 32, h);
    }
    for j in 0..pm {
        let off = 24 + pn * 40 + j * 64;
        ffi::write_i32_le(&mut pn_in, off, j as i32);
        ffi::write_i32_le(&mut pn_in, off + 4, (j + 1) as i32);
        ffi::write_i32_le(&mut pn_in, off + 12, 1);
        ffi::write_f64_le(&mut pn_in, off + 16, 2.0);
        ffi::write_f64_le(&mut pn_in, off + 32, f64::NAN);
    }
    c.bench_function("pipes_solve_network_64", |b| {
        b.iter(|| {
            black_box(compat::pipes_solver::solve_network(
                black_box(&pn_in),
                &mut pn_out,
            ))
        })
    });

    let bc = 64usize;
    let mut obb_in = vec![0u8; 160 + bc * 48];
    let mut obb_out = vec![0u8; 88];
    ffi::write_i32_le(&mut obb_in, 0, bc as i32);
    ffi::write_i32_le(&mut obb_in, 4, 1);
    ffi::write_f64_le(&mut obb_in, 8, 0.6);
    ffi::write_f64_le(&mut obb_in, 24, 1.2);
    ffi::write_f64_le(&mut obb_in, 40, 0.3);
    ffi::write_f64_le(&mut obb_in, 48, 0.9);
    ffi::write_f64_le(&mut obb_in, 56, 0.3);
    ffi::write_f64_le(&mut obb_in, 64, 1.0);
    ffi::write_f64_le(&mut obb_in, 96, 1.0);
    ffi::write_f64_le(&mut obb_in, 128, 1.0);
    ffi::write_f64_le(&mut obb_in, 144, -0.2);
    for i in 0..bc {
        let off = i * 8;
        let stride = bc * 8;
        ffi::write_f64_le(&mut obb_in, 160 + off, (i % 8) as f64);
        ffi::write_f64_le(&mut obb_in, 160 + stride + off, 0.0);
        ffi::write_f64_le(&mut obb_in, 160 + stride * 2 + off, (i / 8) as f64);
        ffi::write_f64_le(&mut obb_in, 160 + stride * 3 + off, 0.5);
        ffi::write_f64_le(&mut obb_in, 160 + stride * 4 + off, 0.5);
        ffi::write_f64_le(&mut obb_in, 160 + stride * 5 + off, 0.5);
    }
    c.bench_function("create_collide_many_64", |b| {
        b.iter(|| {
            black_box(compat::obb_voxel::create_collide_many(
                black_box(&obb_in),
                &mut obb_out,
            ))
        })
    });
}

criterion_group!(benches, bench_core_and_compat_kernels);
criterion_main!(benches);
