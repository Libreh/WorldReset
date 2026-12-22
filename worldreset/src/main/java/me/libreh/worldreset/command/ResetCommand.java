package me.libreh.worldreset.command;

import com.mojang.brigadier.CommandDispatcher;
import me.libreh.worldreset.WorldReset;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionProviders;

public class ResetCommand {
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("reset")
                .requires(WorldReset.permission("reset"))
                .executes(context -> WorldResetCommand.resetWorlds(context.getSource(), ""))
                .then(Commands.argument("seed", StringArgument.word())
                        .suggests(SuggestionProviders.serverOnly((server, context, builder) -> builder.suggest("random").buildFuture()))
                        .executes(context -> {
                            String seed = StringArgument.getString(context, "seed");
                            return WorldResetCommand.resetWorlds(context.getSource(), seed);
                        }))
        );
    }
}
