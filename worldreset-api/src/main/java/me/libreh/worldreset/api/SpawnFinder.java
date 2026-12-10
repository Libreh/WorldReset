package me.libreh.worldreset.api;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.PlayerSpawnFinder;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

public class SpawnFinder {
    private static final int MAX_STEPS = Mth.square(11);

    private static final int BATCH = 16;

    @Nullable
    public static BlockPos findSpawnNear(ServerLevel world, BlockPos center) {
        return spiralSearch(world, ChunkPos.containing(center));
    }

    public static BlockPos findSpawn(ServerLevel world) {
        ServerChunkCache chunkSource = world.getChunkSource();
        ChunkPos startChunk = chunkSource.getGenerator().getOrigin(chunkSource.randomState());

        BlockPos found = spiralSearch(world, startChunk);
        return found != null ? found : fallbackSpawn(world, startChunk);
    }

    public static CompletableFuture<@Nullable BlockPos> findSpawnAsync(ServerLevel world, Executor mainThread) {
        return CompletableFuture
            .supplyAsync(() -> {
                ServerChunkCache chunkSource = world.getChunkSource();
                return chunkSource.getGenerator().getOrigin(chunkSource.randomState());
            }, Util.backgroundExecutor())
            .thenCompose(startChunk -> searchBatch(world, spiralCandidates(startChunk), 0, mainThread)
                .thenComposeAsync(found -> found != null
                        ? CompletableFuture.completedFuture(found)
                        : CompletableFuture.supplyAsync(() -> fallbackSpawn(world, startChunk), mainThread),
                    mainThread));
    }

    private static CompletableFuture<@Nullable BlockPos> searchBatch(
        ServerLevel world, List<ChunkPos> candidates, int from, Executor mainThread
    ) {
        if (from >= candidates.size() || ChunkLoading.isRetired(world)) return CompletableFuture.completedFuture(null);

        int to = Math.min(from + BATCH, candidates.size());
        List<ChunkPos> batch = candidates.subList(from, to);

        List<CompletableFuture<?>> loads = new ArrayList<>(batch.size());
        for (ChunkPos pos : batch) {
            loads.add(ChunkLoading.requestChunkAsync(world, pos, mainThread));
        }

        return CompletableFuture.allOf(loads.toArray(CompletableFuture[]::new))
            .thenApplyAsync(ignored -> {
                if (ChunkLoading.isRetired(world)) return null;
                for (ChunkPos pos : batch) {
                    BlockPos spawn = PlayerSpawnFinder.getSpawnPosInChunk(world, pos);
                    if (spawn != null) return spawn;
                }
                return null;
            }, mainThread)
            .thenCompose(found -> found != null
                ? CompletableFuture.completedFuture(found)
                : searchBatch(world, candidates, to, mainThread));
    }

    private static BlockPos fallbackSpawn(ServerLevel world, ChunkPos startChunk) {
        int spawnHeight = world.getChunkSource().getGenerator().getSpawnHeight(world);
        if (spawnHeight < world.getMinY()) {
            BlockPos worldPos = startChunk.getWorldPosition();
            spawnHeight = world.getHeight(Heightmap.Types.WORLD_SURFACE, worldPos.getX() + 8, worldPos.getZ() + 8);
        }
        return startChunk.getWorldPosition().offset(8, spawnHeight, 8);
    }

    private static List<ChunkPos> spiralCandidates(ChunkPos startChunk) {
        List<ChunkPos> candidates = new ArrayList<>();
        int dx = 0, dz = 0, ddx = 0, ddz = -1;
        for (int step = 0; step < MAX_STEPS; step++) {
            if (dx >= -5 && dx <= 5 && dz >= -5 && dz <= 5) {
                candidates.add(new ChunkPos(startChunk.x() + dx, startChunk.z() + dz));
            }
            if (dx == dz || (dx < 0 && dx == -dz) || (dx > 0 && dx == 1 - dz)) {
                int tmp = ddx;
                ddx = -ddz;
                ddz = tmp;
            }
            dx += ddx;
            dz += ddz;
        }
        return candidates;
    }

    @Nullable
    private static BlockPos spiralSearch(ServerLevel world, ChunkPos startChunk) {
        for (ChunkPos candidate : spiralCandidates(startChunk)) {
            world.getChunk(candidate.x(), candidate.z());
            BlockPos pos = PlayerSpawnFinder.getSpawnPosInChunk(world, candidate);
            if (pos != null) {
                return pos;
            }
        }
        return null;
    }
}
