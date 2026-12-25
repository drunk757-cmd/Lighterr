package org.lighter.storage;

import com.github.luben.zstd.Zstd;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.locks.ReentrantLock;
import java.util.zip.CRC32;
import javax.annotation.Nullable;
import net.minecraft.world.level.ChunkPos;
import org.lighter.LighterConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Linear v2 region file implementation backed by native Zstandard ({@link Zstd})
 * and pooled direct {@link ByteBuffer}s with atomic crash-safe writes.
 */
public final class LinearRegionFile implements AutoCloseable {

    private static final Logger LOGGER = LoggerFactory.getLogger("LinearRegionFile");

    private static final long SUPERBLOCK = 0xC3FF13183CCA9D9AL;
    private static final byte VERSION = 2;
    private static final int CHUNK_COUNT = 1024;
    private static final int HEADER_BYTES = 8 + 1 + 8 + 1 + 2 + 4 + 4 + 8; // 36 bytes
    private static final int FOOTER_BYTES = 8;

    private final Path path;
    private final Path tmpPath;
    private final ReentrantLock lock = new ReentrantLock();

    private final byte[][] chunks = new byte[CHUNK_COUNT][];
    private final int[] timestamps = new int[CHUNK_COUNT];

    private volatile boolean dirty = false;
    private volatile boolean closed = false;

    public LinearRegionFile(Path path) throws IOException {
        this.path = path;
        this.tmpPath = path.resolveSibling(path.getFileName().toString() + ".tmp");
        if (Files.exists(path)) {
            load();
        }
    }

    private static int getChunkIndex(ChunkPos pos) {
        return (pos.x & 31) + ((pos.z & 31) << 5);
    }

    private void load() throws IOException {
        this.lock.lock();
        try {
            long fileSize = Files.size(this.path);
            if (fileSize < HEADER_BYTES + FOOTER_BYTES) {
                throw new IOException("Corrupt .linear file (too small): " + this.path);
            }

            ByteBuffer fileBuf = DirectBufferPool.acquire((int) fileSize);
            ByteBuffer uncompressedBuf = null;
            try (FileChannel channel = FileChannel.open(this.path, StandardOpenOption.READ)) {
                while (fileBuf.hasRemaining() && channel.read(fileBuf) != -1) {
                    // read full file into direct buffer
                }
                fileBuf.flip();

                long superblock = fileBuf.getLong();
                if (superblock != SUPERBLOCK) {
                    throw new IOException("Invalid .linear superblock in " + this.path);
                }
                byte version = fileBuf.get();
                if (version != VERSION) {
                    throw new IOException("Unsupported .linear version " + version + " in " + this.path);
                }
                fileBuf.getLong(); // newestTimestamp
                fileBuf.get();     // compressionLevel
                fileBuf.getShort(); // chunkCount
                int compressedLen = fileBuf.getInt();
                int uncompressedLen = fileBuf.getInt();
                long expectedCrc = fileBuf.getLong();

                if (compressedLen < 0 || fileBuf.remaining() < compressedLen + FOOTER_BYTES) {
                    throw new IOException("Truncated .linear payload in " + this.path);
                }

                int srcOffset = fileBuf.position();
                uncompressedBuf = DirectBufferPool.acquire(uncompressedLen);
                long decompressed = Zstd.decompressDirectByteBuffer(
                    uncompressedBuf, 0, uncompressedLen,
                    fileBuf, srcOffset, compressedLen
                );
                if (Zstd.isError(decompressed) || decompressed != uncompressedLen) {
                    throw new IOException("Zstd decompression failed for " + this.path + ": " + Zstd.getErrorName(decompressed));
                }

                fileBuf.position(srcOffset + compressedLen);
                long footer = fileBuf.getLong();
                if (footer != SUPERBLOCK) {
                    throw new IOException("Invalid .linear footer superblock in " + this.path);
                }

                uncompressedBuf.position(0).limit(uncompressedLen);
                if (computeCrc32(uncompressedBuf) != expectedCrc) {
                    throw new IOException("CRC32 mismatch in .linear file " + this.path);
                }
                uncompressedBuf.position(0);

                int[] sizes = new int[CHUNK_COUNT];
                for (int i = 0; i < CHUNK_COUNT; i++) {
                    sizes[i] = uncompressedBuf.getInt();
                }
                for (int i = 0; i < CHUNK_COUNT; i++) {
                    this.timestamps[i] = uncompressedBuf.getInt();
                }
                for (int i = 0; i < CHUNK_COUNT; i++) {
                    int len = sizes[i];
                    if (len > 0) {
                        byte[] data = new byte[len];
                        uncompressedBuf.get(data);
                        this.chunks[i] = data;
                    }
                }
            } finally {
                DirectBufferPool.release(fileBuf);
                DirectBufferPool.release(uncompressedBuf);
            }
        } finally {
            this.lock.unlock();
        }
    }

    public boolean hasChunk(ChunkPos pos) {
        this.lock.lock();
        try {
            return this.chunks[getChunkIndex(pos)] != null;
        } finally {
            this.lock.unlock();
        }
    }

