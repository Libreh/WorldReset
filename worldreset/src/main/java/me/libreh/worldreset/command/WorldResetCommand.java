package me.libreh.worldreset.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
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
import me.libreh.worldreset.world.WorldManager;
import net.minecraft.ChatFormatting;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.commands.arguments.ResourceArgument;
import net.minecraft.commands.arguments.ResourceOrTagArgument;
import net.minecraft.commands.arguments.ResourceOrTagKeyArgument;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

public final class WorldResetCommand {
    private static final DynamicCommandExceptionType INVALID_STRUCTURE = new DynamicCommandExceptionType(
            o -> Component.literal("Invalid structure: " + o));
    private static final SimpleCommandExceptionType INDEX_OUT_OF_RANGE = new SimpleCommandExceptionType(
            Component.literal("Trigger index out of range"));

    private enum TriggerList {
        STOP,
        RESET,
        BOTH;

        String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext buildContext) {
        dispatcher.register(build("worldreset", buildContext));
        dispatcher.register(build("wr", buildContext));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> build(String name, CommandBuildContext buildContext) {
        return Commands.literal(name)
                .then(Commands.literal("reset")
                        .requires(src -> WorldReset.hasPermission(src, "reset"))
                        .executes(ctx -> resetWorlds(ctx.getSource(), ""))
                        .then(Commands.argument("seed", StringArgumentType.word())
                                .suggests((ctx, builder) -> builder.suggest("random").buildFuture())
                                .executes(ctx -> resetWorlds(ctx.getSource(), StringArgumentType.getString(ctx, "seed")))))
                .then(Commands.literal("start")
                        .requires(src -> WorldReset.hasPermission(src, "start"))
                        .executes(ctx -> startRun(ctx.getSource())))
                .then(Commands.literal("lives")
                        .requires(src -> WorldReset.hasPermission(src, "lives"))
                        .then(Commands.argument("count", IntegerArgumentType.integer(0))
                                .executes(WorldResetCommand::setLives)))
                .then(Commands.literal("reload")
                        .requires(src -> WorldReset.hasPermission(src, "reload"))
                        .executes(ctx -> reloadConfig(ctx.getSource())))
                .then(Commands.literal("timer")
                        .requires(src -> WorldReset.hasPermission(src, "timer"))
                        .then(Commands.argument("duration", StringArgumentType.string())
                                .executes(WorldResetCommand::setTimer)))
                .then(Commands.literal("stop")
                        .requires(src -> WorldReset.hasPermission(src, "stop"))
                        .executes(ctx -> stopTimer(ctx.getSource())))
                .then(Commands.literal("seed")
                        .requires(src -> WorldReset.hasPermission(src, "seed"))
                        .then(Commands.argument("seed", StringArgumentType.word())
                                .suggests((ctx, builder) -> builder.suggest("random").buildFuture())
                                .executes(WorldResetCommand::setSeed)))
                .then(Commands.literal("spawn")
                        .requires(src -> WorldReset.hasPermission(src, "spawn"))
                        .then(Commands.literal("none")
                                .executes(ctx -> setSpawnType(ctx.getSource(), SpawnType.NONE, "")))
                        .then(Commands.literal("structure")
                                .then(Commands.argument("id", ResourceOrTagKeyArgument.resourceOrTagKey(Registries.STRUCTURE))
                                        .executes(ctx -> setSpawnType(ctx.getSource(), SpawnType.STRUCTURE,
                                                ResourceOrTagKeyArgument.getResourceOrTagKey(ctx, "id", Registries.STRUCTURE, INVALID_STRUCTURE).asPrintable()))))
                        .then(Commands.literal("biome")
                                .then(Commands.argument("id", ResourceOrTagArgument.resourceOrTag(buildContext, Registries.BIOME))
                                        .executes(ctx -> setSpawnType(ctx.getSource(), SpawnType.BIOME,
                                                ResourceOrTagArgument.getResourceOrTag(ctx, "id", Registries.BIOME).asPrintable()))))
                        .then(Commands.literal("offset")
                                .then(Commands.argument("blocks", IntegerArgumentType.integer(0))
                                        .executes(WorldResetCommand::setSpawnOffset)))
                        .then(Commands.literal("require_surface")
                                .then(Commands.argument("value", BoolArgumentType.bool())
                                        .executes(WorldResetCommand::setRequireSurface))))
                .then(Commands.literal("triggers")
                        .requires(src -> WorldReset.hasPermission(src, "triggers"))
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
                                        .then(Commands.argument("index", IntegerArgumentType.integer(0))
                                                .suggests((c, b) -> suggestIndices(c, b, TriggerList.STOP))
                                                .executes(ctx -> removeTrigger(ctx, TriggerList.STOP))))
                                .then(Commands.literal("reset")
                                        .then(Commands.argument("index", IntegerArgumentType.integer(0))
                                                .suggests((c, b) -> suggestIndices(c, b, TriggerList.RESET))
                                                .executes(ctx -> removeTrigger(ctx, TriggerList.RESET)))))
                        .then(Commands.literal("add")
                                .then(buildAddBranch(TriggerList.STOP, buildContext))
                                .then(buildAddBranch(TriggerList.RESET, buildContext))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildAddBranch(TriggerList listType, CommandBuildContext buildContext) {
        return Commands.literal(listType.label())
                .then(Commands.literal("portal")
                        .then(Commands.argument("block", ResourceArgument.resource(buildContext, Registries.BLOCK))
                                .executes(ctx -> addPortalTrigger(ctx, listType, Optional.empty(), Optional.empty(), false))
                                .then(Commands.argument("require_all_players", BoolArgumentType.bool())
                                        .executes(ctx -> addPortalTrigger(ctx, listType, Optional.empty(), Optional.empty(),
                                                BoolArgumentType.getBool(ctx, "require_all_players"))))
                                .then(Commands.argument("from", IdentifierArgument.id())
                                        .suggests(WorldResetCommand::suggestDimensions)
                                        .executes(ctx -> addPortalTrigger(ctx, listType,
                                                Optional.of(IdentifierArgument.getId(ctx, "from")), Optional.empty(), false))
                                        .then(Commands.argument("require_all_players", BoolArgumentType.bool())
                                                .executes(ctx -> addPortalTrigger(ctx, listType,
                                                        Optional.of(IdentifierArgument.getId(ctx, "from")), Optional.empty(),
                                                        BoolArgumentType.getBool(ctx, "require_all_players"))))
                                        .then(Commands.argument("to", IdentifierArgument.id())
                                                .suggests(WorldResetCommand::suggestDimensions)
                                                .executes(ctx -> addPortalTrigger(ctx, listType,
                                                        Optional.of(IdentifierArgument.getId(ctx, "from")),
                                                        Optional.of(IdentifierArgument.getId(ctx, "to")), false))
                                                .then(Commands.argument("require_all_players", BoolArgumentType.bool())
                                                        .executes(ctx -> addPortalTrigger(ctx, listType,
                                                                Optional.of(IdentifierArgument.getId(ctx, "from")),
                                                                Optional.of(IdentifierArgument.getId(ctx, "to")),
                                                                BoolArgumentType.getBool(ctx, "require_all_players"))))))))
                .then(Commands.literal("death")
                        .then(Commands.argument("entity", ResourceArgument.resource(buildContext, Registries.ENTITY_TYPE))
                                .executes(ctx -> addDeathTrigger(ctx, listType, 1, false))
                                .then(Commands.argument("count", IntegerArgumentType.integer(1))
                                        .executes(ctx -> addDeathTrigger(ctx, listType,
                                                IntegerArgumentType.getInteger(ctx, "count"), false))
                                        .then(Commands.argument("per_player", BoolArgumentType.bool())
                                                .executes(ctx -> addDeathTrigger(ctx, listType,
                                                        IntegerArgumentType.getInteger(ctx, "count"),
                                                        BoolArgumentType.getBool(ctx, "per_player")))))))
                .then(Commands.literal("item")
                        .then(Commands.argument("item", ResourceArgument.resource(buildContext, Registries.ITEM))
                                .executes(ctx -> addItemTrigger(ctx, listType, 1, false))
                                .then(Commands.argument("count", IntegerArgumentType.integer(1))
                                        .executes(ctx -> addItemTrigger(ctx, listType,
                                                IntegerArgumentType.getInteger(ctx, "count"), false))
                                        .then(Commands.argument("require_all_players", BoolArgumentType.bool())
                                                .executes(ctx -> addItemTrigger(ctx, listType,
                                                        IntegerArgumentType.getInteger(ctx, "count"),
                                                        BoolArgumentType.getBool(ctx, "require_all_players")))))))
                .then(Commands.literal("advancement")
                        .then(Commands.argument("advancement", IdentifierArgument.id())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggestResource(
                                        ctx.getSource().getServer().getAdvancements().getAllAdvancements()
                                                .stream().map(AdvancementHolder::id), builder))
                                .executes(ctx -> addAdvancementTrigger(ctx, listType, false))
                                .then(Commands.argument("require_all_players", BoolArgumentType.bool())
                                        .executes(ctx -> addAdvancementTrigger(ctx, listType,
                                                BoolArgumentType.getBool(ctx, "require_all_players"))))));
    }

    static int resetWorlds(CommandSourceStack source, String seed) {
        if (!WorldReset.worlds(source.getServer()).resetWorlds(seed)) {
            source.sendSuccess(WorldManager::queuedResetMessage, false);
        }
        return 1;
    }

    private static int startRun(CommandSourceStack source) {
        if (!WorldReset.worlds(source.getServer()).start()) {
            source.sendSuccess(WorldManager::queuedResetMessage, false);
        }
        return 1;
    }

    private static int setLives(CommandContext<CommandSourceStack> ctx) {
        int lives = IntegerArgumentType.getInteger(ctx, "count");
        ConfigManager.config().lives = lives;
        ConfigManager.save();
        MutableComponent message = Component.literal(lives > 0 ? "Lives set to " + lives : "Lives disabled");
        if (lives > 0 && hasPlayerDeathResetTrigger()) {
            message.append(CommonComponents.NEW_LINE)
                .append(Component.literal("A player death reset trigger is also configured and will end the run on the first death")
                    .withStyle(ChatFormatting.YELLOW));
        }
        ctx.getSource().sendSuccess(() -> message, false);
        return 1;
    }

    private static boolean hasPlayerDeathResetTrigger() {
        Identifier player = Identifier.withDefaultNamespace("player");
        return ConfigManager.config().resetTriggers.stream()
                .anyMatch(trigger -> trigger instanceof EntityDeathPredicate death && death.entity().equals(player));
    }

    private static int reloadConfig(CommandSourceStack source) {
        if (ConfigManager.load()) {
            WorldReset.worlds(source.getServer()).onConfigReload();
            source.sendSuccess(() -> withPendingNote(source.getServer(), Component.literal("Reloaded config!")), false);
        } else {
            source.sendFailure(Component.literal("Error occurred while reloading config!").withStyle(ChatFormatting.RED));
        }
        return 1;
    }

    private static int setTimer(CommandContext<CommandSourceStack> ctx) {
        String durationInput = StringArgumentType.getString(ctx, "duration");
        long seconds = TimeUtil.parseDuration(durationInput);
        MinecraftServer server = ctx.getSource().getServer();
        if (seconds == 0) {
            WorldReset.worlds(server).stopCountdown();
        } else {
            WorldReset.worlds(server).setCountdownTimer(seconds);
        }
        return 1;
    }

    private static int stopTimer(CommandSourceStack source) {
        WorldReset.worlds(source.getServer()).stopCountdown();
        return 1;
    }

    private static int setSeed(CommandContext<CommandSourceStack> ctx) {
        String seed = StringArgumentType.getString(ctx, "seed");
        ConfigManager.config().seed = seed;
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> withPendingNote(ctx.getSource().getServer(), Component.literal("Seed set to " + seed + ".")), false);
        return 1;
    }

