package me.libreh.worldreset.placeholder;

import eu.pb4.placeholders.api.PlaceholderResult;
import eu.pb4.placeholders.api.Placeholders;
import eu.pb4.placeholders.api.ServerPlaceholderContext;
import eu.pb4.placeholders.api.parsers.NodeParser;
import me.libreh.worldreset.WorldReset;
import me.libreh.worldreset.config.ConfigManager;
import me.libreh.worldreset.world.RunManager;
import me.libreh.worldreset.world.SpeedrunTimer;
import me.libreh.worldreset.world.WorldManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.util.function.Function;

public final class WorldResetPlaceholders {
    private static final NodeParser PARSER = NodeParser.builder().quickText().serverPlaceholders().build();

    private WorldResetPlaceholders() {}

    public static void register() {
        register("time", run -> run.timer().formatted());
        register("final_time", run -> run.timer().state() == SpeedrunTimer.State.STOPPED ? run.timer().formatted() : "");
        register("deaths", run -> String.valueOf(run.deaths()));
        register("lives", run -> livesOrEmpty(ConfigManager.config().run.lives));
        register("lives_left", run -> livesOrEmpty(Math.max(0, ConfigManager.config().run.lives - run.deaths())));
        register("state", RunManager::stateName);
        Placeholders.registerServer(id("countdown"), (ctx, arg) -> {
            WorldManager worlds = WorldReset.worlds(ctx.server());
            if (worlds == null) return PlaceholderResult.invalid();
            String countdown = worlds.countdownText();
            return PlaceholderResult.value(countdown != null ? countdown : "");
        });
    }

    public static Component format(String text, ServerPlayer player) {
        return PARSER.parseComponent(text, ServerPlaceholderContext.of(player).asParserContext());
    }

    private static String livesOrEmpty(int value) {
        return ConfigManager.config().run.lives > 0 ? String.valueOf(value) : "";
    }

    private static void register(String name, Function<RunManager, String> getter) {
        Placeholders.registerServer(id(name), (ctx, arg) -> {
            WorldManager worlds = WorldReset.worlds(ctx.server());
            if (worlds == null) return PlaceholderResult.invalid();
            return PlaceholderResult.value(getter.apply(worlds.run()));
        });
    }

    private static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath(WorldReset.MOD_ID, name);
    }
}
