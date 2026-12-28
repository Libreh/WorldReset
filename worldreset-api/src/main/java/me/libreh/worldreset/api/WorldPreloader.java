package me.libreh.worldreset.api;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;

public class WorldPreloader {
    public static TicketType ASYNC_CHUNK_TICKET;
    public static TicketType POOL_HOLD_TICKET;
    public static TicketType SPAWN_HOLD_TICKET;
    public static final long SPAWN_HOLD_TICKS = 20 * 30;

    private static final Logger LOGGER = LoggerFactory.getLogger(WorldPreloader.class);

    private static final int AUTO_MAX_CONCURRENT_CHUNK_LOADS = Math.max(2, Runtime.getRuntime().availableProcessors() / 2);

    private final ServerTaskExecutor taskExecutor;
    private final IntSupplier maxConcurrentChunkLoads;
    private boolean preloading = false;
    private boolean preloadingComplete = false;
    private final List<CompletableFuture<ChunkAccess>> chunkFutures = new ArrayList<>();
    private List<ChunkPos> chunks = List.of();
    private CompletableFuture<Void> currentFuture = CompletableFuture.completedFuture(null);
    private int generation = 0;
    private @Nullable ServerLevel heldLevel;
    private final List<ChunkPos> heldChunks = new ArrayList<>();

    public WorldPreloader(MinecraftServer server) {
        this(server, WorldPreloader::autoMaxConcurrentChunkLoads);
    }

    public WorldPreloader(MinecraftServer server, IntSupplier maxConcurrentChunkLoads) {
        this.taskExecutor = new ServerTaskExecutor(server);
        this.maxConcurrentChunkLoads = maxConcurrentChunkLoads;
    }

    public static int autoMaxConcurrentChunkLoads() {
        return AUTO_MAX_CONCURRENT_CHUNK_LOADS;
    }

    public CompletableFuture<Void> startPreloading(ServerLevel overworld, float distance) {
        return startPreloading(overworld, overworld.getRespawnData().pos(), distance);
    }

    public CompletableFuture<Void> startPreloading(ServerLevel overworld, BlockPos center, float distance) {
        return startPreloading(overworld, center, distance, false);
    }

    public CompletableFuture<Void> startPreloading(ServerLevel overworld, BlockPos center, float distance, boolean hold) {
        int myGeneration = ++generation;
        cancelOutstanding();
        releaseHeldChunks();

        preloading = true;
        preloadingComplete = false;

        ChunkPos spawnChunk = ChunkPos.containing(center);

        List<ChunkPos> chunksToLoad = calculateChunksToLoad(spawnChunk, distance);
        if (hold) {
            ServerChunkCache chunkSource = overworld.getChunkSource();
            for (ChunkPos pos : chunksToLoad) {
                chunkSource.addTicketWithRadius(POOL_HOLD_TICKET, pos, 0);
            }
            heldLevel = overworld;
            heldChunks.addAll(chunksToLoad);
        }

        List<CompletableFuture<ChunkAccess>> futures = new ArrayList<>(chunksToLoad.size());
        for (int i = 0; i < chunksToLoad.size(); i++) {
            futures.add(new CompletableFuture<>());
        }

        chunkFutures.clear();
        chunkFutures.addAll(futures);
        chunks = chunksToLoad;

        dispatchChunks(overworld, chunksToLoad, futures, new AtomicInteger(), new AtomicInteger(), myGeneration);

        currentFuture = CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
            .whenCompleteAsync((result, throwable) -> {
                if (myGeneration != generation) return;
                onPreloadingComplete();
                preloading = false;
            }, taskExecutor);
        return currentFuture;
    }

    private void dispatchChunks(
            ServerLevel overworld, List<ChunkPos> chunksToLoad, List<CompletableFuture<ChunkAccess>> futures,
            AtomicInteger nextIndex, AtomicInteger inFlight, int myGeneration
    ) {
        int limit = Math.max(1, maxConcurrentChunkLoads.getAsInt());
        while (myGeneration == generation && inFlight.get() < limit) {
            int index = nextIndex.getAndIncrement();
            if (index >= chunksToLoad.size()) return;

            inFlight.incrementAndGet();
            CompletableFuture<ChunkAccess> target = futures.get(index);
            getChunkAsync(overworld, chunksToLoad.get(index)).whenCompleteAsync((chunk, error) -> {
                if (error != null) target.completeExceptionally(error); else target.complete(chunk);
                inFlight.decrementAndGet();
                dispatchChunks(overworld, chunksToLoad, futures, nextIndex, inFlight, myGeneration);
            }, taskExecutor);
        }
    }

