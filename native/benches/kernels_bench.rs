use criterion::{black_box, criterion_group, criterion_main, Criterion};
use tickrust_native::{compat, core, ffi};

fn bench_core_and_compat_kernels(c: &mut Criterion) {
    c.bench_function("ffi_cpu_features", |b| {
        b.iter(|| black_box(ffi::detect_cpu_features()))
    });

    let mut charges = vec![0u8; 256 * 32];
    for i in 0..256 {
        ffi::write_f64_le(&mut charges, i * 32, (i as f64) * 1.5);
        ffi::write_f64_le(&mut charges, i * 32 + 8, 64.0);
        ffi::write_f64_le(&mut charges, i * 32 + 16, ((i * 7) % 64) as f64);
        ffi::write_f64_le(&mut charges, i * 32 + 24, 1.25);
    }
    c.bench_function("core_potential_256_charges", |b| {
        b.iter(|| {
            black_box(core::potential::eval_potential_energy(
                256,
                12.5,
                64.0,
                12.5,
                1.0,
                black_box(&charges),
            ))
        })
    });

    c.bench_function("hbm_weighted_share_u128", |b| {
        b.iter(|| {
            black_box(compat::hbm_net::weighted_share_u128(
                black_box(9_000_000_000_000),
                black_box(333_333_333),
                black_box(1_000_000_000),
                black_box(5_000_000_000_000),
            ))
        })
    });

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

    let mn = 64usize;
    let me = 63usize;
    let mut mek_in = vec![0u8; 8 + mn * 40 + me * 8];
    let mut mek_out = vec![0u8; 16 + mn * 8];
    ffi::write_i32_le(&mut mek_in, 0, mn as i32);
    ffi::write_i32_le(&mut mek_in, 4, me as i32);
    for i in 0..mn {
        let off = 8 + i * 40;
        ffi::write_f64_le(&mut mek_in, off, if i == 0 { 1200.0 } else { 300.0 });
        ffi::write_f64_le(&mut mek_in, off + 8, 1.0);
        ffi::write_f64_le(&mut mek_in, off + 16, 2.0);
        ffi::write_f64_le(&mut mek_in, off + 24, 50.0);
        ffi::write_f64_le(&mut mek_in, off + 32, 300.0);
    }
    for k in 0..me {
        let off = 8 + mn * 40 + k * 8;
        ffi::write_i32_le(&mut mek_in, off, k as i32);
        ffi::write_i32_le(&mut mek_in, off + 4, (k + 1) as i32);
    }
    c.bench_function("mek_heat_64_nodes", |b| {
        b.iter(|| {
            black_box(compat::mek_heat::solve_mek_heat_network(
                black_box(&mek_in),
                &mut mek_out,
            ))
        })
    });
}

criterion_group!(benches, bench_core_and_compat_kernels);
criterion_main!(benches);
