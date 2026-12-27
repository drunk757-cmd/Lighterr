package org.lighter.benchmark;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.channel.ChannelOption;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.lighter.LighterConfig;

/**
 * Manages simulated {@link LighterSimulatedPlayer} bots for `/lighter bot` benchmarks.
 */
public final class LighterBotManager {

    private static final List<LighterSimulatedPlayer> ACTIVE_BOTS = new ArrayList<>();
    private static final AtomicInteger BOT_SEQ = new AtomicInteger(1);

    private LighterBotManager() {}

    public static synchronized int spawnBots(MinecraftServer server, ServerLevel level, int count, boolean fullMode, int spreadRadius) {
        if (!LighterConfig.benchmarkEnabled) {
            return 0;
        }
        int allowed = Math.min(count, Math.max(0, LighterConfig.benchmarkMaxBots - ACTIVE_BOTS.size()));
        if (allowed <= 0) {
            return 0;
        }

        org.bukkit.Location spawn = level.getWorld().getSpawnLocation();
        double spawnX = spawn.getX() + 0.5;
        double spawnY = spawn.getY() + 1.0;
        double spawnZ = spawn.getZ() + 0.5;

        int spawned = 0;
        for (int i = 0; i < allowed; i++) {
            int id = BOT_SEQ.getAndIncrement();
            String name = "LighterBot_" + id;
            UUID uuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
            GameProfile profile = new GameProfile(uuid, name);

            double ox = ThreadLocalRandom.current().nextDouble(-spreadRadius, spreadRadius);
            double oz = ThreadLocalRandom.current().nextDouble(-spreadRadius, spreadRadius);

            EmbeddedChannel channel = null;
            Connection connection = null;
            if (fullMode) {
                channel = new EmbeddedChannel();
                channel.config().setOption(ChannelOption.ALLOCATOR, PooledByteBufAllocator.DEFAULT);
                connection = new Connection(PacketFlow.SERVERBOUND);
                connection.channel = channel;
            }

            LighterSimulatedPlayer bot = new LighterSimulatedPlayer(
                server, level, profile, ClientInformation.createDefault(), fullMode, channel
            );
            bot.setPos(spawnX + ox, spawnY, spawnZ + oz);

            if (fullMode) {
                CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
                bot.connection = new ServerGamePacketListenerImpl(server, connection, bot, cookie);
                server.getPlayerList().placeNewPlayer(connection, bot, cookie);
            } else {
                level.addNewPlayer(bot);
                level.getChunkSource().move(bot);
            }

            ACTIVE_BOTS.add(bot);
            spawned++;
        }
        return spawned;
    }

    public static void tickBots() {
        if (ACTIVE_BOTS.isEmpty()) {
            return;
        }
        for (int i = 0, len = ACTIVE_BOTS.size(); i < len; i++) {
            LighterSimulatedPlayer bot = ACTIVE_BOTS.get(i);
            if (!bot.isRemoved()) {
                bot.tickBot();
            }
        }
    }

    public static synchronized int clearBots(MinecraftServer server) {
        int count = ACTIVE_BOTS.size();
        for (LighterSimulatedPlayer bot : ACTIVE_BOTS) {
            try {
                if (bot.fullMode && bot.connection != null) {
                    server.getPlayerList().remove(bot);
                } else {
                    bot.level().removePlayerImmediately(bot, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
                }
                bot.disconnectBot();
            } catch (Throwable ignored) {}
        }
        ACTIVE_BOTS.clear();
        return count;
    }

    public static int getActiveBotCount() {
        return ACTIVE_BOTS.size();
    }

    public static int getFullModeBotCount() {
        int full = 0;
        for (int i = 0, len = ACTIVE_BOTS.size(); i < len; i++) {
            if (ACTIVE_BOTS.get(i).fullMode) {
                full++;
            }
        }
        return full;
    }
}
