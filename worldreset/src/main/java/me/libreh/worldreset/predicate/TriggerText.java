package me.libreh.worldreset.predicate;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;

final class TriggerText {
    private TriggerText() {}

    static String playersKey(boolean allPlayers) {
        return allPlayers ? " (all players)" : "";
    }

    static MutableComponent players(boolean allPlayers) {
        return Component.literal(" ")
            .append(Component.translatable(allPlayers ? "worldreset.trigger.all_players" : "worldreset.trigger.any_player").withStyle(ChatFormatting.GRAY));
    }

    static Component dimension(Identifier id) {
        return switch (id.toString()) {
            case "minecraft:overworld" -> Component.translatable("worldreset.dimension.overworld");
            case "minecraft:the_nether" -> Component.translatable("worldreset.dimension.the_nether");
            case "minecraft:the_end" -> Component.translatable("worldreset.dimension.the_end");
            default -> Component.literal(id.toString());
        };
    }
}
