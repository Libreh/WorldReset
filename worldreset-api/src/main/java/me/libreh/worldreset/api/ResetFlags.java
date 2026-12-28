package me.libreh.worldreset.api;

import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class ResetFlags {
    public static final ThreadLocal<Boolean> skipCloseSave = ThreadLocal.withInitial(() -> false);

    public static volatile boolean skipChunkIoFlush = false;

    public static final Set<Path> unsyncedWorlds = ConcurrentHashMap.newKeySet();

    private ResetFlags() {}

    public static boolean skipsSync(Path file) {
        for (Path world : unsyncedWorlds) {
            if (file.startsWith(world)) return true;
        }
        return false;
    }

    public static void setSkipCloseSave(boolean value) {
        skipCloseSave.set(value);
        skipChunkIoFlush = value;
    }
}
