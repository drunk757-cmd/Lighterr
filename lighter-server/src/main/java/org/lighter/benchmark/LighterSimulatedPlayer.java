package org.lighter.benchmark;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ReferenceCountUtil;
import java.util.concurrent.ThreadLocalRandom;
import javax.annotation.Nullable;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Simulated {@link ServerPlayer} for Lighter's built-in 300+ player stress benchmark.
 */
public final class LighterSimulatedPlayer extends ServerPlayer {

    public final boolean fullMode;
    @Nullable
    public final EmbeddedChannel embeddedChannel;
    private double walkAngle;
    private int ticksUntilTurn;

    public LighterSimulatedPlayer(
        MinecraftServer server,
        ServerLevel level,
        GameProfile profile,
        ClientInformation clientInfo,
        boolean fullMode,
        @Nullable EmbeddedChannel embeddedChannel
    ) {
        super(server, level, profile, clientInfo);
        this.fullMode = fullMode;
        this.embeddedChannel = embeddedChannel;
        this.walkAngle = ThreadLocalRandom.current().nextDouble(Math.PI * 2.0);
        this.ticksUntilTurn = ThreadLocalRandom.current().nextInt(20, 80);
        this.setInvulnerable(true);
    }

    public void tickBot() {
        // Drain outbound Netty buffers in full mode to prevent EmbeddedChannel queue buildup
        if (this.embeddedChannel != null) {
            Object msg;
            while ((msg = this.embeddedChannel.readOutbound()) != null) {
                ReferenceCountUtil.safeRelease(msg);
            }
        }

        if (--this.ticksUntilTurn <= 0) {
            this.walkAngle += ThreadLocalRandom.current().nextDouble(-1.2, 1.2);
            this.ticksUntilTurn = ThreadLocalRandom.current().nextInt(20, 80);
        }

        double speed = 0.215; // realistic sprint-walk blocks/tick
        double dx = Math.cos(this.walkAngle) * speed;
        double dz = Math.sin(this.walkAngle) * speed;
        double nextX = this.getX() + dx;
        double nextZ = this.getZ() + dz;
        double nextY = this.getY();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));

        if (this.fullMode && this.connection != null && this.embeddedChannel != null && this.embeddedChannel.isActive()) {
            this.connection.handleMovePlayer(new ServerboundMovePlayerPacket.PosRot(
                nextX, nextY, nextZ, yaw, 0.0F, this.onGround(), false
            ));
        } else {
            // Headless mode: direct position + ChunkMap tracking update
            this.setPos(nextX, nextY, nextZ);
            this.setYRot(yaw);
            this.level().getChunkSource().move(this);
        }
    }

    public void disconnectBot() {
        if (this.embeddedChannel != null && this.embeddedChannel.isOpen()) {
            Object msg;
            while ((msg = this.embeddedChannel.readOutbound()) != null) {
                ReferenceCountUtil.safeRelease(msg);
            }
            this.embeddedChannel.close();
        }
    }
}
