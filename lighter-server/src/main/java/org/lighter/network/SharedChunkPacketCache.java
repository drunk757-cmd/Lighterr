package org.lighter.network;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.util.ReferenceCountUtil;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.lighter.LighterConfig;

/**
 * Thread-safe, zero-copy shared chunk packet buffer cache attached to each {@code LevelChunk}.
 *
 * <p>Serializes chunk section data once into a pooled direct {@link ByteBuf} and hands out
 * {@code retainedSlice()} views to all players within view distance, eliminating duplicate
 * heap allocations and section walks.</p>
 */
public final class SharedChunkPacketCache {

    private static final AtomicLong CACHE_HITS = new AtomicLong(0L);
    private static final AtomicLong CACHE_MISSES = new AtomicLong(0L);

    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private final Object lock = new Object();
    private ByteBuf cachedBuf;

    public void markDirty() {
        if (this.dirty.compareAndSet(false, true)) {
            releaseInternal();
        }
    }

    public boolean isDirty() {
        return this.dirty.get();
    }

    /**
     * Returns a retained slice of the cached direct {@link ByteBuf}, building it via {@code writer}
     * if dirty or not yet populated. Caller is responsible for releasing the returned {@link ByteBuf}.
     */
    public ByteBuf getOrBuildRetained(Consumer<ByteBuf> writer) {
        if (!LighterConfig.sharedChunkPacketCache) {
            ByteBuf buf = PooledByteBufAllocator.DEFAULT.directBuffer(4096);
            writer.accept(buf);
            return buf;
        }

        synchronized (this.lock) {
            if (!this.dirty.get() && this.cachedBuf != null && this.cachedBuf.refCnt() > 0) {
                CACHE_HITS.incrementAndGet();
                return this.cachedBuf.retainedSlice();
            }
            CACHE_MISSES.incrementAndGet();

            if (this.cachedBuf != null) {
                ReferenceCountUtil.safeRelease(this.cachedBuf);
                this.cachedBuf = null;
            }

            ByteBuf built = PooledByteBufAllocator.DEFAULT.directBuffer(8192);
            try {
                writer.accept(built);
                this.cachedBuf = built;
                this.dirty.set(false);
                return built.retainedSlice();
            } catch (Throwable t) {
                ReferenceCountUtil.safeRelease(built);
                throw t;
            }
        }
    }

    public static double getHitRatePercent() {
        long hits = CACHE_HITS.get();
        long total = hits + CACHE_MISSES.get();
        return total == 0L ? 100.0 : (hits * 100.0) / total;
    }

    public void release() {
        this.dirty.set(true);
        releaseInternal();
    }

    private void releaseInternal() {
        synchronized (this.lock) {
            if (this.cachedBuf != null) {
                ReferenceCountUtil.safeRelease(this.cachedBuf);
                this.cachedBuf = null;
            }
        }
    }
}
