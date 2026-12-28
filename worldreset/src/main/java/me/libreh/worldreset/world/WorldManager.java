package me.libreh.worldreset.world;

import me.libreh.worldreset.WorldReset;
import me.libreh.worldreset.api.LobbyWorld;
import me.libreh.worldreset.api.ServerTaskExecutor;
import me.libreh.worldreset.api.WorldBackup;
import me.libreh.worldreset.api.WorldDeletion;
import me.libreh.worldreset.api.RetiringWorlds;
import me.libreh.worldreset.api.WorldPool;
import me.libreh.worldreset.api.WorldPoolHost;
import me.libreh.worldreset.api.WorldPreloader;
import me.libreh.worldreset.config.Config;
import me.libreh.worldreset.config.ConfigManager;
import me.libreh.worldreset.util.ClientLoadTracker;
import me.libreh.worldreset.util.SeedUtil;
import net.casual.arcade.dimensions.ArcadeDimensions;
import net.casual.arcade.dimensions.level.CustomLevel;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Predicate;

public class WorldManager implements WorldPoolHost {
    private static final Predicate<CommandSourceStack> CAN_RELOAD = WorldReset.permission("reload");
    private static final int LANDING_RADIUS = 2;

    private final MinecraftServer server;
    private final ServerTaskExecutor taskExecutor;
    private final TriggerTracker triggers;
    private final CountdownManager countdownManager;
    private final PlayerManager playerManager;
    private final PlayerResetState playerResetState;
    private final ActiveWorlds activeWorlds;
    private final RetiringWorlds retiringWorlds;
    private final ResetManager resetManager;
    private final RunManager runManager;
    private boolean resetting;
    private boolean triggersDirty;

    private final WorldPreloader poolPreloader;
    private @Nullable WorldPool worldPool;

    private @Nullable PendingReset pendingReset;

    private @Nullable PendingRestore pendingRestore;

    private record PendingRestore(SavedBackups.Backup backup, CompletableFuture<Path> copy, Consumer<Boolean> onDone) {}

    private record PendingReset(String seed, boolean fromCountdown, boolean background, boolean settingsChanged) {}

    private final BackgroundBuild backgroundBuild;

    private String activeSeed;
    private Config.SpawnNear activeSpawnNear;

    public WorldManager(MinecraftServer server, LobbyWorld lobbyWorld) {
        this.server = server;
        this.taskExecutor = new ServerTaskExecutor(server);
        this.triggers = new TriggerTracker(server);
        this.playerManager = new PlayerManager(server, this.taskExecutor);
        this.playerResetState = PlayerResetState.load(server);
        this.countdownManager = new CountdownManager(server, this.triggers, () -> resetting, this::runOwnsActionBar);
        this.activeWorlds = new ActiveWorlds(server);
        this.poolPreloader = new WorldPreloader(server, this::poolPreloadConcurrency);
        this.backgroundBuild = new BackgroundBuild(server, taskExecutor);
        this.runManager = new RunManager(server, activeWorlds, countdownManager, () -> resetWorlds(""));
        this.retiringWorlds = new RetiringWorlds(server, player -> playerManager.moveOutOfRetiredWorld(player, activeWorlds.overworld()));
        this.resetManager = new ResetManager(
            server, activeWorlds, playerManager, playerResetState, triggers, runManager, retiringWorlds
        );
        lobbyWorld.prepareLobbyFiles(server);
        initGameWorlds(server);
        cleanupOrphanedPoolWorlds(server);
        SavedBackups.deleteUnusedCopies(server);
        WorldBackup.setLimit(ConfigManager.config().backups.limit);
        this.activeSeed = ConfigManager.config().world.seed;
        this.activeSpawnNear = ConfigManager.config().world.spawnNear.copy();

        if (ConfigManager.config().pool.size > 0) {
            this.worldPool = new WorldPool(server, this, taskExecutor, poolPreloader, WorldReset.MOD_ID);
            WorldReset.LOGGER.info("World pool enabled (size={})", ConfigManager.config().pool.size);
        }
    }

