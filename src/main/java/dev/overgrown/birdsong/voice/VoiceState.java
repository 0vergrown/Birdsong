package dev.overgrown.birdsong.voice;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

public final class VoiceState {
    private VoiceState() {}

    private static final long SPEAK_TIMEOUT_NANOS = 400_000_000L;
    private static final long END_TIMEOUT_NANOS = 60_000_000L;
    private static final int SILENCE_FRAME_BYTES = 16;
    private static final int LOUD_FRAME_BYTES = 160;
    private static final int LEVEL_SPAN = LOUD_FRAME_BYTES - SILENCE_FRAME_BYTES;
    private static final Function<UUID, Speaker> CREATE = ignored -> new Speaker();

    private static final class Speaker {
        volatile long speaksUntil = System.nanoTime();
        volatile int loudness;
        volatile boolean whispering;
        volatile boolean speaking;
        long lastSpokeTick = -1L;
    }

    private static final Map<UUID, Speaker> SPEAKERS = new ConcurrentHashMap<>();

    private static volatile VoiceChat[] chats = {};
    private static long currentTick;

    public static synchronized void add(VoiceChat chat) {
        remove(chat);
        VoiceChat[] next = Arrays.copyOf(chats, chats.length + 1);
        next[chats.length] = chat;
        chats = next;
    }

    public static synchronized void remove(VoiceChat chat) {
        chats = Arrays.stream(chats).filter(other -> other != chat).toArray(VoiceChat[]::new);
    }

    public static void micPacket(UUID uuid, int encodedBytes, boolean whispering) {
        Speaker speaker = SPEAKERS.computeIfAbsent(uuid, CREATE);
        int sample = level(encodedBytes);
        int previous = speaker.loudness;
        speaker.loudness = sample >= previous ? sample : (previous * 3 + sample) >> 2;
        speaker.whispering = whispering;
        speaker.speaksUntil = System.nanoTime() + SPEAK_TIMEOUT_NANOS;
    }

    public static void ended(UUID uuid) {
        Speaker speaker = SPEAKERS.get(uuid);
        if (speaker == null) return;
        long soon = System.nanoTime() + END_TIMEOUT_NANOS;
        if (speaker.speaksUntil - soon > 0L) speaker.speaksUntil = soon;
    }

    private static int level(int encodedBytes) {
        int scaled = (encodedBytes - SILENCE_FRAME_BYTES) * 100 / LEVEL_SPAN;
        if (scaled < 0) return 0;
        return Math.min(scaled, 100);
    }

    public static void tick(MinecraftServer server) {
        currentTick++;
        if (SPEAKERS.isEmpty()) return;
        long now = System.nanoTime();
        for (Map.Entry<UUID, Speaker> entry : SPEAKERS.entrySet()) {
            Speaker speaker = entry.getValue();
            if (speaker.speaksUntil - now > 0L) {
                if (!speaker.speaking) {
                    ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
                    if (player == null) {
                        SPEAKERS.remove(entry.getKey());
                        continue;
                    }
                    speaker.speaking = true;
                    VoicePowerHandler.onSpeakStart(player);
                }
                speaker.lastSpokeTick = currentTick;
            } else if (speaker.speaking) {
                boolean whispering = speaker.whispering;
                speaker.speaking = false;
                speaker.whispering = false;
                speaker.loudness = 0;
                ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
                if (player != null) VoicePowerHandler.onSpeakStop(player, whispering);
            }
        }
    }

    public static boolean isSpeaking(UUID uuid) {
        Speaker speaker = SPEAKERS.get(uuid);
        return speaker != null && speaker.speaking;
    }

    public static boolean isWhispering(UUID uuid) {
        Speaker speaker = SPEAKERS.get(uuid);
        return speaker != null && speaker.speaking && speaker.whispering;
    }

    public static boolean isConnected(UUID uuid) {
        for (VoiceChat chat : chats) {
            if (!chat.isOffline(uuid)) return true;
        }
        return false;
    }

    public static boolean isDisabled(UUID uuid) {
        return chats.length > 0 && !isConnected(uuid);
    }

    public static boolean isMuted(UUID uuid) {
        VoiceChat[] installed = chats;
        for (VoiceChat chat : installed) {
            if (!chat.isOffline(uuid) && !chat.isMuted(uuid)) return false;
        }
        return installed.length > 0;
    }

    public static double distance(UUID uuid, boolean whispering) {
        for (VoiceChat chat : chats) {
            if (chat.isOffline(uuid)) continue;
            double distance = chat.distance(uuid, whispering);
            if (distance > 0.0) return distance;
        }
        return whispering ? VoiceHearing.DEFAULT_WHISPER_DISTANCE : VoiceHearing.DEFAULT_DISTANCE;
    }

    public static int loudness(UUID uuid) {
        Speaker speaker = SPEAKERS.get(uuid);
        return speaker == null || !speaker.speaking ? 0 : speaker.loudness;
    }

    public static long ticksSinceSpoke(UUID uuid) {
        Speaker speaker = SPEAKERS.get(uuid);
        if (speaker == null || speaker.lastSpokeTick < 0L) return Long.MAX_VALUE;
        return currentTick - speaker.lastSpokeTick;
    }

    public static void forget(ServerPlayer player) {
        Speaker speaker = SPEAKERS.remove(player.getUUID());
        if (speaker != null && speaker.speaking) VoicePowerHandler.onSpeakStop(player, speaker.whispering);
    }

    public static void clear() {
        SPEAKERS.clear();
        currentTick = 0L;
    }
}
