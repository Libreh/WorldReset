package me.libreh.worldreset.api;

import me.libreh.worldreset.mixin.world.StatsCounterAccessor;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stat;
import net.minecraft.stats.StatType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class PlayerReset {
    public static void resetAll(ServerPlayer player) {
        resetEffects(player);
        resetInventory(player);
        resetAttributes(player);
        resetHealth(player);
        resetHunger(player);
        resetStatistics(player);
        resetAdvancements(player);
        resetExperience(player);
        resetRecipes(player);
    }

    public static void resetEffects(ServerPlayer player) {
        player.removeAllEffects();
    }

    public static void resetHealth(ServerPlayer player) {
        player.setRemainingFireTicks(0);
        player.setTicksFrozen(0);
        player.setSharedFlagOnFire(false);
        player.setAirSupply(player.getMaxAirSupply());
        player.setHealth(player.getMaxHealth());
        player.setDeltaMovement(Vec3.ZERO);
        player.getAbilities().mayfly = false;
        player.getAbilities().flying = false;
        player.onUpdateAbilities();
    }

    public static void resetHunger(ServerPlayer player) {
        player.getFoodData().setFoodLevel(20);
        player.getFoodData().setSaturation(5.0f);
    }

    public static void resetStatistics(ServerPlayer player) {
        var stats = ((StatsCounterAccessor) player.getStats()).worldreset$getStats();
        List<Stat<?>> nonzero = new ArrayList<>();
        synchronized (stats) {
            var it = stats.object2IntEntrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                if (entry.getIntValue() == 0) {
                    it.remove();
                } else {
                    nonzero.add(entry.getKey());
                }
            }
        }
        for (Stat<?> stat : nonzero) {
            player.resetStat(stat);
        }
    }

    public static void resetAdvancements(ServerPlayer player) {
        var advancements = player.level().getServer().getAdvancements().getAllAdvancements();
        for (var advancement : advancements) {
            var progress = player.getAdvancements().getOrStartProgress(advancement);
            for (String criteria : progress.getCompletedCriteria()) {
                player.getAdvancements().revoke(advancement, criteria);
            }
        }
    }

    public static void resetExperience(ServerPlayer player) {
        player.setExperienceLevels(0);
        player.setExperiencePoints(0);
        player.setScore(0);
    }

    public static void resetInventory(ServerPlayer player) {
        player.getInventory().clearContent();
        player.getEnderChestInventory().clearContent();
    }

    public static void resetRecipes(ServerPlayer player) {
        player.resetRecipes(player.level().getServer().getRecipeManager().getRecipes());
    }

    public static void resetAttributes(ServerPlayer player) {
        AttributeMap attributes = player.getAttributes();
        for (EquipmentSlot slot : EquipmentSlot.VALUES) {
            EnchantmentHelper.stopLocationBasedEffects(player.getItemBySlot(slot), player, slot);
        }
        BuiltInRegistries.ATTRIBUTE.listElements().forEach(attribute -> {
            if (!attributes.hasAttribute(attribute)) return;
            AttributeInstance instance = attributes.getInstance(attribute);
            if (instance == null) return;
            instance.removeModifiers();
            attributes.resetBaseValue(attribute);
        });
        restoreModifiers(player, attributes);
    }

    private static void restoreModifiers(ServerPlayer player, AttributeMap attributes) {
        for (EquipmentSlot slot : EquipmentSlot.VALUES) {
            ItemStack stack = player.getItemBySlot(slot);
            if (stack.isEmpty() || stack.isBroken()) continue;
            stack.forEachModifier(slot, (attribute, modifier) -> {
                AttributeInstance instance = attributes.getInstance(attribute);
                if (instance != null) instance.addOrUpdateTransientModifier(modifier);
            });
            EnchantmentHelper.runLocationChangedEffects(player.level(), stack, player, slot);
        }
        for (MobEffectInstance effect : player.getActiveEffects()) {
            effect.getEffect().value().addAttributeModifiers(attributes, effect.getAmplifier());
        }
        player.setSprinting(player.isSprinting());
    }

    public static void resetGameMode(ServerPlayer player, GameType gameType) {
        player.setGameMode(gameType);
    }
}
