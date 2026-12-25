package org.lighter.physics;

import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.Painting;
import org.lighter.LighterConfig;

/**
 * Broadphase collision capping and static entity exclusion for {@link LivingEntity#pushEntities}
 * and {@code ServerLevel#getEntities} broadphase queries.
 */
public final class CollisionOptimizer {

    private CollisionOptimizer() {}

    /**
     * Returns true if {@code entity} is a non-ticking static entity that can be skipped
     * during internal physics/collision broadphase queries.
     */
    public static boolean isStaticBroadphaseExcluded(Entity entity) {
        if (!LighterConfig.excludeStaticEntitiesFromBroadphase) {
            return false;
        }
        if (entity instanceof ArmorStand stand) {
            return stand.isMarker() || !stand.isPushable();
        }
        if (entity instanceof ItemFrame || entity instanceof Painting) {
            return true;
        }
        return entity instanceof LivingEntity living && living.isSleeping();
    }

    /**
     * Applies entity-to-entity push impulses capped at {@code physics.max-entity-collisions}.
     */
    public static void cappedPushEntities(LivingEntity self, List<Entity> candidates) {
        int cap = LighterConfig.physicsMaxEntityCollisions;
        int pushed = 0;
        for (int i = 0, len = candidates.size(); i < len; i++) {
            Entity other = candidates.get(i);
            if (isStaticBroadphaseExcluded(other)) {
                continue;
            }
            self.doPush(other);
            if (++pushed >= cap) {
                break;
            }
        }
    }
}
