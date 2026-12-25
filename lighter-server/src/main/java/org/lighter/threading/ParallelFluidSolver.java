package org.lighter.threading;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import org.lighter.LighterConfig;

/**
 * Parallel pre-computation of fluid flow spread targets against {@link WorldTickSnapshot}.
 *
 * <p>Worker threads only evaluate immutable block/fluid states; actual {@code setBlock} and
 * {@code BlockFromToEvent} dispatch execute deterministically on the main server thread.</p>
 */
public final class ParallelFluidSolver {

    private static final Direction[] HORIZONTAL_DIRS = {
        Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
    };

    public record FluidTransition(long targetPosLong, FluidState newFluidState, Direction direction) {}

    private static final ConcurrentLinkedQueue<FluidTransition> PENDING_TRANSITIONS = new ConcurrentLinkedQueue<>();

    private ParallelFluidSolver() {}

    public static void solveBatch(
        List<BlockPos> fluidPositions,
        WorldTickSnapshot snapshot
    ) {
        if (!LighterConfig.threadingParallelFluids || fluidPositions.isEmpty()) {
            return;
        }

        int count = fluidPositions.size();
        LighterComputePool.runParallelRange(count, 32, (start, end) -> {
            List<FluidTransition> local = new ArrayList<>(16);
            for (int i = start; i < end; i++) {
                BlockPos pos = fluidPositions.get(i);
                FluidState current = snapshot.getFluidStateIfLoaded(pos);
                Fluid type = current.getType();
                if (!(type instanceof FlowingFluid flowing)) {
                    continue;
                }

                // Evaluate downward spread first (highest priority in Minecraft fluid physics)
                int x = pos.getX();
                int y = pos.getY();
                int z = pos.getZ();
                BlockState belowState = snapshot.getBlockStateIfLoaded(x, y - 1, z);
                if (belowState.isAir() || belowState.canBeReplaced(flowing)) {
                    FluidState belowFluid = flowing.getFlowing(8, true);
                    local.add(new FluidTransition(BlockPos.asLong(x, y - 1, z), belowFluid, Direction.DOWN));
                    continue;
                }

                // Evaluate horizontal spread if level > 1
                int level = current.getAmount();
                if (level <= 1) {
                    continue;
                }
                int nextLevel = level - 1;
                FluidState nextFlowing = flowing.getFlowing(nextLevel, false);

                for (Direction dir : HORIZONTAL_DIRS) {
                    int nx = x + dir.getStepX();
                    int nz = z + dir.getStepZ();
                    BlockState neighborState = snapshot.getBlockStateIfLoaded(nx, y, nz);
                    if (neighborState.isAir() || (neighborState.canBeReplaced(flowing) && neighborState.getFluidState().isEmpty())) {
                        local.add(new FluidTransition(BlockPos.asLong(nx, y, nz), nextFlowing, dir));
                    }
                }
            }
            if (!local.isEmpty()) {
                PENDING_TRANSITIONS.addAll(local);
            }
        });
    }

    /**
     * Applies pre-computed fluid transitions deterministically on the main server thread.
     */
    public static void applyPendingTransitions(ServerLevel level) {
        FluidTransition transition;
        BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();
        while ((transition = PENDING_TRANSITIONS.poll()) != null) {
            mutablePos.set(transition.targetPosLong());
            if (!level.isLoaded(mutablePos)) {
                continue;
            }
            BlockState current = level.getBlockState(mutablePos);
            if (!current.isAir() && !current.canBeReplaced(transition.newFluidState().getType())) {
                continue;
            }
            if (!org.lighter.network.EventShortCircuitGuard.canSkipBlockFromTo()) {
                org.bukkit.block.Block source = org.bukkit.craftbukkit.block.CraftBlock.at(
                    level, mutablePos.relative(transition.direction().getOpposite())
                );
                org.bukkit.event.block.BlockFromToEvent event = new org.bukkit.event.block.BlockFromToEvent(
                    source, org.bukkit.craftbukkit.block.CraftBlock.notchToBlockFace(transition.direction())
                );
                level.getCraftServer().getPluginManager().callEvent(event);
                if (event.isCancelled()) {
                    continue;
                }
            }
            level.setBlock(mutablePos, transition.newFluidState().createLegacyBlock(), 3);
        }
    }
}
