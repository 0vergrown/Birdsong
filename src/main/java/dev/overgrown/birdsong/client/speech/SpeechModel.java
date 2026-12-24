package dev.overgrown.birdsong.client.speech;

import org.jetbrains.annotations.Nullable;

public interface SpeechModel extends AutoCloseable {
    SpeechEngine listen(float sampleRate, @Nullable String grammar) throws Exception;

    @Override
    void close();
}
