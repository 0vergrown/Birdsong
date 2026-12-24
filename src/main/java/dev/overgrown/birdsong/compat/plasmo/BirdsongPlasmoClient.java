package dev.overgrown.birdsong.compat.plasmo;

import dev.overgrown.birdsong.compat.SpeechAudioBus;
import dev.overgrown.birdsong.compat.VoiceMods;
import su.plo.voice.api.addon.InjectPlasmoVoice;
import su.plo.voice.api.addon.annotation.Addon;
import su.plo.voice.api.client.PlasmoVoiceClient;
import su.plo.voice.api.client.audio.capture.ClientActivation;
import su.plo.voice.api.client.event.audio.capture.AudioCaptureProcessedEvent;
import su.plo.voice.api.event.EventSubscribe;

@Addon(id = "birdsong", name = "Birdsong", version = "1", authors = "Overgrown")
public final class BirdsongPlasmoClient {
    @InjectPlasmoVoice
    private PlasmoVoiceClient voice;

    private BirdsongPlasmoClient() {}

    public static void load() {
        BirdsongPlasmoClient addon = new BirdsongPlasmoClient();
        PlasmoVoiceClient.getAddonsLoader().load(addon);
        VoiceMods.watchPlasmoVoice(addon::isConnected);
    }

    private boolean isConnected() {
        PlasmoVoiceClient client = voice;
        return client != null && client.getUdpClientManager().isConnected();
    }

    @EventSubscribe
    public void onCapture(AudioCaptureProcessedEvent event) {
        if (!SpeechAudioBus.isListening() || !isTransmitting()) return;
        int sampleRate = voice.getServerInfo().map(server -> server.getVoiceInfo().getCaptureInfo().getSampleRate()).orElse(0);
        if (sampleRate > 0) SpeechAudioBus.write(this, event.getProcessed().getMono(), sampleRate);
    }

    private boolean isTransmitting() {
        for (ClientActivation activation : voice.getActivationManager().getActivations()) {
            if (activation.isActive()) return true;
        }
        return false;
    }
}
