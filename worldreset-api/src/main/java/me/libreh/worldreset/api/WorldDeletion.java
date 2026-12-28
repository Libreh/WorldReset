package me.libreh.worldreset.api;

import me.libreh.worldreset.mixin.world.ChunkMapAccessor;
import me.libreh.worldreset.mixin.world.MinecraftServerAccessor;
import me.libreh.worldreset.mixin.world.TrackedEntityAccessor;
import net.casual.arcade.dimensions.level.CustomLevel;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.commons.io.file.PathUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

public class WorldDeletion {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorldDeletion.class);

    private static final String[] CHUNK_SUBFOLDERS = {"region", "poi", "entities"};

    public static void resetWorldChunks(MinecraftServer server, CustomLevel... levels) {
        var storage = ((MinecraftServerAccessor) server).getStorageSource();

        for (CustomLevel level : levels) {
            ((MinecraftServerAccessor) server).getLevels().remove(level.dimension());
        }

        for (CustomLevel level : levels) {
            retire(server, level);
        }

        ResetFlags.setSkipCloseSave(true);
        try {
            for (CustomLevel level : levels) {
                try {
                    level.close();
                } catch (Throwable t) {
                    LOGGER.error("Failed to close level {}", level.dimension().identifier(), t);
                }
            }
        } finally {
            ResetFlags.setSkipCloseSave(false);
        }

        List<Path> toDeleteAsync = new ArrayList<>();
        for (CustomLevel level : levels) {
            Path dimPath = storage.getDimensionPath(level.dimension());

            for (String sub : CHUNK_SUBFOLDERS) {
                Path subPath = dimPath.resolve(sub);
                if (!Files.exists(subPath)) continue;
                if (WorldBackup.retain(server, subPath, level.dimension().identifier().getPath() + "/" + sub)) continue;
                Path temp = subPath.resolveSibling(sub + "_deleting_" + System.nanoTime());
                try {
                    Files.move(subPath, temp);
                    toDeleteAsync.add(temp);
                } catch (IOException e) {
                    LOGGER.error("Failed to rename {}, falling back to direct delete", subPath, e);
                    toDeleteAsync.add(subPath);
                }
            }

            deleteQuietly(dimPath.resolve("data").resolve("arcade"));
            deleteQuietly(dimPath.resolve("data").resolve("minecraft"));
        }

        clearMaps(server);

        if (!toDeleteAsync.isEmpty()) {
            CompletableFuture.runAsync(() -> {
                for (Path path : toDeleteAsync) {
                    try {
                        PathUtils.deleteDirectory(path);
                    } catch (IOException e) {
                        LOGGER.error("Failed to delete {}", path, e);
                    }
                }
            });
        }
    }

    public static void clearMaps(MinecraftServer server) {
        var storage = ((MinecraftServerAccessor) server).getStorageSource();
        Path mapsDir = storage.getLevelPath(LevelResource.DATA).resolve("minecraft").resolve("maps");
        if (Files.isDirectory(mapsDir)) {
            try (var entries = Files.list(mapsDir)) {
                entries.forEach(WorldDeletion::deleteQuietly);
            } catch (IOException e) {
                LOGGER.error("Failed to list map data dir {}", mapsDir, e);
            }
        }
    }

    public static void discardDimensionAsync(MinecraftServer server, CustomLevel level) {
        closeAndDelete(server, level, false);
    }

    static void closeAndDelete(MinecraftServer server, CustomLevel level, boolean backup) {
        Path directory = ((MinecraftServerAccessor) server).getStorageSource().getDimensionPath(level.dimension());
        boolean skipSave = ResetFlags.skipCloseSave.get();
        boolean skipFlush = ResetFlags.skipChunkIoFlush;
        if (backup) ResetFlags.unsyncedWorlds.add(directory);
        try {
            if (backup) {
                ResetFlags.setSkipCloseSave(false);
                level.save(null, true, false);
            }
            ResetFlags.setSkipCloseSave(true);
            deleteDimensionAsync(server, level, backup);
        } finally {
            ResetFlags.skipCloseSave.set(skipSave);
            ResetFlags.skipChunkIoFlush = skipFlush;
            ResetFlags.unsyncedWorlds.remove(directory);
        }
    }

    public static void deleteDimensionAsync(MinecraftServer server, CustomLevel level) {
        deleteDimensionAsync(server, level, true);
    }

    private static void deleteDimensionAsync(MinecraftServer server, CustomLevel level, boolean backup) {
        var accessor = (MinecraftServerAccessor) server;
        ResourceKey<Level> dimension = level.dimension();
        Path directory = accessor.getStorageSource().getDimensionPath(dimension);

        if (!accessor.getLevels().remove(dimension, level)) {
            ServerLevel current = accessor.getLevels().get(dimension);
            LOGGER.warn(
                "Skipped close of {}: registry holds {} (leaks its chunk storage threads)",
                dimension.identifier(),
                current == null ? "no level for that key" : (current == level ? "the same instance" : "a different instance"));
            return;
        }
        retire(server, level);
        try {
            level.close();
        } catch (IOException e) {
            LOGGER.error("Failed to close level {} before async delete", dimension.identifier(), e);
        }

        if (backup && WorldBackup.retain(server, directory, dimension.identifier().getPath())) {
            return;
        }

        Path toDelete = directory;
        if (Files.isDirectory(directory)) {
            Path renamed = directory.resolveSibling(directory.getFileName() + "_deleting_" + System.nanoTime());
            try {
                Files.move(directory, renamed);
                toDelete = renamed;
            } catch (IOException e) {
                LOGGER.warn("Failed to rename {} before delete, deleting in place", directory, e);
            }
        }

        Path finalPath = toDelete;
        CompletableFuture.runAsync(() -> deleteQuietly(finalPath));
    }

    private static void retire(MinecraftServer server, CustomLevel level) {
        ArcadePersistence.unmarkPersistent(level.dimension());
        evictStragglerPlayers(server, level);

        var chunkMap = (ChunkMapAccessor) level.getChunkSource().chunkMap;
        @SuppressWarnings("unchecked")
        var trackers = new ArrayList<>(chunkMap.worldreset$getEntityMap().values());
        for (Object tracker : trackers) {
            chunkMap.worldreset$invokeRemoveEntity(((TrackedEntityAccessor) tracker).worldreset$getEntity());
        }

        level.onUnload();
        ServerLevelEvents.UNLOAD.invoker().onLevelUnload(server, level);
    }

    private static void evictStragglerPlayers(MinecraftServer server, CustomLevel level) {
        if (level.players().isEmpty()) return;
        ServerLevel fallback = server.overworld();
        if (fallback == level) return;

        BlockPos spawn = fallback.getRespawnData().pos();
        for (ServerPlayer player : List.copyOf(level.players())) {
            LOGGER.warn(
                "Player {} was still in {} at deletion, moving to {}",
                player.getName().getString(), level.dimension().identifier(), fallback.dimension().identifier()
            );
            player.teleportTo(fallback, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, Set.of(), 0.0F, 0.0F, true);
        }
    }

    private static void deleteQuietly(Path path) {
        if (!Files.exists(path)) return;
        try {
            if (Files.isDirectory(path)) {
                PathUtils.deleteDirectory(path);
            } else {
                Files.delete(path);
            }
        } catch (IOException e) {
            LOGGER.error("Failed to delete {}", path, e);
        }
    }
}
