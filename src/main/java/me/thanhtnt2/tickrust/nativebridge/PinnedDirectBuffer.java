package me.thanhtnt2.tickrust.nativebridge;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicLong;

public final class PinnedDirectBuffer {
    private static final int MIN_CAPACITY = 4096;
    private static final AtomicLong TOTAL_PINNED_BYTES = new AtomicLong(0L);

    private ByteBuffer buffer;
    private final int maxCapacityBytes;

    public PinnedDirectBuffer(int maxCapacityBytes) {
        this.maxCapacityBytes = Math.max(MIN_CAPACITY, maxCapacityBytes);
    }

    public PinnedDirectBuffer(int initialBytes, int maxCapacityBytes) {
        this.maxCapacityBytes = Math.max(MIN_CAPACITY, maxCapacityBytes);
        if (initialBytes > 0) {
            ensureCapacity(initialBytes);
        }
    }

    public ByteBuffer ensureCapacity(int minBytes) {
        ByteBuffer cur = this.buffer;
        if (cur != null && cur.capacity() >= minBytes) {
            cur.clear();
            return cur;
        }
        int needed = Math.max(MIN_CAPACITY, nextPowerOfTwo(minBytes));
        if (needed > this.maxCapacityBytes) {
            // oversize spike: one-shot unpinned direct buffer so off-heap cap stays bounded
            return ByteBuffer.allocateDirect(Math.max(MIN_CAPACITY, minBytes)).order(ByteOrder.LITTLE_ENDIAN);
        }
        int oldCap = cur != null ? cur.capacity() : 0;
        ByteBuffer fresh = ByteBuffer.allocateDirect(needed).order(ByteOrder.LITTLE_ENDIAN);
        this.buffer = fresh;
        TOTAL_PINNED_BYTES.addAndGet((long) needed - oldCap);
        return fresh;
    }

    public void release() {
        ByteBuffer cur = this.buffer;
        if (cur != null) {
            this.buffer = null;
            TOTAL_PINNED_BYTES.addAndGet(-cur.capacity());
        }
    }

    public int capacity() {
        ByteBuffer cur = this.buffer;
        return cur != null ? cur.capacity() : 0;
    }

    public static long totalPinnedBytes() {
        return Math.max(0L, TOTAL_PINNED_BYTES.get());
    }

    private static int nextPowerOfTwo(int v) {
        if (v <= MIN_CAPACITY) {
            return MIN_CAPACITY;
        }
        int highest = Integer.highestOneBit(v - 1);
        int next = highest << 1;
        return next > 0 ? next : v;
    }
}
