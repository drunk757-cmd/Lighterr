package org.lighter.physics;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.lighter.LighterConfig;

/**
 * Event-driven sleep manager for idle {@link HopperBlockEntity} and {@link AbstractFurnaceBlockEntity}
 * instances, removing them from active {@code Level#tickingBlockEntities} scanning until woken by
 * neighbor updates, inventory transfers, or item proximity.
 */
public final class BlockEntitySleepManager {

    private static final Direction[] DIRS = Direction.values();
    private static final Set<BlockEntity> SLEEPING_BLOCK_ENTITIES =
        Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private BlockEntitySleepManager() {}

    public static int getSleepingCount() {
        return SLEEPING_BLOCK_ENTITIES.size();
    }

    public static boolean isSleeping(BlockEntity be) {
        return SLEEPING_BLOCK_ENTITIES.contains(be);
    }

    public static void setSleeping(BlockEntity be, boolean sleeping) {
        if (sleeping) {
            SLEEPING_BLOCK_ENTITIES.add(be);
        } else {
            SLEEPING_BLOCK_ENTITIES.remove(be);
        }
    }

    public static boolean isSleepable(BlockEntity be) {
        return LighterConfig.eventDrivenBlockEntitySleep
            && (be instanceof HopperBlockEntity || be instanceof AbstractFurnaceBlockEntity);
    }

    public static boolean shouldEnterSleep(BlockEntity be, int idleTicks) {
        return isSleepable(be) && idleTicks >= LighterConfig.physicsBlockEntityIdleThreshold;
    }

    /**
     * Wakes any sleeping {@link BlockEntity} at {@code pos} or its 6 immediate neighbors.
     */
    public static void wakeAtAndAround(Level level, BlockPos pos) {
        if (!LighterConfig.eventDrivenBlockEntitySleep || level.isClientSide()) {
            return;
        }
        wakeSingle(level, pos);
        BlockPos.MutableBlockPos neighbor = new BlockPos.MutableBlockPos();
        for (Direction dir : DIRS) {
            neighbor.setWithOffset(pos, dir);
            wakeSingle(level, neighbor);
        }
    }

    private static void wakeSingle(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be != null && isSleepable(be)) {
            SLEEPING_BLOCK_ENTITIES.remove(be);
        }
    }
}
