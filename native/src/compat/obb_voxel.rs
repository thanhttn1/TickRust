use crate::ffi::{read_f64_le, write_f64_le, ERR_INVALID_ARGUMENT, ERR_OUTPUT_CAPACITY};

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
}
