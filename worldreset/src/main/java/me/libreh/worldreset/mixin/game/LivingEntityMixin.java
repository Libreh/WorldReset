package me.libreh.worldreset.mixin.game;

import me.libreh.worldreset.WorldReset;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
public class LivingEntityMixin {
    @Inject(method = "hurtServer", at = @At("HEAD"), cancellable = true)
    private void worldreset$blockDamageDuringReset(ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        var worlds = WorldReset.worlds(level.getServer());
        if (worlds == null) return;
        if (worlds.isResetting() || ((Object) this instanceof ServerPlayer && worlds.run().isEnded())) {
            cir.setReturnValue(false);
        }
    }
}