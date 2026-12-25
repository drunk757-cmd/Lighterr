package org.lighter.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.lighter.LighterConfig;
import org.lighter.benchmark.LighterBotManager;
import org.lighter.memory.OffHeapArenaManager;
import org.lighter.network.SharedChunkPacketCache;
import org.lighter.storage.AsyncChunkIOExecutor;

/**
 * Brigadier command handler for `/lighter metrics`, `/lighter reload`, and `/lighter bot ...`.
 */
public final class LighterCommand {

    private LighterCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(
            Commands.literal("lighter")
                .requires(src -> src.hasPermission(4) || src.getBukkitSender().hasPermission("lighter.admin"))
                .then(Commands.literal("reload").executes(ctx -> executeReload(ctx.getSource())))
                .then(Commands.literal("metrics").executes(ctx -> executeMetrics(ctx.getSource())))
                .then(
                    Commands.literal("bot")
                        .then(
                            Commands.literal("spawn")
                                .then(
                                    Commands.argument("count", IntegerArgumentType.integer(1, 500))
                                        .then(
                                            Commands.argument("mode", StringArgumentType.word())
                                                .suggests((c, b) -> {
                                                    b.suggest("full");
                                                    b.suggest("headless");
                                                    return b.buildFuture();
                                                })
                                                .then(
                                                    Commands.argument("spread-radius", IntegerArgumentType.integer(1, 5000))
                                                        .executes(ctx -> executeBotSpawn(
                                                            ctx.getSource(),
                                                            IntegerArgumentType.getInteger(ctx, "count"),
                                                            StringArgumentType.getString(ctx, "mode"),
                                                            IntegerArgumentType.getInteger(ctx, "spread-radius")
                                                        ))
                                                )
                                        )
                                )
                        )
                        .then(Commands.literal("clear").executes(ctx -> executeBotClear(ctx.getSource())))
                        .then(Commands.literal("status").executes(ctx -> executeBotStatus(ctx.getSource())))
                )
        );
    }

    private static int executeReload(CommandSourceStack source) {
        LighterConfig.reload();
        AsyncChunkIOExecutor.refreshLimiter();
        source.sendSuccess(() -> Component.literal("[Lighter] Reloaded lighter.yml configuration."), true);
        return 1;
    }

    private static int executeBotSpawn(CommandSourceStack source, int count, String mode, int spreadRadius) {
        if (!LighterConfig.benchmarkEnabled) {
            source.sendFailure(Component.literal("[Lighter] Bot benchmark is disabled in lighter.yml."));
            return 0;
        }
        boolean fullMode;
        if ("full".equalsIgnoreCase(mode)) {
            fullMode = true;
        } else if ("headless".equalsIgnoreCase(mode)) {
            fullMode = false;
        } else {
            source.sendFailure(Component.literal("[Lighter] Invalid mode '" + mode + "'. Use 'full' or 'headless'."));
            return 0;
        }

        MinecraftServer server = source.getServer();
        ServerLevel level = source.getLevel();
        int spawned = LighterBotManager.spawnBots(server, level, count, fullMode, spreadRadius);
        source.sendSuccess(() -> Component.literal(String.format(
            "[Lighter] Spawned %d %s bots within radius %d (Total active: %d/%d).",
            spawned, fullMode ? "full" : "headless", spreadRadius,
            LighterBotManager.getActiveBotCount(), LighterConfig.benchmarkMaxBots
        )), true);
        return spawned;
    }

    private static int executeBotClear(CommandSourceStack source) {
        int cleared = LighterBotManager.clearBots(source.getServer());
        source.sendSuccess(() -> Component.literal("[Lighter] Cleared " + cleared + " simulated bots."), true);
        return cleared;
    }

    private static int executeBotStatus(CommandSourceStack source) {
        int total = LighterBotManager.getActiveBotCount();
        int full = LighterBotManager.getFullModeBotCount();
        int headless = total - full;
        source.sendSuccess(() -> Component.literal(String.format(
            "[Lighter] Bots active: %d/%d (full: %d, headless: %d)",
            total, LighterConfig.benchmarkMaxBots, full, headless
        )), false);
        return 1;
    }

    private static int executeMetrics(CommandSourceStack source) {
        MinecraftServer server = source.getServer();

        long[] rawNanos = server.getTickTimesNanos();
        double[] msptSamples = new double[rawNanos.length];
        double sum = 0.0;
        double maxMspt = 0.0;
        for (int i = 0; i < rawNanos.length; i++) {
            double ms = rawNanos[i] / 1_000_000.0;
            msptSamples[i] = ms;
            sum += ms;
            if (ms > maxMspt) maxMspt = ms;
        }
        double avgMspt = sum / Math.max(1, msptSamples.length);
        Arrays.sort(msptSamples);
        double p95Mspt = msptSamples[(int) Math.min(msptSamples.length - 1, Math.floor(msptSamples.length * 0.95))];
        double tps = Math.min(20.0, 1000.0 / Math.max(50.0, avgMspt));

        Runtime rt = Runtime.getRuntime();
        long heapUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
        long heapCommittedMb = rt.totalMemory() / (1024L * 1024L);
        long heapMaxMb = rt.maxMemory() / (1024L * 1024L);

        double offHeapMb = OffHeapArenaManager.getAllocatedBytes() / (1024.0 * 1024.0);
        long directBufMb = 0L;
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            if ("direct".equals(pool.getName())) {
                directBufMb = pool.getMemoryUsed() / (1024L * 1024L);
                break;
            }
        }

        int botCount = LighterBotManager.getActiveBotCount();
        int realPlayers = Math.max(0, server.getPlayerCount() - LighterBotManager.getFullModeBotCount());
        int loadedChunks = 0;
        int tickingEntities = 0;
        int dabThrottled = 0;
        int sleepingBlockEntities = 0;

        for (ServerLevel lvl : server.getAllLevels()) {
            loadedChunks += lvl.getChunkSource().getLoadedChunksCount();
            for (Entity e : lvl.getAllEntities()) {
                tickingEntities++;
                if (e.lighter$dabTickCounter > 0) {
                    dabThrottled++;
                }
            }
            for (var holder : lvl.getChunkSource().chunkMap.visibleChunkMap.values()) {
                LevelChunk chunk = holder.getTickingChunk();
                if (chunk != null) {
                    for (var be : chunk.getBlockEntities().values()) {
                        if (be.lighter$sleeping) {
                            sleepingBlockEntities++;
                        }
                    }
                }
            }
        }

        String report = String.format(
            """
            §6=== Lighter Engine Metrics ===
            §eTPS: §f%.2f §7| §eMSPT (Avg/P95/Max): §f%.2f / %.2f / %.2f ms
            §eHeap (Used/Committed/Max): §f%d / %d / %d MB
            §eOff-Heap Native: §f%.2f / %d MB §7| §eDirect Buffers: §f%d MB
            §ePlayers (Real/Bots): §f%d / %d §7| §eLoaded Chunks: §f%d
            §eShared Packet Cache Hit Rate: §f%.1f%%
            §eEntities (Total/DAB-Throttled): §f%d / %d §7| §eSleeping BlockEntities: §f%d""",
            tps, avgMspt, p95Mspt, maxMspt,
            heapUsedMb, heapCommittedMb, heapMaxMb,
            offHeapMb, LighterConfig.maxOffHeapMb, directBufMb,
            realPlayers, botCount, loadedChunks,
            SharedChunkPacketCache.getHitRatePercent(),
            tickingEntities, dabThrottled, sleepingBlockEntities
        );

        source.sendSuccess(() -> Component.literal(report), false);
        return 1;
    }
}
