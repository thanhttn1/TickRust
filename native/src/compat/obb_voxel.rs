use crate::ffi::{
    read_f64_le, read_i32_le, write_f64_le, write_i32_le, ERR_CONVERGENCE_OR_SOLVER,
    ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY,
};
use crate::simd;

const MAX_COLLIDE_BOXES: usize = 65_536;
const STEP_PUSH_BIAS: f64 = 1.0078125;

#[derive(Clone, Copy, Default)]
struct Vec3 {
    x: f64,
    y: f64,
    z: f64,
}

impl Vec3 {
    const ZERO: Self = Self {
        x: 0.0,
        y: 0.0,
        z: 0.0,
    };
    const UA0: Self = Self {
        x: 1.0,
        y: 0.0,
        z: 0.0,
    };
    const UA1: Self = Self {
        x: 0.0,
        y: 1.0,
        z: 0.0,
    };
    const UA2: Self = Self {
        x: 0.0,
        y: 0.0,
        z: 1.0,
    };

    #[inline(always)]
    fn new(x: f64, y: f64, z: f64) -> Self {
        Self { x, y, z }
    }

    #[inline(always)]
    fn dot(self, o: Self) -> f64 {
        self.x * o.x + self.y * o.y + self.z * o.z
    }

    #[inline(always)]
    fn cross(self, o: Self) -> Self {
        Self {
            x: self.y * o.z - self.z * o.y,
            y: self.z * o.x - self.x * o.z,
            z: self.x * o.y - self.y * o.x,
        }
    }

    #[inline(always)]
    fn scale(self, s: f64) -> Self {
        Self {
            x: self.x * s,
            y: self.y * s,
            z: self.z * s,
        }
    }

    #[inline(always)]
    fn sub(self, o: Self) -> Self {
        Self {
            x: self.x - o.x,
            y: self.y - o.y,
            z: self.z - o.z,
        }
    }

    #[inline(always)]
    fn length(self) -> f64 {
        (self.x * self.x + self.y * self.y + self.z * self.z).sqrt()
    }

    #[inline(always)]
    fn normalize_mc(self) -> Self {
        let len = self.length();
        if len < 1.0e-4 {
            Self::ZERO
        } else {
            Self {
                x: self.x / len,
                y: self.y / len,
                z: self.z / len,
            }
        }
    }
}

#[inline(always)]
fn java_signum(x: f64) -> f64 {
    if x > 0.0 {
        1.0
    } else if x < 0.0 {
        -1.0
    } else {
        x
    }
}

#[inline(always)]
fn with_signed_epsilon(x: f64) -> f64 {
    x + java_signum(x) * 1.0e-4
}

struct SeparationManifold {
    latest_entry: f64,
    earliest_exit: f64,
    is_discrete: bool,
    collision_x: f64,
    collision_y: f64,
    collision_z: f64,
    step_axis: Vec3,
    step_separation: f64,
    normal_axis: Vec3,
    normal_separation: f64,
    axis: Vec3,
    separation: f64,
}

impl SeparationManifold {
    #[inline(always)]
    fn new(step_axis: Vec3) -> Self {
        Self {
            latest_entry: -1.0,
            earliest_exit: f64::MAX,
            is_discrete: true,
            collision_x: 0.0,
            collision_y: 0.0,
            collision_z: 0.0,
            step_axis,
            step_separation: f64::MAX,
            normal_axis: Vec3::ZERO,
            normal_separation: f64::MAX,
            axis: Vec3::ZERO,
            separation: f64::MAX,
        }
    }

    #[inline(always)]
    fn reset(&mut self) {
        self.axis = Vec3::ZERO;
        self.normal_axis = Vec3::ZERO;
        self.separation = f64::MAX;
        self.step_separation = f64::MAX;
        self.normal_separation = f64::MAX;
        self.latest_entry = -1.0;
        self.earliest_exit = f64::MAX;
        self.is_discrete = true;
    }

