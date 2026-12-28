package me.libreh.worldreset.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.arguments.BooleanArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import eu.pb4.predicate.api.MinecraftPredicate;
import me.libreh.worldreset.WorldReset;
import me.libreh.worldreset.config.ConfigManager;
import me.libreh.worldreset.config.SpawnType;
import me.libreh.worldreset.predicate.AdvancementPredicate;
import me.libreh.worldreset.predicate.EntityDeathPredicate;
import me.libreh.worldreset.predicate.ItemCollectedPredicate;
import me.libreh.worldreset.predicate.PortalEnterPredicate;
import me.libreh.worldreset.predicate.Trigger;
import me.libreh.worldreset.util.TimeUtil;
import me.libreh.worldreset.world.CountdownManager;
import me.libreh.worldreset.world.SavedBackups;
import me.libreh.worldreset.world.WorldManager;
import net.minecraft.ChatFormatting;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.commands.arguments.ResourceArgument;
import net.minecraft.commands.arguments.ResourceOrTagArgument;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

public final class WorldResetCommand {
    private static final SuggestionProvider<CommandSourceStack> SUGGEST_RANDOM = SuggestionProviders.serverOnly(
            (server, ctx, builder) -> builder.suggest("random").buildFuture());
    private static final SuggestionProvider<CommandSourceStack> SUGGEST_DIMENSIONS = SuggestionProviders.serverOnly(
            (server, ctx, builder) -> SuggestionContext.suggestResource(server.levelKeys().stream().map(ResourceKey::identifier), builder));
    private static final SuggestionProvider<CommandSourceStack> SUGGEST_BACKUPS = SuggestionProviders.serverOnly(
            (server, ctx, builder) -> SuggestionContext.suggest(SavedBackups.list(server).stream()
                    .filter(SavedBackups.Backup::restorable).map(SavedBackups.Backup::name), builder));
    private static final DynamicCommandExceptionType UNKNOWN_TRIGGER = new DynamicCommandExceptionType(
            trigger -> Component.translatable("worldreset.triggers.not_found", trigger));

    private enum TriggerList {
        STOP,
        RESET,
        BOTH;

