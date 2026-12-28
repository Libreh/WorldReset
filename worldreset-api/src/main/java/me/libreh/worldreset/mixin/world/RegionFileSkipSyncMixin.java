package me.libreh.worldreset.mixin.world;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.libreh.worldreset.api.ResetFlags;
import net.minecraft.world.level.chunk.storage.RegionFile;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.nio.channels.FileChannel;
import java.nio.file.Path;

@Mixin(RegionFile.class)
public class RegionFileSkipSyncMixin {
    @Shadow
    @Final
    private Path path;

    @WrapOperation(
        method = {"flush", "close"},
        at = @At(value = "INVOKE", target = "Ljava/nio/channels/FileChannel;force(Z)V")
    )
    private void worldreset$skipSyncDuringReset(FileChannel channel, boolean metaData, Operation<Void> original) {
        if (!ResetFlags.skipCloseSave.get() && !ResetFlags.skipsSync(path)) {
            original.call(channel, metaData);
        }
    }
}
