package me.libreh.worldreset.mixin.world;

import net.minecraft.network.protocol.configuration.ServerboundFinishConfigurationPacket;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.network.config.PrepareSpawnTask;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerConfigurationPacketListenerImpl.class)
public abstract class ServerConfigurationPacketListenerImplReleaseSpawnMixin {
    @Shadow
    private PrepareSpawnTask prepareSpawnTask;

    @Inject(method = "handleConfigurationFinished", at = @At("RETURN"))
    private void worldreset$releaseSpawnTask(ServerboundFinishConfigurationPacket packet, CallbackInfo ci) {
        if (this.prepareSpawnTask != null) {
            this.prepareSpawnTask.close();
            this.prepareSpawnTask = null;
        }
    }
}
