package me.libreh.worldreset.world;

import me.libreh.worldreset.WorldReset;
import me.libreh.worldreset.api.ServerTaskExecutor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

public class PlayerManager {
    private final MinecraftServer server;
    private final ServerTaskExecutor taskExecutor;

    public PlayerManager(MinecraftServer server, ServerTaskExecutor taskExecutor) {
        this.server = server;
        this.taskExecutor = taskExecutor;
    }

    public static boolean needsRespawn(ServerPlayer player) {
        return player.isRemoved() || player.isDeadOrDying();
    }

    public void preparePlayerForReset(ServerPlayer player) {
        preparePlayerForReset(player, needsRespawn(player));
    }

    public void preparePlayerForReset(ServerPlayer player, boolean respawn) {
        if (respawn) {
            respawnPlayer(player);
        }
        teleportToLobby(player);
    }

    public void teleportToLobby(ServerPlayer player) {
        ServerLevel lobbyWorld = server.getLevel(WorldReset.LOBBY_WORLD);
        if (lobbyWorld == null) {
            WorldReset.LOGGER.warn("Lobby world not found");
            return;
        }
        player.teleportTo(
                lobbyWorld,
                1, 65, 1,
                Set.of(),
                0.0F, 0.0F,
                true
        );
    }

    public void teleportToOverworldSpawn(ServerPlayer player, ServerLevel overworld) {
        BlockPos worldSpawnPos = overworld.getRespawnData().pos();
        Vec3 spawnPos = Vec3.atBottomCenterOf(player.adjustSpawnLocation(overworld, worldSpawnPos));
        player.teleportTo(
                overworld,
                spawnPos.x(),
                spawnPos.y(),
                spawnPos.z(),
                Set.of(),
                overworld.getRespawnData().pitch(),
                overworld.getRespawnData().yaw(),
                true
        );
        player.setRespawnPosition(
                new ServerPlayer.RespawnConfig(
                        LevelData.RespawnData.of(overworld.dimension(), worldSpawnPos, 0.0F, 0.0F),
                        true
                ),
                false
        );
    }

    public void respawnPlayer(ServerPlayer player) {
        var connection = player.connection;
        performRespawn(player);
        taskExecutor.execute(() -> preparePlayerForReset(connection.player));
    }

    public ServerPlayer respawnInto(ServerPlayer player, ServerLevel level, BlockPos spawnPos) {
        player.setRespawnPosition(
                new ServerPlayer.RespawnConfig(
                        LevelData.RespawnData.of(level.dimension(), spawnPos, 0.0F, 0.0F),
                        true
                ),
                false
        );
        var connection = player.connection;
        performRespawn(player);
        return connection.player;
    }

    public void moveOutOfRetiredWorld(ServerPlayer player, ServerLevel overworld) {
        if (needsRespawn(player)) {
            respawnInto(player, overworld, overworld.getRespawnData().pos());
        } else {
            teleportToOverworldSpawn(player, overworld);
        }
    }

    private static void performRespawn(ServerPlayer player) {
        if (!player.wonGame && player.getHealth() > 0.0F) {
            player.setHealth(0.0F);
        }
        player.connection.handleClientCommand(
                new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN)
        );
    }

} 