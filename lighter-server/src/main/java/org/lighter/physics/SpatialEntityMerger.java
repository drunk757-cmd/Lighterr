package org.lighter.physics;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.lighter.LighterConfig;
import org.lighter.spatial.LighterSpatialGrid;

/**
 * Instant spatial merging of {@link ItemEntity} and {@link ExperienceOrb} on spawn via
 * {@code LighterSpatialGrid}, preventing entity tick list bloat from farms and mob grinders.
 */
public final class SpatialEntityMerger {

    private SpatialEntityMerger() {}

    /**
     * Attempts to merge {@code incoming} into an existing nearby entity within
     * {@code physics.spatial-merge-radius}.
     *
     * @return true if {@code incoming} was completely absorbed and need not be added to the world.
     */
    public static boolean tryMergeOnSpawn(ServerLevel level, Entity incoming) {
        if (!LighterConfig.instantSpatialItemXpMerge || incoming.isRemoved()) {
            return false;
        }
        if (incoming instanceof ItemEntity itemEntity) {
            return tryMergeItem(level, itemEntity);
        }
        if (incoming instanceof ExperienceOrb orb) {
            return tryMergeXp(level, orb);
        }
        return false;
    }

    private static boolean tryMergeItem(ServerLevel level, ItemEntity incoming) {
        ItemStack stack = incoming.getItem();
        if (stack.isEmpty() || stack.getCount() >= stack.getMaxStackSize()) {
            return false;
        }

        double radius = LighterConfig.physicsMergeRadius;
        double radiusSqr = radius * radius;
        int cx = incoming.chunkPosition().x;
        int cz = incoming.chunkPosition().z;

        final boolean[] absorbed = {false};
        LighterSpatialGrid.forLevel(level).forEachEntityInRadius(cx, cz, 1, id -> {
            if (absorbed[0]) {
                return;
            }
            if (!(level.getEntity(id) instanceof ItemEntity existing) || existing.isRemoved()) {
                return;
            }
            if (existing.distanceToSqr(incoming) > radiusSqr) {
                return;
            }
            ItemStack targetStack = existing.getItem();
            if (!ItemStack.isSameItemSameComponents(targetStack, stack)) {
                return;
            }
            int space = targetStack.getMaxStackSize() - targetStack.getCount();
            if (space <= 0) {
                return;
            }
            int transfer = Math.min(space, stack.getCount());
            targetStack.grow(transfer);
            existing.setItem(targetStack);
            stack.shrink(transfer);
            if (stack.isEmpty()) {
                incoming.discard();
                absorbed[0] = true;
            }
        });
        return absorbed[0];
    }

    private static boolean tryMergeXp(ServerLevel level, ExperienceOrb incoming) {
        double radius = LighterConfig.physicsMergeRadius;
        double radiusSqr = radius * radius;
        int cx = incoming.chunkPosition().x;
        int cz = incoming.chunkPosition().z;

        final boolean[] absorbed = {false};
        LighterSpatialGrid.forLevel(level).forEachEntityInRadius(cx, cz, 1, id -> {
            if (absorbed[0]) {
                return;
            }
            if (!(level.getEntity(id) instanceof ExperienceOrb existing) || existing.isRemoved()) {
                return;
            }
            if (existing.distanceToSqr(incoming) <= radiusSqr && existing.getValue() == incoming.getValue()) {
                existing.count += incoming.count;
                incoming.discard();
                absorbed[0] = true;
            }
        });
        return absorbed[0];
    }
}
