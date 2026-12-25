package org.lighter.threading;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.RecursiveAction;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.lighter.LighterConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Dedicated {@link ForkJoinPool} for Bukkit-safe parallel tick computations.
 *
 * <p>Worker threads never mutate world state or fire Bukkit events; they read from
 * {@link WorldTickSnapshot} and write results into pre-allocated per-entity/per-fluid slots.</p>
 */
public final class LighterComputePool {

    private static final Logger LOGGER = LoggerFactory.getLogger("LighterComputePool");
    private static final AtomicInteger THREAD_ID = new AtomicInteger(1);

    private static volatile ForkJoinPool pool = createPool();

    private LighterComputePool() {}

    private static ForkJoinPool createPool() {
        int threads = Math.max(1, LighterConfig.threadingWorkerThreads);
        return new ForkJoinPool(
            threads,
            p -> {
                ForkJoinWorkerThread worker = ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(p);
                worker.setName("lighter-compute-" + THREAD_ID.getAndIncrement());
                worker.setDaemon(true);
                return worker;
            },
            (t, ex) -> LOGGER.error("Uncaught exception in Lighter compute worker {}", t.getName(), ex),
            false
        );
    }

    public static boolean shouldRunParallel(int itemCount) {
        return LighterConfig.threadingEnabled
            && itemCount >= LighterConfig.threadingMinEntitiesForParallel
            && !pool.isShutdown();
    }

    /**
     * Executes {@code task} over {@code [0, count)} in cache-friendly batches on {@link #pool},
     * blocking the caller until all batches complete. Falls back to synchronous execution if below threshold.
     */
    public static void runParallelRange(int count, int batchSize, RangeTask task) {
        if (count <= 0) {
            return;
        }
        if (!shouldRunParallel(count)) {
            task.accept(0, count);
            return;
        }

        int effectiveBatch = Math.max(16, batchSize);
        List<ForkJoinTask<Void>> tasks = new ArrayList<>((count + effectiveBatch - 1) / effectiveBatch);
        for (int start = 0; start < count; start += effectiveBatch) {
            final int from = start;
            final int to = Math.min(count, start + effectiveBatch);
            tasks.add(pool.submit(new RecursiveAction() {
                @Override
                protected void compute() {
                    task.accept(from, to);
                }
            }));
        }
        for (int i = 0, len = tasks.size(); i < len; i++) {
            tasks.get(i).join();
        }
    }

    public static void shutdown() {
        ForkJoinPool current = pool;
        current.shutdown();
        try {
            if (!current.awaitTermination(10, TimeUnit.SECONDS)) {
                LOGGER.warn("LighterComputePool did not terminate within 10s, forcing shutdown");
                current.shutdownNow();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            current.shutdownNow();
        }
    }

    @FunctionalInterface
    public interface RangeTask {
        void accept(int startInclusive, int endExclusive);
    }
}
