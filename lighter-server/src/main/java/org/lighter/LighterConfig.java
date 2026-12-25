package org.lighter;

import java.io.File;
import java.io.IOException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Central configuration loader for Lighter (lighter.yml).
 * Loaded early during DedicatedServer bootstrap and reloadable via /lighter reload.
 */
public final class LighterConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger("LighterConfig");
    private static final int CONFIG_VERSION = 1;

    private static File configFile;
    private static YamlConfiguration config;

    // -------------------------------------------------------------------------
    // Patch 0001: Memory, Off-Heap Chunks, Shared Packet Cache & CoW Player
    // -------------------------------------------------------------------------
    public static volatile boolean offHeapChunks = true;
    public static volatile boolean offHeapLight = true;
    public static volatile int maxOffHeapMb = 512;
    public static volatile boolean sharedChunkPacketCache = true;
    public static volatile boolean zstdPacketCompression = true;
    public static volatile int zstdCompressionLevel = 3;
    public static volatile boolean cowPlayerState = true;

    public static volatile boolean dynamicDistanceGovernor = true;
    public static volatile int governorPlayerThreshold = 150;
    public static volatile double governorHeapThresholdPercent = 75.0;
    public static volatile int governorMinViewDistance = 4;
    public static volatile int governorMaxViewDistance = 6;
    public static volatile int governorMinSimulationDistance = 2;
    public static volatile int governorMaxSimulationDistance = 3;

    // -------------------------------------------------------------------------
    // Patch 0002: Linear Region Format & Virtual-Thread Async Chunk I/O
    // -------------------------------------------------------------------------
    public static volatile String storageFormat = "linear";
    public static volatile int storageLinearCompressionLevel = 1;
    public static volatile boolean storageDeleteMcaAfterConvert = false;
    public static volatile boolean asyncVirtualThreadChunkIo = true;
    public static volatile int storageMaxConcurrentIo = 32;
    public static volatile boolean storageRocksdbCache = false;
    public static volatile boolean storageUsePretrainedDict = false;

    // -------------------------------------------------------------------------
    // Patch 0003: Zero-Allocation Netty & O(1) Spatial Entity Tracking
    // -------------------------------------------------------------------------
    public static volatile boolean networkSpatialGridTracking = true;
    public static volatile boolean networkCoalesceFlush = true;
    public static volatile boolean networkEventShortCircuit = true;

    // -------------------------------------------------------------------------
    // Patch 0004: Bukkit-Safe Hybrid Multi-Threading
    // -------------------------------------------------------------------------
    public static volatile boolean threadingEnabled = true;
    public static volatile int threadingWorkerThreads = Math.max(2, Runtime.getRuntime().availableProcessors() - 1);
    public static volatile int threadingMinEntitiesForParallel = 64;
    public static volatile boolean threadingParallelAi = true;
    public static volatile boolean threadingParallelCollisions = true;
    public static volatile boolean threadingParallelFluids = true;

    // -------------------------------------------------------------------------
    // Patch 0005: Physics, Tick Loop & Light Optimizations
    // -------------------------------------------------------------------------
    public static volatile int physicsMaxEntityCollisions = 4;
    public static volatile boolean excludeStaticEntitiesFromBroadphase = true;
    public static volatile boolean dynamicActivationRange = true;
    public static volatile int dabStartDistance = 32;
    public static volatile int physicsDabTickInterval = 4;
    public static volatile boolean idleGravitySkip = true;
    public static volatile boolean instantSpatialItemXpMerge = true;
    public static volatile double physicsMergeRadius = 3.5;
    public static volatile boolean alternateCurrentRedstone = true;
    public static volatile boolean preventFluidSyncChunkLoads = true;
    public static volatile boolean batchedLightEngine = true;
    public static volatile boolean ddaProjectileRaymarch = true;
    public static volatile int physicsMaxFallingBlocksPerColumn = 8;
    public static volatile boolean eventDrivenBlockEntitySleep = true;
    public static volatile int physicsBlockEntityIdleThreshold = 20;
    public static volatile boolean rayDeduplicatedExplosions = true;

    // -------------------------------------------------------------------------
    // Patch 0006: Built-in Bot Benchmark Suite
    // -------------------------------------------------------------------------
    public static volatile boolean benchmarkEnabled = true;
    public static volatile int benchmarkMaxBots = 500;

    private LighterConfig() {}

    public static synchronized void init(File dataDir) {
        if (dataDir == null) {
            dataDir = new File(".");
        }
        configFile = new File(dataDir, "lighter.yml");
        reload();
    }

    public static synchronized void reload() {
        if (configFile == null) {
            configFile = new File("lighter.yml");
        }
        config = new YamlConfiguration();
        if (configFile.exists()) {
            try {
                config.load(configFile);
            } catch (Exception ex) {
                LOGGER.error("Failed to load lighter.yml, using defaults", ex);
            }
        }

        config.options().copyDefaults(true);
        addDefaults();
        readValues();

        try {
            config.save(configFile);
        } catch (IOException ex) {
            LOGGER.error("Failed to save lighter.yml", ex);
        }
    }

    private static void addDefaults() {
        config.addDefault("config-version", CONFIG_VERSION);

        // Memory & Off-Heap (Patch 0001)
        config.addDefault("memory.off-heap-chunks", offHeapChunks);
        config.addDefault("memory.off-heap-light", offHeapLight);
        config.addDefault("memory.max-off-heap-mb", maxOffHeapMb);
        config.addDefault("memory.shared-chunk-packet-cache", sharedChunkPacketCache);
        config.addDefault("memory.zstd-packet-compression", zstdPacketCompression);
        config.addDefault("memory.zstd-compression-level", zstdCompressionLevel);
        config.addDefault("memory.cow-player-state", cowPlayerState);

        // Dynamic Distance Governor (Patch 0001)
        config.addDefault("distance-governor.enabled", dynamicDistanceGovernor);
        config.addDefault("distance-governor.player-threshold", governorPlayerThreshold);
        config.addDefault("distance-governor.heap-threshold-percent", governorHeapThresholdPercent);
        config.addDefault("distance-governor.min-view-distance", governorMinViewDistance);
        config.addDefault("distance-governor.max-view-distance", governorMaxViewDistance);
        config.addDefault("distance-governor.min-simulation-distance", governorMinSimulationDistance);
        config.addDefault("distance-governor.max-simulation-distance", governorMaxSimulationDistance);

        // Storage (Patch 0002)
        config.addDefault("storage.format", storageFormat);
        config.addDefault("storage.linear-compression-level", storageLinearCompressionLevel);
        config.addDefault("storage.delete-mca-after-convert", storageDeleteMcaAfterConvert);
        config.addDefault("storage.async-virtual-thread-io", asyncVirtualThreadChunkIo);
        config.addDefault("storage.max-concurrent-io", storageMaxConcurrentIo);
        config.addDefault("storage.rocksdb-cache", storageRocksdbCache);
        config.addDefault("storage.use-pretrained-dict", storageUsePretrainedDict);

        // Network & Tracking (Patch 0003)
        config.addDefault("network.spatial-grid-tracking", networkSpatialGridTracking);
        config.addDefault("network.coalesce-flush", networkCoalesceFlush);
        config.addDefault("network.event-short-circuit", networkEventShortCircuit);

        // Threading (Patch 0004)
        config.addDefault("threading.enabled", threadingEnabled);
        config.addDefault("threading.worker-threads", threadingWorkerThreads);
        config.addDefault("threading.min-entities-for-parallel", threadingMinEntitiesForParallel);
        config.addDefault("threading.parallel-ai", threadingParallelAi);
        config.addDefault("threading.parallel-collisions", threadingParallelCollisions);
        config.addDefault("threading.parallel-fluids", threadingParallelFluids);

        // Physics & Tick Engine (Patch 0005)
        config.addDefault("physics.max-entity-collisions", physicsMaxEntityCollisions);
        config.addDefault("physics.exclude-static-entities", excludeStaticEntitiesFromBroadphase);
        config.addDefault("physics.dynamic-activation-range", dynamicActivationRange);
        config.addDefault("physics.dab-start-distance", dabStartDistance);
        config.addDefault("physics.dab-throttle-interval-ticks", physicsDabTickInterval);
        config.addDefault("physics.idle-gravity-skip", idleGravitySkip);
        config.addDefault("physics.instant-spatial-item-xp-merge", instantSpatialItemXpMerge);
        config.addDefault("physics.spatial-merge-radius", physicsMergeRadius);
        config.addDefault("physics.alternate-current-redstone", alternateCurrentRedstone);
        config.addDefault("physics.prevent-fluid-sync-chunk-loads", preventFluidSyncChunkLoads);
        config.addDefault("physics.batched-light-engine", batchedLightEngine);
        config.addDefault("physics.dda-projectile-raymarch", ddaProjectileRaymarch);
        config.addDefault("physics.max-falling-blocks-per-column", physicsMaxFallingBlocksPerColumn);
        config.addDefault("physics.event-driven-block-entity-sleep", eventDrivenBlockEntitySleep);
        config.addDefault("physics.block-entity-sleep-idle-ticks", physicsBlockEntityIdleThreshold);
        config.addDefault("physics.ray-deduplicated-explosions", rayDeduplicatedExplosions);

        // Benchmark (Patch 0006)
        config.addDefault("benchmark.enabled", benchmarkEnabled);
        config.addDefault("benchmark.max-bots", benchmarkMaxBots);
    }

    private static void readValues() {
        offHeapChunks = config.getBoolean("memory.off-heap-chunks", offHeapChunks);
        offHeapLight = config.getBoolean("memory.off-heap-light", offHeapLight);
        maxOffHeapMb = Math.max(64, config.getInt("memory.max-off-heap-mb", maxOffHeapMb));
        sharedChunkPacketCache = config.getBoolean("memory.shared-chunk-packet-cache", sharedChunkPacketCache);
        zstdPacketCompression = config.getBoolean("memory.zstd-packet-compression", zstdPacketCompression);
        zstdCompressionLevel = Math.max(1, Math.min(22, config.getInt("memory.zstd-compression-level", zstdCompressionLevel)));
        cowPlayerState = config.getBoolean("memory.cow-player-state", cowPlayerState);

        dynamicDistanceGovernor = config.getBoolean("distance-governor.enabled", dynamicDistanceGovernor);
        governorPlayerThreshold = Math.max(1, config.getInt("distance-governor.player-threshold", governorPlayerThreshold));
        governorHeapThresholdPercent = Math.max(25.0, Math.min(98.0, config.getDouble("distance-governor.heap-threshold-percent", governorHeapThresholdPercent)));
        governorMinViewDistance = Math.max(2, config.getInt("distance-governor.min-view-distance", governorMinViewDistance));
        governorMaxViewDistance = Math.max(governorMinViewDistance, config.getInt("distance-governor.max-view-distance", governorMaxViewDistance));
        governorMinSimulationDistance = Math.max(1, config.getInt("distance-governor.min-simulation-distance", governorMinSimulationDistance));
        governorMaxSimulationDistance = Math.max(governorMinSimulationDistance, config.getInt("distance-governor.max-simulation-distance", governorMaxSimulationDistance));

        storageFormat = config.getString("storage.format", storageFormat);
        storageLinearCompressionLevel = Math.max(1, Math.min(22, config.getInt("storage.linear-compression-level", storageLinearCompressionLevel)));
        storageDeleteMcaAfterConvert = config.getBoolean("storage.delete-mca-after-convert", storageDeleteMcaAfterConvert);
        asyncVirtualThreadChunkIo = config.getBoolean("storage.async-virtual-thread-io", asyncVirtualThreadChunkIo);
        storageMaxConcurrentIo = Math.max(4, config.getInt("storage.max-concurrent-io", storageMaxConcurrentIo));
        storageRocksdbCache = config.getBoolean("storage.rocksdb-cache", storageRocksdbCache);
        storageUsePretrainedDict = config.getBoolean("storage.use-pretrained-dict", storageUsePretrainedDict);

        networkSpatialGridTracking = config.getBoolean("network.spatial-grid-tracking", networkSpatialGridTracking);
        networkCoalesceFlush = config.getBoolean("network.coalesce-flush", networkCoalesceFlush);
        networkEventShortCircuit = config.getBoolean("network.event-short-circuit", networkEventShortCircuit);

        threadingEnabled = config.getBoolean("threading.enabled", threadingEnabled);
        threadingWorkerThreads = Math.max(1, config.getInt("threading.worker-threads", threadingWorkerThreads));
        threadingMinEntitiesForParallel = Math.max(1, config.getInt("threading.min-entities-for-parallel", threadingMinEntitiesForParallel));
        threadingParallelAi = config.getBoolean("threading.parallel-ai", threadingParallelAi);
        threadingParallelCollisions = config.getBoolean("threading.parallel-collisions", threadingParallelCollisions);
        threadingParallelFluids = config.getBoolean("threading.parallel-fluids", threadingParallelFluids);

        physicsMaxEntityCollisions = Math.max(1, config.getInt("physics.max-entity-collisions", physicsMaxEntityCollisions));
        excludeStaticEntitiesFromBroadphase = config.getBoolean("physics.exclude-static-entities", excludeStaticEntitiesFromBroadphase);
        dynamicActivationRange = config.getBoolean("physics.dynamic-activation-range", dynamicActivationRange);
        dabStartDistance = Math.max(8, config.getInt("physics.dab-start-distance", dabStartDistance));
        physicsDabTickInterval = Math.max(1, config.getInt("physics.dab-throttle-interval-ticks", physicsDabTickInterval));
        idleGravitySkip = config.getBoolean("physics.idle-gravity-skip", idleGravitySkip);
        instantSpatialItemXpMerge = config.getBoolean("physics.instant-spatial-item-xp-merge", instantSpatialItemXpMerge);
        physicsMergeRadius = Math.max(0.5, config.getDouble("physics.spatial-merge-radius", physicsMergeRadius));
        alternateCurrentRedstone = config.getBoolean("physics.alternate-current-redstone", alternateCurrentRedstone);
        preventFluidSyncChunkLoads = config.getBoolean("physics.prevent-fluid-sync-chunk-loads", preventFluidSyncChunkLoads);
        batchedLightEngine = config.getBoolean("physics.batched-light-engine", batchedLightEngine);
        ddaProjectileRaymarch = config.getBoolean("physics.dda-projectile-raymarch", ddaProjectileRaymarch);
        physicsMaxFallingBlocksPerColumn = Math.max(1, config.getInt("physics.max-falling-blocks-per-column", physicsMaxFallingBlocksPerColumn));
        eventDrivenBlockEntitySleep = config.getBoolean("physics.event-driven-block-entity-sleep", eventDrivenBlockEntitySleep);
        physicsBlockEntityIdleThreshold = Math.max(1, config.getInt("physics.block-entity-sleep-idle-ticks", physicsBlockEntityIdleThreshold));
        rayDeduplicatedExplosions = config.getBoolean("physics.ray-deduplicated-explosions", rayDeduplicatedExplosions);

        benchmarkEnabled = config.getBoolean("benchmark.enabled", benchmarkEnabled);
        benchmarkMaxBots = Math.max(1, config.getInt("benchmark.max-bots", benchmarkMaxBots));
    }
}
