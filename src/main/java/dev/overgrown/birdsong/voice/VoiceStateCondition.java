package dev.overgrown.birdsong.voice;

import com.mojang.serialization.MapCodec;
import dev.overgrown.apoli.condition.ConditionType;
import dev.overgrown.apoli.condition.context.EntityCtx;
import dev.overgrown.apoli.shared.EmptyCfg;

import java.util.UUID;
import java.util.function.Predicate;

public record VoiceStateCondition(Predicate<UUID> state) implements ConditionType<EntityCtx, EmptyCfg> {
    private static final MapCodec<EmptyCfg> CODEC = MapCodec.unit(EmptyCfg.INSTANCE);

    @Override
    public MapCodec<EmptyCfg> codec() {
        return CODEC;
    }

    @Override
    public boolean test(EmptyCfg cfg, EntityCtx ctx) {
        return state.test(ctx.entity().getUUID());
    }
}
