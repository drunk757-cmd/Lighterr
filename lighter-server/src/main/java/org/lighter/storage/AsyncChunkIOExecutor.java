package org.lighter.storage;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.lighter.LighterConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Java 21 Virtual-Thread executor for chunk region I/O, Zstd decompression, and NBT serialization.
 *
 * <p>Bounded by a {@link Semaphore} ({@code storage.max-concurrent-io}) so 300+ exploring players
 * cannot exhaust file descriptors or direct {@link java.nio.ByteBuffer} pools.</p>
 */
public final class AsyncChunkIOExecutor {

    private static final Logger LOGGER = LoggerFactory.getLogger("AsyncChunkIOExecutor");

    private static final ExecutorService VIRTUAL_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();
    private static volatile Semaphore ioLimiter = new Semaphore(LighterConfig.storageMaxConcurrentIo);

    private AsyncChunkIOExecutor() {}

    public static void refreshLimiter() {
        ioLimiter = new Semaphore(Math.max(4, LighterConfig.storageMaxConcurrentIo));
    }

    public static <T> CompletableFuture<T> submitRead(Supplier<T> ioTask) {
        if (!LighterConfig.asyncVirtualThreadChunkIo) {
            try {
                return CompletableFuture.completedFuture(ioTask.get());
            } catch (Throwable t) {
                return CompletableFuture.failedFuture(t);
            }
        }

        CompletableFuture<T> future = new CompletableFuture<>();
        VIRTUAL_EXECUTOR.execute(() -> {
            Semaphore limiter = ioLimiter;
            try {
                limiter.acquire();
                try {
                    future.complete(ioTask.get());
                } finally {
                    limiter.release();
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                future.completeExceptionally(ie);
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        return future;
    }

    public static CompletableFuture<Void> submitWrite(IORunnable ioTask) {
        if (!LighterConfig.asyncVirtualThreadChunkIo) {
            try {
                ioTask.run();
                return CompletableFuture.completedFuture(null);
            } catch (Throwable t) {
                return CompletableFuture.failedFuture(t);
            }
        }

        CompletableFuture<Void> future = new CompletableFuture<>();
        VIRTUAL_EXECUTOR.execute(() -> {
            Semaphore limiter = ioLimiter;
            try {
                limiter.acquire();
                try {
                    ioTask.run();
                    future.complete(null);
                } finally {
                    limiter.release();
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                future.completeExceptionally(ie);
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        return future;
    }

    public static void shutdown() {
        VIRTUAL_EXECUTOR.shutdown();
        try {
            if (!VIRTUAL_EXECUTOR.awaitTermination(15, TimeUnit.SECONDS)) {
                LOGGER.warn("AsyncChunkIOExecutor did not terminate within 15s, forcing shutdown");
                VIRTUAL_EXECUTOR.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            VIRTUAL_EXECUTOR.shutdownNow();
        }
    }

    @FunctionalInterface
    public interface IORunnable {
        void run() throws Exception;
    }
}
