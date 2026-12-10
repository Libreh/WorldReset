package me.libreh.worldreset.world;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class SpeedrunTimer {
    private static final double MOVE_THRESHOLD = 0.05;
    private static final float LOOK_THRESHOLD = 1.0f;

    public enum State { WAITING, RUNNING, STOPPED }

    private record Pose(double x, double z, float yaw, float pitch) {
        static Pose of(ServerPlayer player) {
            return new Pose(player.getX(), player.getZ(), player.getYRot(), player.getXRot());
        }
    }

    private final Map<UUID, Pose> poses = new HashMap<>();
    private State state = State.WAITING;
    private long startMillis;
    private long elapsedMillis;

    public void reset() {
        poses.clear();
        state = State.WAITING;
        elapsedMillis = 0;
    }

    public void holdStart() {
        if (state == State.WAITING) poses.clear();
    }

    public void tick(List<ServerPlayer> runners) {
        if (state != State.WAITING) return;
        for (ServerPlayer player : runners) {
            Pose before = poses.putIfAbsent(player.getUUID(), Pose.of(player));
            if (before != null && hasInput(before, player)) {
                start();
                return;
            }
        }
    }

    private static boolean hasInput(Pose before, ServerPlayer player) {
        boolean moved = Math.abs(player.getX() - before.x()) > MOVE_THRESHOLD
            || Math.abs(player.getZ() - before.z()) > MOVE_THRESHOLD;
        boolean looked = Math.abs(Mth.wrapDegrees(player.getYRot() - before.yaw())) > LOOK_THRESHOLD
            || Math.abs(player.getXRot() - before.pitch()) > LOOK_THRESHOLD;
        return moved || looked;
    }

    private void start() {
        poses.clear();
        startMillis = System.currentTimeMillis();
        state = State.RUNNING;
    }

    public void stop() {
        if (state == State.RUNNING) {
            elapsedMillis = System.currentTimeMillis() - startMillis;
        }
        poses.clear();
        state = State.STOPPED;
    }

    public State state() {
        return state;
    }

    public long elapsedMillis() {
        return state == State.RUNNING ? System.currentTimeMillis() - startMillis : elapsedMillis;
    }

    public String formatted() {
        return format(elapsedMillis());
    }

    public static String format(long millis) {
        long totalSeconds = millis / 1000;
        return String.format("%02d:%02d:%02d", totalSeconds / 3600, (totalSeconds / 60) % 60, totalSeconds % 60);
    }
}
