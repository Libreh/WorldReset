package me.libreh.worldreset.mixin.world;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.libreh.worldreset.api.PoolExecutor;
import net.minecraft.TracingExecutor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.Executor;

@Mixin({ChunkGenerator.class, NoiseBasedChunkGenerator.class, ChunkGeneratorStructureState.class})
public abstract class WorldgenHopPoolExecutorMixin {
    @WrapOperation(
        method = {"createBiomes", "buildTerrain", "generateRingPositions"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/TracingExecutor;forName(Ljava/lang/String;)Ljava/util/concurrent/Executor;"),
        require = 0
    )
    private Executor worldreset$keepHopOnPoolWorkers(TracingExecutor instance, String name, Operation<Executor> original) {
        Executor redirect = PoolExecutor.redirectHop();
        return redirect != null ? redirect : original.call(instance, name);
    }
}
