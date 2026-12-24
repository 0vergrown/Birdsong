package dev.overgrown.birdsong.voice;

import dev.overgrown.apoli.power.builtin.ModifyHearingRangePower;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

public final class VoiceHearing {
    private VoiceHearing() {}

    public static final double DEFAULT_DISTANCE = 48.0;
    public static final double DEFAULT_WHISPER_DISTANCE = 24.0;

    private static final int REFRESH_TICKS = 20;
    private static final Function<UUID, Base> CREATE = ignored -> new Base();

    private static final class Base {
        volatile float normal;
        volatile float whisper;
    }

    private record Ranges(double normal, double whisper, double widestNormal, double widestWhisper, Map<UUID, double[]> listeners) {}

    private static final Map<UUID, Base> BASES = new ConcurrentHashMap<>();
    private static final BitSet KEEN = new BitSet();

    private static final Map<UUID, Ranges> RANGES = new ConcurrentHashMap<>();
    private static int turn;

    public static void tick(MinecraftServer server) {
        boolean hearing = ModifyHearingRangePower.inUse();
        boolean speaking = ModifySpeakingRangePower.inUse();
        if (!hearing && !speaking) {
            if (!RANGES.isEmpty()) RANGES.clear();
            return;
        }
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        int count = players.size();
        int turns = Math.max(1, Math.min(count, REFRESH_TICKS));
        turn = (turn + 1) % turns;
        KEEN.clear();
        if (hearing) {
            for (int i = 0; i < count; i++) {
                if (ModifyHearingRangePower.hearsDifferently(players.get(i))) KEEN.set(i);
            }
        }
        for (int i = 0; i < count; i++) {
            UUID speaker = players.get(i).getUUID();
            Ranges known = RANGES.get(speaker);
            Ranges own = rangesOf(players, i, speaking, i % turns == turn || VoiceState.isSpeaking(speaker), known);
            if (own == known) continue;
            if (own == null) RANGES.remove(speaker);
            else RANGES.put(speaker, own);
        }
    }

    private static @Nullable Ranges rangesOf(List<ServerPlayer> players, int index, boolean speaking, boolean due, @Nullable Ranges known) {
        ServerPlayer speaker = players.get(index);
        UUID speakerId = speaker.getUUID();
        boolean modified = speaking && ModifySpeakingRangePower.speaksDifferently(speaker);
        boolean targeted = modified && ModifySpeakingRangePower.targetsListeners(speaker);
        boolean listened = targeted || !KEEN.isEmpty();
        if (!listened && !modified) return null;
        if (!due && !modified) return known;
        double normal = base(speakerId, false);
        double whisper = base(speakerId, true);
        double[] spoken = modified ? ModifySpeakingRangePower.ranges(speaker, normal, whisper) : null;
        if (spoken != null) {
            normal = spoken[0];
            whisper = spoken[1];
        }
        if (known != null && known.normal() == normal && known.whisper() == whisper
            && (listened ? !due : known.listeners().isEmpty())) return known;
        Map<UUID, double[]> listeners = null;
        double widestNormal = normal;
        double widestWhisper = whisper;
        if (listened && !due && known != null && !known.listeners().isEmpty()) {
            listeners = known.listeners();
            widestNormal = Math.max(widestNormal, known.widestNormal());
            widestWhisper = Math.max(widestWhisper, known.widestWhisper());
        }
        for (int i = 0, n = listened && due ? players.size() : 0; i < n; i++) {
            boolean keen = KEEN.get(i);
            if (i == index || !keen && !targeted) continue;
            ServerPlayer listener = players.get(i);
            double[] pair = pairRanges(speaker, listener, normal, whisper, keen, targeted);
            if (pair == null) continue;
            if (listeners == null) listeners = new HashMap<>();
            listeners.put(listener.getUUID(), pair);
            widestNormal = Math.max(widestNormal, pair[0]);
            widestWhisper = Math.max(widestWhisper, pair[1]);
        }
        if (spoken == null && listeners == null) return null;
        return new Ranges(normal, whisper, widestNormal, widestWhisper, listeners == null ? Map.of() : listeners);
    }

    private static double @Nullable [] pairRanges(ServerPlayer speaker, ServerPlayer listener, double spokenNormal,
                                                  double spokenWhisper, boolean keen, boolean targeted) {
        double[] pair = targeted
            ? ModifySpeakingRangePower.rangesToward(speaker, listener, spokenNormal, spokenWhisper)
            : null;
        double normal = pair == null ? spokenNormal : pair[0];
        double whisper = pair == null ? spokenWhisper : pair[1];
        if (keen) {
            double[] heard = ModifyHearingRangePower.voiceRanges(listener, speaker, normal, whisper);
            if (heard != null) {
                if (normal <= 0.0) heard[0] = 0.0;
                if (whisper <= 0.0) heard[1] = 0.0;
                pair = heard;
            }
        }
        return pair;
    }

    private static double base(UUID speaker, boolean whispering) {
        Base known = BASES.get(speaker);
        float sent = known == null ? 0.0F : whispering ? known.whisper : known.normal;
        return sent > 0.0F ? sent : VoiceState.distance(speaker, whispering);
    }

    public static double reach(ServerPlayer listener, ServerPlayer speaker, boolean whispering) {
        double normal = base(speaker.getUUID(), false);
        double whisper = base(speaker.getUUID(), true);
        boolean speaking = ModifySpeakingRangePower.inUse();
        if (speaking) {
            double[] spoken = ModifySpeakingRangePower.ranges(speaker, normal, whisper);
            if (spoken != null) {
                normal = spoken[0];
                whisper = spoken[1];
            }
        }
        double[] pair = pairRanges(speaker, listener, normal, whisper,
            ModifyHearingRangePower.inUse() && ModifyHearingRangePower.hearsDifferently(listener),
            speaking && ModifySpeakingRangePower.targetsListeners(speaker));
        if (pair != null) {
            normal = pair[0];
            whisper = pair[1];
        }
        return whispering ? whisper : normal;
    }

    public static float broadcast(UUID speaker, boolean whispering, float base) {
        Base known = BASES.computeIfAbsent(speaker, CREATE);
        if (whispering) {
            if (known.whisper != base) known.whisper = base;
        } else if (known.normal != base) {
            known.normal = base;
        }
        return widest(speaker, whispering, base);
    }

    public static float widest(UUID speaker, boolean whispering, float base) {
        Ranges own = RANGES.get(speaker);
        if (own == null) return base;
        return (float) Math.max(0.0, whispering ? own.widestWhisper() : own.widestNormal());
    }

    public static boolean isSameForAll(UUID speaker) {
        Ranges own = RANGES.get(speaker);
        return own == null || own.listeners().isEmpty();
    }

    public static double heard(UUID listener, UUID speaker, boolean whispering, double sent) {
        Ranges own = RANGES.get(speaker);
        if (own == null) return sent;
        double[] pair = own.listeners().get(listener);
        if (pair != null) return whispering ? pair[1] : pair[0];
        return whispering ? own.whisper() : own.normal();
    }

    public static void forget(UUID uuid) {
        BASES.remove(uuid);
        RANGES.remove(uuid);
    }

    public static void reset() {
        RANGES.clear();
        BASES.clear();
    }
}
