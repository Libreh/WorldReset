package me.libreh.worldreset.util;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ClientLoadTracker {
    private static final long TIMEOUT_MS = 5_000;

    private static final Map<UUID, Long> loading = new ConcurrentHashMap<>();

    private ClientLoadTracker() {}

    public static void markLoading(ServerPlayer player) {
        loading.put(player.getUUID(), Util.getMillis());
    }

    public static void markLoaded(ServerPlayer player) {
        loading.remove(player.getUUID());
    }

    public static boolean isLoading(ServerPlayer player) {
        Long startedAt = loading.get(player.getUUID());
        return startedAt != null && Util.getMillis() - startedAt <= TIMEOUT_MS;
    }

    public static boolean anyLoading() {
        if (loading.isEmpty()) return false;
        long now = Util.getMillis();
        loading.values().removeIf(startedAt -> now - startedAt > TIMEOUT_MS);
        return !loading.isEmpty();
    }
}
