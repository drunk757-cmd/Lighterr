package org.lighter.storage;

import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded pool of direct {@link ByteBuffer}s for zero-heap-churn Zstd compression/decompression.
 */
final class DirectBufferPool {

    private static final int MAX_POOLED_BUFFERS = 64;
    private static final int MAX_POOLED_CAPACITY = 8 * 1024 * 1024; // 8 MiB cap per pooled buffer

    private static final ConcurrentLinkedQueue<ByteBuffer> POOL = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger POOL_COUNT = new AtomicInteger(0);

    private DirectBufferPool() {}

    static ByteBuffer acquire(int minCapacity) {
        ByteBuffer buf;
        while ((buf = POOL.poll()) != null) {
            POOL_COUNT.decrementAndGet();
            if (buf.capacity() >= minCapacity) {
                buf.clear();
                return buf;
            }
            // Too small: discard and let GC/Cleaner reclaim it
        }
        return ByteBuffer.allocateDirect(Math.max(4096, minCapacity));
    }

    static void release(ByteBuffer buf) {
        if (buf == null || !buf.isDirect() || buf.capacity() > MAX_POOLED_CAPACITY) {
            return;
        }
        if (POOL_COUNT.get() < MAX_POOLED_BUFFERS) {
            buf.clear();
            POOL.offer(buf);
            POOL_COUNT.incrementAndGet();
        }
    }
}
