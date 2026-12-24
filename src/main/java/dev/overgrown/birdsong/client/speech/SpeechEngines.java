package dev.overgrown.birdsong.client.speech;

import java.nio.file.Path;

public final class SpeechEngines {
    private SpeechEngines() {}

    public static SpeechModel load(Path model) throws Exception {
        return VoskRuntime.load(model.toString());
    }
}
