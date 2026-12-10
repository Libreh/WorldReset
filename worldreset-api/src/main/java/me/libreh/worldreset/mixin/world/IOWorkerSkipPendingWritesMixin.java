package me.libreh.worldreset.mixin.world;

import me.libreh.worldreset.api.ResetFlags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.IOWorker;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.SequencedMap;

@Mixin(IOWorker.class)
public abstract class IOWorkerSkipPendingWritesMixin {
    @Shadow
    @Final
    private SequencedMap<ChunkPos, ?> pendingWrites;

    @Unique
    private volatile boolean worldreset$discardPendingWrites;

    @Inject(method = "close", at = @At("HEAD"))
    private void worldreset$markDiscardingDuringReset(CallbackInfo ci) {
        if (ResetFlags.skipCloseSave.get()) {
            worldreset$discardPendingWrites = true;
        }
    }

    @Inject(method = "storePendingChunk", at = @At("HEAD"), cancellable = true)
    private void worldreset$dropPendingWritesDuringReset(CallbackInfo ci) {
        if (!worldreset$discardPendingWrites || pendingWrites == null) return;
        for (Object pending : pendingWrites.values()) {
            ((PendingStoreAccessor) pending).worldreset$getResult().complete(null);
        }
        pendingWrites.clear();
        ci.cancel();
    }
}
