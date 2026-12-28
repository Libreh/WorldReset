package me.libreh.worldreset.api;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.server.MinecraftServer;

public final class WorldResetEvents {
    public static final Event<WorldResetCallback> AFTER_WORLD_RESET = EventFactory.createArrayBacked(
        WorldResetCallback.class,
        listeners -> server -> {
            for (WorldResetCallback listener : listeners) {
                listener.onWorldReset(server);
            }
        }
    );

    private WorldResetEvents() {}

    @FunctionalInterface
    public interface WorldResetCallback {
        void onWorldReset(MinecraftServer server);
    }
}