    @Nullable
    public DataInputStream getChunkDataInputStream(ChunkPos pos) {
        this.lock.lock();
        try {
            byte[] data = this.chunks[getChunkIndex(pos)];
            if (data == null) {
                return null;
            }
            return new DataInputStream(new ByteArrayInputStream(data));
        } finally {
            this.lock.unlock();
        }
    }

    public DataOutputStream getChunkDataOutputStream(ChunkPos pos) {
        int idx = getChunkIndex(pos);
        return new DataOutputStream(new ChunkBuffer(idx));
    }

    public void clear(ChunkPos pos) {
        this.lock.lock();
        try {
            int idx = getChunkIndex(pos);
            if (this.chunks[idx] != null) {
                this.chunks[idx] = null;
                this.timestamps[idx] = 0;
                this.dirty = true;
            }
        } finally {
            this.lock.unlock();
        }
    }

    public void flush() throws IOException {
        if (!this.dirty || this.closed) {
            return;
        }
        this.lock.lock();
        try {
            if (!this.dirty || this.closed) {
                return;
            }

            long newestTimestamp = 0L;
            short nonEmptyChunks = 0;
            int payloadBytes = CHUNK_COUNT * 8; // sizes + timestamps
            for (int i = 0; i < CHUNK_COUNT; i++) {
                byte[] data = this.chunks[i];
                if (data != null) {
                    payloadBytes += data.length;
                    nonEmptyChunks++;
                }
                if (this.timestamps[i] > newestTimestamp) {
                    newestTimestamp = this.timestamps[i];
                }
            }

            int level = LighterConfig.storageLinearCompressionLevel;
            int maxCompressed = (int) Zstd.compressBound(payloadBytes);
            ByteBuffer uncompressedBuf = DirectBufferPool.acquire(payloadBytes);
            ByteBuffer outBuf = DirectBufferPool.acquire(HEADER_BYTES + maxCompressed + FOOTER_BYTES);

            try {
                for (int i = 0; i < CHUNK_COUNT; i++) {
                    byte[] data = this.chunks[i];
                    uncompressedBuf.putInt(data == null ? 0 : data.length);
                }
                for (int i = 0; i < CHUNK_COUNT; i++) {
                    uncompressedBuf.putInt(this.timestamps[i]);
                }
                for (int i = 0; i < CHUNK_COUNT; i++) {
                    byte[] data = this.chunks[i];
                    if (data != null) {
                        uncompressedBuf.put(data);
                    }
                }
                uncompressedBuf.flip();

                long crc = computeCrc32(uncompressedBuf);

                long compressed = Zstd.compressDirectByteBuffer(
                    outBuf, HEADER_BYTES, maxCompressed,
                    uncompressedBuf, 0, payloadBytes,
                    level
                );
                if (Zstd.isError(compressed)) {
                    throw new IOException("Zstd compression failed for " + this.path + ": " + Zstd.getErrorName(compressed));
                }

                int compressedLen = (int) compressed;
                outBuf.position(0);
                outBuf.putLong(SUPERBLOCK);
                outBuf.put(VERSION);
                outBuf.putLong(newestTimestamp);
                outBuf.put((byte) level);
                outBuf.putShort(nonEmptyChunks);
                outBuf.putInt(compressedLen);
                outBuf.putInt(payloadBytes);
                outBuf.putLong(crc);
                outBuf.position(HEADER_BYTES + compressedLen);
                outBuf.putLong(SUPERBLOCK);
                outBuf.flip();

                Files.createDirectories(this.path.getParent());
                try (FileChannel channel = FileChannel.open(
                    this.tmpPath,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING
                )) {
                    while (outBuf.hasRemaining()) {
                        channel.write(outBuf);
                    }
                    channel.force(true);
                }

                try {
                    Files.move(this.tmpPath, this.path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(this.tmpPath, this.path, StandardCopyOption.REPLACE_EXISTING);
                }

                this.dirty = false;
            } finally {
                DirectBufferPool.release(uncompressedBuf);
                DirectBufferPool.release(outBuf);
            }
        } finally {
            this.lock.unlock();
        }
    }

    private static long computeCrc32(ByteBuffer buf) {
        CRC32 crc = new CRC32();
        ByteBuffer dup = buf.duplicate();
        crc.update(dup);
        return crc.getValue();
    }

    @Override
    public void close() throws IOException {
        this.lock.lock();
        try {
            if (this.closed) {
                return;
            }
            flush();
            this.closed = true;
            for (int i = 0; i < CHUNK_COUNT; i++) {
                this.chunks[i] = null;
            }
        } finally {
            this.lock.unlock();
        }
    }

    private final class ChunkBuffer extends ByteArrayOutputStream {
        private final int chunkIndex;

        ChunkBuffer(int chunkIndex) {
            super(8192);
            this.chunkIndex = chunkIndex;
        }

        @Override
        public void close() throws IOException {
            LinearRegionFile.this.lock.lock();
            try {
                LinearRegionFile.this.chunks[this.chunkIndex] = toByteArray();
                LinearRegionFile.this.timestamps[this.chunkIndex] = (int) (System.currentTimeMillis() / 1000L);
                LinearRegionFile.this.dirty = true;
            } finally {
                LinearRegionFile.this.lock.unlock();
            }
        }
    }
}
