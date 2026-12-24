package dev.overgrown.birdsong.voice;

import java.util.UUID;

public interface VoiceChat {
    boolean isOffline(UUID player);

    boolean isMuted(UUID player);

    double distance(UUID player, boolean whispering);
}
