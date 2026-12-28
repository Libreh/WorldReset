package me.libreh.worldreset.config;

import com.google.gson.annotations.SerializedName;
import eu.pb4.predicate.api.BuiltinPredicates;
import eu.pb4.predicate.api.MinecraftPredicate;
import me.libreh.worldreset.WorldReset;
import me.libreh.worldreset.api.PlayerReset;
import me.libreh.worldreset.api.PlayerResetEvents;
import me.libreh.worldreset.predicate.AdvancementPredicate;
import me.libreh.worldreset.predicate.EntityDeathPredicate;
import me.libreh.worldreset.predicate.PortalEnterPredicate;
import net.minecraft.advancements.predicates.GameTypePredicate;
import net.minecraft.advancements.predicates.entity.EntityPredicate;
import net.minecraft.advancements.predicates.entity.PlayerPredicate;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class Config {
    @SerializedName("config_version")
    public int version = ConfigManager.VERSION;

    @SerializedName("world")
    public World world = new World();

    @SerializedName("pool")
    public Pool pool = new Pool();

    @SerializedName("backups")
    public Backups backups = new Backups();

    @SerializedName("run")
    public Run run = new Run();

    @SerializedName("reset")
    public Reset reset = new Reset();

    @SerializedName("reset_on_load")
    public ResetOnLoad resetOnLoad = new ResetOnLoad();

    public static class World {
        @SerializedName("seed")
        public String seed = "random";

        @SerializedName("spawn_near")
        public SpawnNear spawnNear = new SpawnNear();

        @SerializedName("spoof_dimension")
        public boolean spoofDimension = true;
    }

    public static class Pool {
        @SerializedName("size")
        public int size = 1;

        @SerializedName("throttle")
        public boolean throttle = true;

        @SerializedName("preload_distance")
        public String preloadDistance = "4";

        @SerializedName("finish_preload_before_reset")
        public boolean finishPreloadBeforeReset = false;
    }

    public static class Backups {
        @SerializedName("limit")
        public int limit = 10;

        @SerializedName("min_time")
        public String minTime = "1m";
    }

    public static class Run {
        @SerializedName("speedrun_timer")
        public boolean speedrunTimer = false;

        @SerializedName("death_handling")
        public DeathHandling deathHandling = DeathHandling.VANILLA;

        @SerializedName("lives")
        public int lives = 0;

        @SerializedName("stop_triggers")
        public List<MinecraftPredicate> stopTriggers = defaultStopTriggers();

        @SerializedName("game_over")
        public GameOverScreen gameOver = new GameOverScreen();

        @SerializedName("victory")
        public VictoryScreen victory = new VictoryScreen();

        private static List<MinecraftPredicate> defaultStopTriggers() {
            List<MinecraftPredicate> list = new ArrayList<>();
            list.add(new PortalEnterPredicate(
                Optional.of(Identifier.parse("minecraft:end_portal")),
                false,
                Optional.of(Identifier.parse("minecraft:the_end")),
                Optional.empty(),
                Optional.empty()
            ));
            list.add(new AdvancementPredicate(
                Identifier.parse("minecraft:nether/uneasy_alliance"),
                false,
                Optional.empty()
            ));
            return list;
        }
    }

    public static class Reset {
        @SerializedName("auto_reset")
        public boolean autoReset = true;

        @SerializedName("auto_reset_delay")
        public int autoResetDelay = 0;

        @SerializedName("reset_triggers")
        public List<MinecraftPredicate> resetTriggers = defaultResetTriggers();

        @SerializedName("countdown_sounds")
        public boolean countdownSounds = true;

        @SerializedName("restart_message")
        public boolean restartMessage = true;

        private static List<MinecraftPredicate> defaultResetTriggers() {
            List<MinecraftPredicate> list = new ArrayList<>();
            EntityPredicate filter = EntityPredicate.Builder.entity()
                .player(PlayerPredicate.Builder.player().setGameType(GameTypePredicate.of(GameType.SURVIVAL)).build())
                .build();
            list.add(new EntityDeathPredicate(
                Identifier.parse("minecraft:player"),
                1,
                true,
                Optional.of(BuiltinPredicates.vanillaEntityPredicate(filter))
            ));
            return list;
        }
    }

    public static class SpawnNear {
        @SerializedName("type")
        public SpawnType type = SpawnType.NONE;

        @SerializedName("target")
        public String target = "";

        @SerializedName("offset")
        public int offset = 0;

        @SerializedName("require_surface")
        public boolean requireSurface = false;

        public SpawnNear copy() {
            SpawnNear copy = new SpawnNear();
            copy.type = this.type;
            copy.target = this.target;
            copy.offset = this.offset;
            copy.requireSurface = this.requireSurface;
            return copy;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof SpawnNear other)) return false;
            return type == other.type && offset == other.offset
                && requireSurface == other.requireSurface && target.equals(other.target);
        }

        @Override
        public int hashCode() {
            return Objects.hash(type, target, offset, requireSurface);
        }
    }

    public static class RunEndScreen {
        @SerializedName("enabled")
        public boolean enabled = false;

        @SerializedName("title")
        public String title;

        @SerializedName("subtitle")
        public String subtitle = "%worldreset:final_time%";

        @SerializedName("spectator")
        public boolean spectator;

        RunEndScreen(String title, boolean spectator) {
            this.title = title;
            this.spectator = spectator;
        }
    }

    public static class GameOverScreen extends RunEndScreen {
        public GameOverScreen() {
            super("<red><bold>Game Over!", true);
        }
    }

    public static class VictoryScreen extends RunEndScreen {
        public VictoryScreen() {
            super("<gold><bold>Victory!", false);
        }
    }

    public static class ResetOnLoad {
        @SerializedName("effects")
        public boolean effects = true;

        @SerializedName("health")
        public boolean health = true;

        @SerializedName("hunger")
        public boolean hunger = true;

        @SerializedName("statistics")
        public boolean statistics = true;

        @SerializedName("advancements")
        public boolean advancements = true;

        @SerializedName("experience")
        public boolean experience = true;

        @SerializedName("inventory")
        public boolean inventory = true;

        @SerializedName("recipes")
        public boolean recipes = true;

        @SerializedName("attributes")
        public boolean attributes = true;

        @SerializedName("gamemode")
        public String gamemode = "survival";

        @SerializedName("time_of_day")
        public int timeOfDay = 1000;

        @SerializedName("clear_weather")
        public boolean clearWeather = true;

        @SerializedName("clear_scoreboard")
        public boolean clearScoreboard = true;

        @SerializedName("clear_teams")
        public boolean clearTeams = false;

        public void applyTo(ServerPlayer player) {
            PlayerResetEvents.BEFORE_PLAYER_RESET.invoker().onPlayerReset(player);
            if (effects) PlayerReset.resetEffects(player);
            if (inventory) PlayerReset.resetInventory(player);
            if (attributes) PlayerReset.resetAttributes(player);
            if (health) PlayerReset.resetHealth(player);
            if (hunger) PlayerReset.resetHunger(player);
            if (statistics) PlayerReset.resetStatistics(player);
            if (advancements) PlayerReset.resetAdvancements(player);
            if (experience) PlayerReset.resetExperience(player);
            if (recipes) PlayerReset.resetRecipes(player);
            if (!gamemode.equalsIgnoreCase("none")) {
                PlayerReset.resetGameMode(player, GameType.byName(gamemode));
            }
            PlayerResetEvents.AFTER_PLAYER_RESET.invoker().onPlayerReset(player);
        }
    }

    public float resolvePreloadDistance(MinecraftServer server) {
        String raw = pool.preloadDistance;
        if (raw.endsWith("%")) {
            float pct;
            try {
                pct = Float.parseFloat(raw.substring(0, raw.length() - 1));
            } catch (NumberFormatException e) {
                WorldReset.LOGGER.warn("Invalid preload_distance '{}', falling back to 0", raw);
                return 0;
            }
            return Math.max(1, server.getPlayerList().getViewDistance() * pct / 100.0f);
        }
        try {
            return Float.parseFloat(raw);
        } catch (NumberFormatException e) {
            WorldReset.LOGGER.warn("Invalid preload_distance '{}', falling back to 0", raw);
            return 0;
        }
    }

}
