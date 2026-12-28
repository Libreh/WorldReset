package me.libreh.worldreset.world;

import me.libreh.worldreset.WorldReset;
import me.libreh.worldreset.config.Config;
import me.libreh.worldreset.config.ConfigManager;
import me.libreh.worldreset.config.DeathHandling;
import me.libreh.worldreset.placeholder.WorldResetPlaceholders;
import me.libreh.worldreset.util.ClientLoadTracker;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.GameType;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

public class RunManager {
    private static final Predicate<CommandSourceStack> CAN_START = WorldReset.permission("start");
    private static final int TICKS_PER_SECOND = 20;
    private static final int ACTION_BAR_INTERVAL = 10;

    public enum Result { GAME_OVER, VICTORY }

    private final MinecraftServer server;
    private final ActiveWorlds activeWorlds;
    private final CountdownManager countdownManager;
    private final Runnable resetAction;
    private final SpeedrunTimer timer = new SpeedrunTimer();

    private @Nullable Result result;
    private @Nullable Result pendingEnd;
    private int deaths;
    private int resetAtTick = -1;
    private int lastCountdownSecond = -1;

    public RunManager(MinecraftServer server, ActiveWorlds activeWorlds, CountdownManager countdownManager, Runnable resetAction) {
        this.server = server;
        this.activeWorlds = activeWorlds;
        this.countdownManager = countdownManager;
        this.resetAction = resetAction;
    }

    public void onReset() {
        result = null;
        pendingEnd = null;
        deaths = 0;
        resetAtTick = -1;
        timer.reset();
    }

    public boolean isRunning() {
        return result == null;
    }

    public boolean isEnded() {
        return result != null;
    }

    public void onPlayerDeath(ServerPlayer player) {
        if (!isRunning() || !activeWorlds.isManaged(player.level())) return;
        deaths++;
        Config cfg = ConfigManager.config();
        boolean outOfLives = cfg.run.lives > 0 && deaths >= cfg.run.lives;
        boolean everyoneOut = cfg.run.deathHandling == DeathHandling.SPECTATOR
            && runners().stream().allMatch(runner -> runner == player);
        if (outOfLives || everyoneOut) {
            pendingEnd = Result.GAME_OVER;
        }
    }

    public void onStopTriggered() {
        if (!isRunning()) return;
        timer.stop();
        if (ConfigManager.config().run.victory.enabled) {
            end(Result.VICTORY);
        }
    }

    public void end(Result result) {
        if (!isRunning()) return;
        this.result = result;
        pendingEnd = null;
        timer.stop();

        Config cfg = ConfigManager.config();
        Config.RunEndScreen screen = result == Result.GAME_OVER ? cfg.run.gameOver : cfg.run.victory;
        if (screen.enabled) {
            showEndScreen(screen, result);
        }

        if (!cfg.reset.autoReset) {
            broadcastStartPrompt();
        } else if (cfg.reset.autoResetDelay <= 0) {
            resetAction.run();
        } else {
            resetAtTick = server.getTickCount() + cfg.reset.autoResetDelay * TICKS_PER_SECOND;
            lastCountdownSecond = -1;
        }
    }

    public void cancelAutoReset() {
        resetAtTick = -1;
    }

    public void tick() {
        if (pendingEnd != null) {
            end(pendingEnd);
        }
        if (ClientLoadTracker.anyLoading()) {
            timer.holdStart();
        } else {
            timer.tick(runners());
        }
        tickAutoReset();
        if (server.getTickCount() % ACTION_BAR_INTERVAL == 0) {
            updateActionBar();
        }
    }

    private void tickAutoReset() {
        if (resetAtTick < 0) return;
        int remaining = resetAtTick - server.getTickCount();
        if (remaining <= 0) {
            resetAtTick = -1;
            resetAction.run();
            return;
        }
        int secondsLeft = autoResetSecondsLeft();
        if (secondsLeft != lastCountdownSecond) {
            lastCountdownSecond = secondsLeft;
            if (ConfigManager.config().reset.countdownSounds) {
                CountdownManager.playCountdownSound(server, secondsLeft);
            }
        }
    }

