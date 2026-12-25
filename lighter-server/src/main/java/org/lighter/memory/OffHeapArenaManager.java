package org.lighter.memory;

import java.lang.ref.Cleaner;
import java.util.concurrent.atomic.AtomicLong;
import org.lighter.LighterConfig;

/**
 * Tracks native off-heap allocations against lighter.yml's max-off-heap-mb cap.
 * Prevents native OOM by allowing callers to fall back to heap arrays when saturated.
 */
public final class OffHeapArenaManager {

    public static final Cleaner CLEANER = Cleaner.create();
    private static final AtomicLong ALLOCATED_BYTES = new AtomicLong(0L);

    private OffHeapArenaManager() {}

    public static long getMaxBytes() {
        return (long) LighterConfig.maxOffHeapMb * 1024L * 1024L;
    }

    public static long getAllocatedBytes() {
        return ALLOCATED_BYTES.get();
    }

    /**
     * Atomically reserves {@code bytes} against the configured off-heap ceiling.
     *
     * @return true if reservation succeeded, false if the ceiling would be exceeded.
     */
    public static boolean tryReserve(long bytes) {
        if (bytes <= 0L) {
            return true;
        }
        long max = getMaxBytes();
        while (true) {
            long current = ALLOCATED_BYTES.get();
            long next = current + bytes;
            if (next > max) {
                return false;
            }
            if (ALLOCATED_BYTES.compareAndSet(current, next)) {
                return true;
            }
        }
    }

    public static void release(long bytes) {
        if (bytes > 0L) {
            ALLOCATED_BYTES.addAndGet(-bytes);
        }
    }
}
