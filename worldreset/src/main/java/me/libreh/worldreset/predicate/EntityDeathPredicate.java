package me.libreh.worldreset.predicate;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import eu.pb4.predicate.api.AbstractPredicate;
import eu.pb4.predicate.api.MinecraftPredicate;
import eu.pb4.predicate.api.PredicateContext;
import eu.pb4.predicate.api.PredicateResult;
import eu.pb4.predicate.api.PredicateRegistry;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.entity.Entity;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class EntityDeathPredicate extends AbstractPredicate implements Trigger {
    public static final Identifier ID = Identifier.parse("worldreset:entity_death");

    public static final MapCodec<EntityDeathPredicate> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Identifier.CODEC.fieldOf("entity").forGetter(EntityDeathPredicate::entity),
            ExtraCodecs.POSITIVE_INT.optionalFieldOf("count").xmap(count -> count.orElse(1), Optional::of).forGetter(EntityDeathPredicate::count),
            Codec.BOOL.optionalFieldOf("per_player").xmap(perPlayer -> perPlayer.orElse(false), Optional::of).forGetter(EntityDeathPredicate::perPlayer),
            PredicateRegistry.CODEC.optionalFieldOf("filter").forGetter(EntityDeathPredicate::filter)
    ).apply(instance, EntityDeathPredicate::new));

    private final Identifier entity;
    private final int count;
    private final boolean perPlayer;
    private final Optional<MinecraftPredicate> filter;

    public EntityDeathPredicate(Identifier entity, int count, boolean perPlayer, Optional<MinecraftPredicate> filter) {
        super(ID, CODEC);
        this.entity = entity;
        this.count = count;
        this.perPlayer = perPlayer;
        this.filter = filter;
    }

    public Identifier entity() {
        return entity;
    }

    public int count() {
        return count;
    }

    public boolean perPlayer() {
        return perPlayer;
    }

    public Optional<MinecraftPredicate> filter() {
        return filter;
    }

    @Override
    public PredicateResult<?> test(PredicateContext context) {
        return filter.isEmpty() ? PredicateResult.ofSuccess() : filter.get().test(context);
    }

    @Override
    public TriggerState newState() {
        return new DeathState();
    }

    @Override
    public String key() {
        return "death " + entity.toShortString() + (count > 1 ? " " + count + " times" + (perPlayer ? " (per player)" : " (total)") : "");
    }

    @Override
    public String describe() {
        String desc = "death " + entity;
        if (count > 1) desc += " x" + count + (perPlayer ? " (per player)" : " (total)");
        return desc;
    }

    private final class DeathState implements TriggerState {
        private int total;
        private final Map<UUID, Integer> perPlayerDeaths = new HashMap<>();
        private boolean triggered;

        @Override
        public boolean noteDeath(Identifier entityId, Entity deadEntity) {
            if (triggered) return false;
            if (!entity.equals(entityId) || !test(PredicateContext.of(deadEntity)).success()) return false;
            int reached = perPlayer
                ? perPlayerDeaths.merge(deadEntity.getUUID(), 1, Integer::sum)
                : ++total;
            if (reached >= count) triggered = true;
            return true;
        }

        @Override
        public boolean isSatisfied(int playerCount) {
            return triggered;
        }
    }
}