    private int autoResetSecondsLeft() {
        int remaining = resetAtTick - server.getTickCount();
        return Math.max(0, (remaining + TICKS_PER_SECOND - 1) / TICKS_PER_SECOND);
    }

    private void updateActionBar() {
        boolean showTimer = ConfigManager.config().run.speedrunTimer;
        MutableComponent line = Component.empty();
        if (showTimer) {
            line.append(Component.literal(timer.formatted()).withStyle(ChatFormatting.WHITE));
            if (isRunning() && timer.state() == SpeedrunTimer.State.WAITING) {
                line.append(Component.literal(" - ").append(Component.translatable("worldreset.run.move_to_start")).withStyle(ChatFormatting.GRAY));
            }
        }
        if (resetAtTick >= 0) {
            if (showTimer) line.append(Component.literal(" - ").withStyle(ChatFormatting.GRAY));
            line.append(Component.translatable("worldreset.reset.countdown", autoResetSecondsLeft()).withStyle(ChatFormatting.YELLOW));
        } else if (showTimer && countdownManager.isCountdownActive()) {
            line.append(Component.literal(" - ").withStyle(ChatFormatting.GRAY));
            line.append(CountdownManager.timerComponent(countdownManager.secondsLeft()));
        }
        if (line.getSiblings().isEmpty()) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.sendSystemMessage(line, true);
        }
    }

    private void showEndScreen(Config.RunEndScreen screen, Result result) {
        Holder<SoundEvent> sound = result == Result.GAME_OVER
                ? BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.WITHER_DEATH)
                : SoundEvents.UI_TOAST_CHALLENGE_COMPLETE;
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            if (screen.spectator && activeWorlds.isManaged(player.level())) {
                player.setGameMode(GameType.SPECTATOR);
            }
            player.connection.send(new ClientboundSetTitlesAnimationPacket(10, 70, 20));
            player.connection.send(new ClientboundSetTitleTextPacket(WorldResetPlaceholders.format(screen.title, player)));
            player.connection.send(new ClientboundSetSubtitleTextPacket(WorldResetPlaceholders.format(screen.subtitle, player)));
            player.connection.send(new ClientboundSoundPacket(sound, SoundSource.MASTER,
                player.getX(), player.getY(), player.getZ(), 0.5f, 1.0f, player.level().getRandom().nextLong()));
        }
    }

    private void broadcastStartPrompt() {
        Component button = ComponentUtils.wrapInSquareBrackets(Component.translatable("worldreset.run.start_button")).setStyle(Style.EMPTY
            .withColor(ChatFormatting.GREEN)
            .withClickEvent(new ClickEvent.RunCommand("/wr start"))
            .withHoverEvent(new HoverEvent.ShowText(Component.literal("/wr start"))));
        Component ended = Component.translatable("worldreset.run.ended").withStyle(ChatFormatting.GRAY);
        Component endedWithButton = ended.copy().append(" ").append(button);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.sendSystemMessage(CAN_START.test(player.createCommandSourceStack()) ? endedWithButton : ended);
        }
    }

    private List<ServerPlayer> runners() {
        return server.getPlayerList().getPlayers().stream()
            .filter(player -> !player.isSpectator() && activeWorlds.isManaged(player.level()))
            .toList();
    }

    public SpeedrunTimer timer() {
        return timer;
    }

    public int deaths() {
        return deaths;
    }

    public String stateName() {
        if (result != null) return result.name().toLowerCase(Locale.ROOT);
        return timer.state() == SpeedrunTimer.State.WAITING ? "waiting" : "running";
    }

    public @Nullable String autoResetCountdown() {
        return resetAtTick >= 0 ? CountdownManager.format(autoResetSecondsLeft()) : null;
    }
}
