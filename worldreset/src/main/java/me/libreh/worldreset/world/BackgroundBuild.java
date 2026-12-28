package me.libreh.worldreset.world;

import me.libreh.worldreset.WorldReset;
import me.libreh.worldreset.api.ServerTaskExecutor;
import me.libreh.worldreset.api.WorldPool;
import me.libreh.worldreset.api.WorldPoolHost;
import me.libreh.worldreset.api.WorldPreloader;
import me.libreh.worldreset.config.ConfigManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

final class BackgroundBuild implements WorldPoolHost {
    private static final long TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(120);

    private final MinecraftServer server;
    private final ServerTaskExecutor taskExecutor;
    private final WorldPool pool;
    private long seed;
    private long startedNanos;
    private boolean active;
    private boolean building;
    private boolean failed;

    BackgroundBuild(MinecraftServer server, ServerTaskExecutor taskExecutor) {
        this.server = server;
        this.taskExecutor = taskExecutor;
        this.pool = new WorldPool(server, this, taskExecutor, new WorldPreloader(server), WorldReset.MOD_ID);
    }

    void start(long seed) {
        cancel();
        this.seed = seed;
        startedNanos = System.nanoTime();
        active = true;
        pool.request();
    }

    void tick() {
        if (!active || failed || pool.isReady()) return;
        pool.tick();
        if (pool.getState() != WorldPool.PoolState.IDLE) {
            building = true;
        } else if (building && !pool.isReady()) {
            failed = true;
        }
        if (System.nanoTime() - startedNanos > TIMEOUT_NANOS) failed = true;
    }

    void cancel() {
        if (active) pool.cleanup();
        active = false;
        building = false;
        failed = false;
    }

    boolean hasFailed() {
        return failed;
    }

    WorldPool pool() {
        return pool;
    }

    @Override
    public int maxPoolSize() {
        return 0;
    }

    @Override
    public long nextSeed() {
        return seed;
    }

    @Override
    public float resolvePreloadDistance(MinecraftServer server) {
        return ConfigManager.config().resolvePreloadDistance(server);
    }

    @Override
    public CompletableFuture<@Nullable BlockPos> findSpawn(ServerLevel overworld) {
        return SpawnSearch.findSpawnAsync(overworld, ConfigManager.config().world.spawnNear.copy(), server, taskExecutor);
    }
}
