package me.libreh.worldreset.mixin.c2me;

import me.libreh.worldreset.api.ResetFlags;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.concurrent.CompletableFuture;

@Mixin(targets = "com.ishland.c2me.rewrites.chunkio.common.C2MEStorageVanillaInterface", remap = false)
public class C2meStorageCloseJoinMixin {
    @Redirect(
        method = "close",
        at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;join()Ljava/lang/Object;"),
        require = 0
    )
    private Object worldreset$skipJoinDuringReset(CompletableFuture<?> future) {
        if (ResetFlags.skipChunkIoFlush) {
            return null;
        }
        return future.join();
    }
}
