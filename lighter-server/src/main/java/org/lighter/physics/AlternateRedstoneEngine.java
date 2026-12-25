package org.lighter.physics;

import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.lighter.LighterConfig;

/**
 * Iterative, deduplicated topological redstone wire solver (Alternate Current style).
 *
 * <p>Replaces recursive {@code RedStoneWireBlock} neighbor cascades with a bounded
 * {@link LongLinkedOpenHashSet} worklist so each wire node is evaluated and notified at most
 * once per power-state change, eliminating exponential comparator/observer update storms.</p>
 */
public final class AlternateRedstoneEngine {

    private static final Direction[] ALL_DIRECTIONS = Direction.values();

    private static final ThreadLocal<LongLinkedOpenHashSet> QUEUE =
        ThreadLocal.withInitial(() -> new LongLinkedOpenHashSet(256));
    private static final ThreadLocal<LongLinkedOpenHashSet> NOTIFY_SET =
        ThreadLocal.withInitial(() -> new LongLinkedOpenHashSet(256));
    private static final ThreadLocal<Boolean> IN_SOLVE =
        ThreadLocal.withInitial(() -> Boolean.FALSE);

    private AlternateRedstoneEngine() {}

    public static boolean updateWireIterative(Level level, BlockPos origin, BlockState initialState) {
        if (!LighterConfig.alternateCurrentRedstone || level.isClientSide()) {
            return false;
        }
        if (IN_SOLVE.get()) {
            // Re-entrant call during topological sweep: enqueue instead of recursing
            QUEUE.get().add(origin.asLong());
            return true;
        }

        IN_SOLVE.set(true);
        LongLinkedOpenHashSet queue = QUEUE.get();
        LongLinkedOpenHashSet notify = NOTIFY_SET.get();
        queue.clear();
        notify.clear();
        queue.add(origin.asLong());

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos neighbor = new BlockPos.MutableBlockPos();

        try {
            while (!queue.isEmpty()) {
                long posLong = queue.removeFirstLong();
                cursor.set(posLong);
                if (!level.isLoaded(cursor)) {
                    continue;
                }
                BlockState state = level.getBlockState(cursor);
                if (!state.is(Blocks.REDSTONE_WIRE)) {
                    continue;
                }

                int oldPower = state.getValue(RedStoneWireBlock.POWER);
                int newPower = computeWirePower(level, cursor, neighbor);

                if (oldPower != newPower) {
                    BlockState updated = state.setValue(RedStoneWireBlock.POWER, newPower);
                    if (level.setBlock(cursor, updated, 2)) {
                        notify.add(posLong);
                        for (Direction dir : ALL_DIRECTIONS) {
                            neighbor.setWithOffset(cursor, dir);
                            long nLong = neighbor.asLong();
                            if (level.getBlockState(neighbor).is(Blocks.REDSTONE_WIRE)) {
                                queue.add(nLong);
                            } else {
                                notify.add(nLong);
                            }
                        }
                    }
                }
            }

            // Emit deduplicated neighbor notifications after all wire power levels stabilize
            var it = notify.iterator();
            while (it.hasNext()) {
                cursor.set(it.nextLong());
                if (level.isLoaded(cursor)) {
                    level.updateNeighborsAt(cursor, Blocks.REDSTONE_WIRE);
                }
            }
            return true;
        } finally {
            queue.clear();
            notify.clear();
            IN_SOLVE.set(false);
        }
    }

    private static int computeWirePower(Level level, BlockPos pos, BlockPos.MutableBlockPos scratch) {
        int bestSignal = level.getBestNeighborSignal(pos);
        if (bestSignal >= 15) {
            return 15;
        }
        int maxWire = 0;
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            scratch.setWithOffset(pos, dir);
            BlockState s = level.getBlockState(scratch);
            if (s.is(Blocks.REDSTONE_WIRE)) {
                maxWire = Math.max(maxWire, s.getValue(RedStoneWireBlock.POWER));
            } else if (s.isRedstoneConductor(level, scratch)) {
                scratch.move(Direction.UP);
                BlockState up = level.getBlockState(scratch);
                if (up.is(Blocks.REDSTONE_WIRE)) {
                    maxWire = Math.max(maxWire, up.getValue(RedStoneWireBlock.POWER));
                }
            } else {
                scratch.move(Direction.DOWN);
                BlockState down = level.getBlockState(scratch);
                if (down.is(Blocks.REDSTONE_WIRE)) {
                    maxWire = Math.max(maxWire, down.getValue(RedStoneWireBlock.POWER));
                }
            }
        }
        return Math.max(bestSignal, Math.max(0, maxWire - 1));
    }
}
