package me.thanhtnt2.tickrust.nativebridge;

import me.thanhtnt2.tickrust.config.RuntimeFlags;

import java.lang.ref.Cleaner;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class DirectBufferPool {
    private static final int MIN_SHIFT = 12;
    private static final int MAX_SHIFT = 22;
    private static final int BUCKET_COUNT = MAX_SHIFT - MIN_SHIFT + 1;
    private static final int MIN_CAPACITY = 1 << MIN_SHIFT;
    private static final int MAX_POOLED_SINGLE_BUFFER = 1 << MAX_SHIFT;
    private static final int MAX_SLOTS_PER_BUCKET = 4;

    private static final AtomicLong TOTAL_POOLED_BYTES = new AtomicLong(0L);
    private static final AtomicInteger CLEAR_EPOCH = new AtomicInteger(0);
    private static final Cleaner CLEANER = Cleaner.create();
    private static final ThreadLocal<LocalPool> LOCAL = new ThreadLocal<>();

    static {
        RuntimeFlags.registerNativeDisableCallback(DirectBufferPool::onNativeDisabled);
    }

    private DirectBufferPool() {
    }

    public static Lease acquire(int minBytes) {
        int needed = Math.max(MIN_CAPACITY, nextPowerOfTwo(minBytes));
        LocalPool lp = LOCAL.get();
        if (lp == null) {
            lp = new LocalPool();
            LOCAL.set(lp);
        }
        return lp.acquire(needed);
    }

    public static long pooledBytesEstimate() {
        return Math.max(0L, TOTAL_POOLED_BYTES.get());
    }

    public static void clearThreadLocalPool() {
        LocalPool lp = LOCAL.get();
        if (lp != null) {
            lp.clear();
            LOCAL.remove();
        }
    }

    private static void onNativeDisabled() {
        CLEAR_EPOCH.incrementAndGet();
        clearThreadLocalPool();
        RuntimeFlags.enqueueServerCleanup(DirectBufferPool::clearThreadLocalPool);
    }

    private static int nextPowerOfTwo(int v) {
        if (v <= MIN_CAPACITY) {
            return MIN_CAPACITY;
        }
        int highest = Integer.highestOneBit(v - 1);
        int next = highest << 1;
        return next > 0 ? next : v;
    }

    private static int bucketIndex(int cap) {
        if (cap < MIN_CAPACITY || cap > MAX_POOLED_SINGLE_BUFFER) {
            return -1;
        }
        int idx = 31 - Integer.numberOfLeadingZeros(cap) - MIN_SHIFT;
        return idx >= 0 && idx < BUCKET_COUNT ? idx : -1;
    }

    private static final class PoolAccounting implements Runnable {
        final AtomicLong ownedBytes = new AtomicLong(0L);

        @Override
        public void run() {
            long rem = ownedBytes.getAndSet(0L);
            if (rem > 0L) {
                TOTAL_POOLED_BYTES.addAndGet(-rem);
            }
        }
    }

    public static final class Lease implements AutoCloseable {
        private ByteBuffer buffer;
        private final LocalPool owner;
        private final int bucketIdx;
        private final boolean poolable;

        Lease(ByteBuffer buffer, LocalPool owner, int bucketIdx, boolean poolable) {
            this.buffer = buffer;
            this.owner = owner;
            this.bucketIdx = bucketIdx;
            this.poolable = poolable;
        }

        public ByteBuffer buffer() {
            if (buffer == null) {
                throw new IllegalStateException("DirectBufferPool.Lease already closed");
            }
            return buffer;
        }

        @Override
        public void close() {
            ByteBuffer b = this.buffer;
            if (b != null) {
                this.buffer = null;
                if (poolable && owner != null) {
                    owner.release(b, bucketIdx);
                }
            }
        }
    }

    private static final class LocalPool {
        private final Thread ownerThread = Thread.currentThread();
        private final PoolAccounting accounting = new PoolAccounting();
        private final ByteBuffer[][] stacks = new ByteBuffer[BUCKET_COUNT][MAX_SLOTS_PER_BUCKET];
        private final int[] tops = new int[BUCKET_COUNT];
        private int seenClearEpoch = CLEAR_EPOCH.get();

        LocalPool() {
            CLEANER.register(this, this.accounting);
        }

        Lease acquire(int cap) {
            int globalEpoch = CLEAR_EPOCH.get();
            if (seenClearEpoch != globalEpoch) {
                clear();
                seenClearEpoch = globalEpoch;
            }
            int idx = bucketIndex(cap);
            if (idx >= 0) {
                int top = tops[idx];
                if (top > 0) {
                    ByteBuffer[] stack = stacks[idx];
                    ByteBuffer reused = stack[top - 1];
                    stack[top - 1] = null;
                    tops[idx] = top - 1;
                    reused.clear();
                    reused.order(ByteOrder.LITTLE_ENDIAN);
                    return new Lease(reused, this, idx, true);
                }
            }
            ByteBuffer fresh = ByteBuffer.allocateDirect(cap).order(ByteOrder.LITTLE_ENDIAN);
            boolean poolable = false;
            if (idx >= 0) {
                long maxCap = RuntimeFlags.getMaxOffheapBufferBytes();
                while (true) {
                    long prev = TOTAL_POOLED_BYTES.get();
                    if (prev + cap > maxCap) {
                        break;
                    }
                    if (TOTAL_POOLED_BYTES.compareAndSet(prev, prev + cap)) {
                        accounting.ownedBytes.addAndGet(cap);
                        poolable = true;
                        break;
                    }
                }
            }
            return new Lease(fresh, this, idx, poolable);
        }

        void release(ByteBuffer buf, int idx) {
            int cap = buf.capacity();
            if (Thread.currentThread() != ownerThread) {
                accounting.ownedBytes.addAndGet(-cap);
                TOTAL_POOLED_BYTES.addAndGet(-cap);
                return;
            }
            int globalEpoch = CLEAR_EPOCH.get();
            if (seenClearEpoch != globalEpoch) {
                clear();
                seenClearEpoch = globalEpoch;
            }
            if (idx < 0 || idx >= BUCKET_COUNT || tops[idx] >= MAX_SLOTS_PER_BUCKET
                    || TOTAL_POOLED_BYTES.get() > RuntimeFlags.getMaxOffheapBufferBytes()) {
                accounting.ownedBytes.addAndGet(-cap);
                TOTAL_POOLED_BYTES.addAndGet(-cap);
                return;
            }
            buf.clear();
            buf.order(ByteOrder.LITTLE_ENDIAN);
            stacks[idx][tops[idx]++] = buf;
        }

        void clear() {
            long freed = 0L;
            for (int i = 0; i < BUCKET_COUNT; i++) {
                int top = tops[i];
                ByteBuffer[] stack = stacks[i];
                for (int j = 0; j < top; j++) {
                    ByteBuffer b = stack[j];
                    if (b != null) {
                        freed += b.capacity();
                        stack[j] = null;
                    }
                }
                tops[i] = 0;
            }
            if (freed > 0L) {
                accounting.ownedBytes.addAndGet(-freed);
                TOTAL_POOLED_BYTES.addAndGet(-freed);
            }
        }
    }
}
