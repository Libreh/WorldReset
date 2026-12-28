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
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class PortalEnterPredicate extends AbstractPredicate implements Trigger {
    public static final Identifier ID = Identifier.parse("worldreset:portal_enter");

    public static final MapCodec<PortalEnterPredicate> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Identifier.CODEC.optionalFieldOf("block").forGetter(PortalEnterPredicate::block),
            Codec.BOOL.optionalFieldOf("require_all_players").xmap(all -> all.orElse(false), Optional::of).forGetter(PortalEnterPredicate::requireAllPlayers),
            Identifier.CODEC.optionalFieldOf("from").forGetter(PortalEnterPredicate::from),
            Identifier.CODEC.optionalFieldOf("to").forGetter(PortalEnterPredicate::to),
            PredicateRegistry.CODEC.optionalFieldOf("filter").forGetter(PortalEnterPredicate::filter)
    ).apply(instance, PortalEnterPredicate::new));

    private final Optional<Identifier> block;
    private final boolean requireAllPlayers;
    private final Optional<Identifier> from;
    private final Optional<Identifier> to;
    private final Optional<MinecraftPredicate> filter;

    public PortalEnterPredicate(Optional<Identifier> block, boolean requireAllPlayers, Optional<Identifier> from, Optional<Identifier> to, Optional<MinecraftPredicate> filter) {
        super(ID, CODEC);
        this.block = block;
        this.requireAllPlayers = requireAllPlayers;
        this.from = from;
        this.to = to;
        this.filter = filter;
    }

    public Optional<Identifier> block() {
        return block;
    }

    public boolean requireAllPlayers() {
        return requireAllPlayers;
    }

    public Optional<Identifier> from() {
        return from;
    }

    public Optional<Identifier> to() {
        return to;
    }

    public Optional<MinecraftPredicate> filter() {
        return filter;
    }

    public boolean matches(Identifier blockId, ResourceKey<Level> fromDimension, @Nullable ResourceKey<Level> toDimension) {
        if (block.isPresent() && !block.get().equals(blockId)) return false;
        if (from.isPresent() && !from.get().equals(fromDimension.identifier())) return false;
        if (to.isPresent() && (toDimension == null || !to.get().equals(toDimension.identifier()))) return false;
        return true;
    }

    @Override
    public PredicateResult<?> test(PredicateContext context) {
        return filter.isEmpty() ? PredicateResult.ofSuccess() : filter.get().test(context);
    }

    @Override
    public TriggerState newState() {
        return new PortalState();
    }

    @Override
    public String key() {
        return "portal " + block.map(Identifier::toShortString).orElse("any")
            + from.map(id -> " from " + id.toShortString()).orElse("")
            + to.map(id -> " to " + id.toShortString()).orElse("")
            + TriggerText.playersKey(requireAllPlayers);
    }

    @Override
    public Component describe(MinecraftServer server) {
        Component name = block.<Component>map(id -> BuiltInRegistries.BLOCK.getOptional(id)
            .<Component>map(Block::getName).orElseGet(() -> Component.literal(id.toString()))).orElseGet(() -> Component.translatable("worldreset.trigger.any_portal"));
        Component action;
        if (from.isPresent() && to.isPresent()) {
            action = Component.translatable("worldreset.trigger.portal_from_to", name, TriggerText.dimension(from.get()), TriggerText.dimension(to.get()));
        } else if (from.isPresent()) {
            action = Component.translatable("worldreset.trigger.portal_from", name, TriggerText.dimension(from.get()));
        } else if (to.isPresent()) {
            action = Component.translatable("worldreset.trigger.portal_to", name, TriggerText.dimension(to.get()));
        } else {
            action = Component.translatable("worldreset.trigger.portal", name);
        }
        return Component.empty().append(action).append(TriggerText.players(requireAllPlayers));
    }

    private final class PortalState implements TriggerState {
        private final Set<UUID> entered = new HashSet<>();

        @Override
        public boolean notePortal(ServerPlayer player, Identifier blockId, ResourceKey<Level> fromDimension, @Nullable ResourceKey<Level> toDimension) {
            if (matches(blockId, fromDimension, toDimension) && test(PredicateContext.of(player)).success()) {
                return entered.add(player.getUUID());
            }
            return false;
        }

        @Override
        public boolean isSatisfied(int playerCount) {
            return requireAllPlayers
                ? (playerCount > 0 && entered.size() >= playerCount)
                : !entered.isEmpty();
        }
    }
}
