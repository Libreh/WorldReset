package me.libreh.worldreset.predicate;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import eu.pb4.predicate.api.AbstractPredicate;
import eu.pb4.predicate.api.MinecraftPredicate;
import eu.pb4.predicate.api.PredicateContext;
import eu.pb4.predicate.api.PredicateResult;
import eu.pb4.predicate.api.PredicateRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class ItemCollectedPredicate extends AbstractPredicate implements Trigger {
    public static final Identifier ID = Identifier.parse("worldreset:item");

    public static final MapCodec<ItemCollectedPredicate> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Identifier.CODEC.fieldOf("item").forGetter(ItemCollectedPredicate::item),
            ExtraCodecs.POSITIVE_INT.optionalFieldOf("count").xmap(count -> count.orElse(1), Optional::of).forGetter(ItemCollectedPredicate::count),
            Codec.BOOL.optionalFieldOf("require_all_players").xmap(all -> all.orElse(false), Optional::of).forGetter(ItemCollectedPredicate::requireAllPlayers),
            PredicateRegistry.CODEC.optionalFieldOf("filter").forGetter(ItemCollectedPredicate::filter)
    ).apply(instance, ItemCollectedPredicate::new));

    private final Identifier item;
    private final int count;
    private final boolean requireAllPlayers;
    private final Optional<MinecraftPredicate> filter;

    public ItemCollectedPredicate(Identifier item, int count, boolean requireAllPlayers, Optional<MinecraftPredicate> filter) {
        super(ID, CODEC);
        this.item = item;
        this.count = count;
        this.requireAllPlayers = requireAllPlayers;
        this.filter = filter;
    }

    public Identifier item() {
        return item;
    }

    public int count() {
        return count;
    }

    public boolean requireAllPlayers() {
        return requireAllPlayers;
    }

    public Optional<MinecraftPredicate> filter() {
        return filter;
    }

    private boolean holdsEnough(Inventory inventory) {
        int held = 0;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.isEmpty()) continue;
            if (!item.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()))) continue;
            held += stack.getCount();
            if (held >= count) return true;
        }
        return false;
    }

    @Override
    public PredicateResult<?> test(PredicateContext context) {
        return filter.isEmpty() ? PredicateResult.ofSuccess() : filter.get().test(context);
    }

    @Override
    public TriggerState newState() {
        return new ItemState();
    }

    @Override
    public String key() {
        return "item " + (count > 1 ? count + " " : "") + item.toShortString() + TriggerText.playersKey(requireAllPlayers);
    }

    @Override
    public Component describe(MinecraftServer server) {
        Component name = BuiltInRegistries.ITEM.getOptional(item)
            .map(found -> new ItemStack(found).getDisplayName()).orElseGet(() -> Component.literal("[" + item + "]"));
        return Component.empty()
            .append(count > 1 ? Component.translatable("worldreset.trigger.item_count", count, name) : Component.translatable("worldreset.trigger.item", name))
            .append(TriggerText.players(requireAllPlayers));
    }

    private final class ItemState implements TriggerState {
        private final Set<UUID> collected = new HashSet<>();

        @Override
        public boolean noteInventory(ServerPlayer player, Inventory inventory) {
            if (collected.contains(player.getUUID())) return false;
            if (holdsEnough(inventory) && test(PredicateContext.of(player)).success()) {
                return collected.add(player.getUUID());
            }
            return false;
        }

        @Override
        public boolean isSatisfied(int playerCount) {
            return requireAllPlayers
                ? (playerCount > 0 && collected.size() >= playerCount)
                : !collected.isEmpty();
        }
    }
}