    private void initGameWorlds(MinecraftServer server) {
        ActiveWorldsState.ActiveKeys saved = ActiveWorldsState.load(server);
        if (saved != null) {
            CustomLevel overworld = ArcadeDimensions.load(server, saved.overworld());
            CustomLevel nether = ArcadeDimensions.load(server, saved.nether());
            CustomLevel end = ArcadeDimensions.load(server, saved.end());
            if (overworld != null && nether != null && end != null) {
                activeWorlds.set(overworld, nether, end, saved.startedAtMillis());
                WorldReset.LOGGER.info("Restored active game worlds from saved state");
                return;
            }
            WorldReset.LOGGER.warn("Saved active worlds state missing or invalid, creating fresh game worlds");
            ActiveWorldsState.clear(server);
            if (overworld != null) WorldDeletion.discardDimensionAsync(server, overworld);
            if (nether != null) WorldDeletion.discardDimensionAsync(server, nether);
            if (end != null) WorldDeletion.discardDimensionAsync(server, end);
        }

        Config cfg = ConfigManager.config();
        resetManager.createGameWorlds(SeedUtil.parseSeed(cfg.world.seed));
        resetManager.initializeWorldSpawn(cfg);
    }

    private void cleanupOrphanedPoolWorlds(MinecraftServer server) {
        Set<ResourceKey<Level>> keep = new HashSet<>();
        keep.add(WorldReset.LOBBY_WORLD);
        CustomLevel overworld = activeWorlds.overworld();
        if (overworld != null) {
            keep.add(overworld.dimension());
            keep.add(activeWorlds.nether().dimension());
            keep.add(activeWorlds.end().dimension());
        }

        List<ServerLevel> levels = new ArrayList<>();
        server.getAllLevels().forEach(levels::add);
        for (ServerLevel level : levels) {
            if (!(level instanceof CustomLevel custom)) continue;
            ResourceKey<Level> key = level.dimension();
            if (!key.identifier().getNamespace().equals(WorldReset.MOD_ID)) continue;
            if (keep.contains(key)) continue;
            WorldReset.LOGGER.info("Cleaning up orphaned pool world: {}", key.identifier());
            WorldDeletion.discardDimensionAsync(server, custom);
        }
    }

    public void onServerTick() {
        if (worldPool != null) {
            worldPool.tick(!ClientLoadTracker.anyLoading() || waitingForPool());
        }
        backgroundBuild.tick();
        resetManager.tick();
        if (!ClientLoadTracker.anyLoading()) retiringWorlds.tick();
        finishRestore();
        drainQueuedReset();
        evaluateTriggers();
        runManager.tick();
        if (!countdownManager.isCountdownActive()) return;

        countdownManager.tick();
        if (!countdownManager.isCountdownActive()) {
            boolean alreadyQueued = pendingReset != null;
            if (tryReset("", true)) {
                countdownManager.broadcastRestart();
                countdownManager.continueCountdown();
            } else if (!alreadyQueued) {
                broadcastQueuedReset();
            }
        }
    }

    public void onServerStopping() {
        poolPreloader.reset();
        if (worldPool != null) {
            worldPool.cleanup();
        }
        backgroundBuild.cancel();
        retiringWorlds.closeAll();
    }

    private boolean waitingForPool() {
        return pendingReset != null && !pendingReset.background();
    }

    private void drainQueuedReset() {
        PendingReset request = pendingReset;
        if (request == null) return;
        if (hasPendingChanges()) {
            commitPendingChanges();
            if (request.background()) backgroundBuild.start(resolveSeed(request.seed()));
            return;
        }
        if (!request.background() && worldPool == null) {
            queueReset(request.seed(), request.fromCountdown(), true, false);
            return;
        }

        WorldPool source = request.background() ? backgroundBuild.pool() : worldPool;
        if (request.background() && backgroundBuild.hasFailed()) {
            WorldReset.LOGGER.warn("Building a world in the background failed, building it on the server thread");
            source = null;
        } else if (!takeWorld(source)) {
            return;
        }
        performReset(request.seed(), source);
        if (request.fromCountdown()) countdownManager.continueCountdown();
    }

    private static boolean takeWorld(WorldPool pool) {
        return pool.isReady() || !ConfigManager.config().pool.finishPreloadBeforeReset
            && pool.isPreloadedAround(LANDING_RADIUS) && pool.finalizePendingEarly();
    }

    public boolean restoreBackup(SavedBackups.Backup backup, Consumer<Boolean> onDone) {
        if (pendingRestore != null) return false;
        WorldReset.LOGGER.info("Copying backup {} to restore it", backup.name());
        pendingRestore = new PendingRestore(backup, SavedBackups.copy(server, backup), onDone);
        return true;
    }

