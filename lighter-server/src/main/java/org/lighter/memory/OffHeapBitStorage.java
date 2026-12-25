package org.lighter.memory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.Cleaner;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.util.BitStorage;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import org.apache.commons.lang3.Validate;
import org.lighter.LighterConfig;

/**
 * Off-heap {@link BitStorage} backed by Java 21 Foreign Function & Memory API
 * ({@link Arena#ofShared()} and {@link MemorySegment}).
 *
 * <p>Eliminates long[] heap churn from {@code PalettedContainer} across 300+ active players.
 * Must be deterministically closed via {@link #close()} on chunk unload or palette resize;
 * a {@link Cleaner} registration acts as a safety net for unreferenced instances.</p>
 */
public final class OffHeapBitStorage implements BitStorage, AutoCloseable {

    private static final int BIT_SHIFT = 6; // 64 bits per long

    private final int bits;
    private final int size;
    private final int valuesPerLong;
    private final int longLength;
    private final long mask;
    private final long byteSize;

    private final Arena arena;
    private final MemorySegment segment;
    private final AtomicBoolean closed;
    private final Cleaner.Cleanable cleanable;

    private OffHeapBitStorage(int bits, int size, int valuesPerLong, int longLength, Arena arena, MemorySegment segment) {
        this.bits = bits;
        this.size = size;
        this.valuesPerLong = valuesPerLong;
        this.longLength = longLength;
        this.mask = (1L << bits) - 1L;
        this.byteSize = (long) longLength * Long.BYTES;
        this.arena = arena;
        this.segment = segment;
        this.closed = new AtomicBoolean(false);
        this.cleanable = OffHeapArenaManager.CLEANER.register(this, new NativeReleaser(arena, this.byteSize, this.closed));
    }

    /**
     * Allocates an off-heap {@link BitStorage} if enabled and within the configured native memory cap,
     * otherwise falls back to heap-backed {@link SimpleBitStorage}.
     */
    public static BitStorage createOrFallback(int bits, int size, long[] initialData) {
        if (!LighterConfig.offHeapChunks || bits <= 0 || size <= 0) {
            return initialData != null ? new SimpleBitStorage(bits, size, initialData) : new SimpleBitStorage(bits, size);
        }

        int valuesPerLong = 64 / bits;
        int longLength = Mth.positiveCeilDiv(size, valuesPerLong);
        long byteSize = (long) longLength * Long.BYTES;

        if (!OffHeapArenaManager.tryReserve(byteSize)) {
            return initialData != null ? new SimpleBitStorage(bits, size, initialData) : new SimpleBitStorage(bits, size);
        }

        Arena arena = null;
        try {
            arena = Arena.ofShared();
            MemorySegment segment = arena.allocate(byteSize, Long.BYTES);
            if (initialData != null) {
                Validate.inclusiveBetween(longLength, longLength, initialData.length,
                    "Invalid length given for storage, got: %d but expected: %d", initialData.length, longLength);
                MemorySegment.copy(initialData, 0, segment, ValueLayout.JAVA_LONG, 0, longLength);
            } else {
                segment.fill((byte) 0);
            }
            return new OffHeapBitStorage(bits, size, valuesPerLong, longLength, arena, segment);
        } catch (Throwable t) {
            if (arena != null) {
                try {
                    arena.close();
                } catch (Throwable ignored) {}
            }
            OffHeapArenaManager.release(byteSize);
            return initialData != null ? new SimpleBitStorage(bits, size, initialData) : new SimpleBitStorage(bits, size);
        }
    }

    private int cellIndex(int index) {
        return index / this.valuesPerLong;
    }

    private int bitIndex(int index, int cellIndex) {
        return (index - cellIndex * this.valuesPerLong) * this.bits;
    }

    @Override
    public int getAndSet(int index, int value) {
        Validate.inclusiveBetween(0L, this.size - 1L, index);
        Validate.inclusiveBetween(0L, this.mask, value);
        return getAndSetUnchecked(index, value);
    }

    @Override
    public int getAndSetUnchecked(int index, int value) {
        int cell = cellIndex(index);
        long word = this.segment.getAtIndex(ValueLayout.JAVA_LONG, cell);
        int bitOffset = bitIndex(index, cell);
        int prev = (int) ((word >>> bitOffset) & this.mask);
        long updated = (word & ~(this.mask << bitOffset)) | (((long) value & this.mask) << bitOffset);
        this.segment.setAtIndex(ValueLayout.JAVA_LONG, cell, updated);
        return prev;
    }

    @Override
    public void set(int index, int value) {
        Validate.inclusiveBetween(0L, this.size - 1L, index);
        Validate.inclusiveBetween(0L, this.mask, value);
        int cell = cellIndex(index);
        long word = this.segment.getAtIndex(ValueLayout.JAVA_LONG, cell);
        int bitOffset = bitIndex(index, cell);
        long updated = (word & ~(this.mask << bitOffset)) | (((long) value & this.mask) << bitOffset);
        this.segment.setAtIndex(ValueLayout.JAVA_LONG, cell, updated);
    }

    @Override
    public int get(int index) {
        Validate.inclusiveBetween(0L, this.size - 1L, index);
        int cell = cellIndex(index);
        long word = this.segment.getAtIndex(ValueLayout.JAVA_LONG, cell);
        int bitOffset = bitIndex(index, cell);
        return (int) ((word >>> bitOffset) & this.mask);
    }

    @Override
    public long[] getRaw() {
        return this.segment.toArray(ValueLayout.JAVA_LONG);
    }

    /**
     * Streams longs directly to {@link FriendlyByteBuf} without allocating an intermediate {@code long[]}.
     */
    public void writeTo(FriendlyByteBuf buf) {
        buf.writeVarInt(this.longLength);
        for (int i = 0; i < this.longLength; i++) {
            buf.writeLong(this.segment.getAtIndex(ValueLayout.JAVA_LONG, i));
        }
    }

    @Override
    public int getSize() {
        return this.size;
    }

    @Override
    public int getBits() {
        return this.bits;
    }

    @Override
    public void getAll(IntConsumer consumer) {
        int idx = 0;
        for (int cell = 0; cell < this.longLength; cell++) {
            long word = this.segment.getAtIndex(ValueLayout.JAVA_LONG, cell);
            for (int j = 0; j < this.valuesPerLong && idx < this.size; j++) {
                consumer.accept((int) (word & this.mask));
                word >>>= this.bits;
                idx++;
            }
        }
    }

    @Override
    public void unpack(int[] out) {
        int idx = 0;
        for (int cell = 0; cell < this.longLength; cell++) {
            long word = this.segment.getAtIndex(ValueLayout.JAVA_LONG, cell);
            for (int j = 0; j < this.valuesPerLong && idx < this.size; j++) {
                out[idx++] = (int) (word & this.mask);
                word >>>= this.bits;
            }
        }
    }

    @Override
    public BitStorage copy() {
        long[] raw = getRaw();
        return createOrFallback(this.bits, this.size, raw);
    }

    public boolean isClosed() {
        return this.closed.get();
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
