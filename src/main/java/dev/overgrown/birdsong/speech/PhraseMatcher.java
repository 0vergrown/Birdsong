package dev.overgrown.birdsong.speech;

import dev.overgrown.birdsong.speech.sound.Words;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;

public final class PhraseMatcher {
    public static final PhraseMatcher EMPTY = new PhraseMatcher(new Phrase[0]);

    private static final int FUZZY_MIN_LENGTH = 5;
    private static final float PHONETIC_WEIGHT = 0.5F;
    private static final float TIE = 0.001F;

    private record Phrase(String text, String key, @Nullable String soundex) {}

    public record Transcript(String raw, String[] words) {}

    public record Found(String text, String key, float score, int from, int to) {
        public boolean beats(Found other) {
            if (other.to <= from || to <= other.from) return false;
            if (key.length() > other.key.length() && key.contains(other.key)) return from <= other.from && to >= other.to;
            return score < other.score - TIE;
        }
    }

    private final Phrase[] phrases;

    private PhraseMatcher(Phrase[] phrases) {
        this.phrases = phrases;
    }

    public static PhraseMatcher of(Optional<String> message, List<String> messages) {
        List<Phrase> built = new ArrayList<>(messages.size() + 1);
        message.ifPresent(text -> add(built, text));
        for (String text : messages) add(built, text);
        return built.isEmpty() ? EMPTY : new PhraseMatcher(built.toArray(new Phrase[0]));
    }

    private static void add(List<Phrase> out, String text) {
        String key = key(text);
        if (!key.isEmpty()) out.add(new Phrase(text, key, soundex(key)));
    }

    public static String key(String text) {
        return String.join("", words(text));
    }

    public static Transcript transcript(String text) {
        return new Transcript(text, words(text));
    }

    private static String[] words(String text) {
        String[] words = Words.split(text);
        for (int i = 0; i < words.length; i++) words[i] = Words.fold(words[i]);
        return words;
    }

    public boolean isEmpty() {
        return phrases.length == 0;
    }

    public void forEach(BiConsumer<String, String> textAndKey) {
        for (Phrase phrase : phrases) textAndKey.accept(phrase.text(), phrase.key());
    }

    public boolean has(String text) {
        for (Phrase phrase : phrases) {
            if (phrase.text().equals(text)) return true;
        }
        return false;
    }

    public @Nullable Found find(Transcript transcript, float tolerance, boolean fuzzy) {
        String[] words = transcript.words();
        if (words.length == 0) return null;
        for (Phrase phrase : phrases) {
            Found exact = exact(words, phrase);
            if (exact != null) return exact;
        }
        if (!fuzzy || tolerance <= 0.0F) return null;
        Found best = null;
        StringBuilder window = new StringBuilder(32);
        for (Phrase phrase : phrases) {
            if (phrase.key().length() < FUZZY_MIN_LENGTH) continue;
            Found near = near(words, phrase, tolerance, window);
            if (near != null && (best == null || near.score() < best.score())) best = near;
        }
        return best;
    }

    private static @Nullable Found exact(String[] words, Phrase phrase) {
        String key = phrase.key();
        int keyLength = key.length();
        for (int i = 0; i < words.length; i++) {
            int offset = 0;
            for (int j = i; j < words.length; j++) {
                String word = words[j];
                if (offset + word.length() > keyLength || !key.startsWith(word, offset)) break;
                offset += word.length();
                if (offset == keyLength) return new Found(phrase.text(), key, 0.0F, i, j + 1);
            }
        }
        return null;
    }

    private static @Nullable Found near(String[] words, Phrase phrase, float tolerance, StringBuilder window) {
        String key = phrase.key();
        Found best = null;
        for (int i = 0; i < words.length; i++) {
            window.setLength(0);
            for (int j = i; j < words.length; j++) {
                window.append(words[j]);
                int length = window.length();
                int longest = Math.max(length, key.length());
                int allowed = Math.max(2, longest / 4);
                if (length > key.length() + allowed) break;
                if (key.length() - length > allowed) continue;
                float score = (float) levenshtein(window, key) / longest;
                if (phrase.soundex() != null && phrase.soundex().equals(soundex(window))) score *= PHONETIC_WEIGHT;
                if (score <= tolerance && (best == null || score < best.score())) {
                    best = new Found(phrase.text(), key, score, i, j + 1);
                }
            }
        }
        return best;
    }

    private static int levenshtein(CharSequence a, String b) {
        int n = b.length();
        int[] previous = new int[n + 1];
        int[] current = new int[n + 1];
        for (int j = 0; j <= n; j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= n; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[n];
    }

    private static @Nullable String soundex(CharSequence word) {
        int length = word.length();
        if (length == 0) return null;
        for (int i = 0; i < length; i++) {
            char c = word.charAt(i);
            if (c < 'a' || c > 'z') return null;
        }
        char[] code = {Character.toUpperCase(word.charAt(0)), '0', '0', '0'};
        int filled = 1;
        char last = soundexDigit(word.charAt(0));
        for (int i = 1; i < length && filled < 4; i++) {
            char c = word.charAt(i);
            char digit = soundexDigit(c);
            if (digit == '0') {
                if (c != 'h' && c != 'w') last = '0';
                continue;
            }
            if (digit != last) code[filled++] = digit;
            last = digit;
        }
        return new String(code);
    }

    private static char soundexDigit(char c) {
        return switch (c) {
            case 'b', 'f', 'p', 'v' -> '1';
            case 'c', 'g', 'j', 'k', 'q', 's', 'x', 'z' -> '2';
            case 'd', 't' -> '3';
            case 'l' -> '4';
            case 'm', 'n' -> '5';
            case 'r' -> '6';
            default -> '0';
        };
    }
}
