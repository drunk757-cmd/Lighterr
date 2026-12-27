package org.lighter.spatial;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.WeakHashMap;
import java.util.function.IntConsumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/**
 * O(1) primitive spatial hash grid keyed by bit-packed chunk coordinates ({@link ChunkPos#asLong}).
 *
 * <p>Maintains separate {@link IntArrayList} buckets for {@code ServerPlayer} entity IDs vs. general
 * entities so player-proximity tracking never scans non-player entities and allocates zero
 * {@code Set} or {@code List} wrappers.</p>
 */
public final class LighterSpatialGrid {

    public static final long UNTRACKED_KEY = Long.MIN_VALUE;
    private static final WeakHashMap<ServerLevel, LighterSpatialGrid> LEVEL_GRIDS = new WeakHashMap<>();

    public static LighterSpatialGrid forLevel(ServerLevel level) {
        synchronized (LEVEL_GRIDS) {
            return LEVEL_GRIDS.computeIfAbsent(level, k -> new LighterSpatialGrid());
        }
    }

    private final Long2ObjectOpenHashMap<IntArrayList> playerCells = new Long2ObjectOpenHashMap<>(1024);
    private final Long2ObjectOpenHashMap<IntArrayList> entityCells = new Long2ObjectOpenHashMap<>(4096);

    public long onEntitySpawn(int entityId, boolean isPlayer, int chunkX, int chunkZ) {
        long key = ChunkPos.asLong(chunkX, chunkZ);
        addToCell(this.entityCells, key, entityId);
        if (isPlayer) {
            addToCell(this.playerCells, key, entityId);
        }
        return key;
    }

    public long onEntityMove(int entityId, boolean isPlayer, long oldKey, int newChunkX, int newChunkZ) {
        long newKey = ChunkPos.asLong(newChunkX, newChunkZ);
        if (oldKey == newKey) {
            return oldKey;
        }
        if (oldKey != UNTRACKED_KEY) {
            removeFromCell(this.entityCells, oldKey, entityId);
            if (isPlayer) {
                removeFromCell(this.playerCells, oldKey, entityId);
            }
        }
        addToCell(this.entityCells, newKey, entityId);
        if (isPlayer) {
            addToCell(this.playerCells, newKey, entityId);
        }
        return newKey;
    }

    public void onEntityRemove(int entityId, boolean isPlayer, long key) {
        if (key == UNTRACKED_KEY) {
            return;
        }
        removeFromCell(this.entityCells, key, entityId);
        if (isPlayer) {
            removeFromCell(this.playerCells, key, entityId);
        }
    }

    /**
     * Zero-allocation iteration over all {@code ServerPlayer} entity IDs within {@code chunkRadius}
     * chunks of {@code (chunkX, chunkZ)}.
     */
    public void forEachPlayerInRadius(int chunkX, int chunkZ, int chunkRadius, IntConsumer consumer) {
        forEachInMapRadius(this.playerCells, chunkX, chunkZ, chunkRadius, consumer);
    }

    /**
     * Zero-allocation iteration over all entity IDs within {@code chunkRadius} chunks of {@code (chunkX, chunkZ)}.
     */
    public void forEachEntityInRadius(int chunkX, int chunkZ, int chunkRadius, IntConsumer consumer) {
        forEachInMapRadius(this.entityCells, chunkX, chunkZ, chunkRadius, consumer);
    }

    private static void forEachInMapRadius(
        Long2ObjectOpenHashMap<IntArrayList> map,
        int chunkX,
        int chunkZ,
        int chunkRadius,
        IntConsumer consumer
    ) {
        for (int dx = -chunkRadius; dx <= chunkRadius; dx++) {
            int cx = chunkX + dx;
            for (int dz = -chunkRadius; dz <= chunkRadius; dz++) {
                IntArrayList list = map.get(ChunkPos.asLong(cx, chunkZ + dz));
                if (list == null || list.isEmpty()) {
                    continue;
                }
                for (int i = 0, len = list.size(); i < len; i++) {
                    consumer.accept(list.getInt(i));
                }
            }
        }
    }

    private static void addToCell(Long2ObjectOpenHashMap<IntArrayList> map, long key, int entityId) {
        IntArrayList list = map.get(key);
        if (list == null) {
            list = new IntArrayList(4);
            map.put(key, list);
        }
        list.add(entityId);
    }

    private static void removeFromCell(Long2ObjectOpenHashMap<IntArrayList> map, long key, int entityId) {
        IntArrayList list = map.get(key);
        if (list == null) {
            return;
        }
        int idx = list.indexOf(entityId);
        if (idx >= 0) {
            int last = list.size() - 1;
            if (idx != last) {
                list.set(idx, list.getInt(last));
            }
            list.removeInt(last);
            if (list.isEmpty()) {
                map.remove(key);
            }
        }
    }

    public void clear() {
        this.playerCells.clear();
        this.entityCells.clear();
    }
}
