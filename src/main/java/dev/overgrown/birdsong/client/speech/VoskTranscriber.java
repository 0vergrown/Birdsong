package dev.overgrown.birdsong.client.speech;

import dev.overgrown.birdsong.Birdsong;
import dev.overgrown.birdsong.compat.SpeechAudioBus;
import dev.overgrown.birdsong.speech.sound.Lexicon;
import dev.overgrown.birdsong.speech.sound.PhraseBook;
import org.jetbrains.annotations.Nullable;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

public final class VoskTranscriber {
    public enum Source { MICROPHONE, VOICE_CHAT }

    private static final float MICROPHONE_RATE = 16000.0F;
    private static final AudioFormat FORMAT = new AudioFormat(MICROPHONE_RATE, 16, 1, true, false);
    private static final long PAUSE_NANOS = 180_000_000L;
    private static final long UTTERANCE_GAP_NANOS = 350_000_000L;
    private static final long BUS_WAIT_NANOS = 60_000_000L;
    private static final int CHUNK_SAMPLES = 512;

    private final Path model;
    private final @Nullable String language;
    private final String deviceHint;
    private final Source source;
    private final boolean pushToTalk;
    private final boolean instant;
    private final SpeechSession.Listener listener;

    private @Nullable Thread thread;
    private volatile boolean running;
    private volatile boolean listening;
    private volatile boolean failed;
    private volatile boolean silentCapture;
    private volatile @Nullable String failure;
    private volatile @Nullable Lexicon lexicon;
    private volatile List<PhraseBook.Entry> phrases = List.of();

    VoskTranscriber(Path model, @Nullable String language, String deviceHint, Source source, boolean pushToTalk,
                    boolean instant, SpeechSession.Listener listener) {
        this.model = model;
        this.language = language;
        this.deviceHint = deviceHint == null ? "" : deviceHint;
        this.source = source;
        this.pushToTalk = pushToTalk;
        this.instant = instant;
        this.listener = listener;
    }

    public Source source() {
        return source;
    }

    public void start() {
        if (running) return;
        running = true;
        Thread worker = new Thread(this::run, "Birdsong-Speech");
        worker.setDaemon(true);
        worker.setPriority(Thread.NORM_PRIORITY - 1);
        thread = worker;
        worker.start();
    }

    public void stop() {
        running = false;
        listening = false;
        Thread worker = thread;
        if (worker != null) worker.interrupt();
        thread = null;
    }

    public void setListening(boolean value) {
        listening = value;
    }

    public void listenFor(List<PhraseBook.Entry> entries) {
        phrases = entries;
    }

    public boolean matchesBySound() {
        return lexicon != null;
    }

    public boolean isSmallTalk(String words) {
        Lexicon known = lexicon;
        return known != null && known.isSmallTalk(words);
    }

    public boolean hasFailed() {
        return failed;
    }

    public String failure() {
        String message = failure;
        return message == null ? "unknown error" : message;
    }

    public boolean consumeSilentCapture() {
        if (!silentCapture) return false;
        silentCapture = false;
        return true;
    }

