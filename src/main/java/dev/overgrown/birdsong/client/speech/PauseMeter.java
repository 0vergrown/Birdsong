package dev.overgrown.birdsong.client.speech;

final class PauseMeter {
    private static final int FRAMES_PER_SECOND = 50;
    private static final int PAUSE_FRAMES = 9;
    private static final int SPEECH_FRAMES = 6;
    private static final double SILENCE = 0.0015;
    private static final double BELOW_PEAK = 0.05;
    private static final double PEAK_FADE = 0.998;

    private final int frame;
    private long energy;
    private int filled;
    private double peak;
    private int voiced;
    private int quiet;

    PauseMeter(float sampleRate) {
        this.frame = Math.max(1, Math.round(sampleRate / FRAMES_PER_SECOND));
    }

    void push(short[] samples, int length) {
        for (int i = 0; i < length; i++) {
            int sample = samples[i];
            energy += (long) sample * sample;
            if (++filled == frame) closeFrame();
        }
    }

    private void closeFrame() {
        double level = Math.sqrt(energy / (double) frame) / 32768.0;
        energy = 0L;
        filled = 0;
        peak = Math.max(level, peak * PEAK_FADE);
        if (level > Math.max(SILENCE, peak * BELOW_PEAK)) {
            voiced++;
            quiet = 0;
        } else {
            quiet++;
        }
    }

    boolean spoke() {
        return voiced >= SPEECH_FRAMES;
    }

    boolean paused() {
        return quiet >= PAUSE_FRAMES && voiced >= SPEECH_FRAMES;
    }

    void restart() {
        voiced = 0;
        quiet = 0;
        energy = 0L;
        filled = 0;
    }
}