    #[inline(always)]
    fn get_time_of_impact(&self) -> f64 {
        if self.latest_entry == -1.0 || self.latest_entry > self.earliest_exit {
            -1.0
        } else {
            self.latest_entry
        }
    }

    #[inline(always)]
    fn separate(
        &mut self,
        axis: Vec3,
        tl: f64,
        r_a: f64,
        r_b: f64,
        motion: f64,
        is_world_axis: bool,
    ) -> bool {
        let distance = tl.abs();
        let sep = distance - (r_a + r_b);
        let discrete = sep <= 0.0;
        if !discrete && java_signum(motion) == java_signum(tl) {
            return true;
        }
        let sign = java_signum(tl);
        let signed_sep = sign * sep.abs();
        if !discrete {
            self.is_discrete = false;
            let abs_sep = signed_sep.abs();
            let abs_mot = motion.abs();
            if abs_sep > abs_mot {
                return true;
            }
            let entry = abs_sep / abs_mot;
            let exit = (sep + r_a.abs() + r_b.abs()) / abs_mot;
            if entry > self.latest_entry {
                self.latest_entry = entry;
            }
            if exit < self.earliest_exit {
                self.earliest_exit = exit;
            }
        }

        if is_world_axis && distance != 0.0 && -sep <= self.normal_separation.abs() {
            self.normal_axis = axis;
            self.normal_separation = signed_sep;
        }

        let dot = self.step_axis.dot(axis);
        if dot != 0.0 && discrete {
            let cross = axis.cross(self.step_axis);
            let step_sep_raw = java_signum(dot) * tl - (r_a + r_b);
            let step_sep = -step_sep_raw;
            if cross.x != 0.0 || cross.y != 0.0 || cross.z != 0.0 {
                let v27 = axis.scale(step_sep_raw);
                let v28 = axis.cross(cross);
                let v29 = self.step_axis.cross(cross);
                let denom = v28.dot(v29);
                if denom.abs() > 1.0e-12 {
                    let v30 = v27.sub(v28.scale(v27.dot(v29) / denom));
                    let len = v30.length();
                    if self.step_separation.abs() > len.abs() && len != 0.0 {
                        self.step_separation = len;
                    }
                }
            } else if self.step_separation.abs() > step_sep {
                self.step_separation = step_sep;
            }
        }

        if distance != 0.0 && -sep <= self.separation.abs() {
            self.axis = axis;
            self.separation = signed_sep;
            let extent_side = if is_world_axis { -r_a } else { -r_b };
            let offset = java_signum(tl) * extent_side - java_signum(signed_sep) * 0.125;
            self.collision_x = axis.x * offset;
            self.collision_y = axis.y * offset;
            self.collision_z = axis.z * offset;
        }

        false
    }
}

pub fn create_collide_many(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    #[cfg(target_arch = "x86_64")]
    if simd::has_avx2_fma() {
        return unsafe { create_collide_many_avx2(input, output) };
    }
    create_collide_many_sse2(input, output)
}

