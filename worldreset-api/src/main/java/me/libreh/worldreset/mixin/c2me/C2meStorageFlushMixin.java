package me.libreh.worldreset.mixin.c2me;

import me.libreh.worldreset.api.ResetFlags;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "com.ishland.c2me.rewrites.chunkio.common.C2MEStorageThread", remap = false)
public class C2meStorageFlushMixin {
    @Inject(method = "flush0(Z)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void worldreset$skipFlushDuringReset(boolean sync, CallbackInfo ci) {
        if (sync && ResetFlags.skipChunkIoFlush) {
            ci.cancel();
        }
    }
}
