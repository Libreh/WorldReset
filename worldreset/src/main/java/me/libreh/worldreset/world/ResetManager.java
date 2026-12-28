package me.libreh.worldreset.world;

import me.libreh.worldreset.WorldReset;
import me.libreh.worldreset.api.*;
import me.libreh.worldreset.config.Config;
import me.libreh.worldreset.config.SpawnType;
import me.libreh.worldreset.util.SeedUtil;
import me.libreh.worldreset.util.TimeUtil;
import net.casual.arcade.dimensions.level.CustomLevel;
import net.casual.arcade.dimensions.level.vanilla.VanillaDimension;
import net.casual.arcade.dimensions.level.vanilla.VanillaLikeLevels;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundClearTitlesPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.LevelData;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

public class ResetManager {
    private final MinecraftServer server;
    private final ActiveWorlds activeWorlds;
    private final Supplier<WorldPool> worldPoolSupplier;
    private final PlayerManager playerManager;
    private final PlayerResetState playerResetState;
    private final TriggerTracker triggers;
    private final RunManager runManager;
    private final RetiringWorlds retiringWorlds;

    private final Set<UUID> awaitingPlacement = new HashSet<>();
    private Config placementCfg;
    private @Nullable BlockPos placementSpawn;
    private int resetTick;

    public ResetManager(
        MinecraftServer server, ActiveWorlds activeWorlds, Supplier<WorldPool> worldPoolSupplier,
        PlayerManager playerManager, PlayerResetState playerResetState, TriggerTracker triggers,
        RunManager runManager, RetiringWorlds retiringWorlds
    ) {
        this.server = server;
        this.activeWorlds = activeWorlds;
        this.worldPoolSupplier = worldPoolSupplier;
        this.playerManager = playerManager;
        this.playerResetState = playerResetState;
        this.triggers = triggers;
        this.runManager = runManager;
        this.retiringWorlds = retiringWorlds;
    }

    public void resetWorlds(Config cfg, String seed) {
        long seedLong = SeedUtil.parseSeed(seed.isEmpty() ? cfg.seed : seed);

        WorldPool pool = worldPoolSupplier.get();
        PooledWorlds pooled = pool != null && pool.isReady() && !isSeedOverride(cfg, seed) ? pool.claim() : null;
        if (pooled != null) {
            try {
                if (cfg.spoofDimension) {
                    resetWithPoolViaLobby(cfg, pool, pooled);
                } else {
                    resetWithPoolDirect(cfg, pool, pooled);
                }
                return;
            } catch (Throwable e) {
                WorldReset.LOGGER.error("Pool adoption failed, falling back to synchronous create", e);
            }
        }
        resetInPlace(cfg, seedLong);
    }

    public static boolean isSeedOverride(Config cfg, String seed) {
        return !seed.isEmpty() && !seed.equals(cfg.seed);
    }

    private void resetWithPoolDirect(Config cfg, WorldPool pool, PooledWorlds pooled) {
        LiveWorlds live = beginReset(cfg);

        adoptPooledWorlds(pool, pooled);
        retiringWorlds.add(live.backup(), live.all());

        ServerLevel gameOverworld = activeWorlds.overworld();
        BlockPos spawn = pooled.spawn() != null ? pooled.spawn() : SpawnFinder.findSpawn(gameOverworld);
        for (ServerPlayer player : playersNeedingRespawn()) {
            playerManager.respawnInto(player, gameOverworld, spawn);
        }

        postReset(cfg, pooled.spawn(), false);
    }

    private void resetWithPoolViaLobby(Config cfg, WorldPool pool, PooledWorlds pooled) {
        movePlayersToLobby();
        LiveWorlds live = beginReset(cfg);

        adoptPooledWorlds(pool, pooled);
        retiringWorlds.add(live.backup(), live.all());

        postReset(cfg, pooled.spawn(), true);
    }

    private void resetInPlace(Config cfg, long seed) {
        movePlayersToLobby();
        LiveWorlds live = beginReset(cfg);

        WorldDeletion.clearMaps(server);
        createGameWorlds(seed);
        retiringWorlds.add(live.backup(), live.all());
        tickKeepAlive();
        BlockPos customSpawn = SpawnSearch.findSpawn(activeWorlds.overworld(), cfg.spawnNear, server);

        postReset(cfg, customSpawn, true);
    }

    public void restore(Config cfg, SavedBackups.OpenedWorlds worlds) {
        movePlayersToLobby();
        LiveWorlds live = beginReset(cfg);

        activeWorlds.set(worlds.overworld(), worlds.nether(), worlds.end(), 0);
        retiringWorlds.add(live.backup(), live.all());

        postReset(cfg, worlds.spawn(), true);
    }

    private LiveWorlds beginReset(Config cfg) {
        tickKeepAlive();
        saveWorldData();
        boolean backup = activeWorlds.ageSeconds() >= TimeUtil.parseDuration(cfg.backupMinTime);
        LiveWorlds live = new LiveWorlds(activeWorlds.overworld(), activeWorlds.nether(), activeWorlds.end(), backup);
        if (backup && WorldBackup.enabled()) {
            SavedBackups.writeInfo(server, live.overworld(), new SavedBackups.RunInfo(live.overworld().getSeed(),
                live.overworld().getRespawnData().pos(), activeWorlds.startedAtMillis(), System.currentTimeMillis()));
        }
        ResetCleanup.clear(server, cfg.clearScoreboard, cfg.clearTeams, live.overworld(), live.nether(), live.end());
        return live;
    }