    private static int setSpawnType(CommandSourceStack source, SpawnType type, String target) {
        ConfigManager.config().spawnNear.type = type;
        ConfigManager.config().spawnNear.target = target;
        ConfigManager.save();
        MutableComponent base;
        if (type == SpawnType.NONE) {
            base = Component.literal("Spawn near disabled");
        } else {
            base = Component.literal("Spawn near set to " + type + ": " + target);
        }
        source.sendSuccess(() -> withPendingNote(source.getServer(), base), false);
        return 1;
    }

    private static int setSpawnOffset(CommandContext<CommandSourceStack> ctx) {
        int blocks = IntegerArgumentType.getInteger(ctx, "blocks");
        ConfigManager.config().spawnNear.offset = blocks;
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> withPendingNote(ctx.getSource().getServer(), Component.literal("Spawn offset set to " + blocks + " blocks")), false);
        return 1;
    }

    private static int setRequireSurface(CommandContext<CommandSourceStack> ctx) {
        boolean value = BoolArgumentType.getBool(ctx, "value");
        ConfigManager.config().spawnNear.requireSurface = value;
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> withPendingNote(ctx.getSource().getServer(), Component.literal("Require surface set to " + value)), false);
        return 1;
    }

    private static Component withPendingNote(MinecraftServer server, MutableComponent base) {
        if (WorldReset.worlds(server).hasPendingChanges()) {
            return base.append(CommonComponents.NEW_LINE)
                .append(Component.literal("Applies on next reset").withStyle(ChatFormatting.YELLOW));
        }
        return base;
    }

    private static List<MinecraftPredicate> getTriggers(TriggerList listType) {
        return listType == TriggerList.STOP ? ConfigManager.config().stopTriggers : ConfigManager.config().resetTriggers;
    }

    private static int listTriggers(CommandContext<CommandSourceStack> ctx, TriggerList listType) {
        if (listType == TriggerList.BOTH) {
            int count = listTriggers(ctx, TriggerList.STOP);
            count += listTriggers(ctx, TriggerList.RESET);
            return count;
        }
        var triggers = getTriggers(listType);
        if (triggers.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("No " + listType.label() + " triggers configured."), false);
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal(listType.label() + " triggers:"), false);
        for (int i = 0; i < triggers.size(); i++) {
            final int index = i;
            ctx.getSource().sendSuccess(() -> Component.literal("  [" + index + "] " + describe(triggers.get(index))), false);
        }
        return triggers.size();
    }

    private static int clearTriggers(CommandContext<CommandSourceStack> ctx, TriggerList listType) {
        if (listType == TriggerList.BOTH) {
            clearTriggers(ctx, TriggerList.STOP);
            clearTriggers(ctx, TriggerList.RESET);
            ctx.getSource().sendSuccess(() -> Component.literal("Cleared all triggers"), false);
            return 1;
        }
        getTriggers(listType).clear();
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> Component.literal("Cleared all " + listType.label() + " triggers."), false);
        return 1;
    }

    private static int removeTrigger(CommandContext<CommandSourceStack> ctx, TriggerList listType) throws CommandSyntaxException {
        int index = IntegerArgumentType.getInteger(ctx, "index");
        var triggers = getTriggers(listType);
        if (index >= triggers.size()) throw INDEX_OUT_OF_RANGE.create();
        MinecraftPredicate removed = triggers.remove(index);
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> Component.literal("Removed " + listType.label() + " trigger: " + describe(removed)), false);
        return 1;
    }

    private static CompletableFuture<Suggestions> suggestDimensions(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
        return SharedSuggestionProvider.suggestResource(
                ctx.getSource().getServer().levelKeys().stream().map(ResourceKey::identifier), builder);
    }

    private static int addPortalTrigger(CommandContext<CommandSourceStack> ctx, TriggerList listType, Optional<Identifier> from, Optional<Identifier> to, boolean requireAll) throws CommandSyntaxException {
        var holder = ResourceArgument.getResource(ctx, "block", Registries.BLOCK);
        Identifier id = holder.key().identifier();
        PortalEnterPredicate entry = new PortalEnterPredicate(Optional.of(id), requireAll, from, to, Optional.empty());
        getTriggers(listType).add(entry);
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> Component.literal("Added " + listType.label() + " trigger: " + describe(entry)), false);
        return 1;
    }

    private static int addItemTrigger(CommandContext<CommandSourceStack> ctx, TriggerList listType, int count, boolean requireAll) throws CommandSyntaxException {
        var holder = ResourceArgument.getResource(ctx, "item", Registries.ITEM);
        Identifier id = holder.key().identifier();
        ItemCollectedPredicate entry = new ItemCollectedPredicate(id, count, requireAll, Optional.empty());
        getTriggers(listType).add(entry);
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> Component.literal("Added " + listType.label() + " trigger: " + describe(entry)), false);
        return 1;
    }

    private static int addDeathTrigger(CommandContext<CommandSourceStack> ctx, TriggerList listType, int count, boolean perPlayer) throws CommandSyntaxException {
        var holder = ResourceArgument.getResource(ctx, "entity", Registries.ENTITY_TYPE);
        Identifier id = holder.key().identifier();
        EntityDeathPredicate entry = new EntityDeathPredicate(id, count, perPlayer, Optional.empty());
        getTriggers(listType).add(entry);
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> Component.literal("Added " + listType.label() + " trigger: " + describe(entry)), false);
        return 1;
    }

    private static int addAdvancementTrigger(CommandContext<CommandSourceStack> ctx, TriggerList listType, boolean requireAll) {
        Identifier id = IdentifierArgument.getId(ctx, "advancement");
        AdvancementPredicate entry = new AdvancementPredicate(id, requireAll, Optional.empty());
        getTriggers(listType).add(entry);
        ConfigManager.save();
        ctx.getSource().sendSuccess(() -> Component.literal("Added " + listType.label() + " trigger: " + describe(entry)), false);
        return 1;
    }

    private static CompletableFuture<Suggestions> suggestIndices(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder, TriggerList listType) {
        var triggers = getTriggers(listType);
        for (int i = 0; i < triggers.size(); i++) {
            builder.suggest(i, Component.literal(describe(triggers.get(i))));
        }
        return builder.buildFuture();
    }

    private static String describe(MinecraftPredicate c) {
        return c instanceof Trigger trigger ? trigger.describe() : c.identifier().toString();
    }
}
