package me.libreh.worldreset.world;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.libreh.worldreset.WorldReset;
import me.libreh.worldreset.api.DimensionKeys;
import me.libreh.worldreset.api.GameWorlds;
import me.libreh.worldreset.api.WorldBackup;
import me.libreh.worldreset.api.WorldDeletion;
import net.casual.arcade.dimensions.ArcadeDimensions;
import net.casual.arcade.dimensions.level.CustomLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.commons.io.file.PathUtils;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class SavedBackups {
    private static final String INFO_FILE = "worldreset_run.json";
    private static final Path LEVEL_DATA = Path.of("data", "arcade", "custom_dimension_data.dat");

    public record RunInfo(long seed, BlockPos spawn, long startedAtMillis, long endedAtMillis) {}

    public record Backup(String name, List<Path> worlds, @Nullable RunInfo info) {
        public boolean restorable() {
            return !worlds.isEmpty();
        }
    }

    public record OpenedWorlds(CustomLevel overworld, CustomLevel nether, CustomLevel end, @Nullable BlockPos spawn) {}

    private SavedBackups() {}

    static void writeInfo(MinecraftServer server, CustomLevel overworld, RunInfo info) {
        JsonObject json = new JsonObject();
        json.addProperty("seed", info.seed());
        json.addProperty("spawn", info.spawn().asLong());
        json.addProperty("started_at", info.startedAtMillis());
        json.addProperty("ended_at", info.endedAtMillis());
        try {
            Path folder = worldFolder(server, overworld.dimension());
            Files.createDirectories(folder);
            Files.writeString(folder.resolve(INFO_FILE), json.toString());
        } catch (IOException e) {
            WorldReset.LOGGER.error("Failed to write run info for the backup", e);
        }
    }

    private static @Nullable RunInfo readInfo(Path overworld) {
        Path file = overworld.resolve(INFO_FILE);
        if (!Files.exists(file)) return null;
        try {
            JsonObject json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            return new RunInfo(json.get("seed").getAsLong(), BlockPos.of(json.get("spawn").getAsLong()),
                json.get("started_at").getAsLong(), json.get("ended_at").getAsLong());
        } catch (Exception e) {
            WorldReset.LOGGER.warn("Failed to read {}", file, e);
            return null;
        }
    }

    public static List<Backup> list(MinecraftServer server) {
        Path root = WorldBackup.backupRoot(server);
        if (!Files.isDirectory(root)) return List.of();
        try (var entries = Files.list(root)) {
            return entries.filter(Files::isDirectory)
                .filter(path -> !path.getFileName().toString().contains("_deleting_"))
                .sorted(Comparator.comparing((Path path) -> path.getFileName().toString()).reversed())
                .map(SavedBackups::read)
                .toList();
        } catch (IOException e) {
            WorldReset.LOGGER.error("Failed to list backups in {}", root, e);
            return List.of();
        }
    }

    private static Backup read(Path folder) {
        String name = folder.getFileName().toString();
        Path overworld = findWorld(folder, "overworld_");
        Path nether = findWorld(folder, "nether_");
        Path end = findWorld(folder, "end_", "the_end_");
        if (overworld == null || nether == null || end == null) return new Backup(name, List.of(), null);
        return new Backup(name, List.of(overworld, nether, end), readInfo(overworld));
    }

    private static @Nullable Path findWorld(Path folder, String... prefixes) {
        try (var entries = Files.list(folder)) {
            return entries.filter(path -> {
                String name = path.getFileName().toString();
                for (String prefix : prefixes) {
                    if (name.startsWith(prefix)) return Files.isRegularFile(path.resolve(LEVEL_DATA));
                }
                return false;
            }).findFirst().orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    public static CompletableFuture<Path> copy(MinecraftServer server, Backup backup) {
        Path target = copiesFolder(server).resolve(Long.toString(System.nanoTime()));
        return CompletableFuture.supplyAsync(() -> {
            try {
                for (int i = 0; i < backup.worlds().size(); i++) {
                    Path world = target.resolve(Integer.toString(i));
                    Files.createDirectories(world);
                    PathUtils.copyDirectory(backup.worlds().get(i), world);
                }
                return target;
            } catch (Throwable e) {
                delete(target);
                throw new IllegalStateException("Failed to copy backup " + backup.name(), e);
            }
        });
    }

    public static OpenedWorlds open(MinecraftServer server, Path copy, @Nullable RunInfo info) throws IOException {
        List<ResourceKey<Level>> keys = List.of(
            DimensionKeys.generate(WorldReset.MOD_ID, "overworld"),
            DimensionKeys.generate(WorldReset.MOD_ID, "nether"),
            DimensionKeys.generate(WorldReset.MOD_ID, "the_end")
        );
        List<CustomLevel> levels = new ArrayList<>();
        try {
            relink(copy, keys);
            for (int i = 0; i < keys.size(); i++) {
                Path folder = worldFolder(server, keys.get(i));
                Files.createDirectories(folder.getParent());
                Files.move(copy.resolve(Integer.toString(i)), folder);
                CustomLevel level = ArcadeDimensions.load(server, keys.get(i));
                if (level == null) throw new IOException("Couldn't load " + keys.get(i).identifier());
                levels.add(level);
            }
        } catch (Throwable e) {
            for (CustomLevel level : levels) WorldDeletion.discardDimensionAsync(server, level);
            for (int i = levels.size(); i < keys.size(); i++) deleteAsync(worldFolder(server, keys.get(i)));
            throw e;
        } finally {
            deleteAsync(copy);
        }
        GameWorlds.link(levels.get(0), levels.get(1), levels.get(2));
        return new OpenedWorlds(levels.get(0), levels.get(1), levels.get(2), info != null ? info.spawn() : null);
    }

    private static void relink(Path copy, List<ResourceKey<Level>> keys) throws IOException {
        List<CompoundTag> saved = new ArrayList<>();
        Map<String, String> newKeys = new HashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            CompoundTag data = NbtIo.read(copy.resolve(Integer.toString(i)).resolve(LEVEL_DATA));
            if (data == null) throw new IOException("Level data is missing");
            saved.add(data);
        }
        CompoundTag dimensions = otherDimensions(saved.getFirst());
        for (String dimension : dimensions.keySet()) {
            int index = dimension.contains("nether") ? 1 : dimension.contains("end") ? 2 : 0;
            newKeys.put(dimension, keys.get(index).identifier().toString());
        }
        if (newKeys.size() != keys.size()) throw new IOException("Unexpected linked dimensions " + dimensions);
        for (int i = 0; i < keys.size(); i++) {
            CompoundTag other = otherDimensions(saved.get(i));
            newKeys.forEach(other::putString);
            NbtIo.write(saved.get(i), copy.resolve(Integer.toString(i)).resolve(LEVEL_DATA));
        }
    }

    private static CompoundTag otherDimensions(CompoundTag data) throws IOException {
        return data.getCompound("factory").flatMap(factory -> factory.getCompound("other_dimensions"))
            .orElseThrow(() -> new IOException("Level data has no linked dimensions"));
    }

    static void deleteUnusedCopies(MinecraftServer server) {
        Path root = copiesFolder(server);
        if (!Files.isDirectory(root)) return;
        try (var entries = Files.list(root)) {
            entries.toList().forEach(SavedBackups::deleteAsync);
        } catch (IOException e) {
            WorldReset.LOGGER.error("Failed to list {}", root, e);
        }
    }

    private static Path copiesFolder(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("worldreset_restoring");
    }

    private static Path worldFolder(MinecraftServer server, ResourceKey<Level> key) {
        return DimensionType.getStorageFolder(key, server.getWorldPath(LevelResource.ROOT));
    }

    private static void deleteAsync(Path folder) {
        CompletableFuture.runAsync(() -> delete(folder));
    }

    private static void delete(Path folder) {
        if (!Files.exists(folder)) return;
        try {
            PathUtils.deleteDirectory(folder);
        } catch (IOException e) {
            WorldReset.LOGGER.error("Failed to delete {}", folder, e);
        }
    }
}
