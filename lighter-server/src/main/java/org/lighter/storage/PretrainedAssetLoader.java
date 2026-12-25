package org.lighter.storage;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import javax.annotation.Nullable;
import org.lighter.LighterConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lazy off-heap loader for bundled Lighter binary assets ({@code lighter-zstd-chunk.dict}
 * and {@code lighter-worldgen-lut.bin}).
 *
 * <p>Assets remain passive inside the Paperclip jar (0 bytes of heap/Metaspace overhead)
 * unless {@code storage.use-pretrained-dict: true} is enabled in {@code lighter.yml}.</p>
 */
public final class PretrainedAssetLoader {

    private static final Logger LOGGER = LoggerFactory.getLogger("PretrainedAssetLoader");

    private static volatile Arena assetArena;
    private static volatile MemorySegment zstdDictSegment;
    private static volatile MemorySegment worldgenLutSegment;

    private PretrainedAssetLoader() {}

    @Nullable
    public static MemorySegment getZstdChunkDictionary() {
        if (!LighterConfig.storageUsePretrainedDict) {
            return null;
        }
        if (zstdDictSegment == null) {
            loadLazy();
        }
        return zstdDictSegment;
    }

    @Nullable
    public static MemorySegment getWorldgenLut() {
        if (!LighterConfig.storageUsePretrainedDict) {
            return null;
        }
        if (worldgenLutSegment == null) {
            loadLazy();
        }
        return worldgenLutSegment;
    }

    private static synchronized void loadLazy() {
        if (assetArena != null) {
            return;
        }
        assetArena = Arena.ofShared();
        zstdDictSegment = loadResourceToOffHeap(assetArena, "/assets/lighter/lighter-zstd-chunk.dict");
        worldgenLutSegment = loadResourceToOffHeap(assetArena, "/assets/lighter/lighter-worldgen-lut.bin");
    }

    @Nullable
    private static MemorySegment loadResourceToOffHeap(Arena arena, String path) {
        try (InputStream in = PretrainedAssetLoader.class.getResourceAsStream(path)) {
            if (in == null) {
                return null;
            }
            byte[] bytes = in.readAllBytes();
            MemorySegment seg = arena.allocate(bytes.length, 8L);
            MemorySegment.copy(bytes, 0, seg, ValueLayout.JAVA_BYTE, 0, bytes.length);
            LOGGER.info("Loaded {} ({} KB) into off-heap MemorySegment", path, bytes.length / 1024);
            return seg;
        } catch (IOException ex) {
            LOGGER.warn("Failed to load off-heap asset {}", path, ex);
            return null;
        }
    }
}
