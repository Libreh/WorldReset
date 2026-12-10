package me.libreh.worldreset.api;

import net.fabricmc.api.ModInitializer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.TicketType;

public final class WorldResetApiInit implements ModInitializer {
    @Override
    public void onInitialize() {
        WorldPreloader.ASYNC_CHUNK_TICKET = Registry.register(
            BuiltInRegistries.TICKET_TYPE,
            "worldreset:async_chunk",
            new TicketType(0L, TicketType.FLAG_LOADING)
        );
        WorldPreloader.POOL_HOLD_TICKET = Registry.register(
            BuiltInRegistries.TICKET_TYPE,
            "worldreset:pool_hold",
            new TicketType(0L, TicketType.FLAG_LOADING)
        );
        WorldPreloader.SPAWN_HOLD_TICKET = Registry.register(
            BuiltInRegistries.TICKET_TYPE,
            "worldreset:spawn_hold",
            new TicketType(WorldPreloader.SPAWN_HOLD_TICKS, TicketType.FLAG_LOADING)
        );
    }
}
