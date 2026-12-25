package org.lighter.chunk;

import org.lighter.LighterConfig;

/**
 * Adaptive view & simulation distance governor for {@code ChunkMap}.
 * Clamps per-player distances when active players exceed threshold or heap pressure rises.
 */
public final class DynamicDistanceGovernor {

    private DynamicDistanceGovernor() {}

    public static boolean isThrottled(int playerCount) {
        if (!LighterConfig.dynamicDistanceGovernor) {
            return false;
        }
        if (playerCount > LighterConfig.governorPlayerThreshold) {
            return true;
        }
        return getHeapUsagePercent() >= LighterConfig.governorHeapThresholdPercent;
    }

    public static double getHeapUsagePercent() {
        Runtime rt = Runtime.getRuntime();
        long max = rt.maxMemory();
        if (max <= 0L) {
            return 0.0;
        }
        long used = rt.totalMemory() - rt.freeMemory();
        return (used * 100.0) / max;
    }

    public static int computeEffectiveViewDistance(int configuredViewDistance, int playerCount) {
        if (!isThrottled(playerCount)) {
            return configuredViewDistance;
        }
        double heapPct = getHeapUsagePercent();
        int min = LighterConfig.governorMinViewDistance;
        int max = Math.min(configuredViewDistance, LighterConfig.governorMaxViewDistance);
        if (heapPct >= 88.0 || playerCount >= LighterConfig.governorPlayerThreshold * 2) {
            return min;
        }
        return Math.max(min, max);
    }

    public static int computeEffectiveSimulationDistance(int configuredSimDistance, int playerCount) {
        if (!isThrottled(playerCount)) {
            return configuredSimDistance;
        }
        double heapPct = getHeapUsagePercent();
        int min = LighterConfig.governorMinSimulationDistance;
        int max = Math.min(configuredSimDistance, LighterConfig.governorMaxSimulationDistance);
        if (heapPct >= 85.0 || playerCount >= LighterConfig.governorPlayerThreshold * 2) {
            return min;
        }
        return Math.max(min, max);
    }
}
