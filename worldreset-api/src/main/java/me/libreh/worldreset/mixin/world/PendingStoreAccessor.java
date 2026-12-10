package me.libreh.worldreset.mixin.world;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.concurrent.CompletableFuture;

@Mixin(targets = "net.minecraft.world.level.chunk.storage.IOWorker$PendingStore")
public interface PendingStoreAccessor {
    @Accessor("result")
    CompletableFuture<Void> worldreset$getResult();
}
