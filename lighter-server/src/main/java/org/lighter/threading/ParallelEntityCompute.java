package org.lighter.threading;

import net.minecraft.world.entity.Entity;
import org.lighter.LighterConfig;
import org.lighter.spatial.LighterSpatialGrid;

/**
 * Parallel broadphase AABB collision impulse solver backed by {@link LighterComputePool},
 * {@link WorldTickSnapshot}, and read-only {@link LighterSpatialGrid}.
 */
public final class ParallelEntityCompute {

    private static final int BATCH_SIZE = 32;

    private ParallelEntityCompute() {}

    /**
     * Computes entity-to-entity push impulses in parallel across {@link LighterComputePool}
     * and stores velocity deltas in {@code snapshot.deltaVx / deltaVz}.
     */
    public static void computeCollisionsParallel(WorldTickSnapshot snapshot, LighterSpatialGrid grid) {
        if (!LighterConfig.threadingParallelCollisions || snapshot.count == 0) {
            return;
        }

        int maxCollisions = LighterConfig.physicsMaxEntityCollisions;

        LighterComputePool.runParallelRange(snapshot.count, BATCH_SIZE, (start, end) -> {
            for (int i = start; i < end; i++) {
                int f = snapshot.flags[i];
                if ((f & WorldTickSnapshot.FLAG_LIVING) == 0
                    || (f & WorldTickSnapshot.FLAG_PUSHABLE) == 0
                    || (f & WorldTickSnapshot.FLAG_REMOVED) != 0) {
                    continue;
                }

                double ax0 = snapshot.minX[i];
                double ay0 = snapshot.minY[i];
                double az0 = snapshot.minZ[i];
                double ax1 = snapshot.maxX[i];
                double ay1 = snapshot.maxY[i];
                double az1 = snapshot.maxZ[i];
                double px = snapshot.posX[i];
                double pz = snapshot.posZ[i];
                int selfId = snapshot.entityIds[i];

                int chunkX = ((int) Math.floor(px)) >> 4;
                int chunkZ = ((int) Math.floor(pz)) >> 4;

                final int idx = i;
                final int[] hitCount = {0};

                grid.forEachEntityInRadius(chunkX, chunkZ, 1, otherId -> {
                    if (otherId == selfId || hitCount[0] >= maxCollisions) {
                        return;
                    }
                    int j = snapshot.indexOf(otherId);
                    if (j < 0) {
                        return;
                    }
                    int of = snapshot.flags[j];
                    if ((of & WorldTickSnapshot.FLAG_PUSHABLE) == 0 || (of & WorldTickSnapshot.FLAG_REMOVED) != 0) {
                        return;
                    }

                    // AABB intersection test on primitive snapshot
                    if (ax1 > snapshot.minX[j] && ax0 < snapshot.maxX[j]
                        && ay1 > snapshot.minY[j] && ay0 < snapshot.maxY[j]
                        && az1 > snapshot.minZ[j] && az0 < snapshot.maxZ[j]) {

                        double dx = snapshot.posX[j] - px;
                        double dz = snapshot.posZ[j] - pz;
                        double maxAbs = Math.max(Math.abs(dx), Math.abs(dz));
                        if (maxAbs >= 0.01D) {
                            double dist = Math.sqrt(dx * dx + dz * dz);
                            double inv = 1.0D / dist;
                            dx *= inv;
                            dz *= inv;
                            double scale = Math.min(1.0D, inv) * 0.05D;
                            snapshot.deltaVx[idx] -= dx * scale;
                            snapshot.deltaVz[idx] -= dz * scale;
                            hitCount[0]++;
                        }
                    }
                });
            }
        });
    }

    /**
     * Applies pre-computed collision impulse on the main server thread.
     */
    public static boolean applyPrecomputedPush(Entity entity, WorldTickSnapshot snapshot) {
        if (!LighterConfig.threadingEnabled || !LighterConfig.threadingParallelCollisions) {
            return false;
        }
        int idx = snapshot.indexOf(entity.getId());
        if (idx < 0) {
            return false;
        }
        double dvx = snapshot.deltaVx[idx];
        double dvz = snapshot.deltaVz[idx];
        if (dvx != 0.0D || dvz != 0.0D) {
            entity.push(dvx, 0.0D, dvz);
        }
        return true;
    }
}
