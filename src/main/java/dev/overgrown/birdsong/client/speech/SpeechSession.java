package dev.overgrown.birdsong.client.speech;

import dev.overgrown.birdsong.speech.sound.Lexicon;
import dev.overgrown.birdsong.speech.sound.PhraseBook;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

final class SpeechSession implements AutoCloseable {
    interface Listener {
        void partial(String text);

        void heard(String words, PhraseBook.Outcome outcome, boolean bySound);

        void ended();
    }

    private static final int BUFFER_SECONDS = 12;
    private static final int LONGEST_SECONDS = 8;
    private static final int JOIN_SECONDS = 4;
    private static final long JOIN_GAP_NANOS = 900_000_000L;
    private static final long PARTIAL_INTERVAL_NANOS = 60_000_000L;

    private final SpeechEngine free;
    private final @Nullable SecondListen second;
    private final Listener listener;
    private final boolean instant;
    private final float rate;
    private final PauseMeter pause;
    private final short[] audio;
    private final List<PhraseBook.Heard> words = new ArrayList<>();

    private int length;
    private int segment;
    private long fed;
    private long origin;
    private long endedAt;
    private long nextPartial;
    private String lastPartial = "";
    private boolean undecided;

    SpeechSession(SpeechModel model, @Nullable Lexicon lexicon, float rate, boolean instant, Listener listener) throws Exception {
        this.free = model.listen(rate, null);
        this.second = lexicon == null ? null : new SecondListen(model, lexicon, rate);
        this.listener = listener;
        this.instant = instant;
        this.rate = rate;
        this.pause = new PauseMeter(rate);
        this.audio = new short[(int) (BUFFER_SECONDS * rate)];
    }

    float rate() {
        return rate;
    }

    void listenFor(List<PhraseBook.Entry> phrases) {
        if (second != null) second.listenFor(phrases);
    }

    void idle() {
        if (second != null) second.refresh();
    }

    void begin(long now) {
        idle();
        if (now - endedAt > JOIN_GAP_NANOS) forget();
        segment = length;
        lastPartial = "";
        nextPartial = 0L;
        undecided = false;
        free.reset();
        pause.restart();
    }

    void feed(short[] samples, int count, long now) {
        int taken = Math.min(count, audio.length - length);
        System.arraycopy(samples, 0, audio, length, taken);
        length += taken;
        fed += count;
        undecided = true;
        pause.push(samples, count);
        if (free.accept(samples, count)) {
            decide(free.result(), true);
            listener.ended();
        } else if (length - segment >= LONGEST_SECONDS * rate) {
            decide(free.finalResult(), true);
        } else if (instant && pause.paused()) {
            decide(free.finalResult(), false);
        } else if (instant && now >= nextPartial) {
            nextPartial = now + PARTIAL_INTERVAL_NANOS;
            String text = VoskResults.partial(free.partial());
            if (text.isEmpty() || text.equals(lastPartial)) return;
            lastPartial = text;
            listener.partial(text);
        }
    }

    void quiet() {
        if (instant && undecided && pause.spoke()) decide(free.finalResult(), false);
    }

    void end(long now) {
        if (undecided) decide(free.finalResult(), true);
        listener.ended();
        endedAt = now;
    }

    private void decide(String result, boolean last) {
        VoskResults.words(result, 0.0F, words);
        pause.restart();
        lastPartial = "";
        PhraseBook.Outcome outcome = second == null ? PhraseBook.Outcome.NOTHING : listenAgain();
        if (!last && !outcome.matches().isEmpty() && outcome.matches().stream().anyMatch(match -> second.continues(match.text()))) return;
        undecided = false;
        String text = text();
        if (!text.isEmpty()) listener.heard(text, outcome, second != null && second.ready());
        if (outcome.matches().isEmpty()) {
            keepRecent();
        } else {
            forget();
        }
    }

    private PhraseBook.Outcome listenAgain() {
        List<PhraseBook.Heard> fresh = since(segment);
        if (fresh.isEmpty()) return PhraseBook.Outcome.NOTHING;
        PhraseBook.Outcome alone = second.find(audio, segment, length, fresh);
        if (segment == 0 || !alone.matches().isEmpty()) return alone;
        float seam = segment / rate;
        PhraseBook.Outcome joined = second.find(audio, 0, length, since(0));
        List<PhraseBook.Match> across = joined.matches().stream().filter(match -> match.start() < seam && match.end() > seam).toList();
        return across.isEmpty() ? alone : new PhraseBook.Outcome(across, joined.nearest());
    }

    private List<PhraseBook.Heard> since(int from) {
        float start = (origin + from) / rate;
        List<PhraseBook.Heard> out = new ArrayList<>(words.size());
        for (PhraseBook.Heard word : words) {
            if (word.end() > start) out.add(new PhraseBook.Heard(word.word(), word.confidence(), word.start() - start, word.end() - start));
        }
        return out;
    }

    private String text() {
        StringBuilder out = new StringBuilder();
        for (PhraseBook.Heard word : since(segment)) {
            if (!out.isEmpty()) out.append(' ');
            out.append(word.word());
        }
        return out.toString();
    }

    private void keepRecent() {
        int keep = Math.min(length, (int) (JOIN_SECONDS * rate));
        int drop = length - keep;
        if (drop > 0) System.arraycopy(audio, drop, audio, 0, keep);
        length = keep;
        segment = keep;
        origin = fed - keep;
        float start = origin / rate;
        words.removeIf(word -> word.end() <= start);
    }

    private void forget() {
        length = 0;
        segment = 0;
        origin = fed;
        words.clear();
    }

    @Override
    public void close() {
        if (second != null) second.close();
        free.close();
    }
}
