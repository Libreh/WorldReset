package me.libreh.worldreset.mixin.world;

import me.libreh.worldreset.util.ClientLoadTracker;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
public class ServerGamePacketListenerImplMixin {
    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleAcceptPlayerLoad", at = @At("TAIL"))
    private void worldreset$onClientLoaded(ServerboundPlayerLoadedPacket packet, CallbackInfo ci) {
        ClientLoadTracker.markLoaded(player);
    }
}
