package me.libreh.worldreset.mixin.world;

import me.libreh.worldreset.util.ClientLoadTracker;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
public class ServerPlayerDimensionChangeMixin {
    @Inject(
        method = "teleport(Lnet/minecraft/world/level/portal/TeleportTransition;)Lnet/minecraft/server/level/ServerPlayer;",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;sendPlayerPermissionLevel(Lnet/minecraft/server/level/ServerPlayer;)V")
    )
    private void worldreset$markClientLoading(TeleportTransition transition, CallbackInfoReturnable<ServerPlayer> cir) {
        ClientLoadTracker.markLoading((ServerPlayer) (Object) this);
    }
}
