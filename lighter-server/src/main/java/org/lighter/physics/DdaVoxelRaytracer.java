package org.lighter.physics;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.WeakHashMap;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.lighter.LighterConfig;

/**
 * 3D Digital Differential Analyzer (DDA) voxel raytracer for high-velocity projectiles
 * and column-capped {@link FallingBlockEntity} coalescing.
 */
public final class DdaVoxelRaytracer {

    private static final int MAX_DDA_STEPS = 128;
    private static final WeakHashMap<ServerLevel, Long2IntOpenHashMap> COLUMN_COUNTS = new WeakHashMap<>();

    private DdaVoxelRaytracer() {}

    /**
     * Fast 3D DDA traversal against loaded chunk sections ({@code OffHeapBitStorage}),
     * invoking exact {@link VoxelShape#clip} only on non-air candidate blocks.
     */
    @Nullable
    public static BlockHitResult raymarchClip(Level level, Vec3 from, Vec3 to, ClipContext context) {
        if (!LighterConfig.ddaProjectileRaymarch) {
            return null;
        }

        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        double distSq = dx * dx + dy * dy + dz * dz;
        if (distSq < 1.0E-7D) {
            return null;
        }

        int x = (int) Math.floor(from.x);
        int y = (int) Math.floor(from.y);
        int z = (int) Math.floor(from.z);

        int stepX = dx > 0 ? 1 : (dx < 0 ? -1 : 0);
        int stepY = dy > 0 ? 1 : (dy < 0 ? -1 : 0);
        int stepZ = dz > 0 ? 1 : (dz < 0 ? -1 : 0);

        double tDeltaX = stepX == 0 ? Double.MAX_VALUE : Math.abs(1.0D / dx);
        double tDeltaY = stepY == 0 ? Double.MAX_VALUE : Math.abs(1.0D / dy);
        double tDeltaZ = stepZ == 0 ? Double.MAX_VALUE : Math.abs(1.0D / dz);

        double tMaxX = stepX > 0 ? (x + 1.0D - from.x) * tDeltaX : (stepX < 0 ? (from.x - x) * tDeltaX : Double.MAX_VALUE);
        double tMaxY = stepY > 0 ? (y + 1.0D - from.y) * tDeltaY : (stepY < 0 ? (from.y - y) * tDeltaY : Double.MAX_VALUE);
        double tMaxZ = stepZ > 0 ? (z + 1.0D - from.z) * tDeltaZ : (stepZ < 0 ? (from.z - z) * tDeltaZ : Double.MAX_VALUE);

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int cachedChunkX = Integer.MIN_VALUE;
        int cachedChunkZ = Integer.MIN_VALUE;
        LevelChunk cachedChunk = null;

        for (int step = 0; step < MAX_DDA_STEPS; step++) {
            int cx = x >> 4;
            int cz = z >> 4;
            if (cx != cachedChunkX || cz != cachedChunkZ) {
                cachedChunk = level.getChunkIfLoaded(cx, cz);
                cachedChunkX = cx;
                cachedChunkZ = cz;
            }
            if (cachedChunk != null) {
                int sIdx = cachedChunk.getSectionIndex(y);
                if (sIdx >= 0 && sIdx < cachedChunk.getSectionsCount()) {
                    LevelChunkSection section = cachedChunk.getSection(sIdx);
                    if (section != null && !section.hasOnlyAir()) {
                        BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                        if (!state.isAir()) {
                            pos.set(x, y, z);
                            VoxelShape shape = context.getBlockShape(state, level, pos);
                            BlockHitResult hit = level.clipWithInteractionOverride(from, to, pos, shape, state);
                            if (hit != null) {
                                return hit;
                            }
                        }
                    }
                }
            }

            if (tMaxX < tMaxY) {
                if (tMaxX < tMaxZ) {
                    if (tMaxX > 1.0D) break;
                    x += stepX;
                    tMaxX += tDeltaX;
                } else {
                    if (tMaxZ > 1.0D) break;
                    z += stepZ;
                    tMaxZ += tDeltaZ;
                }
            } else {
                if (tMaxY < tMaxZ) {
                    if (tMaxY > 1.0D) break;
                    y += stepY;
                    tMaxY += tDeltaY;
                } else {
                    if (tMaxZ > 1.0D) break;
                    z += stepZ;
                    tMaxZ += tDeltaZ;
                }
            }
        }
        return null;
    }

    /**
     * Enforces {@code physics.max-falling-blocks-per-column} when spawning {@link FallingBlockEntity}.
     */
    public static boolean canSpawnFallingBlockInColumn(ServerLevel level, BlockPos pos) {
        Long2IntOpenHashMap counts;
        synchronized (COLUMN_COUNTS) {
            counts = COLUMN_COUNTS.computeIfAbsent(level, k -> new Long2IntOpenHashMap(64));
        }
        long colKey = ((long) pos.getX() << 32) ^ (pos.getZ() & 0xFFFFFFFFL);
        int active = counts.get(colKey);
        if (active >= LighterConfig.physicsMaxFallingBlocksPerColumn) {
            return false;
        }
        counts.put(colKey, active + 1);
        return true;
    }
}