    private void movePlayersToLobby() {
        List<ServerPlayer> dead = playersNeedingRespawn();
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            playerManager.preparePlayerForReset(player, dead.contains(player));
        }
        ServerTasks.drainQueue(server);
    }

    private List<ServerPlayer> playersNeedingRespawn() {
        return server.getPlayerList().getPlayers().stream().filter(PlayerManager::needsRespawn).toList();
    }

    private void adoptPooledWorlds(WorldPool pool, PooledWorlds pooled) {
        pool.registerPooledWorlds(pooled);
        activeWorlds.set(pooled.overworld(), pooled.nether(), pooled.end());
        WorldReset.LOGGER.info("Adopted pooled worlds (seed={})", pooled.seed());
    }

    private record LiveWorlds(CustomLevel overworld, CustomLevel nether, CustomLevel end, boolean backup) {
        CustomLevel[] all() {
            return new CustomLevel[]{overworld, nether, end};
        }
    }

    public void createGameWorlds(long seed) {
        String modId = WorldReset.MOD_ID;
        VanillaLikeLevels levels = GameWorlds.create(
            server,
            DimensionKeys.generate(modId, "overworld"),
            DimensionKeys.generate(modId, "nether"),
            DimensionKeys.generate(modId, "the_end"),
            seed
        );
        activeWorlds.set(
            levels.getOrThrow(VanillaDimension.Overworld),
            levels.getOrThrow(VanillaDimension.Nether),
            levels.getOrThrow(VanillaDimension.End)
        );
    }

    private void saveWorldData() {
        WorldReset.LOGGER.debug("Saving player data...");
        server.getPlayerList().saveAll();
        tickKeepAlive();
    }

    private void tickKeepAlive() {
        server.tickConnection();
    }

    public void initializeWorldSpawn(Config cfg) {
        BlockPos customSpawn = SpawnSearch.findSpawn(activeWorlds.overworld(), cfg.spawnNear, server);
        setWorldSpawn(customSpawn);
    }

    private void setWorldSpawn(@Nullable BlockPos customSpawn) {
        var gameOverworld = activeWorlds.overworld();
        BlockPos respawnPos = customSpawn != null ? customSpawn : SpawnFinder.findSpawn(gameOverworld);
        server.setRespawnData(LevelData.RespawnData.of(gameOverworld.dimension(), respawnPos, 0.0F, 0.0F));

        ChunkPos spawnChunk = ChunkPos.containing(respawnPos);
        ServerChunkCache chunkSource = gameOverworld.getChunkSource();
        chunkSource.addTicketAndLoadWithRadius(TicketType.SPAWN_SEARCH, spawnChunk, 2);
        ChunkLoading.runDistanceManagerUpdates(chunkSource);
    }

    private void postReset(Config cfg, @Nullable BlockPos customSpawn, boolean viaLobby) {
        triggers.reset();
        runManager.onReset();
        setTimeOfDay(cfg);
        clearWeather(cfg);

        setWorldSpawn(customSpawn);

        Set<UUID> processedPlayers = new HashSet<>();
        awaitingPlacement.clear();
        placementCfg = cfg;
        placementSpawn = customSpawn;
        resetTick = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (viaLobby) {
                awaitingPlacement.add(player.getUUID());
                continue;
            }
            placePlayer(player);
            processedPlayers.add(player.getUUID());
        }
        playerResetState.resetCycle(processedPlayers);
    }

    public void tick() {
        if (awaitingPlacement.isEmpty() || server.getTickCount() == resetTick) return;
        awaitingPlacement.removeIf(uuid -> {
            ServerPlayer player = server.getPlayerList().getPlayer(uuid);
            if (player == null || playerResetState.isProcessed(uuid)) return true;
            placePlayer(player);
            playerResetState.markProcessed(uuid);
            return true;
        });
    }

    private void placePlayer(ServerPlayer player) {
        var gameOverworld = activeWorlds.overworld();
        if (placementSpawn != null && placementCfg.spawnNear.type != SpawnType.NONE) {
            player.teleportTo(gameOverworld,
                placementSpawn.getX() + 0.5, placementSpawn.getY(), placementSpawn.getZ() + 0.5,
                Set.of(), 0.0F, 0.0F, true);
        } else {
            playerManager.teleportToOverworldSpawn(player, gameOverworld);
        }
        placementCfg.resetOnLoad.applyTo(player);
        player.connection.send(new ClientboundClearTitlesPacket(false));
        player.connection.chunkSender.sendNextChunks(player);
    }

    private void setTimeOfDay(Config cfg) {
        int timeOfDay = cfg.resetOnLoad.timeOfDay;
        if (timeOfDay >= 0) {
            var overworldClock = server.registryAccess().getOrThrow(WorldClocks.OVERWORLD);
            server.clockManager().setTotalTicks(overworldClock, timeOfDay);
            WorldReset.LOGGER.debug("Set time of day to {}", timeOfDay);
        }
    }

    private void clearWeather(Config cfg) {
        if (cfg.resetOnLoad.clearWeather) {
            server.setWeatherParameters(0, 0, false, false);
            WorldReset.LOGGER.debug("Cleared weather");
        }
    }
}
