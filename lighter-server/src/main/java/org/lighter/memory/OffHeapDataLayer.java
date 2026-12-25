package org.lighter.memory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.Cleaner;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.world.level.chunk.DataLayer;
import org.lighter.LighterConfig;

/**
 * Off-heap 2048-byte nibble {@link DataLayer} for sky/block light storage.
 * Falls back to standard heap {@link DataLayer} when disabled or when native memory cap is reached.
 */
public final class OffHeapDataLayer extends DataLayer implements AutoCloseable {

    private final Arena arena;
    private volatile MemorySegment segment;
    private final AtomicBoolean closed;
    private final Cleaner.Cleanable cleanable;

    private OffHeapDataLayer(Arena arena, MemorySegment segment, int defaultValue) {
        super(defaultValue);
        this.arena = arena;
        this.segment = segment;
        this.closed = new AtomicBoolean(false);
        this.cleanable = OffHeapArenaManager.CLEANER.register(this, new NativeReleaser(arena, SIZE, this.closed));
    }

    public static DataLayer createOrFallback(byte[] initialData) {
        if (!LighterConfig.offHeapLight || !OffHeapArenaManager.tryReserve(SIZE)) {
            return initialData != null ? new DataLayer(initialData) : new DataLayer();
        }

        Arena arena = null;
        try {
            arena = Arena.ofShared();
            MemorySegment seg = arena.allocate(SIZE, 1L);
            if (initialData != null) {
                if (initialData.length != SIZE) {
                    throw new IllegalArgumentException("DataLayer must be 2048 bytes, got " + initialData.length);
                }
                MemorySegment.copy(initialData, 0, seg, ValueLayout.JAVA_BYTE, 0, SIZE);
            } else {
                seg.fill((byte) 0);
            }
            return new OffHeapDataLayer(arena, seg, 0);
        } catch (Throwable t) {
            if (arena != null) {
                try {
                    arena.close();
                } catch (Throwable ignored) {}
            }
            OffHeapArenaManager.release(SIZE);
            return initialData != null ? new DataLayer(initialData) : new DataLayer();
        }
    }

    private static int getIndex(int x, int y, int z) {
        return y << 8 | z << 4 | x;
    }

    @Override
    public int get(int x, int y, int z) {
        return getNibble(getIndex(x, y, z));
    }

    @Override
    public void set(int x, int y, int z, int value) {
        setNibble(getIndex(x, y, z), value);
    }

    private int getNibble(int index) {
        int byteIdx = index >> 1;
        int shift = (index & 1) << 2;
        byte b = this.segment.get(ValueLayout.JAVA_BYTE, byteIdx);
        return (b >>> shift) & 0xF;
    }

    private void setNibble(int index, int value) {
        int byteIdx = index >> 1;
        int shift = (index & 1) << 2;
        byte current = this.segment.get(ValueLayout.JAVA_BYTE, byteIdx);
        byte updated = (byte) ((current & ~(0xF << shift)) | ((value & 0xF) << shift));
        this.segment.set(ValueLayout.JAVA_BYTE, byteIdx, updated);
    }

    @Override
    public byte[] getData() {
        return this.segment.toArray(ValueLayout.JAVA_BYTE);
    }

    @Override
    public DataLayer copy() {
        return createOrFallback(getData());
    }

    @Override
    public boolean isEmpty() {
        for (int i = 0; i < SIZE; i += Long.BYTES) {
            if (this.segment.get(ValueLayout.JAVA_LONG_UNALIGNED, i) != 0L) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void close() {
        this.cleanable.clean();
    }

    private record NativeReleaser(Arena arena, long byteSize, AtomicBoolean closed) implements Runnable {
        @Override
        public void run() {
            if (this.closed.compareAndSet(false, true)) {
                try {
                    this.arena.close();
                } finally {
                    OffHeapArenaManager.release(this.byteSize);
                }
            }
        }
    }
}
