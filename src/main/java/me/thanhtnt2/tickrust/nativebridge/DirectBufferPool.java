package me.thanhtnt2.tickrust.nativebridge;

import me.thanhtnt2.tickrust.config.RuntimeFlags;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicLong;

public final class DirectBufferPool {
    private static final int MIN_CAPACITY = 4096;
    private static final int MAX_POOLED_SINGLE_BUFFER = 4 * 1024 * 1024;
    private static final int MAX_SLOTS_PER_BUCKET = 4;

    private static final AtomicLong TOTAL_POOLED_BYTES = new AtomicLong(0L);
    private static final ThreadLocal<LocalPool> LOCAL = ThreadLocal.withInitial(LocalPool::new);

    private DirectBufferPool() {
    }

    public static Lease acquire(int minBytes) {
        int needed = Math.max(MIN_CAPACITY, nextPowerOfTwo(minBytes));
        return LOCAL.get().acquire(needed);
    }

    public static long pooledBytesEstimate() {
        return TOTAL_POOLED_BYTES.get();
    }

    public static void clearThreadLocalPool() {
        LOCAL.get().clear();
    }

    private static int nextPowerOfTwo(int v) {
        if (v <= MIN_CAPACITY) {
            return MIN_CAPACITY;
        }
        int highest = Integer.highestOneBit(v - 1);
        int next = highest << 1;
        return next > 0 ? next : v;
    }

    public static final class Lease implements AutoCloseable {
        private ByteBuffer buffer;
        private final LocalPool owner;
        private final boolean poolable;

        Lease(ByteBuffer buffer, LocalPool owner, boolean poolable) {
            this.buffer = buffer;
            this.owner = owner;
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
                    owner.release(b);
                }
            }
        }
    }

    private static final class LocalPool {
        private final ArrayDeque<ByteBuffer> small = new ArrayDeque<>(MAX_SLOTS_PER_BUCKET);
        private final ArrayDeque<ByteBuffer> medium = new ArrayDeque<>(MAX_SLOTS_PER_BUCKET);
        private final ArrayDeque<ByteBuffer> large = new ArrayDeque<>(MAX_SLOTS_PER_BUCKET);

        Lease acquire(int cap) {
            ArrayDeque<ByteBuffer> bucket = bucketFor(cap);
            if (bucket != null) {
                ByteBuffer best = null;
                for (ByteBuffer candidate : bucket) {
                    if (candidate.capacity() >= cap && (best == null || candidate.capacity() < best.capacity())) {
                        best = candidate;
                    }
                }
                if (best != null) {
                    bucket.remove(best);
                    TOTAL_POOLED_BYTES.addAndGet(-best.capacity());
                    best.clear();
                    best.order(ByteOrder.LITTLE_ENDIAN);
                    return new Lease(best, this, true);
                }
            }
            // LE required by Rust ABI
            ByteBuffer fresh = ByteBuffer.allocateDirect(cap).order(ByteOrder.LITTLE_ENDIAN);
            boolean poolable = cap <= MAX_POOLED_SINGLE_BUFFER;
            return new Lease(fresh, this, poolable);
        }

        void release(ByteBuffer buf) {
            int cap = buf.capacity();
            if (cap > MAX_POOLED_SINGLE_BUFFER) {
                return;
            }
            long maxCap = RuntimeFlags.getMaxOffheapBufferBytes();
            if (TOTAL_POOLED_BYTES.get() + cap > maxCap) {
                return;
            }
            ArrayDeque<ByteBuffer> bucket = bucketFor(cap);
            if (bucket == null || bucket.size() >= MAX_SLOTS_PER_BUCKET) {
                return;
            }
            buf.clear();
            buf.order(ByteOrder.LITTLE_ENDIAN);
            bucket.addLast(buf);
            TOTAL_POOLED_BYTES.addAndGet(cap);
        }

        void clear() {
            drain(small);
            drain(medium);
            drain(large);
        }

        private void drain(ArrayDeque<ByteBuffer> q) {
            while (!q.isEmpty()) {
                ByteBuffer b = q.pollFirst();
                if (b != null) {
                    TOTAL_POOLED_BYTES.addAndGet(-b.capacity());
                }
            }
        }

        private ArrayDeque<ByteBuffer> bucketFor(int cap) {
            if (cap <= 64 * 1024) {
                return small;
            }
            if (cap <= 512 * 1024) {
                return medium;
            }
            if (cap <= MAX_POOLED_SINGLE_BUFFER) {
                return large;
            }
            return null;
        }
    }
}
