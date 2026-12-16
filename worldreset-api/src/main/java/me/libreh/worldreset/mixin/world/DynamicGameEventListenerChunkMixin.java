package me.libreh.worldreset.mixin.world;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.gameevent.DynamicGameEventListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(DynamicGameEventListener.class)
public class DynamicGameEventListenerChunkMixin {
    // A chunk demoted while still loading makes its entities trackable before its full load finishes. A worldgen allay
    // then asks for its own chunk here and the server thread waits on itself forever (left over from MC-249712).
    // Only a chunk that's already loaded gets the listener, as the lookup was meant to.
    @WrapOperation(
        method = "ifChunkExists",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/LevelReader;getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;")
    )
    private static ChunkAccess worldreset$onlyLoadedChunk(LevelReader level, int x, int z, ChunkStatus status, boolean load, Operation<ChunkAccess> original) {
        if (level instanceof ServerLevel serverLevel && serverLevel.getServer().isSameThread()) {
            return serverLevel.getChunkSource().getChunkNow(x, z);
        }
        return original.call(level, x, z, status, load);
    }
}
