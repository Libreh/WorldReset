package me.libreh.worldreset.api;

import net.casual.arcade.dimensions.ArcadeDimensions;
import net.casual.arcade.dimensions.level.CustomLevel;
import net.casual.arcade.dimensions.level.LevelPersistence;
import net.casual.arcade.dimensions.level.LevelProperties;
import net.casual.arcade.dimensions.level.builder.CustomLevelBuilder;
import net.casual.arcade.dimensions.level.vanilla.VanillaDimension;
import net.casual.arcade.dimensions.level.vanilla.VanillaLikeLevels;
import net.casual.arcade.dimensions.level.vanilla.VanillaLikeLevelsBuilder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.saveddata.WeatherData;

import java.util.List;

public final class GameWorlds {
    private GameWorlds() {}

    public static VanillaLikeLevels create(
            MinecraftServer server,
            ResourceKey<Level> overworldKey,
            ResourceKey<Level> netherKey,
            ResourceKey<Level> endKey,
            long seed
    ) {
        return create(server, overworldKey, netherKey, endKey, seed, false);
    }

    public static VanillaLikeLevels create(
            MinecraftServer server,
            ResourceKey<Level> overworldKey,
            ResourceKey<Level> netherKey,
            ResourceKey<Level> endKey,
            long seed,
            boolean isolateProperties
    ) {
        CustomLevelBuilder overworld = levelBuilder(VanillaDimension.Overworld, overworldKey, seed);
        CustomLevelBuilder nether = levelBuilder(VanillaDimension.Nether, netherKey, seed);
        CustomLevelBuilder end = levelBuilder(VanillaDimension.End, endKey, seed);
        if (isolateProperties) {
            WeatherData weather = new WeatherData();
            GameRules rules = new GameRules(server.getWorldData().enabledFeatures());
            LevelProperties.DifficultyProperties difficulty =
                    new LevelProperties.DifficultyProperties(server.getWorldData().getDifficulty(), false);
            for (CustomLevelBuilder builder : List.of(overworld, nether, end)) {
                builder.weather(weather).gameRules(rules).difficulty(difficulty);
            }
        }

        VanillaLikeLevelsBuilder builder = new VanillaLikeLevelsBuilder();
        builder.set(VanillaDimension.Overworld, overworld);
        builder.set(VanillaDimension.Nether, nether);
        builder.set(VanillaDimension.End, end);
        VanillaLikeLevels levels = builder.build(server);

        ArcadeDimensions.add(server, levels.getOrThrow(VanillaDimension.Overworld));
        ArcadeDimensions.add(server, levels.getOrThrow(VanillaDimension.Nether));
        ArcadeDimensions.add(server, levels.getOrThrow(VanillaDimension.End));

        return levels;
    }

    public static void link(CustomLevel overworld, CustomLevel... others) {
        LevelProperties source = overworld.getProperties();
        for (CustomLevel other : others) {
            LevelProperties target = other.getProperties();
            if (source.getWeather().isPresent()) target.setWeather(source.getWeather());
            if (source.getGameRules().isPresent()) target.setGameRules(source.getGameRules());
            if (source.getDifficulty().isPresent()) target.setDifficulty(source.getDifficulty());
        }
    }

    private static CustomLevelBuilder levelBuilder(VanillaDimension dimension, ResourceKey<Level> key, long seed) {
        return new CustomLevelBuilder()
                .vanillaDefaults(dimension)
                .dimensionKey(key)
                .seed(seed)
                .persistence(LevelPersistence.Persistent);
    }
}
