use crate::ffi::{
    read_f64_le, read_i32_le, write_f64_le, write_i32_le, ERR_INVALID_ARGUMENT,
    ERR_OUTPUT_CAPACITY,
};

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

    #[inline]
    fn new(x: f64, y: f64, z: f64) -> Self {
        Self { x, y, z }
    }

    #[inline]
    fn dot(self, o: Self) -> f64 {
        self.x * o.x + self.y * o.y + self.z * o.z
    }

    #[inline]
    fn cross(self, o: Self) -> Self {
        Self {
            x: self.y * o.z - self.z * o.y,
            y: self.z * o.x - self.x * o.z,
            z: self.x * o.y - self.y * o.x,
        }
    }

    #[inline]
    fn scale(self, s: f64) -> Self {
        Self {
            x: self.x * s,
            y: self.y * s,
            z: self.z * s,
        }
    }

    #[inline]
    fn sub(self, o: Self) -> Self {
        Self {
            x: self.x - o.x,
            y: self.y - o.y,
            z: self.z - o.z,
        }
    }

    #[inline]
    fn length(self) -> f64 {
        (self.x * self.x + self.y * self.y + self.z * self.z).sqrt()
    }

    #[inline]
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

// java.lang.Math.signum: 0.0 -> 0.0
#[inline]
fn java_signum(x: f64) -> f64 {
    if x > 0.0 {
        1.0
    } else if x < 0.0 {
        -1.0
    } else {
        x
    }
}

