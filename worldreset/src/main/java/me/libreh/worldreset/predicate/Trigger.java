package me.libreh.worldreset.predicate;


import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
public interface Trigger {
    TriggerState newState();

    String key();

    Component describe(MinecraftServer server);
}