        String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext buildContext) {
        dispatcher.register(build("worldreset"));
        dispatcher.register(build("wr"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> build(String name) {
        return Commands.literal(name)
                .then(Commands.literal("reset")
                        .requires(WorldReset.permission("reset"))
                        .executes(ctx -> resetWorlds(ctx.getSource(), ""))
                        .then(Commands.argument("seed", StringArgument.word())
                                .suggests(SUGGEST_RANDOM)
                                .executes(ctx -> resetWorlds(ctx.getSource(), StringArgument.getString(ctx, "seed")))))
                .then(Commands.literal("start")
                        .requires(WorldReset.permission("start"))
                        .executes(ctx -> startRun(ctx.getSource())))
                .then(Commands.literal("lives")
                        .requires(WorldReset.permission("lives"))
                        .then(Commands.argument("count", IntegerArgument.integer(0))
                                .executes(WorldResetCommand::setLives)))
                .then(Commands.literal("reload")
                        .requires(WorldReset.permission("reload"))
                        .executes(ctx -> reloadConfig(ctx.getSource())))
                .then(Commands.literal("timer")
                        .requires(WorldReset.permission("timer"))
                        .then(Commands.argument("duration", StringArgument.string())
                                .executes(WorldResetCommand::setTimer)))
                .then(Commands.literal("stop")
                        .requires(WorldReset.permission("stop"))
                        .executes(ctx -> stopTimer(ctx.getSource())))
                .then(Commands.literal("seed")
                        .requires(WorldReset.permission("seed"))
                        .then(Commands.argument("seed", StringArgument.word())
                                .suggests(SUGGEST_RANDOM)
                                .executes(WorldResetCommand::setSeed)))
                .then(Commands.literal("spawn")
                        .requires(WorldReset.permission("spawn"))
                        .then(Commands.literal("none")
                                .executes(ctx -> setSpawnType(ctx.getSource(), SpawnType.NONE, "")))
                        .then(Commands.literal("structure")
                                .then(Commands.argument("id", ResourceOrTagArgument.resourceOrTag(Registries.STRUCTURE))
                                        .executes(ctx -> setSpawnType(ctx.getSource(), SpawnType.STRUCTURE,
                                                ResourceOrTagArgument.getResourceOrTag(ctx, "id", Registries.STRUCTURE).asPrintable()))))
                        .then(Commands.literal("biome")
                                .then(Commands.argument("id", ResourceOrTagArgument.resourceOrTag(Registries.BIOME))
                                        .executes(ctx -> setSpawnType(ctx.getSource(), SpawnType.BIOME,
                                                ResourceOrTagArgument.getResourceOrTag(ctx, "id", Registries.BIOME).asPrintable()))))
                        .then(Commands.literal("offset")
                                .then(Commands.argument("blocks", IntegerArgument.integer(0))
                                        .executes(WorldResetCommand::setSpawnOffset)))
                        .then(Commands.literal("require_surface")
                                .then(Commands.argument("value", BooleanArgument.bool())
                                        .executes(WorldResetCommand::setRequireSurface))))
                .then(Commands.literal("backup")
                        .requires(WorldReset.permission("backup"))
                        .then(Commands.literal("list")
                                .executes(ctx -> listBackups(ctx.getSource())))
                        .then(Commands.literal("restore")
                                .then(Commands.argument("name", StringArgument.word())
                                        .suggests(SUGGEST_BACKUPS)
                                        .executes(WorldResetCommand::restoreBackup))))
                .then(Commands.literal("triggers")
                        .requires(WorldReset.permission("triggers"))
                        .then(Commands.literal("list")
                                .executes(ctx -> listTriggers(ctx, TriggerList.BOTH))
                                .then(Commands.literal("stop").executes(ctx -> listTriggers(ctx, TriggerList.STOP)))
                                .then(Commands.literal("reset").executes(ctx -> listTriggers(ctx, TriggerList.RESET))))
                        .then(Commands.literal("clear")
                                .executes(ctx -> clearTriggers(ctx, TriggerList.BOTH))
                                .then(Commands.literal("stop").executes(ctx -> clearTriggers(ctx, TriggerList.STOP)))
                                .then(Commands.literal("reset").executes(ctx -> clearTriggers(ctx, TriggerList.RESET))))
                        .then(Commands.literal("remove")
                                .then(Commands.literal("stop")
                                        .then(Commands.argument("trigger", StringArgument.greedyString())
                                                .suggests(suggestTriggers(TriggerList.STOP))
                                                .executes(ctx -> removeTrigger(ctx, TriggerList.STOP))))
                                .then(Commands.literal("reset")
                                        .then(Commands.argument("trigger", StringArgument.greedyString())
                                                .suggests(suggestTriggers(TriggerList.RESET))
                                                .executes(ctx -> removeTrigger(ctx, TriggerList.RESET)))))
                        .then(Commands.literal("add")
                                .then(buildAddBranch(TriggerList.STOP))
                                .then(buildAddBranch(TriggerList.RESET))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildAddBranch(TriggerList listType) {
        return Commands.literal(listType.label())
                .then(Commands.literal("portal")
                        .then(Commands.argument("block", ResourceArgument.resource(Registries.BLOCK))
                                .executes(ctx -> addPortalTrigger(ctx, listType, Optional.empty(), Optional.empty(), false))
                                .then(Commands.argument("require_all_players", BooleanArgument.bool())
                                        .executes(ctx -> addPortalTrigger(ctx, listType, Optional.empty(), Optional.empty(),
                                                BooleanArgument.getBool(ctx, "require_all_players"))))
                                .then(Commands.argument("from", IdentifierArgument.id())
                                        .suggests(SUGGEST_DIMENSIONS)
                                        .executes(ctx -> addPortalTrigger(ctx, listType,
                                                Optional.of(IdentifierArgument.getId(ctx, "from")), Optional.empty(), false))
                                        .then(Commands.argument("require_all_players", BooleanArgument.bool())
                                                .executes(ctx -> addPortalTrigger(ctx, listType,
                                                        Optional.of(IdentifierArgument.getId(ctx, "from")), Optional.empty(),
                                                        BooleanArgument.getBool(ctx, "require_all_players"))))
                                        .then(Commands.argument("to", IdentifierArgument.id())
                                                .suggests(SUGGEST_DIMENSIONS)
                                                .executes(ctx -> addPortalTrigger(ctx, listType,
                                                        Optional.of(IdentifierArgument.getId(ctx, "from")),
                                                        Optional.of(IdentifierArgument.getId(ctx, "to")), false))
                                                .then(Commands.argument("require_all_players", BooleanArgument.bool())
                                                        .executes(ctx -> addPortalTrigger(ctx, listType,
                                                                Optional.of(IdentifierArgument.getId(ctx, "from")),
                                                                Optional.of(IdentifierArgument.getId(ctx, "to")),
                                                                BooleanArgument.getBool(ctx, "require_all_players"))))))))
                .then(Commands.literal("death")
                        .then(Commands.argument("entity", ResourceArgument.resource(Registries.ENTITY_TYPE))
                                .executes(ctx -> addDeathTrigger(ctx, listType, 1, false))
                                .then(Commands.argument("count", IntegerArgument.integer(1))
                                        .executes(ctx -> addDeathTrigger(ctx, listType,
                                                IntegerArgument.getInteger(ctx, "count"), false))
                                        .then(Commands.argument("per_player", BooleanArgument.bool())
                                                .executes(ctx -> addDeathTrigger(ctx, listType,
                                                        IntegerArgument.getInteger(ctx, "count"),
                                                        BooleanArgument.getBool(ctx, "per_player")))))))
                .then(Commands.literal("item")
                        .then(Commands.argument("item", ResourceArgument.resource(Registries.ITEM))
                                .executes(ctx -> addItemTrigger(ctx, listType, 1, false))
                                .then(Commands.argument("count", IntegerArgument.integer(1))
                                        .executes(ctx -> addItemTrigger(ctx, listType,
                                                IntegerArgument.getInteger(ctx, "count"), false))
                                        .then(Commands.argument("require_all_players", BooleanArgument.bool())
                                                .executes(ctx -> addItemTrigger(ctx, listType,
                                                        IntegerArgument.getInteger(ctx, "count"),
                                                        BooleanArgument.getBool(ctx, "require_all_players")))))))
                .then(Commands.literal("advancement")
                        .then(Commands.argument("advancement", IdentifierArgument.id())
                                .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> SuggestionContext.suggestResource(
                                        server.getAdvancements().getAllAdvancements()
                                                .stream().map(AdvancementHolder::id), builder)))
                                .executes(ctx -> addAdvancementTrigger(ctx, listType, false))
                                .then(Commands.argument("require_all_players", BooleanArgument.bool())
                                        .executes(ctx -> addAdvancementTrigger(ctx, listType,
                                                BooleanArgument.getBool(ctx, "require_all_players"))))));
    }

    static int resetWorlds(CommandSourceStack source, String seed) {
        WorldManager worlds = WorldReset.worlds(source.getServer());
        if (!worlds.resetWorlds(seed)) {
            source.sendSuccess(() -> worlds.queuedResetMessage(source), false);
        }
        return 1;
    }

    private static int listBackups(CommandSourceStack source) {
        List<SavedBackups.Backup> backups = SavedBackups.list(source.getServer());
        if (backups.isEmpty()) {
            source.sendSuccess(() -> Component.translatable("worldreset.backup.none"), false);
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("worldreset.backup.list"), false);
        for (SavedBackups.Backup backup : backups) {
            source.sendSuccess(() -> describeBackup(backup), false);
        }
        return backups.size();
    }

    private static Component describeBackup(SavedBackups.Backup backup) {
        MutableComponent line = bullet().append(backupDate(backup.name()));
        if (!backup.restorable()) {
            return line.append(" - ").append(Component.translatable("worldreset.backup.incomplete")).withStyle(ChatFormatting.GRAY);
        }
        SavedBackups.RunInfo info = backup.info();
        if (info != null) {
            if (info.startedAtMillis() > 0) {
                line.append(" - " + CountdownManager.format((int) ((info.endedAtMillis() - info.startedAtMillis()) / 1000)));
            }
            line.append(" - ").append(Component.translatable("worldreset.backup.seed", String.valueOf(info.seed())));
        }
        return line.append(" ").append(button("worldreset.backup.restore_button", ChatFormatting.GREEN, "/worldreset backup restore " + backup.name(), "worldreset.backup.restore_hover"));
    }

    private static String backupDate(String name) {
        return name.replaceFirst("^(\\d{4}-\\d{2}-\\d{2})_(\\d{2})-(\\d{2})-(\\d{2})", "$1 $2:$3:$4");
    }

    private static int restoreBackup(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgument.getString(ctx, "name");
        SavedBackups.Backup backup = SavedBackups.list(source.getServer()).stream()
                .filter(candidate -> candidate.name().equals(name)).findFirst().orElse(null);
        if (backup == null) {
            source.sendFailure(Component.translatable("worldreset.backup.not_found", name));
            return 0;
        }
        if (!backup.restorable()) {
            source.sendFailure(Component.translatable("worldreset.backup.not_restorable"));
            return 0;
        }
        String date = backupDate(name);
        boolean started = WorldReset.worlds(source.getServer()).restoreBackup(backup, restored -> {
            if (restored) {
                source.sendSuccess(() -> Component.translatable("worldreset.backup.restored", date), true);
            } else {
                source.sendFailure(Component.translatable("worldreset.backup.failed"));
            }
        });
        if (!started) {
            source.sendFailure(Component.translatable("worldreset.backup.busy"));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("worldreset.backup.restoring", date).withStyle(ChatFormatting.YELLOW), true);
        return 1;
    }

    private static int startRun(CommandSourceStack source) {
        WorldManager worlds = WorldReset.worlds(source.getServer());
        if (!worlds.start()) {
            source.sendSuccess(() -> worlds.queuedResetMessage(source), false);
        }
        return 1;
    }

    private static int setLives(CommandContext<CommandSourceStack> ctx) {
        int lives = IntegerArgument.getInteger(ctx, "count");
        ConfigManager.config().run.lives = lives;
        ConfigManager.save();
        MutableComponent message = lives > 0 ? Component.translatable("worldreset.lives.set", lives) : Component.translatable("worldreset.lives.disabled");
        if (lives > 0 && hasPlayerDeathResetTrigger()) {
            message.append(CommonComponents.NEW_LINE)
                .append(Component.translatable("worldreset.lives.death_trigger")
                    .withStyle(ChatFormatting.YELLOW));
        }
        ctx.getSource().sendSuccess(() -> message, false);
        return 1;
    }

    private static boolean hasPlayerDeathResetTrigger() {
        Identifier player = Identifier.withDefaultNamespace("player");
        return ConfigManager.config().reset.resetTriggers.stream()
                .anyMatch(trigger -> trigger instanceof EntityDeathPredicate death && death.entity().equals(player));
    }

    private static int reloadConfig(CommandSourceStack source) {
        if (ConfigManager.load()) {
            WorldReset.worlds(source.getServer()).onConfigReload();
            source.sendSuccess(() -> withPendingNote(source.getServer(), Component.translatable("worldreset.config.reloaded").withStyle(ChatFormatting.GREEN)), false);
        } else {
            source.sendFailure(Component.translatable("worldreset.config.reload_failed"));
        }
        return 1;
    }

    private static int setTimer(CommandContext<CommandSourceStack> ctx) {
        String durationInput = StringArgument.getString(ctx, "duration");
        long seconds = TimeUtil.parseDuration(durationInput);
        MinecraftServer server = ctx.getSource().getServer();
        if (seconds == 0) {
            return stopTimer(ctx.getSource());
        }
        WorldReset.worlds(server).setCountdownTimer(seconds);
        ctx.getSource().sendSuccess(() -> Component.translatable("worldreset.timer.set", CountdownManager.format((int) seconds)), false);
        return 1;
    }

    private static int stopTimer(CommandSourceStack source) {
        WorldReset.worlds(source.getServer()).stopCountdown();
        source.sendSuccess(() -> Component.translatable("worldreset.timer.stopped"), false);
        return 1;
    }

    private static int setSeed(CommandContext<CommandSourceStack> ctx) {
        String seed = StringArgument.getString(ctx, "seed");
        ConfigManager.config().world.seed = seed;
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> withPendingNote(ctx.getSource().getServer(), Component.translatable("worldreset.seed.set", seed)), false);
        return 1;
    }

    private static int setSpawnType(CommandSourceStack source, SpawnType type, String target) {
        ConfigManager.config().world.spawnNear.type = type;
        ConfigManager.config().world.spawnNear.target = target;
        ConfigManager.save();
        MutableComponent base;
        if (type == SpawnType.NONE) {
            base = Component.translatable("worldreset.spawn.near_disabled");
        } else {
            base = Component.translatable("worldreset.spawn.near", target);
        }
        source.sendSuccess(() -> withPendingNote(source.getServer(), base), false);
        return 1;
    }

    private static int setSpawnOffset(CommandContext<CommandSourceStack> ctx) {
        int blocks = IntegerArgument.getInteger(ctx, "blocks");
        ConfigManager.config().world.spawnNear.offset = blocks;
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> withPendingNote(ctx.getSource().getServer(), Component.translatable(blocks == 1 ? "worldreset.spawn.offset_single" : "worldreset.spawn.offset", blocks)), false);
        return 1;
    }

    private static int setRequireSurface(CommandContext<CommandSourceStack> ctx) {
        boolean value = BooleanArgument.getBool(ctx, "value");
        ConfigManager.config().world.spawnNear.requireSurface = value;
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> withPendingNote(ctx.getSource().getServer(), Component.translatable("worldreset.spawn.require_surface", value)), false);
        return 1;
    }

    private static Component withPendingNote(MinecraftServer server, MutableComponent base) {
        if (WorldReset.worlds(server).hasPendingChanges()) {
            return base.append(CommonComponents.NEW_LINE)
                .append(Component.translatable("worldreset.config.next_reset").withStyle(ChatFormatting.YELLOW));
        }
        return base;
    }

    private static List<MinecraftPredicate> getTriggers(TriggerList listType) {
        return listType == TriggerList.STOP ? ConfigManager.config().run.stopTriggers : ConfigManager.config().reset.resetTriggers;
    }

    private static int listTriggers(CommandContext<CommandSourceStack> ctx, TriggerList listType) {
        if (listType == TriggerList.BOTH) {
            int count = listTriggers(ctx, TriggerList.STOP);
            count += listTriggers(ctx, TriggerList.RESET);
            return count;
        }
        var triggers = getTriggers(listType);
        if (triggers.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.translatable("worldreset.triggers.none." + listType.label()), false);
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("worldreset.triggers.list." + listType.label()), false);
        List<String> keys = triggerKeys(triggers);
        for (int i = 0; i < triggers.size(); i++) {
            Component line = bullet().append(describe(ctx.getSource().getServer(), triggers.get(i))).append(" ")
                    .append(button("worldreset.triggers.remove_button", ChatFormatting.RED, "/worldreset triggers remove " + listType.label() + " " + keys.get(i), "worldreset.triggers.remove_hover"));
            ctx.getSource().sendSuccess(() -> line, false);
        }
        return triggers.size();
    }

