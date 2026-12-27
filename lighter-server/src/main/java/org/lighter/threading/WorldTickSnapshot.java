package org.lighter.threading;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.Arrays;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;

/**
 * Zero-allocation reusable primitive snapshot of active entities and loaded chunk sections
 * captured on the main thread at the start of {@link ServerLevel#tick}.
 */
public final class WorldTickSnapshot {

    public static final int FLAG_PUSHABLE = 1;
    public static final int FLAG_LIVING   = 1 << 1;
    public static final int FLAG_PLAYER   = 1 << 2;
    public static final int FLAG_REMOVED  = 1 << 3;

    private int capacity = 256;
    public int count = 0;

    public int[] entityIds = new int[capacity];
    public double[] minX = new double[capacity];
    public double[] minY = new double[capacity];
    public double[] minZ = new double[capacity];
    public double[] maxX = new double[capacity];
    public double[] maxY = new double[capacity];
    public double[] maxZ = new double[capacity];
    public double[] posX = new double[capacity];
    public double[] posY = new double[capacity];
    public double[] posZ = new double[capacity];
    public boolean[] onGround = new boolean[capacity];
    public int[] flags = new int[capacity];

    // Pre-allocated parallel output buffers (written by worker threads, read by main thread)
    public double[] deltaVx = new double[capacity];
    public double[] deltaVy = new double[capacity];
    public double[] deltaVz = new double[capacity];
    public Path[] computedPaths = new Path[capacity];

    private final Int2IntOpenHashMap idToIndex = new Int2IntOpenHashMap(512);
    private final Long2ObjectOpenHashMap<LevelChunk> loadedChunksSnapshot = new Long2ObjectOpenHashMap<>(2048);

    public WorldTickSnapshot() {
        this.idToIndex.defaultReturnValue(-1);
    }

    public void beginTick(ServerLevel level) {
        this.count = 0;
        this.idToIndex.clear();
        this.loadedChunksSnapshot.clear();

        // Capture loaded chunks map on main thread for lock-free worker block/fluid reads
        for (org.bukkit.Chunk bukkitChunk : level.getWorld().getLoadedChunks()) {
            if (bukkitChunk instanceof org.bukkit.craftbukkit.CraftChunk craftChunk) {
                var access = craftChunk.getHandle(ChunkStatus.FULL);
                if (access instanceof LevelChunk chunk) {
                    this.loadedChunksSnapshot.put(ChunkPos.asLong(chunk.getPos().x, chunk.getPos().z), chunk);
                }
            }
        }
    }

    public void captureEntity(Entity entity) {
        int idx = this.count;
        if (idx >= this.capacity) {
            grow(this.capacity + (this.capacity >> 1));
        }

        int id = entity.getId();
        AABB box = entity.getBoundingBox();

        this.entityIds[idx] = id;
        this.minX[idx] = box.minX;
        this.minY[idx] = box.minY;
        this.minZ[idx] = box.minZ;
        this.maxX[idx] = box.maxX;
        this.maxY[idx] = box.maxY;
        this.maxZ[idx] = box.maxZ;
        this.posX[idx] = entity.getX();
        this.posY[idx] = entity.getY();
        this.posZ[idx] = entity.getZ();
        this.onGround[idx] = entity.onGround();

        int f = 0;
        if (entity.isPushable()) f |= FLAG_PUSHABLE;
        if (entity instanceof LivingEntity) f |= FLAG_LIVING;
        if (entity instanceof ServerPlayer) f |= FLAG_PLAYER;
        if (entity.isRemoved()) f |= FLAG_REMOVED;
        this.flags[idx] = f;

        this.deltaVx[idx] = 0.0;
        this.deltaVy[idx] = 0.0;
        this.deltaVz[idx] = 0.0;
        this.computedPaths[idx] = null;

        this.idToIndex.put(id, idx);
        this.count = idx + 1;
    }

    public int indexOf(int entityId) {
        return this.idToIndex.get(entityId);
    }

    @Nullable
    public LevelChunk getChunkIfLoaded(int chunkX, int chunkZ) {
        return this.loadedChunksSnapshot.get(ChunkPos.asLong(chunkX, chunkZ));
    }

    /**
     * Thread-safe read-only {@link BlockState} lookup from {@link OffHeapBitStorage}-backed sections.
     * Never triggers chunk loading.
     */
    public BlockState getBlockStateIfLoaded(int x, int y, int z) {
        LevelChunk chunk = getChunkIfLoaded(x >> 4, z >> 4);
        if (chunk == null) {
            return Blocks.AIR.defaultBlockState();
        }
        int sectionIdx = chunk.getSectionIndex(y);
        if (sectionIdx < 0 || sectionIdx >= chunk.getSectionsCount()) {
            return Blocks.AIR.defaultBlockState();
        }
        LevelChunkSection section = chunk.getSection(sectionIdx);
        if (section == null || section.hasOnlyAir()) {
            return Blocks.AIR.defaultBlockState();
        }
        return section.getBlockState(x & 15, y & 15, z & 15);
    }

    public FluidState getFluidStateIfLoaded(BlockPos pos) {
        return getFluidStateIfLoaded(pos.getX(), pos.getY(), pos.getZ());
    }

    public FluidState getFluidStateIfLoaded(int x, int y, int z) {
        LevelChunk chunk = getChunkIfLoaded(x >> 4, z >> 4);
        if (chunk == null) {
            return Fluids.EMPTY.defaultFluidState();
        }
        int sectionIdx = chunk.getSectionIndex(y);
        if (sectionIdx < 0 || sectionIdx >= chunk.getSectionsCount()) {
            return Fluids.EMPTY.defaultFluidState();
        }
        LevelChunkSection section = chunk.getSection(sectionIdx);
        if (section == null || section.hasOnlyAir()) {
            return Fluids.EMPTY.defaultFluidState();
        }
        return section.getFluidState(x & 15, y & 15, z & 15);
    }

    private void grow(int newCapacity) {
        this.entityIds = Arrays.copyOf(this.entityIds, newCapacity);
        this.minX = Arrays.copyOf(this.minX, newCapacity);
        this.minY = Arrays.copyOf(this.minY, newCapacity);
        this.minZ = Arrays.copyOf(this.minZ, newCapacity);
        this.maxX = Arrays.copyOf(this.maxX, newCapacity);
        this.maxY = Arrays.copyOf(this.maxY, newCapacity);
        this.maxZ = Arrays.copyOf(this.maxZ, newCapacity);
        this.posX = Arrays.copyOf(this.posX, newCapacity);
        this.posY = Arrays.copyOf(this.posY, newCapacity);
        this.posZ = Arrays.copyOf(this.posZ, newCapacity);
        this.onGround = Arrays.copyOf(this.onGround, newCapacity);
        this.flags = Arrays.copyOf(this.flags, newCapacity);
        this.deltaVx = Arrays.copyOf(this.deltaVx, newCapacity);
        this.deltaVy = Arrays.copyOf(this.deltaVy, newCapacity);
        this.deltaVz = Arrays.copyOf(this.deltaVz, newCapacity);
        this.computedPaths = Arrays.copyOf(this.computedPaths, newCapacity);
        this.capacity = newCapacity;
    }
}
