package dev.overgrown.birdsong.client.speech;

import dev.overgrown.birdsong.Birdsong;
import dev.overgrown.birdsong.speech.sound.Lexicon;
import dev.overgrown.birdsong.speech.sound.PhraseBook;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class SecondListen implements AutoCloseable {
    private final SpeechModel model;
    private final Lexicon lexicon;
    private final float rate;
    private final List<PhraseBook.Heard> heard = new ArrayList<>();

    private volatile List<PhraseBook.Entry> wanted = List.of();
    private List<PhraseBook.Entry> current = List.of();
    private @Nullable PhraseBook book;
    private @Nullable SpeechEngine engine;
    private long fed;

    SecondListen(SpeechModel model, Lexicon lexicon, float rate) {
        this.model = model;
        this.lexicon = lexicon;
        this.rate = rate;
    }

    void listenFor(List<PhraseBook.Entry> entries) {
        wanted = entries;
    }

    void refresh() {
        List<PhraseBook.Entry> next = wanted;
        if (next == current) return;
        current = next;
        close();
        book = PhraseBook.of(lexicon, next);
        if (book == null) return;
        try {
            engine = model.listen(rate, book.grammar());
            fed = 0L;
        } catch (Exception e) {
            book = null;
            Birdsong.LOGGER.warn("[Birdsong] This speech model can't listen for commands by sound, so they are matched by spelling.", e);
        }
    }

    boolean ready() {
        return engine != null;
    }

    boolean continues(String text) {
        return book != null && book.continues(text);
    }

    PhraseBook.Outcome find(short[] audio, int from, int to, List<PhraseBook.Heard> free) {
        if (engine == null || book == null || to <= from) return PhraseBook.Outcome.NOTHING;
        short[] samples = Arrays.copyOfRange(audio, from, to);
        float offset = -fed / rate;
        fed += samples.length;
        heard.clear();
        if (engine.accept(samples, samples.length)) VoskResults.words(engine.result(), offset, heard);
        VoskResults.words(engine.finalResult(), offset, heard);
        return book.find(heard, free);
    }

    @Override
    public void close() {
        SpeechEngine open = engine;
        engine = null;
        if (open != null) open.close();
    }
}
