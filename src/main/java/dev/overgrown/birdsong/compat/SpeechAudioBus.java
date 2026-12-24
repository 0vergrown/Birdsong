package dev.overgrown.birdsong.compat;

import org.jetbrains.annotations.Nullable;

import java.util.concurrent.locks.LockSupport;

public final class SpeechAudioBus {
    private static final int CAPACITY = 1 << 17;
    private static final int MASK = CAPACITY - 1;
    private static final long HANDOVER_NANOS = 1_000_000_000L;
    private static final short[] RING = new short[CAPACITY];

    private static volatile long written;
    private static volatile long consumed;
    private static volatile float sampleRate = 48000.0F;
    private static volatile @Nullable Thread reader;
    private static @Nullable Object writer;
    private static long lastWrite;

    private SpeechAudioBus() {}

    public static boolean isListening() {
        return reader != null;
    }

    public static float sampleRate() {
        return sampleRate;
    }

    public static void open(Thread consumer) {
        consumed = written;
        reader = consumer;
    }

    public static void close(Thread consumer) {
        if (reader == consumer) reader = null;
    }

    public static synchronized void write(Object source, short[] pcm, float rate) {
        Thread consumer = reader;
        int length = pcm.length;
        if (consumer == null || length == 0) return;
        long now = System.nanoTime();
        if (writer != source) {
            if (writer != null && now - lastWrite < HANDOVER_NANOS) return;
            writer = source;
        }
        lastWrite = now;
        long head = written;
        if (length > CAPACITY - (head - consumed)) return;
        if (rate > 0.0F) sampleRate = rate;
        int start = (int) (head & MASK);
        int first = Math.min(length, CAPACITY - start);
        System.arraycopy(pcm, 0, RING, start, first);
        if (first < length) System.arraycopy(pcm, first, RING, 0, length - first);
        written = head + length;
        LockSupport.unpark(consumer);
    }

    public static int read(short[] out, long waitNanos) {
        long tail = consumed;
        long available = written - tail;
        if (available <= 0) {
            LockSupport.parkNanos(waitNanos);
            available = written - tail;
            if (available <= 0) return 0;
        }
        int count = (int) Math.min(available, out.length);
        int start = (int) (tail & MASK);
        int first = Math.min(count, CAPACITY - start);
        System.arraycopy(RING, start, out, 0, first);
        if (first < count) System.arraycopy(RING, 0, out, first, count - first);
        consumed = tail + count;
        return count;
    }
}
