package me.libreh.worldreset.api;

import net.casual.arcade.dimensions.level.CustomLevel;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class RetiringWorlds {
    private static final Logger LOGGER = LoggerFactory.getLogger(RetiringWorlds.class);
    private static final long MAX_WRITE_NANOS = TimeUnit.MINUTES.toNanos(10);

    private final MinecraftServer server;
    private final Consumer<ServerPlayer> evacuate;
    private final ArrayDeque<Entry> queue = new ArrayDeque<>();
    private int lastBatch;
    private int openBatch;

    private static final class Entry {
        private final CustomLevel level;
        private final int batch;
        private final boolean backup;
        private long writingSince;
        private @Nullable CompletableFuture<Void> writes;
        private boolean warned;

        private Entry(CustomLevel level, int batch, boolean backup) {
            this.level = level;
            this.batch = batch;
            this.backup = backup;
        }

        private boolean wantsBackup() {
            return backup && WorldBackup.enabled();
        }
    }

    public RetiringWorlds(MinecraftServer server, Consumer<ServerPlayer> evacuate) {
        this.server = server;
        this.evacuate = evacuate;
    }

    public void add(boolean backup, CustomLevel... levels) {
        int batch = ++lastBatch;
        for (CustomLevel level : levels) {
            if (level == null || queue.stream().anyMatch(entry -> entry.level == level)) continue;
            queue.add(new Entry(level, batch, backup));
        }
    }

    public boolean isEmpty() {
        return queue.isEmpty();
    }

    public void tick() {
        if (queue.isEmpty()) return;
        evacuatePlayers();
        for (Entry entry : queue) {
            if (entry.wantsBackup() && playersIn(entry.level).isEmpty()) entry.level.getChunkSource().deactivateTicketsOnClosing();
        }

        Entry next = queue.peek();
        if (holdOpen(next)) {
            queue.addLast(queue.poll());
            return;
        }
        if (next.wantsBackup() && stillWriting(next)) return;
        queue.poll();
        close(next);
        ServerTasks.drainQueue(server);
    }

    public void closeAll() {
        evacuatePlayers();
        for (Entry entry : List.copyOf(queue)) {
            if (holdOpen(entry)) continue;
            queue.remove(entry);
            close(entry);
        }
    }

    private List<ServerPlayer> playersIn(CustomLevel level) {
        return server.getPlayerList().getPlayers().stream().filter(player -> player.level() == level).toList();
    }

    private void evacuatePlayers() {
        for (Entry entry : queue) {
            for (ServerPlayer player : playersIn(entry.level)) {
                evacuate.accept(player);
            }
        }
    }

    private boolean holdOpen(Entry entry) {
        if (playersIn(entry.level).isEmpty()) return false;
        if (!entry.warned) {
            entry.warned = true;
            LOGGER.warn("Keeping retired world {} open, {} player(s) couldn't be moved out",
                entry.level.dimension().identifier(), playersIn(entry.level).size());
        }
        return true;
    }

    private boolean stillWriting(Entry entry) {
        if (entry.writingSince == 0) entry.writingSince = System.nanoTime();
        if (System.nanoTime() - entry.writingSince > MAX_WRITE_NANOS) {
            LOGGER.warn("Retired world {} is still writing, saving the rest while closing it", entry.level.dimension().identifier());
            return false;
        }
        var chunkMap = entry.level.getChunkSource().chunkMap;
        if (entry.writes == null) {
            if (chunkMap.hasWork()) return true;
            entry.writes = chunkMap.synchronize(false);
        }
        return !entry.writes.isDone();
    }

    private void close(Entry entry) {
        long start = System.nanoTime();
        if (entry.batch != openBatch) {
            openBatch = entry.batch;
            WorldBackup.beginBatch();
        }
        WorldDeletion.closeAndDelete(server, entry.level, entry.wantsBackup());
        LOGGER.info("Closed retired world {} in {} ms ({} left)", entry.level.dimension().identifier(),
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), queue.size());
    }
}
