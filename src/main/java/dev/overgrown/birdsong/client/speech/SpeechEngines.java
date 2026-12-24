package dev.overgrown.birdsong.client.speech;

import org.jetbrains.annotations.Nullable;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.IOException;
import java.nio.file.Path;

public final class SpeechEngines {
    private static volatile boolean quiet;

    private SpeechEngines() {}

    public static SpeechModel load(Path model) throws IOException {
        if (!quiet) {
            LibVosk.setLogLevel(LogLevel.WARNINGS);
            quiet = true;
        }
        return new VoskModel(new Model(model.toString()));
    }

    private record VoskModel(Model model) implements SpeechModel {
        @Override
        public SpeechEngine listen(float sampleRate, @Nullable String grammar) throws IOException {
            Recognizer recognizer = grammar == null ? new Recognizer(model, sampleRate) : new Recognizer(model, sampleRate, grammar);
            recognizer.setWords(true);
            return new VoskEngine(recognizer);
        }

        @Override
        public void close() {
            model.close();
        }
    }

    private record VoskEngine(Recognizer recognizer) implements SpeechEngine {
        @Override
        public boolean accept(short[] samples, int length) {
            return recognizer.acceptWaveForm(samples, length);
        }

        @Override
        public String result() {
            return recognizer.getResult();
        }

        @Override
        public String partial() {
            return recognizer.getPartialResult();
        }

        @Override
        public String finalResult() {
            return recognizer.getFinalResult();
        }

        @Override
        public void reset() {
            recognizer.reset();
        }

        @Override
        public void close() {
            recognizer.close();
        }
    }
}