    public CompletableFuture<Void> getCurrentFuture() {
        return currentFuture;
    }

    private List<ChunkPos> calculateChunksToLoad(ChunkPos center, float distance) {
        List<ChunkPos> chunks = new ArrayList<>();
        int inner = (int) Math.floor(distance);

        for (int x = -inner; x <= inner; x++) {
            for (int z = -inner; z <= inner; z++) {
                chunks.add(new ChunkPos(center.x() + x, center.z() + z));
            }
        }

        float fraction = distance - inner;
        if (fraction > 0 && inner + 1 > 0) {
            List<ChunkPos> outerRing = new ArrayList<>();
            int outer = inner + 1;
            for (int x = -outer; x <= outer; x++) {
                for (int z = -outer; z <= outer; z++) {
                    if (Math.abs(x) > inner || Math.abs(z) > inner) {
                        outerRing.add(new ChunkPos(center.x() + x, center.z() + z));
                    }
                }
            }
            int toSample = Math.max(1, (int) Math.round(fraction * outerRing.size()));
            Collections.shuffle(outerRing);
            chunks.addAll(outerRing.subList(0, toSample));
        }

        chunks.sort(Comparator.comparingLong(pos -> {
            long dx = pos.x() - center.x();
            long dz = pos.z() - center.z();
            return dx * dx + dz * dz;
        }));
        return chunks;
    }

    private void onPreloadingComplete() {
        preloadingComplete = true;
        LOGGER.info("Chunk preloading completed");
    }

    public boolean isPreloadingComplete() {
        return preloadingComplete;
    }

    public int getLoadedChunkCount() {
        int loaded = 0;
        for (CompletableFuture<ChunkAccess> future : chunkFutures) {
            if (future.isDone()) loaded++;
        }
        return loaded;
    }

    public boolean isLoadedAround(int radius) {
        if (chunkFutures.isEmpty()) return false;
        ChunkPos center = chunks.getFirst();
        for (int i = 0; i < chunkFutures.size(); i++) {
            ChunkPos pos = chunks.get(i);
            if (Math.abs(pos.x() - center.x()) > radius || Math.abs(pos.z() - center.z()) > radius) continue;
            if (!chunkFutures.get(i).isDone()) return false;
        }
        return true;
    }

    public int getTotalChunkCount() {
        return chunkFutures.size();
    }

    public boolean isPreloading() {
        if (!preloading || chunkFutures.isEmpty()) {
            return false;
        }
        return chunkFutures.stream().anyMatch(future -> !future.isDone());
    }

    public CompletableFuture<ChunkAccess> getChunkAsync(ServerLevel level, ChunkPos chunkPos) {
        return ChunkLoading.requestChunkAsync(level, chunkPos, taskExecutor);
    }

    public List<ChunkPos> takeHeldChunks() {
        List<ChunkPos> taken = List.copyOf(heldChunks);
        heldChunks.clear();
        heldLevel = null;
        return taken;
    }

    private void releaseHeldChunks() {
        if (heldLevel != null) {
            ServerChunkCache chunkSource = heldLevel.getChunkSource();
            for (ChunkPos pos : heldChunks) {
                chunkSource.removeTicketWithRadius(POOL_HOLD_TICKET, pos, 0);
            }
        }
        heldChunks.clear();
        heldLevel = null;
    }

    public void reset() {
        generation++;
        cancelOutstanding();
        releaseHeldChunks();
        preloading = false;
        preloadingComplete = false;
        currentFuture = CompletableFuture.completedFuture(null);
    }

    private void cancelOutstanding() {
        currentFuture.cancel(false);
        for (CompletableFuture<ChunkAccess> future : chunkFutures) {
            future.cancel(false);
        }
        chunkFutures.clear();
    }
}
