package me.thanhtnt2.tickrust.compat.create;

import com.simibubi.create.foundation.collision.CollisionList;
import com.simibubi.create.foundation.collision.ContinuousOBBCollider;
import com.simibubi.create.foundation.collision.Matrix3d;
import com.simibubi.create.foundation.collision.OrientedBB;
import me.thanhtnt2.tickrust.nativebridge.DirectBufferPool;
import me.thanhtnt2.tickrust.nativebridge.NativeBridgeLoader;
import me.thanhtnt2.tickrust.nativebridge.TickRustNative;
import net.minecraft.world.phys.Vec3;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;

public final class CreateObbBridge {
    private static final int MIN_RUST_BOXES = 16;
    private static final int MAX_RUST_BOXES = 65536;
    private static final int HEADER_BYTES = 160;
    private static final int OUT_BYTES = 88;

    private static final MethodHandle OBB_EXTENTS;
    private static final MethodHandle M00;
    private static final MethodHandle M01;
    private static final MethodHandle M02;
    private static final MethodHandle M10;
    private static final MethodHandle M11;
    private static final MethodHandle M12;
    private static final MethodHandle M20;
    private static final MethodHandle M21;
    private static final MethodHandle M22;
    private static final boolean HANDLES_READY;

    static {
        MethodHandle ext = null;
        MethodHandle m00 = null, m01 = null, m02 = null;
        MethodHandle m10 = null, m11 = null, m12 = null;
        MethodHandle m20 = null, m21 = null, m22 = null;
        boolean ok = false;
        try {
            ext = unreflectGetter(OrientedBB.class, "extents");
            m00 = unreflectGetter(Matrix3d.class, "m00");
            m01 = unreflectGetter(Matrix3d.class, "m01");
            m02 = unreflectGetter(Matrix3d.class, "m02");
            m10 = unreflectGetter(Matrix3d.class, "m10");
            m11 = unreflectGetter(Matrix3d.class, "m11");
            m12 = unreflectGetter(Matrix3d.class, "m12");
            m20 = unreflectGetter(Matrix3d.class, "m20");
            m21 = unreflectGetter(Matrix3d.class, "m21");
            m22 = unreflectGetter(Matrix3d.class, "m22");
            ok = true;
        } catch (Throwable ignored) {
        }
        OBB_EXTENTS = ext;
        M00 = m00;
        M01 = m01;
        M02 = m02;
        M10 = m10;
        M11 = m11;
        M12 = m12;
        M20 = m20;
        M21 = m21;
        M22 = m22;
        HANDLES_READY = ok;
    }

    private CreateObbBridge() {
    }

    private static MethodHandle unreflectGetter(Class<?> owner, String fieldName) throws ReflectiveOperationException {
        Field f = owner.getDeclaredField(fieldName);
        f.setAccessible(true);
        return MethodHandles.lookup().unreflectGetter(f);
    }

    public static ContinuousOBBCollider.CollisionResponse tryCollideManyRust(
            CollisionList inList,
            CollisionList outList,
            OrientedBB obb,
            Vec3 motion,
            float maxUpStep,
            boolean checkSurface
    ) {
        if (!HANDLES_READY
                || !NativeBridgeLoader.isNativeActive()
                || inList == null
                || outList == null
                || obb == null
                || motion == null) {
            return null;
        }
        int count = inList.size;
        if (count < MIN_RUST_BOXES || count > MAX_RUST_BOXES) {
            return null;
        }
        if (inList.centerX == null || inList.centerY == null || inList.centerZ == null
                || inList.extentsX == null || inList.extentsY == null || inList.extentsZ == null
                || inList.centerX.length < count || inList.centerY.length < count || inList.centerZ.length < count
                || inList.extentsX.length < count || inList.extentsY.length < count || inList.extentsZ.length < count) {
            return null;
        }
        Vec3 center = obb.getCenter();
        Matrix3d rot = obb.getRotation();
        if (center == null || rot == null) {
            return null;
        }
        Vec3 extents;
        double m00, m01, m02, m10, m11, m12, m20, m21, m22;
        try {
            extents = (Vec3) OBB_EXTENTS.invokeExact(obb);
            if (extents == null) {
                return null;
            }
            m00 = (double) M00.invokeExact(rot);
            m01 = (double) M01.invokeExact(rot);
            m02 = (double) M02.invokeExact(rot);
            m10 = (double) M10.invokeExact(rot);
            m11 = (double) M11.invokeExact(rot);
            m12 = (double) M12.invokeExact(rot);
            m20 = (double) M20.invokeExact(rot);
            m21 = (double) M21.invokeExact(rot);
            m22 = (double) M22.invokeExact(rot);
        } catch (Throwable t) {
            return null;
        }

        int inBytes = HEADER_BYTES + count * 48;
        try (DirectBufferPool.Lease inL = DirectBufferPool.acquire(inBytes);
             DirectBufferPool.Lease outL = DirectBufferPool.acquire(OUT_BYTES)) {
            ByteBuffer in = inL.buffer();
            ByteBuffer out = outL.buffer();
            in.putInt(0, count);
            in.putInt(4, checkSurface ? 1 : 0);
            in.putDouble(8, maxUpStep);
            in.putDouble(16, center.x);
            in.putDouble(24, center.y);
            in.putDouble(32, center.z);
            in.putDouble(40, extents.x);
            in.putDouble(48, extents.y);
            in.putDouble(56, extents.z);
            in.putDouble(64, m00);
            in.putDouble(72, m01);
            in.putDouble(80, m02);
            in.putDouble(88, m10);
            in.putDouble(96, m11);
            in.putDouble(104, m12);
            in.putDouble(112, m20);
            in.putDouble(120, m21);
            in.putDouble(128, m22);
            in.putDouble(136, motion.x);
            in.putDouble(144, motion.y);
            in.putDouble(152, motion.z);

            in.position(HEADER_BYTES);
            DoubleBuffer db = in.asDoubleBuffer();
            db.put(inList.centerX, 0, count);
            db.put(inList.centerY, 0, count);
            db.put(inList.centerZ, 0, count);
            db.put(inList.extentsX, 0, count);
            db.put(inList.extentsY, 0, count);
            db.put(inList.extentsZ, 0, count);
            in.position(0);

            int rc = TickRustNative.nativeCompatCreateCollideMany(in, inBytes, out, OUT_BYTES);
            if (rc == 0) {
                outList.size = 0;
                ContinuousOBBCollider.CollisionResponse resp = new ContinuousOBBCollider.CollisionResponse();
                resp.surfaceCollision = false;
                resp.collisionResponse = Vec3.ZERO;
                resp.normal = Vec3.ZERO;
                resp.location = Vec3.ZERO;
                resp.temporalResponse = 1.0;
                return resp;
            }
            if (rc == 1) {
                outList.size = 0;
                ContinuousOBBCollider.CollisionResponse resp = new ContinuousOBBCollider.CollisionResponse();
                resp.surfaceCollision = out.getInt(0) != 0;
                resp.collisionResponse = new Vec3(out.getDouble(8), out.getDouble(16), out.getDouble(24));
                resp.normal = new Vec3(out.getDouble(32), out.getDouble(40), out.getDouble(48));
                resp.location = new Vec3(out.getDouble(56), out.getDouble(64), out.getDouble(72));
                resp.temporalResponse = out.getDouble(80);
                return resp;
            }
            return null;
        }
    }
}
