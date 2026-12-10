package me.libreh.worldreset.api;

import me.libreh.worldreset.mixin.world.ChunkMapAccessor;
import me.libreh.worldreset.mixin.world.ServerChunkCacheAccessor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

public final class ChunkLoading {
    private ChunkLoading() {}

    public static void runDistanceManagerUpdates(ServerChunkCache chunkSource) {
        ((ServerChunkCacheAccessor) chunkSource).worldreset$invokeRunDistanceManagerUpdates();
    }

    public static @Nullable ChunkHolder getVisibleChunkNow(ChunkMap chunkMap, ChunkPos pos) {
        return ((ChunkMapAccessor) chunkMap).worldreset$invokeGetVisibleChunkIfPresent(pos.pack());
    }

    public static boolean isRetired(ServerLevel level) {
        return level.getServer().getLevel(level.dimension()) != level;
    }

    @SuppressWarnings("unchecked")
    public static CompletableFuture<@Nullable ChunkAccess> requestChunkAsync(ServerLevel level, ChunkPos chunkPos, Executor mainThread) {
        MinecraftServer server = level.getServer();
        if (server == null || !server.isRunning()) return CompletableFuture.completedFuture(null);
        if (!server.isSameThread()) {
            return CompletableFuture.supplyAsync(() -> requestChunkAsync(level, chunkPos, mainThread), server)
                .thenCompose(future -> future);
        }
        if (isRetired(level)) return CompletableFuture.completedFuture(null);

        ServerChunkCache chunkSource = level.getChunkSource();
        chunkSource.addTicketAndLoadWithRadius(WorldPreloader.ASYNC_CHUNK_TICKET, chunkPos, 0);
        runDistanceManagerUpdates(chunkSource);

        ChunkMap chunkMap = chunkSource.chunkMap;
        ChunkHolder holder = getVisibleChunkNow(chunkMap, chunkPos);
        CompletableFuture<?> chunkFuture = holder != null
            ? holder.scheduleChunkGenerationTask(ChunkStatus.FULL, chunkMap).thenApply(optional -> optional.orElse(null))
            : CompletableFuture.completedFuture(null);

        chunkFuture.whenCompleteAsync(
            (chunk, error) -> chunkSource.removeTicketWithRadius(WorldPreloader.ASYNC_CHUNK_TICKET, chunkPos, 0),
            mainThread
        );

        return (CompletableFuture<ChunkAccess>) chunkFuture;
    }
}