#[inline(always)]
fn create_collide_many_impl(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    if input.len() < 160 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if output.len() < 88 {
        return Err(ERR_OUTPUT_CAPACITY);
    }
    let count_i32 = read_i32_le(input, 0);
    if count_i32 < 0 || (count_i32 as usize) > MAX_COLLIDE_BOXES {
        return Err(ERR_INVALID_ARGUMENT);
    }
    let count = count_i32 as usize;
    let body_bytes = count.checked_mul(48).ok_or(ERR_INVALID_ARGUMENT)?;
    let needed_in = 160usize
        .checked_add(body_bytes)
        .ok_or(ERR_INVALID_ARGUMENT)?;
    if input.len() < needed_in {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let check_surface = read_i32_le(input, 4) != 0;
    let max_up_step = read_f64_le(input, 8);
    let obb_cx = read_f64_le(input, 16);
    let obb_cy = read_f64_le(input, 24);
    let obb_cz = read_f64_le(input, 32);
    let obb_ex = read_f64_le(input, 40);
    let obb_ey = read_f64_le(input, 48);
    let obb_ez = read_f64_le(input, 56);
    let m00 = read_f64_le(input, 64);
    let m01 = read_f64_le(input, 72);
    let m02 = read_f64_le(input, 80);
    let m10 = read_f64_le(input, 88);
    let m11 = read_f64_le(input, 96);
    let m12 = read_f64_le(input, 104);
    let m20 = read_f64_le(input, 112);
    let m21 = read_f64_le(input, 120);
    let m22 = read_f64_le(input, 128);
    let mot_x = read_f64_le(input, 136);
    let mot_y = read_f64_le(input, 144);
    let mot_z = read_f64_le(input, 152);

    // Validate all header floats finite (TR-AUD-027)
    if !max_up_step.is_finite()
        || !obb_cx.is_finite()
        || !obb_cy.is_finite()
        || !obb_cz.is_finite()
        || !obb_ex.is_finite()
        || !obb_ey.is_finite()
        || !obb_ez.is_finite()
        || !m00.is_finite()
        || !m01.is_finite()
        || !m02.is_finite()
        || !m10.is_finite()
        || !m11.is_finite()
        || !m12.is_finite()
        || !m20.is_finite()
        || !m21.is_finite()
        || !m22.is_finite()
        || !mot_x.is_finite()
        || !mot_y.is_finite()
        || !mot_z.is_finite()
    {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let a00 = m00.abs();
    let a01 = m01.abs();
    let a02 = m02.abs();
    let a10 = m10.abs();
    let a11 = m11.abs();
    let a12 = m12.abs();
    let a20 = m20.abs();
    let a21 = m21.abs();
    let a22 = m22.abs();

    let max_axis_x = (a00 + a01 + a02) * obb_ex + 0.5;
    let max_axis_y = (a10 + a11 + a12) * obb_ey + 0.5;
    let max_axis_z = (a20 + a21 + a22) * obb_ez + 0.5;

    let stride = count * 8;
    let cx_base = 160usize;
    let cy_base = cx_base + stride;
    let cz_base = cy_base + stride;
    let ex_base = cz_base + stride;
    let ey_base = ex_base + stride;
    let ez_base = ey_base + stride;

    let target_x = obb_cx + mot_x;
    let target_y = obb_cy + mot_y;
    let target_z = obb_cz + mot_z;

    let mut candidates: Vec<[f64; 6]> = Vec::new();
    for i in 0..count {
        let off = i * 8;
        let cx = read_f64_le(input, cx_base + off);
        let cy = read_f64_le(input, cy_base + off);
        let cz = read_f64_le(input, cz_base + off);
        let ex = read_f64_le(input, ex_base + off);
        let ey = read_f64_le(input, ey_base + off);
        let ez = read_f64_le(input, ez_base + off);
        if !cx.is_finite()
            || !cy.is_finite()
            || !cz.is_finite()
            || !ex.is_finite()
            || !ey.is_finite()
            || !ez.is_finite()
        {
            return Err(ERR_INVALID_ARGUMENT);
        }
        if (target_x - cx).abs() > ex + max_axis_x
            || (target_y - cy).abs() > ey + max_axis_y
            || (target_z - cz).abs() > ez + max_axis_z
        {
            continue;
        }
        candidates.push([cx, cy, cz, ex, ey, ez]);
    }

    if candidates.is_empty() {
        write_i32_le(output, 0, 0);
        write_i32_le(output, 4, 0);
        for off in (8..80).step_by(8) {
            write_f64_le(output, off, 0.0);
        }
        write_f64_le(output, 80, 1.0);
        return Ok(0);
    }

    let u_b0 = Vec3::new(m00, m10, m20).normalize_mc();
    let u_b1 = Vec3::new(m01, m11, m21).normalize_mc();
    let u_b2 = Vec3::new(m02, m12, m22).normalize_mc();

    let mot_tx = mot_x * m00 + mot_y * m10 + mot_z * m20;
    let mot_ty = mot_x * m01 + mot_y * m11 + mot_z * m21;
    let mot_tz = mot_x * m02 + mot_y * m12 + mot_z * m22;

    let obb_proj_x = a00 * obb_ex + a01 * obb_ey + a02 * obb_ez;
    let obb_proj_y = a10 * obb_ex + a11 * obb_ey + a12 * obb_ez;
    let obb_proj_z = a20 * obb_ex + a21 * obb_ey + a22 * obb_ez;

    let mut resp_x = 0.0f64;
    let mut resp_y = 0.0f64;
    let mut resp_z = 0.0f64;
    let mut loc_x = 0.0f64;
    let mut loc_y = 0.0f64;
    let mut loc_z = 0.0f64;
    let mut norm_x = 0.0f64;
    let mut norm_y = 0.0f64;
    let mut norm_z = 0.0f64;
    let mut surface_collision = false;
    let mut temporal_response = 1.0f64;
    let mut any_hit = false;

    let mut manifold = SeparationManifold::new(u_b1);

    for first_pass in [true, false] {
        let second_pass = !first_pass || !check_surface;
        if first_pass && !check_surface {
            continue;
        }
        for c in &candidates {
            let tx = obb_cx + resp_x - c[0];
            let ty = obb_cy + resp_y - c[1];
            let tz = obb_cz + resp_z - c[2];
            let bx = c[3];
            let by = c[4];
            let bz = c[5];

            manifold.reset();
            if manifold.separate(Vec3::UA0, tx, bx, obb_proj_x, mot_x, true)
                || manifold.separate(Vec3::UA1, ty, by, obb_proj_y, mot_y, true)
                || manifold.separate(Vec3::UA2, tz, bz, obb_proj_z, mot_z, true)
            {
                continue;
            }

            let t_lx = tx * m00 + ty * m10 + tz * m20;
            let t_ly = tx * m01 + ty * m11 + tz * m21;
            let t_lz = tx * m02 + ty * m12 + tz * m22;

            if manifold.separate(
                u_b0,
                t_lx,
                bx * a00 + by * a10 + bz * a20,
                obb_ex,
                mot_tx,
                false,
            ) || manifold.separate(
                u_b1,
                t_ly,
                bx * a01 + by * a11 + bz * a21,
                obb_ey,
                mot_ty,
                false,
            ) || manifold.separate(
                u_b2,
                t_lz,
                bx * a02 + by * a12 + bz * a22,
                obb_ez,
                mot_tz,
                false,
            ) {
                continue;
            }

            any_hit = true;
            if second_pass && !surface_collision {
                surface_collision = true;
            }

            let mut toi = manifold.get_time_of_impact();
            let is_continuous = toi > 0.0 && toi < 1.0;

            if !is_continuous && manifold.is_discrete {
                if manifold.step_separation <= max_up_step {
                    let s = with_signed_epsilon(manifold.step_separation);
                    resp_x += manifold.step_axis.x * s;
                    resp_y += manifold.step_axis.y * s;
                    resp_z += manifold.step_axis.z * s;
                } else {
                    let s = with_signed_epsilon(manifold.separation);
                    resp_x += manifold.axis.x * s;
                    resp_y += manifold.axis.y * s;
                    resp_z += manifold.axis.z * s;
                }
                toi = 0.0;
            }

            if toi >= 0.0 && temporal_response > toi {
                let s = with_signed_epsilon(manifold.normal_separation);
                norm_x = manifold.normal_axis.x * s;
                norm_y = manifold.normal_axis.y * s;
                norm_z = manifold.normal_axis.z * s;
                loc_x = manifold.collision_x;
                loc_y = manifold.collision_y;
                loc_z = manifold.collision_z;
            }

            if is_continuous && temporal_response > toi {
                temporal_response = toi;
            }
        }

        if second_pass {
            break;
        }
        let no_temporal = temporal_response == 1.0;
        let no_vertical = resp_y == 0.0;
        if no_vertical && no_temporal {
            break;
        }
        resp_x *= STEP_PUSH_BIAS;
        resp_z *= STEP_PUSH_BIAS;
    }

    if !resp_x.is_finite()
        || !resp_y.is_finite()
        || !resp_z.is_finite()
        || !norm_x.is_finite()
        || !norm_y.is_finite()
        || !norm_z.is_finite()
        || !loc_x.is_finite()
        || !loc_y.is_finite()
        || !loc_z.is_finite()
        || !temporal_response.is_finite()
    {
        return Err(ERR_CONVERGENCE_OR_SOLVER);
    }

    write_i32_le(output, 0, i32::from(surface_collision));
    write_i32_le(output, 4, 0);
    write_f64_le(output, 8, resp_x);
    write_f64_le(output, 16, resp_y);
    write_f64_le(output, 24, resp_z);
    write_f64_le(output, 32, norm_x);
    write_f64_le(output, 40, norm_y);
    write_f64_le(output, 48, norm_z);
    write_f64_le(output, 56, loc_x);
    write_f64_le(output, 64, loc_y);
    write_f64_le(output, 72, loc_z);
    write_f64_le(output, 80, temporal_response);

    Ok(i32::from(any_hit))
}

pub fn create_collide_many_sse2(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    create_collide_many_impl(input, output)
}

/// # Safety
/// Caller must verify AVX2 and FMA support via `simd::has_avx2_fma()`.
#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2", enable = "fma")]
pub unsafe fn create_collide_many_avx2(input: &[u8], output: &mut [u8]) -> Result<i32, i32> {
    create_collide_many_impl(input, output)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[allow(clippy::too_many_arguments)]
    fn pack_create_collide(
        check_surface: bool,
        max_up_step: f64,
        obb_c: [f64; 3],
        obb_e: [f64; 3],
        m: [f64; 9],
        mot: [f64; 3],
        boxes: &[[f64; 6]],
    ) -> Vec<u8> {
        let count = boxes.len();
        let mut buf = vec![0u8; 160 + count * 48];
        write_i32_le(&mut buf, 0, count as i32);
        write_i32_le(&mut buf, 4, i32::from(check_surface));
        write_f64_le(&mut buf, 8, max_up_step);
        for (i, &v) in obb_c.iter().enumerate() {
            write_f64_le(&mut buf, 16 + i * 8, v);
        }
        for (i, &v) in obb_e.iter().enumerate() {
            write_f64_le(&mut buf, 40 + i * 8, v);
        }
        for (i, &v) in m.iter().enumerate() {
            write_f64_le(&mut buf, 64 + i * 8, v);
        }
        for (i, &v) in mot.iter().enumerate() {
            write_f64_le(&mut buf, 136 + i * 8, v);
        }
        let stride = count * 8;
        for (i, b) in boxes.iter().enumerate() {
            let off = i * 8;
            write_f64_le(&mut buf, 160 + off, b[0]);
            write_f64_le(&mut buf, 160 + stride + off, b[1]);
            write_f64_le(&mut buf, 160 + stride * 2 + off, b[2]);
            write_f64_le(&mut buf, 160 + stride * 3 + off, b[3]);
            write_f64_le(&mut buf, 160 + stride * 4 + off, b[4]);
            write_f64_le(&mut buf, 160 + stride * 5 + off, b[5]);
        }
        buf
    }

    #[test]
    fn create_collide_many_step_up_surface_and_continuous_toi() {
        let ident = [1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0];
        let mut out = vec![0u8; 88];

        let inp_miss = pack_create_collide(
            true,
            0.6,
            [0.0, 10.0, 0.0],
            [0.3, 0.9, 0.3],
            ident,
            [0.0, -0.1, 0.0],
            &[[50.0, 0.0, 50.0, 0.5, 0.5, 0.5]],
        );
        assert_eq!(create_collide_many(&inp_miss, &mut out).unwrap(), 0);
        assert_eq!(read_i32_le(&out, 0), 0);
        assert_eq!(read_f64_le(&out, 80), 1.0);

        let inp_step = pack_create_collide(
            false,
            0.6,
            [0.0, 1.2, 0.0],
            [0.3, 0.9, 0.3],
            ident,
            [0.0, 0.0, 0.0],
            &[[0.0, 0.0, 0.0, 0.5, 0.5, 0.5]],
        );
        assert_eq!(create_collide_many(&inp_step, &mut out).unwrap(), 1);
        assert!((read_f64_le(&out, 16) - (0.2 + 1.0e-4)).abs() < 1e-9);

        let inp_cont = pack_create_collide(
            true,
            0.6,
            [0.0, 2.0, 0.0],
            [0.3, 0.9, 0.3],
            ident,
            [0.0, -1.2, 0.0],
            &[[0.0, 0.0, 0.0, 0.5, 0.5, 0.5]],
        );
        assert_eq!(create_collide_many(&inp_cont, &mut out).unwrap(), 1);
        assert!((read_f64_le(&out, 80) - 0.5).abs() < 1e-9);
    }

    #[test]
    fn create_collide_many_rejects_nan_inputs_and_avx2_matches_sse2() {
        let ident = [1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0];
        let mut out_a = vec![0u8; 88];
        let mut out_b = vec![0u8; 88];

        let bad_mat = [f64::NAN, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0];
        let inp_nan_mat = pack_create_collide(
            true,
            0.6,
            [0.0, 1.2, 0.0],
            [0.3, 0.9, 0.3],
            bad_mat,
            [0.0, 0.0, 0.0],
            &[[0.0, 0.0, 0.0, 0.5, 0.5, 0.5]],
        );
        assert_eq!(
            create_collide_many(&inp_nan_mat, &mut out_a),
            Err(ERR_INVALID_ARGUMENT)
        );

        let inp_nan_box = pack_create_collide(
            true,
            0.6,
            [0.0, 1.2, 0.0],
            [0.3, 0.9, 0.3],
            ident,
            [0.0, 0.0, 0.0],
            &[[0.0, f64::NAN, 0.0, 0.5, 0.5, 0.5]],
        );
        assert_eq!(
            create_collide_many(&inp_nan_box, &mut out_a),
            Err(ERR_INVALID_ARGUMENT)
        );

        // AVX2 vs SSE2 parity across 2,000 rotated OBB collision trials
        let mut seed = 0x94D0_49BB_1331_11EBu64;
        let mut next_f = || -> f64 {
            seed = seed
                .wrapping_mul(6364136223846793005)
                .wrapping_add(1442695040888963407);
            ((seed >> 11) as f64) * (1.0 / ((1u64 << 53) as f64))
        };
        for _ in 0..2_000 {
            let ang = next_f() * std::f64::consts::TAU;
            let (s, c) = ang.sin_cos();
            let rot = [c, 0.0, s, 0.0, 1.0, 0.0, -s, 0.0, c];
            let inp = pack_create_collide(
                true,
                0.6,
                [next_f() - 0.5, 0.8 + next_f(), next_f() - 0.5],
                [0.3, 0.9, 0.3],
                rot,
                [next_f() - 0.5, -next_f(), next_f() - 0.5],
                &[
                    [0.0, 0.0, 0.0, 0.5, 0.5, 0.5],
                    [1.0, 0.5, 0.0, 0.5, 0.5, 0.5],
                ],
            );
            let r_sse = create_collide_many_sse2(&inp, &mut out_a).unwrap();
            #[cfg(target_arch = "x86_64")]
            if simd::has_avx2_fma() {
                let r_avx = unsafe { create_collide_many_avx2(&inp, &mut out_b).unwrap() };
                assert_eq!(r_avx, r_sse);
                assert_eq!(read_i32_le(&out_b, 0), read_i32_le(&out_a, 0));
                for off in (8..=80).step_by(8) {
                    let va = read_f64_le(&out_a, off);
                    let vb = read_f64_le(&out_b, off);
                    assert!((va - vb).abs() <= 1e-12, "off={off} sse={va} avx={vb}");
                }
            }
        }
    }
}