    private void finishRestore() {
        PendingRestore restore = pendingRestore;
        if (restore == null || !restore.copy().isDone()) return;
        pendingRestore = null;

        SavedBackups.OpenedWorlds worlds;
        try {
            worlds = SavedBackups.open(server, restore.copy().join(), restore.backup().info());
        } catch (Throwable e) {
            WorldReset.LOGGER.error("Failed to restore backup {}, keeping the current world", restore.backup().name(), e);
            restore.onDone().accept(false);
            return;
        }

        boolean resumeCountdown = pendingReset != null && pendingReset.fromCountdown();
        pendingReset = null;
        backgroundBuild.cancel();
        resetting = true;
        boolean restored = false;
        try {
            resetManager.restore(ConfigManager.config(), worlds);
            restored = true;
            WorldReset.LOGGER.info("Restored backup {}", restore.backup().name());
        } catch (Throwable e) {
            WorldReset.LOGGER.error("Error while restoring backup {}", restore.backup().name(), e);
        } finally {
            resetting = false;
            triggersDirty = false;
        }
        if (resumeCountdown) countdownManager.continueCountdown();
        restore.onDone().accept(restored);
    }

    private void broadcastQueuedReset() {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.sendSystemMessage(queuedResetMessage(player.createCommandSourceStack()));
        }
    }

    public Component queuedResetMessage(CommandSourceStack source) {
        if (pendingReset != null && (pendingReset.background() || pendingReset.settingsChanged())) {
            return Component.translatable("worldreset.reset.building").withStyle(ChatFormatting.YELLOW);
        }
        MutableComponent message = Component.translatable("worldreset.reset.waiting").withStyle(ChatFormatting.YELLOW);
        if (CAN_RELOAD.test(source)) {
            message.append(CommonComponents.NEW_LINE).append(Component.translatable("worldreset.reset.pool_tip"));
        }
        return message;
    }

    public boolean resetWorlds(String seed) {
        return tryReset(seed, false);
    }

    private boolean tryReset(String seed, boolean fromCountdown) {
        boolean hadPendingChanges = hasPendingChanges();
        if (hadPendingChanges) {
            commitPendingChanges();
        }
        boolean background = worldPool == null || ResetManager.isSeedOverride(ConfigManager.config(), seed);
        boolean inheritsCountdown = pendingReset != null && pendingReset.fromCountdown();
        if (background || hadPendingChanges || !takeWorld(worldPool)) {
            queueReset(seed, fromCountdown || inheritsCountdown, background, hadPendingChanges);
            return false;
        }
        performReset(seed, worldPool);
        if (inheritsCountdown && !fromCountdown) countdownManager.continueCountdown();
        return true;
    }

    private void queueReset(String seed, boolean fromCountdown, boolean background, boolean settingsChanged) {
        boolean alreadyBuilding = background && !settingsChanged && pendingReset != null
            && pendingReset.background() && pendingReset.seed().equals(seed);
        if (!alreadyBuilding) {
            backgroundBuild.cancel();
            if (background) backgroundBuild.start(resolveSeed(seed));
        }
        pendingReset = new PendingReset(seed, fromCountdown, background, settingsChanged);
        if (background) {
            WorldReset.LOGGER.info("Reset queued: building its world in the background");
        } else {
            WorldReset.LOGGER.info("Reset queued: pool not ready (state={}, ready={})", worldPool.getState(), worldPool.getReadyCount());
        }
    }

    private static long resolveSeed(String seed) {
        return SeedUtil.parseSeed(seed.isEmpty() ? ConfigManager.config().world.seed : seed);
    }

    private void performReset(String seed, @Nullable WorldPool source) {
        pendingReset = null;
        resetting = true;
        try {
            resetManager.resetWorlds(ConfigManager.config(), source, resolveSeed(seed));
        } catch (Throwable e) {
            WorldReset.LOGGER.error("Error during world reset", e);
        } finally {
            resetting = false;
            triggersDirty = false;
            backgroundBuild.cancel();
        }
    }

    public boolean hasPendingChanges() {
        Config cfg = ConfigManager.config();
        return !activeSeed.equals(cfg.world.seed) || !activeSpawnNear.equals(cfg.world.spawnNear);
    }

    private void commitPendingChanges() {
        Config cfg = ConfigManager.config();
        WorldReset.LOGGER.info("Committing pending config changes (seed: '{}' -> '{}')", activeSeed, cfg.world.seed);
        syncActiveConfig(cfg);
        if (worldPool != null) {
            worldPool.cleanup();
        }
    }

    private void syncActiveConfig(Config cfg) {
        activeSeed = cfg.world.seed;
        activeSpawnNear = cfg.world.spawnNear.copy();
    }

    public boolean shouldStop() {
        return triggers.shouldStop();
    }

    public void onPortalUsed(ServerPlayer player, Identifier blockId, ServerLevel origin, @Nullable ServerLevel destination) {
        if (!activeWorlds.isManaged(origin)) return;
        ResourceKey<Level> to = destination != null ? toVanillaDimension(destination) : null;
        if (triggers.notePortalUse(player, blockId, toVanillaDimension(origin), to)) {
            triggersDirty = true;
        }
    }

    public void onEntityDeath(Identifier entityId, Entity entity) {
        if (!activeWorlds.isManaged(entity.level())) return;
        if (entity instanceof ServerPlayer player) {
            runManager.onPlayerDeath(player);
        }
        if (triggers.noteEntityDeath(entityId, entity)) {
            triggersDirty = true;
        }
    }

    public void onAdvancement(ServerPlayer player, Identifier advancementId) {
        if (!activeWorlds.isManaged(player.level())) return;
        if (triggers.noteAdvancement(player, advancementId)) {
            triggersDirty = true;
        }
    }

    public void onInventoryChanged(ServerPlayer player, Inventory inventory) {
        if (!activeWorlds.isManaged(player.level())) return;
        if (triggers.noteInventory(player, inventory)) {
            triggersDirty = true;
        }
    }

    public void onPlayerJoin(ServerPlayer player) {
        if (playerResetState.isProcessed(player.getUUID())) return;
        playerManager.teleportToOverworldSpawn(player, activeWorlds.overworld());
        ConfigManager.config().resetOnLoad.applyTo(player);
        playerResetState.markProcessed(player.getUUID());
    }

    private void evaluateTriggers() {
        if (!triggersDirty || resetting) return;
        triggersDirty = false;
        if (triggers.shouldReset()) {
            runManager.end(RunManager.Result.GAME_OVER);
        } else if (triggers.shouldStop()) {
            if (countdownManager.isCountdownActive()) stopCountdown();
            runManager.onStopTriggered();
        }
    }

    public boolean start() {
        runManager.cancelAutoReset();
        return resetWorlds("");
    }

    public RunManager run() {
        return runManager;
    }

    public boolean isManagedWorld(Level level) {
        return activeWorlds.isManaged(level);
    }

    public @Nullable String countdownText() {
        String autoReset = runManager.autoResetCountdown();
        if (autoReset != null) return autoReset;
        return countdownManager.isCountdownActive() ? CountdownManager.format(countdownManager.secondsLeft()) : null;
    }

    private boolean runOwnsActionBar() {
        return ConfigManager.config().run.speedrunTimer || runManager.autoResetCountdown() != null;
    }

    public void setCountdownTimer(long seconds) {
        countdownManager.startCountdown(seconds);
    }

    public void stopCountdown() {
        countdownManager.stopCountdown();
    }

    public boolean isResetting() {
        return resetting;
    }

    public ResourceKey<Level> toVanillaDimension(ServerLevel level) {
        if (level == activeWorlds.overworld()) return Level.OVERWORLD;
        if (level == activeWorlds.nether()) return Level.NETHER;
        if (level == activeWorlds.end()) return Level.END;
        return level.dimension();
    }

    public @Nullable WorldPool getWorldPool() {
        return worldPool;
    }

    public void onConfigReload() {
        WorldBackup.setLimit(ConfigManager.config().backups.limit);
        triggers.reset();
        int poolSize = ConfigManager.config().pool.size;
        if (poolSize > 0 && worldPool == null) {
            syncActiveConfig(ConfigManager.config());
            worldPool = new WorldPool(server, this, taskExecutor, poolPreloader, WorldReset.MOD_ID);
            WorldReset.LOGGER.info("World pool enabled (size={})", poolSize);
        } else if (poolSize <= 0 && worldPool != null) {
            worldPool.cleanup();
            worldPool = null;
            WorldReset.LOGGER.info("World pool disabled");
        }
    }

    @Override
    public int maxPoolSize() {
        return ConfigManager.config().pool.size;
    }

    @Override
    public boolean throttlePool() {
        return ConfigManager.config().pool.throttle && !waitingForPool() && runManager.isRunning()
            && server.getPlayerList().getPlayers().stream().anyMatch(player -> activeWorlds.isManaged(player.level()));
    }

    private int poolPreloadConcurrency() {
        int auto = WorldPreloader.autoMaxConcurrentChunkLoads();
        return worldPool != null && worldPool.isThrottled() ? Math.min(auto, poolWorkerThreads() + 1) : auto;
    }

    @Override
    public long nextSeed() {
        return SeedUtil.parseSeed(activeSeed);
    }

    @Override
    public float resolvePreloadDistance(MinecraftServer server) {
        return ConfigManager.config().resolvePreloadDistance(server);
    }

    @Override
    public CompletableFuture<@Nullable BlockPos> findSpawn(ServerLevel overworld) {
        Config.SpawnNear spawnNear = activeSpawnNear;
        return SpawnSearch.findSpawnAsync(overworld, spawnNear, server, taskExecutor);
    }
}