    private static int clearTriggers(CommandContext<CommandSourceStack> ctx, TriggerList listType) {
        if (listType == TriggerList.BOTH) {
            getTriggers(TriggerList.STOP).clear();
            getTriggers(TriggerList.RESET).clear();
            ConfigManager.save();
            ctx.getSource().sendSuccess(() -> Component.translatable("worldreset.triggers.cleared"), false);
            return 1;
        }
        getTriggers(listType).clear();
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> Component.translatable("worldreset.triggers.cleared." + listType.label()), false);
        return 1;
    }

    private static int removeTrigger(CommandContext<CommandSourceStack> ctx, TriggerList listType) throws CommandSyntaxException {
        String key = StringArgument.getString(ctx, "trigger");
        var triggers = getTriggers(listType);
        int index = triggerKeys(triggers).indexOf(key);
        if (index < 0) throw UNKNOWN_TRIGGER.create(key);
        MinecraftPredicate removed = triggers.remove(index);
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> Component.translatable("worldreset.triggers.removed." + listType.label(), describe(ctx.getSource().getServer(), removed)), false);
        return 1;
    }

    private static int addPortalTrigger(CommandContext<CommandSourceStack> ctx, TriggerList listType, Optional<Identifier> from, Optional<Identifier> to, boolean requireAll) throws CommandSyntaxException {
        var holder = ResourceArgument.getResource(ctx, "block", Registries.BLOCK);
        Identifier id = holder.key().identifier();
        PortalEnterPredicate entry = new PortalEnterPredicate(Optional.of(id), requireAll, from, to, Optional.empty());
        return addTrigger(ctx.getSource(), listType, entry);
    }

    private static int addItemTrigger(CommandContext<CommandSourceStack> ctx, TriggerList listType, int count, boolean requireAll) throws CommandSyntaxException {
        var holder = ResourceArgument.getResource(ctx, "item", Registries.ITEM);
        Identifier id = holder.key().identifier();
        ItemCollectedPredicate entry = new ItemCollectedPredicate(id, count, requireAll, Optional.empty());
        return addTrigger(ctx.getSource(), listType, entry);
    }

    private static int addDeathTrigger(CommandContext<CommandSourceStack> ctx, TriggerList listType, int count, boolean perPlayer) throws CommandSyntaxException {
        var holder = ResourceArgument.getResource(ctx, "entity", Registries.ENTITY_TYPE);
        Identifier id = holder.key().identifier();
        EntityDeathPredicate entry = new EntityDeathPredicate(id, count, perPlayer, Optional.empty());
        return addTrigger(ctx.getSource(), listType, entry);
    }

    private static int addAdvancementTrigger(CommandContext<CommandSourceStack> ctx, TriggerList listType, boolean requireAll) {
        Identifier id = IdentifierArgument.getId(ctx, "advancement");
        AdvancementPredicate entry = new AdvancementPredicate(id, requireAll, Optional.empty());
        return addTrigger(ctx.getSource(), listType, entry);
    }

    private static int addTrigger(CommandSourceStack source, TriggerList listType, MinecraftPredicate trigger) {
        getTriggers(listType).add(trigger);
        ConfigManager.save();
        source.sendSuccess(() -> Component.translatable("worldreset.triggers.added." + listType.label(), describe(source.getServer(), trigger)), false);
        return 1;
    }

    private static SuggestionProvider<CommandSourceStack> suggestTriggers(TriggerList listType) {
        return SuggestionProviders.serverOnly((server, ctx, builder) -> {
            var triggers = getTriggers(listType);
            List<String> keys = triggerKeys(triggers);
            for (int i = 0; i < keys.size(); i++) {
                if (keys.get(i).contains(builder.getRemainingLowerCase())) {
                    builder.suggest(keys.get(i), describe(server, triggers.get(i)));
                }
            }
            return builder.buildFuture();
        });
    }

    private static List<String> triggerKeys(List<MinecraftPredicate> triggers) {
        List<String> keys = new ArrayList<>();
        for (MinecraftPredicate trigger : triggers) {
            String base = trigger instanceof Trigger known ? known.key() : trigger.identifier().toString();
            String key = base;
            for (int copy = 2; keys.contains(key); copy++) key = base + " #" + copy;
            keys.add(key);
        }
        return keys;
    }

    private static Component describe(MinecraftServer server, MinecraftPredicate predicate) {
        return predicate instanceof Trigger trigger ? trigger.describe(server) : Component.literal(predicate.identifier().toString());
    }

    private static MutableComponent button(String labelKey, ChatFormatting color, String command, String hoverKey) {
        return ComponentUtils.wrapInSquareBrackets(Component.translatable(labelKey)).withStyle(style -> style
                .withColor(color)
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Component.translatable(hoverKey))));
    }

    private static MutableComponent bullet() {
        return Component.empty().append(Component.literal("\u2022 ").withStyle(ChatFormatting.GRAY));
    }
}
