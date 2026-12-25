package org.lighter.network;

import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.entity.EntityAirChangeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.vehicle.VehicleUpdateEvent;
import org.lighter.LighterConfig;

/**
 * Volatile listener-presence guard for high-frequency Bukkit events.
 *
 * <p>Recomputed only when {@code PluginManager#registerEvents} or {@code HandlerList#bakeAll}
 * executes, allowing CraftBukkit/Paper call sites to skip {@code CraftBlock}, {@code CraftEntity},
 * and {@code Location} allocations when no plugin listens to that event.</p>
 */
public final class EventShortCircuitGuard {

    public static volatile boolean hasPlayerMoveListeners = true;
    public static volatile boolean hasBlockPhysicsListeners = true;
    public static volatile boolean hasEntityAirChangeListeners = true;
    public static volatile boolean hasVehicleUpdateListeners = true;
    public static volatile boolean hasBlockFromToListeners = true;

    private EventShortCircuitGuard() {}

    public static void refresh() {
        hasPlayerMoveListeners = PlayerMoveEvent.getHandlerList().getRegisteredListeners().length > 0;
        hasBlockPhysicsListeners = BlockPhysicsEvent.getHandlerList().getRegisteredListeners().length > 0;
        hasEntityAirChangeListeners = EntityAirChangeEvent.getHandlerList().getRegisteredListeners().length > 0;
        hasVehicleUpdateListeners = VehicleUpdateEvent.getHandlerList().getRegisteredListeners().length > 0;
        hasBlockFromToListeners = BlockFromToEvent.getHandlerList().getRegisteredListeners().length > 0;
    }

    public static boolean canSkipPlayerMove() {
        return LighterConfig.networkEventShortCircuit && !hasPlayerMoveListeners;
    }

    public static boolean canSkipBlockPhysics() {
        return LighterConfig.networkEventShortCircuit && !hasBlockPhysicsListeners;
    }

    public static boolean canSkipEntityAirChange() {
        return LighterConfig.networkEventShortCircuit && !hasEntityAirChangeListeners;
    }

    public static boolean canSkipVehicleUpdate() {
        return LighterConfig.networkEventShortCircuit && !hasVehicleUpdateListeners;
    }

    public static boolean canSkipBlockFromTo() {
        return LighterConfig.networkEventShortCircuit && !hasBlockFromToListeners;
    }
}
