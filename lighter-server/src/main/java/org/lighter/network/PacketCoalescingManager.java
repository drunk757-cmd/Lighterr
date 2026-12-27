package org.lighter.network;

import io.netty.channel.Channel;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import org.lighter.LighterConfig;

/**
 * Tick-end Netty packet flush coalescer.
 *
 * <p>Suppresses per-packet {@code ctx.flush()} calls during entity broadcast and chunk-send
 * loops by enqueuing dirty {@link Connection}s once per tick and issuing a single
 * {@link Channel#flush()} per active connection at the end of {@code MinecraftServer#tickChildren}.</p>
 */
public final class PacketCoalescingManager {

    private static final ConcurrentLinkedQueue<Connection> DIRTY_CONNECTIONS = new ConcurrentLinkedQueue<>();
    private static final Set<Connection> PENDING_SET = ConcurrentHashMap.newKeySet();

    private PacketCoalescingManager() {}

    public static boolean shouldCoalesce(Connection connection, Packet<?> packet) {
        if (!LighterConfig.networkCoalesceFlush || !connection.isConnected()) {
            return false;
        }
        return !shouldBypassCoalescing(packet);
    }

    public static boolean shouldBypassCoalescing(Packet<?> packet) {
        return packet instanceof ClientboundDisconnectPacket
            || packet instanceof ClientboundKeepAlivePacket
            || packet instanceof ClientboundPlayerPositionPacket
            || packet.isTerminal();
    }

    public static void markDirty(Connection connection) {
        if (PENDING_SET.add(connection)) {
            DIRTY_CONNECTIONS.offer(connection);
        }
    }

    /**
     * Flushes all dirty connections once at the end of the server tick.
     */
    public static void flushAll() {
        Connection conn;
        while ((conn = DIRTY_CONNECTIONS.poll()) != null) {
            PENDING_SET.remove(conn);
            Channel ch = conn.channel;
            if (ch != null && ch.isActive()) {
                ch.flush();
            }
        }
    }
}
