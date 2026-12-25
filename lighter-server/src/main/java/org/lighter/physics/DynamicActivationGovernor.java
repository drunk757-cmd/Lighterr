package org.lighter.physics;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.lighter.LighterConfig;

/**
 * Dynamic Activation Range (DAB) and Idle Gravity Skip governor.
 *
 * <p>Uses {@code LighterSpatialGrid} to find the nearest {@link ServerPlayer} in O(1) without
 * scanning the full player list, throttling distant AI ticks and skipping redundant
 * gravity/support-block checks for stationary grounded entities.</p>
 */
public final class DynamicActivationGovernor {

    private DynamicActivationGovernor() {}

    /**
     * Returns the tick interval for {@code entity}: {@code 1} within DAB range (20 TPS),
     * or {@link LighterConfig#physicsDabTickInterval} (4-5 TPS) beyond range.
     */
    public static int computeTickInterval(ServerLevel level, Entity entity) {
        if (!LighterConfig.dynamicActivationRange || entity instanceof ServerPlayer) {
            return 1;
        }
        if (!(entity instanceof Mob)) {
            return 1;
        }

        double range = LighterConfig.dabStartDistance;
        double rangeSqr = range * range;
        int chunkRadius = ((int) Math.ceil(range) >> 4) + 1;
        int cx = entity.chunkPosition().x;
        int cz = entity.chunkPosition().z;

        final double[] minDistSqr = {Double.MAX_VALUE};
        level.lighter$getSpatialGrid().forEachPlayerInRadius(cx, cz, chunkRadius, playerId -> {
            if (level.getEntity(playerId) instanceof ServerPlayer player && !player.isSpectator()) {
                double d = player.distanceToSqr(entity);
                if (d < minDistSqr[0]) {
                    minDistSqr[0] = d;
                }
            }
        });

        return minDistSqr[0] <= rangeSqr ? 1 : LighterConfig.physicsDabTickInterval;
    }

    /**
     * Returns true when {@code entity} is stationary on ground and its supporting block state
     * has not changed since the previous tick.
     */
    public static boolean shouldSkipGravityAndSupportCheck(Entity entity) {
        if (!LighterConfig.idleGravitySkip || !entity.onGround()) {
            return false;
        }
        if (!entity.getDeltaMovement().equals(Vec3.ZERO)) {
            entity.lighter$lastSupportState = null;
            return false;
        }
        BlockPos below = entity.getBlockPosBelowThatAffectsMyMovement();
        BlockState currentSupport = entity.level().getBlockState(below);
        if (currentSupport == entity.lighter$lastSupportState) {
            return true;
        }
        entity.lighter$lastSupportState = currentSupport;
        return false;
    }
}
