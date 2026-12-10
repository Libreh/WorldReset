package me.libreh.worldreset.predicate;

import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

public interface TriggerState {
    default boolean notePortal(ServerPlayer player, Identifier block, ResourceKey<Level> from, @Nullable ResourceKey<Level> to) {
        return false;
    }

    default boolean noteDeath(Identifier entityId, Entity entity) {
        return false;
    }

    default boolean noteAdvancement(ServerPlayer player, Identifier advancementId) {
        return false;
    }

    default boolean noteInventory(ServerPlayer player, Inventory inventory) {
        return false;
    }

    boolean isSatisfied(int playerCount);
}
