package me.thanhtnt2.tickrust.nativebridge;

import java.lang.ref.Cleaner;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicLong;

public final class PinnedDirectBuffer {
    private static final int MIN_CAPACITY = 4096;
    private static final AtomicLong TOTAL_PINNED_BYTES = new AtomicLong(0L);
    private static final Cleaner CLEANER = Cleaner.create();

    private ByteBuffer buffer;
    private final int maxCapacityBytes;
    private boolean inUse;
    private final AccountingState accounting;

    public PinnedDirectBuffer(int maxCapacityBytes) {
        this.maxCapacityBytes = nextPowerOfTwo(Math.max(MIN_CAPACITY, maxCapacityBytes));
        this.accounting = new AccountingState();
        CLEANER.register(this, this.accounting);
    }

    public PinnedDirectBuffer(int initialBytes, int maxCapacityBytes) {
        this.maxCapacityBytes = nextPowerOfTwo(Math.max(MIN_CAPACITY, maxCapacityBytes));
        this.accounting = new AccountingState();
        CLEANER.register(this, this.accounting);
        if (initialBytes > 0) {
            ensureCapacity(initialBytes);
        }
    }

    public Lease acquire(int minBytes) {
        if (this.inUse) {
            DirectBufferPool.Lease poolLease = DirectBufferPool.acquire(minBytes);
            return new Lease(this, poolLease.buffer(), poolLease);
        }
        this.inUse = true;
        ByteBuffer buf = ensureCapacity(minBytes);
        return new Lease(this, buf, null);
    }

    public ByteBuffer ensureCapacity(int minBytes) {
        ByteBuffer cur = this.buffer;
        if (cur != null && cur.capacity() >= minBytes) {
            cur.clear();
            cur.order(ByteOrder.LITTLE_ENDIAN);
            return cur;
        }
        int needed = Math.max(MIN_CAPACITY, nextPowerOfTwo(minBytes));
        if (needed > this.maxCapacityBytes) {
            return ByteBuffer.allocateDirect(Math.max(MIN_CAPACITY, minBytes)).order(ByteOrder.LITTLE_ENDIAN);
        }
        long oldCap = this.accounting.trackedBytes.get();
        ByteBuffer fresh = ByteBuffer.allocateDirect(needed).order(ByteOrder.LITTLE_ENDIAN);
        this.buffer = fresh;
        long delta = (long) needed - oldCap;
        this.accounting.trackedBytes.set(needed);
        TOTAL_PINNED_BYTES.addAndGet(delta);
        return fresh;
    }

    public void release() {
        ByteBuffer cur = this.buffer;
        if (cur != null) {
            this.buffer = null;
        }
        long prev = this.accounting.trackedBytes.getAndSet(0L);
        if (prev > 0L) {
            TOTAL_PINNED_BYTES.addAndGet(-prev);
        }
    }

    public int capacity() {
        ByteBuffer cur = this.buffer;
        return cur != null ? cur.capacity() : 0;
    }

    public int maxCapacity() {
        return this.maxCapacityBytes;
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

    private static final class AccountingState implements Runnable {
        final AtomicLong trackedBytes = new AtomicLong(0L);

        @Override
        public void run() {
            long prev = trackedBytes.getAndSet(0L);
            if (prev > 0L) {
                TOTAL_PINNED_BYTES.addAndGet(-prev);
            }
        }
    }

    public static final class Lease implements AutoCloseable {
        private final PinnedDirectBuffer owner;
        private ByteBuffer buffer;
        private final DirectBufferPool.Lease fallbackLease;

        Lease(PinnedDirectBuffer owner, ByteBuffer buffer, DirectBufferPool.Lease fallbackLease) {
            this.owner = owner;
            this.buffer = buffer;
            this.fallbackLease = fallbackLease;
        }

        public ByteBuffer buffer() {
            ByteBuffer b = this.buffer;
            if (b == null) {
                throw new IllegalStateException("PinnedDirectBuffer.Lease already closed");
            }
            return b;
        }

        public boolean isPinned() {
            ByteBuffer b = this.buffer;
            return this.fallbackLease == null && b != null && b == this.owner.buffer;
        }

        @Override
        public void close() {
            ByteBuffer b = this.buffer;
            if (b != null) {
                this.buffer = null;
                if (this.fallbackLease != null) {
                    this.fallbackLease.close();
                } else {
                    this.owner.inUse = false;
                }
            }
        }
    }
}
