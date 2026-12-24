package dev.overgrown.birdsong.compat;

import dev.overgrown.birdsong.Platform;

import java.util.function.BooleanSupplier;

public final class VoiceMods {
    public static final boolean SIMPLE_VOICE_CHAT = Platform.isModLoaded("voicechat");
    public static final boolean PLASMO_VOICE = Platform.isModLoaded("plasmovoice");

    private static volatile boolean simpleVoiceChatConnected;
    private static BooleanSupplier plasmoVoiceConnected = () -> false;

    private VoiceMods() {}

    public static void setSimpleVoiceChatConnected(boolean connected) {
        simpleVoiceChatConnected = connected;
    }

    public static void watchPlasmoVoice(BooleanSupplier connected) {
        plasmoVoiceConnected = connected;
    }

    public static boolean anyInstalled() {
        return SIMPLE_VOICE_CHAT || PLASMO_VOICE;
    }

    public static boolean anyConnected() {
        return simpleVoiceChatConnected || plasmoVoiceConnected.getAsBoolean();
    }

    public static String names() {
        boolean connected = anyConnected();
        boolean simple = connected ? simpleVoiceChatConnected : SIMPLE_VOICE_CHAT;
        boolean plasmo = connected ? plasmoVoiceConnected.getAsBoolean() : PLASMO_VOICE;
        if (simple && plasmo) return "Simple Voice Chat / Plasmo Voice";
        return plasmo ? "Plasmo Voice" : "Simple Voice Chat";
    }
}