    private void run() {
        try (SpeechModel loaded = SpeechEngines.load(model)) {
            Lexicon known = readLexicon();
            lexicon = known;
            Birdsong.LOGGER.info("[Birdsong] Speech recognition started ({}, {}, matching commands by {}).", model.getFileName(),
                source == Source.VOICE_CHAT ? "voice chat" : pushToTalk ? "microphone, push to talk" : "microphone",
                known == null ? "spelling" : "sound");
            if (source == Source.VOICE_CHAT) {
                runVoiceChat(loaded, known);
                return;
            }
            logDevices();
            try (SpeechSession session = new SpeechSession(loaded, known, MICROPHONE_RATE, instant, listener)) {
                if (pushToTalk) {
                    runPushToTalk(session);
                } else {
                    runOpenMicrophone(session);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            Throwable root = t;
            while (root.getCause() != null && root.getMessage() == null) root = root.getCause();
            failure = root.getClass().getSimpleName() + (root.getMessage() == null ? "" : ": " + root.getMessage());
            failed = true;
            Birdsong.LOGGER.error("[Birdsong] Speech recognition stopped", t);
        }
    }

    private @Nullable Lexicon readLexicon() {
        try {
            return Lexicon.load(model, language);
        } catch (Exception e) {
            Birdsong.LOGGER.warn("[Birdsong] Could not read the word list of {}, so commands are matched by spelling: {}",
                model.getFileName(), e.toString());
            return null;
        }
    }

    private void runVoiceChat(SpeechModel loaded, @Nullable Lexicon known) throws Exception {
        Thread self = Thread.currentThread();
        SpeechAudioBus.open(self);
        SpeechSession session = null;
        try {
            session = new SpeechSession(loaded, known, SpeechAudioBus.sampleRate(), instant, listener);
            short[] buffer = new short[4800];
            boolean speaking = false;
            long lastAudio = 0L;
            while (running) {
                session.listenFor(phrases);
                if (!speaking) session.idle();
                int read = SpeechAudioBus.read(buffer, BUS_WAIT_NANOS);
                long now = System.nanoTime();
                if (read == 0) {
                    if (!speaking) continue;
                    if (now - lastAudio >= UTTERANCE_GAP_NANOS) {
                        speaking = false;
                        session.end(now);
                    } else if (now - lastAudio >= PAUSE_NANOS) {
                        session.quiet();
                    }
                    continue;
                }
                if (!speaking) {
                    speaking = true;
                    if (session.rate() != SpeechAudioBus.sampleRate()) {
                        session.close();
                        session = new SpeechSession(loaded, known, SpeechAudioBus.sampleRate(), instant, listener);
                        session.listenFor(phrases);
                    }
                    session.begin(now);
                }
                lastAudio = now;
                session.feed(buffer, read, now);
            }
        } finally {
            SpeechAudioBus.close(self);
            if (session != null) session.close();
        }
    }

    private void runPushToTalk(SpeechSession session) throws LineUnavailableException, InterruptedException {
        byte[] bytes = new byte[CHUNK_SAMPLES * 2];
        short[] samples = new short[CHUNK_SAMPLES];
        TargetDataLine line = null;
        long captured = 0L;
        try {
            while (running) {
                if (!listening) {
                    if (line != null) {
                        captured += drain(line, session, bytes, samples);
                        closeLine(line);
                        line = null;
                        if (captured == 0L) {
                            silentCapture = true;
                            Birdsong.LOGGER.warn("[Birdsong] The microphone delivered no audio; another program may hold it.");
                        }
                        session.end(System.nanoTime());
                        captured = 0L;
                    }
                    session.listenFor(phrases);
                    session.idle();
                    Thread.sleep(20L);
                    continue;
                }
                if (line == null) {
                    line = openLine();
                    session.begin(System.nanoTime());
                    captured = 0L;
                    line.start();
                }
                int read = line.read(bytes, 0, bytes.length);
                if (read <= 0) continue;
                captured += read;
                session.feed(samples, decode(bytes, read, samples), System.nanoTime());
            }
        } finally {
            if (line != null) closeLine(line);
        }
    }

    private void runOpenMicrophone(SpeechSession session) throws LineUnavailableException, InterruptedException {
        EnergyGate gate = new EnergyGate();
        byte[] bytes = new byte[EnergyGate.FRAME * 2];
        short[] frame = new short[EnergyGate.FRAME];
        EnergyGate.Sink sink = new EnergyGate.Sink() {
            @Override
            public void speechStarted() {
                session.begin(System.nanoTime());
            }

            @Override
            public void audio(short[] samples, int length) {
                session.feed(samples, length, System.nanoTime());
            }

            @Override
            public void speechEnded() {
                session.end(System.nanoTime());
            }
        };
        TargetDataLine line = null;
        try {
            while (running) {
                if (!gate.speaking()) {
                    session.listenFor(phrases);
                    session.idle();
                }
                if (!listening) {
                    if (line != null) {
                        closeLine(line);
                        line = null;
                        if (gate.speaking()) session.end(System.nanoTime());
                        gate.reset();
                    }
                    Thread.sleep(50L);
                    continue;
                }
                if (line == null) {
                    line = openLine();
                    line.start();
                    gate.reset();
                }
                int read = 0;
                while (read < bytes.length && running && listening) {
                    int got = line.read(bytes, read, bytes.length - read);
                    if (got <= 0) break;
                    read += got;
                }
                if (read < bytes.length) continue;
                decode(bytes, read, frame);
                gate.push(frame, sink);
            }
        } finally {
            if (line != null) closeLine(line);
        }
    }

    private static int decode(byte[] bytes, int length, short[] samples) {
        int count = length / 2;
        for (int i = 0; i < count; i++) {
            samples[i] = (short) ((bytes[2 * i] & 0xFF) | (bytes[2 * i + 1] << 8));
        }
        return count;
    }

    private long drain(TargetDataLine line, SpeechSession session, byte[] bytes, short[] samples) {
        long total = 0L;
        for (int guard = 0; guard < 128; guard++) {
            int available = Math.min(line.available(), bytes.length);
            int chunk = available - (available & 1);
            if (chunk <= 0) return total;
            int read = line.read(bytes, 0, chunk);
            if (read <= 0) return total;
            total += read;
            session.feed(samples, decode(bytes, read, samples), System.nanoTime());
        }
        return total;
    }

    private TargetDataLine openLine() throws LineUnavailableException {
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, FORMAT);
        if (!deviceHint.isBlank()) {
            String want = deviceHint.toLowerCase(Locale.ROOT);
            for (Mixer.Info mixerInfo : AudioSystem.getMixerInfo()) {
                if (!mixerInfo.getName().toLowerCase(Locale.ROOT).contains(want)) continue;
                Mixer mixer = AudioSystem.getMixer(mixerInfo);
                if (!mixer.isLineSupported(info)) continue;
                TargetDataLine picked = (TargetDataLine) mixer.getLine(info);
                picked.open(FORMAT);
                return picked;
            }
            Birdsong.LOGGER.warn("[Birdsong] No recording device matched \"{}\"; using the system default.", deviceHint);
        }
        if (!AudioSystem.isLineSupported(info)) {
            throw new LineUnavailableException("no recording device supports 16 kHz mono 16-bit capture");
        }
        TargetDataLine picked = (TargetDataLine) AudioSystem.getLine(info);
        picked.open(FORMAT);
        return picked;
    }

    private static void closeLine(TargetDataLine line) {
        line.stop();
        line.close();
    }

    private void logDevices() {
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, FORMAT);
        StringBuilder found = new StringBuilder();
        for (Mixer.Info mixerInfo : AudioSystem.getMixerInfo()) {
            if (!AudioSystem.getMixer(mixerInfo).isLineSupported(info)) continue;
            if (!found.isEmpty()) found.append(" | ");
            found.append(mixerInfo.getName());
        }
        Birdsong.LOGGER.info("[Birdsong] Recording devices: {}", found.isEmpty() ? "(none)" : found);
    }
}
