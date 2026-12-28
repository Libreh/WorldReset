package me.libreh.worldreset.mixin.game;

import me.libreh.worldreset.WorldReset;
import me.libreh.worldreset.config.ConfigManager;
import me.libreh.worldreset.config.DeathHandling;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.scores.ScoreAccess;
import net.minecraft.world.scores.Team;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public class ServerPlayerSpectatorDeathMixin {
    @Inject(method = "die", at = @At("HEAD"), cancellable = true)
    private void worldreset$spectatorDeath(DamageSource source, CallbackInfo ci) {
        ServerPlayer self = (ServerPlayer) (Object) this;
        if (ConfigManager.config().run.deathHandling != DeathHandling.SPECTATOR || self.isSpectator()) return;
        var worlds = WorldReset.worlds(self.level().getServer());
        if (worlds == null || !worlds.isManagedWorld(self.level()) || !worlds.run().isRunning()) return;
        ci.cancel();

        broadcastDeathMessage(self);
        self.dropAllDeathLoot(self.level(), source);
        self.level().getScoreboard().forAllObjectives(ObjectiveCriteria.DEATH_COUNT, self, ScoreAccess::increment);
        self.awardStat(Stats.DEATHS);

        self.setHealth(self.getMaxHealth());
        self.removeAllEffects();
        self.clearFire();
        self.setTicksFrozen(0);

        worlds.onEntityDeath(BuiltInRegistries.ENTITY_TYPE.getKey(self.getType()), self);
        self.setGameMode(GameType.SPECTATOR);
    }

    private static void broadcastDeathMessage(ServerPlayer player) {
        if (!player.level().getGameRules().get(GameRules.SHOW_DEATH_MESSAGES)) return;
        Component message = player.getCombatTracker().getDeathMessage();
        var playerList = player.level().getServer().getPlayerList();
        Team team = player.getTeam();
        if (team == null || team.getDeathMessageVisibility() == Team.Visibility.ALWAYS) {
            playerList.broadcastSystemMessage(message, false);
        } else if (team.getDeathMessageVisibility() == Team.Visibility.HIDE_FOR_OTHER_TEAMS) {
            playerList.broadcastSystemToTeam(player, message);
        } else if (team.getDeathMessageVisibility() == Team.Visibility.HIDE_FOR_OWN_TEAM) {
            playerList.broadcastSystemToAllExceptTeam(player, message);
        }
    }
}
