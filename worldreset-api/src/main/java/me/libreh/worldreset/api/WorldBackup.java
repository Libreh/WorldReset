package me.libreh.worldreset.api;

import me.libreh.worldreset.mixin.world.MinecraftServerAccessor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.commons.io.file.PathUtils;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class WorldBackup {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorldBackup.class);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    private static volatile int limit = 0;
    private static @Nullable Path currentBatch;

    private WorldBackup() {}

    public static void setLimit(int newLimit) {
        limit = Math.max(newLimit, 0);
    }

    public static int limit() {
        return limit;
    }

    public static boolean enabled() {
        return limit > 0;
    }

    public static void beginBatch() {
        currentBatch = null;
    }

    public static Path backupRoot(MinecraftServer server) {
        return ((MinecraftServerAccessor) server).getStorageSource().getLevelPath(LevelResource.ROOT).resolve("backups");
    }

    public static boolean retain(MinecraftServer server, Path source, String name) {
        if (!enabled() || !Files.isDirectory(source)) return false;
        try {
            Path batch = currentBatch;
            if (batch == null) {
                batch = newBatch(server);
                Files.createDirectories(batch);
                currentBatch = batch;
                prune(server);
            }
            Path target = batch.resolve(name);
            Files.createDirectories(target.getParent());
            Files.move(source, target);
            return true;
        } catch (IOException e) {
            LOGGER.error("Failed to back up {}, falling back to deletion", source, e);
            return false;
        }
    }

    private static Path newBatch(MinecraftServer server) {
        String stamp = LocalDateTime.now().format(STAMP);
        Path batch = backupRoot(server).resolve(stamp);
        for (int i = 2; Files.exists(batch); i++) {
            batch = backupRoot(server).resolve(stamp + "_" + i);
        }
        return batch;
    }

    private static void prune(MinecraftServer server) {
        Path root = backupRoot(server);
        if (!Files.isDirectory(root)) return;

        List<Path> batches = new ArrayList<>();
        try (var entries = Files.list(root)) {
            entries.filter(Files::isDirectory)
                .filter(path -> !path.getFileName().toString().contains("_deleting_"))
                .forEach(batches::add);
        } catch (IOException e) {
            LOGGER.error("Failed to list backups in {}", root, e);
            return;
        }

        batches.sort(Comparator.comparing(path -> path.getFileName().toString()));
        int excess = batches.size() - limit;

        List<Path> toDelete = new ArrayList<>();
        for (int i = 0; i < excess; i++) {
            Path stale = batches.get(i);
            LOGGER.info("Pruning old world backup {}", stale.getFileName());
            Path renamed = stale.resolveSibling(stale.getFileName() + "_deleting_" + System.nanoTime());
            try {
                Files.move(stale, renamed);
                toDelete.add(renamed);
            } catch (IOException e) {
                LOGGER.warn("Failed to rename backup {} before pruning, deleting in place", stale, e);
                toDelete.add(stale);
            }
        }

        if (toDelete.isEmpty()) return;
        CompletableFuture.runAsync(() -> {
            for (Path path : toDelete) {
                try {
                    PathUtils.deleteDirectory(path);
                } catch (IOException e) {
                    LOGGER.error("Failed to prune backup {}", path, e);
                }
            }
        });
    }
}
