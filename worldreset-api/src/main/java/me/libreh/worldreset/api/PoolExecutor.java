package me.libreh.worldreset.api;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;

public final class PoolExecutor {
    private static final Logger LOGGER = LoggerFactory.getLogger(PoolExecutor.class);
    private static final ThreadLocal<PoolExecutor> CAPTURING = new ThreadLocal<>();
    private static final AtomicInteger THREAD_COUNT = new AtomicInteger();
    private static volatile @Nullable ForkJoinPool workers;

    private final Map<ResourceKey<Level>, LevelExecutor> levels = new ConcurrentHashMap<>();
    private volatile boolean throttled;

    public static int autoThreads() {
        return Math.max(1, Runtime.getRuntime().availableProcessors() / 4);
    }

    public <T> T capture(Supplier<T> creation) {
        PoolExecutor previous = CAPTURING.get();
        CAPTURING.set(this);
        try {
            return creation.get();
        } finally {
            if (previous == null) CAPTURING.remove(); else CAPTURING.set(previous);
        }
    }

    public void update(boolean throttled, int threads) {
        if (throttled) {
            ensureWorkers(threads);
        }
        if (this.throttled == throttled) return;
        this.throttled = throttled;
        LOGGER.info("WorldPool: background generation {}", throttled ? "throttled to " + threads + " thread(s)" : "at full speed");
    }

    public boolean isThrottled() {
        return throttled;
    }

    public void release(ResourceKey<Level> dimension) {
        LevelExecutor executor = levels.remove(dimension);
        if (executor != null) executor.released = true;
    }

    public void forget(ResourceKey<Level> dimension) {
        levels.remove(dimension);
    }

    public long completedTasks() {
        long total = 0;
        for (LevelExecutor executor : levels.values()) {
            total += executor.completed.sum();
        }
        return total;
    }

    public static Executor wrapIfCapturing(ResourceKey<Level> dimension, Executor original) {
        PoolExecutor owner = CAPTURING.get();
        if (owner == null) return original;
        LevelExecutor executor = new LevelExecutor(owner, original);
        owner.levels.put(dimension, executor);
        return executor;
    }

    public static @Nullable Executor redirectHop() {
        if (Thread.currentThread() instanceof Worker worker) {
            return worker.getPool();
        }
        PoolExecutor owner = CAPTURING.get();
        ForkJoinPool pool = workers;
        return owner != null && owner.throttled && pool != null ? pool : null;
    }

    private static synchronized void ensureWorkers(int threads) {
        int parallelism = Math.max(1, threads);
        ForkJoinPool pool = workers;
        if (pool == null) {
            workers = new ForkJoinPool(parallelism, Worker::new,
                (thread, throwable) -> LOGGER.error("Uncaught exception in {}", thread.getName(), throwable), true);
        } else if (pool.getParallelism() != parallelism) {
            pool.setParallelism(parallelism);
        }
    }

    private static final class Worker extends ForkJoinWorkerThread {
        private Worker(ForkJoinPool pool) {
            super(null, pool, true);
            setName("Worker-WorldReset-Pool-" + THREAD_COUNT.getAndIncrement());
            setDaemon(true);
        }
    }

    private static final class LevelExecutor implements Executor {
        private final PoolExecutor owner;
        private final Executor original;
        private final LongAdder completed = new LongAdder();
        private volatile boolean released;

        private LevelExecutor(PoolExecutor owner, Executor original) {
            this.owner = owner;
            this.original = original;
        }

        @Override
        public void execute(@NotNull Runnable command) {
            if (released) {
                original.execute(command);
                return;
            }
            ForkJoinPool pool = workers;
            Executor target = owner.throttled && pool != null ? pool : original;
            target.execute(() -> {
                try {
                    command.run();
                } finally {
                    completed.increment();
                }
            });
        }
    }
}
