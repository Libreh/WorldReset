package me.libreh.worldreset.api;

import net.casual.arcade.dimensions.level.CustomLevel;
import net.casual.arcade.dimensions.level.vanilla.VanillaDimension;
import net.casual.arcade.dimensions.level.vanilla.VanillaLikeLevels;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.HashMap;
import java.util.WeakHashMap;
import java.util.Set;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public class WorldPool {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorldPool.class);
    // Wall time, not ticks: a test server ticks far faster than 20 TPS and a lagging one far slower
    private static final long STALL_NANOS = TimeUnit.SECONDS.toNanos(90);
    // Caps each check's step so time spent paused (an empty server stops ticking) doesn't count as a stall
    private static final long MAX_STALL_STEP_NANOS = TimeUnit.SECONDS.toNanos(1);
    private static final int STALL_DUMP_FRAMES = 12;
    private static final BlockPos FALLBACK_PRELOAD_CENTER = new BlockPos(0, 64, 0);

    private static final Set<ServerLevel> UNCLAIMED = Collections.newSetFromMap(new WeakHashMap<>());

    private final MinecraftServer server;
    private final WorldPoolHost host;
    private final ServerTaskExecutor taskExecutor;
    private final WorldPreloader preloader;
    private final String modId;
    private final PoolExecutor poolExecutor = new PoolExecutor();

    private final ConcurrentLinkedQueue<PooledWorlds> readyPool = new ConcurrentLinkedQueue<>();
    private final Map<ResourceKey<Level>, List<ChunkPos>> heldChunks = new HashMap<>();
    private PoolState state = PoolState.IDLE;
    private long stalledNanos;
    private long lastStallCheckNanos;
    private long lastProgressMark = -1;
    private boolean demanded;

    private long pendingSeed;
    private VanillaLikeLevels pendingLevels;
    private ServerLevel pendingOverworld;
    private BlockPos pendingSpawn;
    private CompletableFuture<VanillaLikeLevels> worldCreationFuture;
    private CompletableFuture<BlockPos> spawnSearchFuture;
    private CompletableFuture<Void> preloadFuture;

    private List<ResourceKey<Level>> currentKeys = List.of();
    private List<ResourceKey<Level>> previousKeys = List.of();

    public enum PoolState {
        IDLE,
        CREATING,
        SPAWN_FINDING,
        PRELOADING
    }

    public WorldPool(MinecraftServer server, WorldPoolHost host, ServerTaskExecutor taskExecutor, WorldPreloader preloader, String modId) {
        this.server = server;
        this.host = host;
        this.taskExecutor = taskExecutor;
        this.preloader = preloader;
        this.modId = modId;
    }

    private ResourceKey<Level> generatePoolKey(String dimensionType) {
        return DimensionKeys.generate(modId, dimensionType);
    }

    private void setState(PoolState newState) {
        this.state = newState;
        this.stalledNanos = 0;
        this.lastStallCheckNanos = System.nanoTime();
        this.lastProgressMark = progressMark();
    }

    private long progressMark() {
        return poolExecutor.completedTasks() + preloader.getLoadedChunkCount();
    }

    public static boolean isUnclaimed(ServerLevel level) {
        return UNCLAIMED.contains(level);
    }

    public boolean isOnDemand() {
        return host.maxPoolSize() <= 0;
    }

    private int capacity() {
        return Math.max(1, host.maxPoolSize());
    }

    private boolean isStalled() {
        long now = System.nanoTime();
        long step = Math.min(now - lastStallCheckNanos, MAX_STALL_STEP_NANOS);
        lastStallCheckNanos = now;
        long mark = progressMark();
        if (mark != lastProgressMark) {
            lastProgressMark = mark;
            stalledNanos = 0;
            return false;
        }
        stalledNanos += step;
        return stalledNanos > STALL_NANOS;
    }

    private void logStall() {
        LOGGER.error("WorldPool: no progress in {} for over {} s (preload {}/{} chunks, {} chunk tasks, throttled={}), forcing recovery",
            state, TimeUnit.NANOSECONDS.toSeconds(STALL_NANOS), preloader.getLoadedChunkCount(), preloader.getTotalChunkCount(),
            poolExecutor.completedTasks(), poolExecutor.isThrottled());
        Thread.getAllStackTraces().forEach((thread, stack) -> {
            boolean worker = thread instanceof ForkJoinWorkerThread || thread.getName().startsWith("IO-Worker");
            if (!worker || stack.length == 0 || isIdleWorker(stack)) return;
            String frames = Arrays.stream(stack).limit(STALL_DUMP_FRAMES)
                .map(StackTraceElement::toString)
                .collect(Collectors.joining("\n\tat "));
            LOGGER.error("WorldPool stall | {} ({}):\n\tat {}", thread.getName(), thread.getState(), frames);
        });
    }

    private static boolean isIdleWorker(StackTraceElement[] stack) {
        for (int i = 0; i < Math.min(6, stack.length); i++) {
            String method = stack[i].getMethodName();
            if (method.equals("awaitWork") || method.equals("getTask")) return true;
        }
        return false;
    }

    public void kickOff(long seed) {
        if (state != PoolState.IDLE || readyPool.size() >= capacity()) {
            if (readyPool.size() >= capacity()) {
                LOGGER.warn("WorldPool.kickOff called while pool is full (size={}), ignoring", readyPool.size());
            } else {
                LOGGER.warn("WorldPool.kickOff called while state is {}, ignoring", state);
            }
            return;
        }
        this.pendingSeed = seed;
        setState(PoolState.CREATING);
        LOGGER.info("WorldPool: starting background generation (seed={})", seed);
    }

    public void tick() {
        tick(true);
    }

    public void tick(boolean allowKickOff) {
        poolExecutor.update(host.throttlePool(), host.poolWorkerThreads());
        if (state != PoolState.IDLE && isStalled()) {
            logStall();
            cleanup();
        }
        switch (state) {
            case IDLE -> {
                boolean wanted = !isOnDemand() || demanded;
                if (allowKickOff && wanted && readyPool.size() < capacity()) {
                    kickOff(host.nextSeed());
                }
            }
            case CREATING -> tickCreating();
            case SPAWN_FINDING -> tickSpawnFinding();
            case PRELOADING -> tickPreloading();
        }
    }

    private void tickCreating() {
        if (worldCreationFuture == null) {
            long seed = pendingSeed;
            worldCreationFuture = CompletableFuture.supplyAsync(() -> {
                long t0 = System.currentTimeMillis();
                VanillaLikeLevels levels = buildPoolWorlds(seed);
                UNCLAIMED.add(levels.getOrThrow(VanillaDimension.Overworld));
                UNCLAIMED.add(levels.getOrThrow(VanillaDimension.Nether));
                UNCLAIMED.add(levels.getOrThrow(VanillaDimension.End));
                LOGGER.info("WorldPool: worlds created in {} ms", System.currentTimeMillis() - t0);
                return levels;
            }, taskExecutor);
            return;
        }

        if (!worldCreationFuture.isDone()) return;

        try {
            VanillaLikeLevels levels = worldCreationFuture.getNow(null);
            worldCreationFuture = null;
            if (levels == null) return;

            this.pendingLevels = levels;
            this.pendingOverworld = levels.getOrThrow(VanillaDimension.Overworld);
            this.spawnSearchFuture = host.findSpawn(pendingOverworld);
            setState(PoolState.SPAWN_FINDING);
        } catch (Exception e) {
            LOGGER.error("WorldPool: world creation failed", e);
            setState(PoolState.IDLE);
            worldCreationFuture = null;
        }
    }

    private VanillaLikeLevels buildPoolWorlds(long seed) {
        return poolExecutor.capture(() -> GameWorlds.create(
            server,
            generatePoolKey("overworld"),
            generatePoolKey("nether"),
            generatePoolKey("end"),
            seed,
            host.isolateLevelProperties()
        ));
    }

    private void tickSpawnFinding() {
        if (spawnSearchFuture == null || !spawnSearchFuture.isDone()) return;

        try {
            BlockPos spawn = spawnSearchFuture.getNow(null);
            pendingSpawn = spawn;
            spawnSearchFuture = null;
            if (spawn != null) {
                LOGGER.info("WorldPool: spawn found at {}", spawn);
            } else {
                LOGGER.info("WorldPool: spawn search returned null, will use default on adoption");
            }
        } catch (Exception e) {
            LOGGER.error("WorldPool: spawn search failed, will use default on adoption", e);
            pendingSpawn = null;
            spawnSearchFuture = null;
        }
        startPreloading(pendingSpawn != null ? pendingSpawn : FALLBACK_PRELOAD_CENTER);
    }

    private void startPreloading(BlockPos center) {
        float distance = host.resolvePreloadDistance(server);
        if (distance <= 0) {
            finalizePool();
            return;
        }

        preloader.reset();
        preloadFuture = preloader.startPreloading(pendingOverworld, center, distance, true);
        setState(PoolState.PRELOADING);
        LOGGER.info("WorldPool: preloading terrain");
    }

    private void tickPreloading() {
        if (preloadFuture == null || !preloadFuture.isDone()) return;
        if (preloadFuture.isCompletedExceptionally()) {
            LOGGER.info("WorldPool: preload interrupted, restarting");
            startPreloading(pendingSpawn != null ? pendingSpawn : FALLBACK_PRELOAD_CENTER);
            return;
        }
        finalizePool();
    }

    private void finalizePool() {
        PooledWorlds pooled = new PooledWorlds(
            pendingLevels.getOrThrow(VanillaDimension.Overworld),
            pendingLevels.getOrThrow(VanillaDimension.Nether),
            pendingLevels.getOrThrow(VanillaDimension.End),
            pendingSeed,
            pendingSpawn
        );
        readyPool.add(pooled);
        demanded = false;
        heldChunks.put(pooled.overworld().dimension(), preloader.takeHeldChunks());
        setState(PoolState.IDLE);
        preloader.reset();
        preloadFuture = null;
        pendingLevels = null;
        pendingOverworld = null;
        pendingSpawn = null;
        LOGGER.info("WorldPool: world ready (seed={}), pool size={}", pooled.seed(), readyPool.size());
    }

    public boolean isPreloadedAround(int radius) {
        return state == PoolState.PRELOADING && preloader.isLoadedAround(radius);
    }

    public boolean finalizePendingEarly() {
        if (state != PoolState.PRELOADING || pendingLevels == null) return false;
        int loaded = preloader.getLoadedChunkCount();
        int total = preloader.getTotalChunkCount();
        finalizePool();
        LOGGER.info("WorldPool: published preloading world early ({}/{} chunks warmed)", loaded, total);
        return true;
    }

    public void request() {
        if (!isOnDemand() || demanded || !readyPool.isEmpty()) return;
        demanded = true;
        LOGGER.info("WorldPool: world requested on demand");
    }

    @Nullable
    public PooledWorlds claim() {
        PooledWorlds result = readyPool.poll();
        if (result == null) {
            // Missing claims count as a request so on-demand hosts can keep polling claim() as is.
            request();
            return null;
        }
        UNCLAIMED.remove(result.overworld());
        UNCLAIMED.remove(result.nether());
        UNCLAIMED.remove(result.end());
        handOverHeldChunks(result.overworld());
        poolExecutor.release(result.overworld().dimension());
        poolExecutor.release(result.nether().dimension());
        poolExecutor.release(result.end().dimension());
        LOGGER.info("WorldPool: claimed pooled world, remaining={}", readyPool.size());
        return result;
    }

    private void handOverHeldChunks(ServerLevel overworld) {
        List<ChunkPos> held = heldChunks.remove(overworld.dimension());
        if (held == null) return;
        ServerChunkCache chunkSource = overworld.getChunkSource();
        for (ChunkPos pos : held) {
            chunkSource.addTicketWithRadius(WorldPreloader.SPAWN_HOLD_TICKET, pos, 0);
            chunkSource.removeTicketWithRadius(WorldPreloader.POOL_HOLD_TICKET, pos, 0);
        }
    }

    public void registerPooledWorlds(PooledWorlds pooled) {
        this.previousKeys = this.currentKeys;
        this.currentKeys = List.of(pooled.overworld().dimension(), pooled.nether().dimension(), pooled.end().dimension());

        server.getPlayerList().addWorldborderListener(pooled.overworld());
        server.getPlayerList().addWorldborderListener(pooled.nether());
        server.getPlayerList().addWorldborderListener(pooled.end());
    }

    public List<ResourceKey<Level>> getPreviousPoolKeys() {
        return previousKeys;
    }

    public WorldPreloader getPreloader() {
        return preloader;
    }

    public boolean isReady() {
        return !readyPool.isEmpty();
    }

    public PoolState getState() {
        return state;
    }

    public boolean isThrottled() {
        return poolExecutor.isThrottled();
    }

    public int getReadyCount() {
        return readyPool.size();
    }

    public void discardAndKickOff(long seed) {
        cleanup();
        kickOff(seed);
    }

    public void cleanup() {
        PooledWorlds pooled;
        while ((pooled = readyPool.poll()) != null) {
            deletePooledLevels(pooled.overworld(), pooled.nether(), pooled.end());
        }
        heldChunks.clear();
        preloader.reset();
        if (preloadFuture != null) {
            preloadFuture.cancel(false);
            preloadFuture = null;
        }
        if (spawnSearchFuture != null) {
            spawnSearchFuture.cancel(false);
            spawnSearchFuture = null;
        }
        if (worldCreationFuture != null) {
            if (!worldCreationFuture.cancel(false) && !worldCreationFuture.isCompletedExceptionally()) {
                VanillaLikeLevels created = worldCreationFuture.getNow(null);
                if (created != null) {
                    deletePooledLevels(
                        created.getOrThrow(VanillaDimension.Overworld),
                        created.getOrThrow(VanillaDimension.Nether),
                        created.getOrThrow(VanillaDimension.End)
                    );
                }
            }
            worldCreationFuture = null;
        }
        if (pendingLevels != null) {
            deletePooledLevels(
                pendingLevels.getOrThrow(VanillaDimension.Overworld),
                pendingLevels.getOrThrow(VanillaDimension.Nether),
                pendingLevels.getOrThrow(VanillaDimension.End)
            );
        }
        pendingLevels = null;
        pendingOverworld = null;
        pendingSpawn = null;
        setState(PoolState.IDLE);
    }

    private void deletePooledLevels(CustomLevel... levels) {
        for (CustomLevel level : levels) {
            poolExecutor.forget(level.dimension());
            WorldDeletion.discardDimensionAsync(server, level);
        }
    }
}