#[inline]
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
    #[inline]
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

    #[inline]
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

    #[inline]
    fn get_time_of_impact(&self) -> f64 {
        if self.latest_entry == -1.0 || self.latest_entry > self.earliest_exit {
            -1.0
        } else {
            self.latest_entry
        }
    }

    #[inline]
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
                let v30 = v27.sub(v28.scale(v27.dot(v29) / v28.dot(v29)));
                let len = v30.length();
                if self.step_separation.abs() > len.abs() && len != 0.0 {
                    self.step_separation = len;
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

    if !obb_cx.is_finite()
        || !obb_cy.is_finite()
        || !obb_cz.is_finite()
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
        let ex = read_f64_le(input, ex_base + off);
        if (target_x - cx).abs() > ex + max_axis_x {
            continue;
        }
        let cy = read_f64_le(input, cy_base + off);
        let ey = read_f64_le(input, ey_base + off);
        if (target_y - cy).abs() > ey + max_axis_y {
            continue;
        }
        let cz = read_f64_le(input, cz_base + off);
        let ez = read_f64_le(input, ez_base + off);
        if (target_z - cz).abs() > ez + max_axis_z {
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

pub fn solve_swept_aabb_voxels(
    box_count: usize,
    entity_buf: &[u8],
    boxes_buf: &[u8],
    out_buf: &mut [u8],
) -> Result<i32, i32> {
    if entity_buf.len() < 72 {
        return Err(ERR_INVALID_ARGUMENT);
    }
    if out_buf.len() < 24 {
        return Err(ERR_OUTPUT_CAPACITY);
    }
    let needed_boxes = box_count.checked_mul(48).ok_or(ERR_INVALID_ARGUMENT)?;
    if boxes_buf.len() < needed_boxes {
        return Err(ERR_INVALID_ARGUMENT);
    }

    let mut min_x = read_f64_le(entity_buf, 0);
    let mut min_y = read_f64_le(entity_buf, 8);
    let mut min_z = read_f64_le(entity_buf, 16);
    let mut max_x = read_f64_le(entity_buf, 24);
    let mut max_y = read_f64_le(entity_buf, 32);
    let mut max_z = read_f64_le(entity_buf, 40);
    let mut dx = read_f64_le(entity_buf, 48);
    let mut dy = read_f64_le(entity_buf, 56);
    let mut dz = read_f64_le(entity_buf, 64);

    if !min_x.is_finite() || !dx.is_finite() || !dy.is_finite() || !dz.is_finite() {
        return Err(ERR_INVALID_ARGUMENT);
    }

    const EPS: f64 = 1.0e-7;

    if dy != 0.0 {
        for i in 0..box_count {
            let off = i * 48;
            let bx0 = read_f64_le(boxes_buf, off);
            let by0 = read_f64_le(boxes_buf, off + 8);
            let bz0 = read_f64_le(boxes_buf, off + 16);
            let bx1 = read_f64_le(boxes_buf, off + 24);
            let by1 = read_f64_le(boxes_buf, off + 32);
            let bz1 = read_f64_le(boxes_buf, off + 40);
            if max_x > bx0 + EPS && min_x < bx1 - EPS && max_z > bz0 + EPS && min_z < bz1 - EPS {
                if dy > 0.0 && max_y <= by0 + EPS {
                    let gap = by0 - max_y;
                    if gap < dy {
                        dy = gap;
                    }
                } else if dy < 0.0 && min_y >= by1 - EPS {
                    let gap = by1 - min_y;
                    if gap > dy {
                        dy = gap;
                    }
                }
            }
        }
        min_y += dy;
        max_y += dy;
    }

    let z_first = dx.abs() < dz.abs();
    let resolve_x = |dx: &mut f64, min_x: &mut f64, max_x: &mut f64, min_y: f64, max_y: f64, min_z: f64, max_z: f64| {
        if *dx == 0.0 {
            return;
        }
        for i in 0..box_count {
            let off = i * 48;
            let bx0 = read_f64_le(boxes_buf, off);
            let by0 = read_f64_le(boxes_buf, off + 8);
            let bz0 = read_f64_le(boxes_buf, off + 16);
            let bx1 = read_f64_le(boxes_buf, off + 24);
            let by1 = read_f64_le(boxes_buf, off + 32);
            let bz1 = read_f64_le(boxes_buf, off + 40);
            if max_y > by0 + EPS && min_y < by1 - EPS && max_z > bz0 + EPS && min_z < bz1 - EPS {
                if *dx > 0.0 && *max_x <= bx0 + EPS {
                    let gap = bx0 - *max_x;
                    if gap < *dx {
                        *dx = gap;
                    }
                } else if *dx < 0.0 && *min_x >= bx1 - EPS {
                    let gap = bx1 - *min_x;
                    if gap > *dx {
                        *dx = gap;
                    }
                }
            }
        }
        *min_x += *dx;
        *max_x += *dx;
    };

    let resolve_z = |dz: &mut f64, min_z: &mut f64, max_z: &mut f64, min_x: f64, max_x: f64, min_y: f64, max_y: f64| {
        if *dz == 0.0 {
            return;
        }
        for i in 0..box_count {
            let off = i * 48;
            let bx0 = read_f64_le(boxes_buf, off);
            let by0 = read_f64_le(boxes_buf, off + 8);
            let bz0 = read_f64_le(boxes_buf, off + 16);
            let bx1 = read_f64_le(boxes_buf, off + 24);
            let by1 = read_f64_le(boxes_buf, off + 32);
            let bz1 = read_f64_le(boxes_buf, off + 40);
            if max_x > bx0 + EPS && min_x < bx1 - EPS && max_y > by0 + EPS && min_y < by1 - EPS {
                if *dz > 0.0 && *max_z <= bz0 + EPS {
                    let gap = bz0 - *max_z;
                    if gap < *dz {
                        *dz = gap;
                    }
                } else if *dz < 0.0 && *min_z >= bz1 - EPS {
                    let gap = bz1 - *min_z;
                    if gap > *dz {
                        *dz = gap;
                    }
                }
            }
        }
        *min_z += *dz;
        *max_z += *dz;
    };

    if z_first {
        resolve_z(&mut dz, &mut min_z, &mut max_z, min_x, max_x, min_y, max_y);
        resolve_x(&mut dx, &mut min_x, &mut max_x, min_y, max_y, min_z, max_z);
    } else {
        resolve_x(&mut dx, &mut min_x, &mut max_x, min_y, max_y, min_z, max_z);
        resolve_z(&mut dz, &mut min_z, &mut max_z, min_x, max_x, min_y, max_y);
    }

    write_f64_le(out_buf, 0, dx);
    write_f64_le(out_buf, 8, dy);
    write_f64_le(out_buf, 16, dz);
    Ok(1)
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
    fn swept_aabb_lands_on_floor_and_stops_at_wall() {
        let mut e = vec![0u8; 72];
        write_f64_le(&mut e, 0, 0.2);
        write_f64_le(&mut e, 8, 1.5);
        write_f64_le(&mut e, 16, 0.2);
        write_f64_le(&mut e, 24, 0.8);
        write_f64_le(&mut e, 32, 3.3);
        write_f64_le(&mut e, 40, 0.8);
        write_f64_le(&mut e, 48, 1.0);
        write_f64_le(&mut e, 56, -1.0);
        write_f64_le(&mut e, 64, 0.0);

        let mut boxes = vec![0u8; 2 * 48];
        write_f64_le(&mut boxes, 24, 2.0);
        write_f64_le(&mut boxes, 32, 1.0);
        write_f64_le(&mut boxes, 40, 1.0);
        write_f64_le(&mut boxes, 48, 1.0);
        write_f64_le(&mut boxes, 56, 1.0);
        write_f64_le(&mut boxes, 64, 0.0);
        write_f64_le(&mut boxes, 72, 2.0);
        write_f64_le(&mut boxes, 80, 3.0);
        write_f64_le(&mut boxes, 88, 1.0);

        let mut out = vec![0u8; 24];
        assert_eq!(solve_swept_aabb_voxels(2, &e, &boxes, &mut out).unwrap(), 1);
        assert!((read_f64_le(&out, 8) - (-0.5)).abs() < 1e-9, "Should stop on floor y=1.0");
        assert!((read_f64_le(&out, 0) - 0.2).abs() < 1e-9, "Should stop at wall x=1.0");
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
        assert_eq!(read_i32_le(&out, 0), 1);
        assert!((read_f64_le(&out, 16) - (0.2 + 1.0e-4)).abs() < 1e-9);
        assert_eq!(read_f64_le(&out, 80), 1.0);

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
        assert_eq!(read_i32_le(&out, 0), 1);
        assert!((read_f64_le(&out, 80) - 0.5).abs() < 1e-9);
        assert!((read_f64_le(&out, 40) - (0.6 + 1.0e-4)).abs() < 1e-9);

        let inp_2pass = pack_create_collide(
            true,
            0.5,
            [0.6, 1.1, 0.0],
            [0.3, 0.9, 0.3],
            ident,
            [0.0, -0.5, 0.0],
            &[
                [0.0, 0.0, 0.0, 0.5, 0.5, 0.5],
                [1.0, 1.5, 0.0, 0.5, 0.5, 0.5],
            ],
        );
        assert_eq!(create_collide_many(&inp_2pass, &mut out).unwrap(), 1);
        assert!(read_f64_le(&out, 16) > 0.0);
        assert!(read_f64_le(&out, 8).abs() > 0.0);

        let c = std::f64::consts::FRAC_1_SQRT_2;
        let rot_y45 = [c, 0.0, c, 0.0, 1.0, 0.0, -c, 0.0, c];
        let inp_rot = pack_create_collide(
            false,
            0.5,
            [0.0, 1.25, 0.0],
            [0.4, 0.8, 0.4],
            rot_y45,
            [0.0, 0.0, 0.0],
            &[[0.0, 0.0, 0.0, 0.5, 0.5, 0.5]],
        );
        assert_eq!(create_collide_many(&inp_rot, &mut out).unwrap(), 1);
        assert!((read_f64_le(&out, 16) - (0.05 + 1.0e-4)).abs() < 1e-9);

        let inp_empty = pack_create_collide(
            true,
            0.6,
            [0.0, 0.0, 0.0],
            [0.3, 0.9, 0.3],
            ident,
            [0.0, -0.5, 0.0],
            &[],
        );
        assert_eq!(create_collide_many(&inp_empty, &mut out).unwrap(), 0);
        assert_eq!(read_f64_le(&out, 80), 1.0);

        let inp_wall = pack_create_collide(
            false,
            0.5,
            [0.7, 0.0, 0.0],
            [0.3, 0.9, 0.3],
            ident,
            [0.0, 0.0, 0.0],
            &[[0.0, 0.0, 0.0, 0.5, 1.0, 0.5]],
        );
        assert_eq!(create_collide_many(&inp_wall, &mut out).unwrap(), 1);
        assert!((read_f64_le(&out, 8) - (0.1 + 1.0e-4)).abs() < 1e-9);
        assert_eq!(read_f64_le(&out, 16), 0.0);
    }
}
