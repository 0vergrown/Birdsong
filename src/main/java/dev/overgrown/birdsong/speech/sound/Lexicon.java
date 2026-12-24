package dev.overgrown.birdsong.speech.sound;

import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class Lexicon {
    private static final String ENGLISH_SOUNDS = "/assets/birdsong/speech/english_sounds.txt";
    private static final int FEWEST_ENGLISH_SOUNDS = 12_000;
    private static final int LONGEST_DERIVED_WORD = 9;
    private static final int LONGEST_DERIVED_SOUND = 5;

    private static final Map<Character, String> SIMILAR = Map.ofEntries(
        Map.entry('I', "iu"), Map.entry('i', "I"), Map.entry('E', "Ae"), Map.entry('A', "Ea"), Map.entry('a', "Ou"),
        Map.entry('O', "a"), Map.entry('u', "IUa"), Map.entry('U', "Wu"), Map.entry('W', "U"), Map.entry('e', "E"),
        Map.entry('o', "O"), Map.entry('R', "u"), Map.entry('X', "a"));

    private static final int SMALL_TALK_SOUNDS = 4;
    private static final float WORD_COST = 1.0F;
    private static final float SIMILAR_COST = 0.8F;

    private final ModelVocabulary vocabulary;
    private final Pronouncer reader;
    private final Map<String, String> wordBySound;
    private final Map<String, String> soundByWord;
    private final int longest;
    private final boolean guessed;

    private Lexicon(ModelVocabulary vocabulary, Pronouncer reader, Map<String, String> wordBySound,
                    Map<String, String> soundByWord, boolean guessed) {
        this.vocabulary = vocabulary;
        this.reader = reader;
        this.wordBySound = wordBySound;
        this.soundByWord = soundByWord;
        int longest = 1;
        for (String sound : wordBySound.keySet()) longest = Math.max(longest, sound.length());
        this.longest = longest;
        this.guessed = guessed;
    }

    public static @Nullable Lexicon load(Path model, @Nullable String language) throws IOException {
        return language == null || language.startsWith("en") ? english(model) : derived(model);
    }

    private static @Nullable Lexicon english(Path model) throws IOException {
        ModelVocabulary vocabulary = ModelVocabulary.read(model, null);
        if (vocabulary == null) return null;
        Map<String, String> wordBySound = new HashMap<>(1 << 15);
        Map<String, String> soundByWord = new HashMap<>(1 << 15);
        try (InputStream in = Lexicon.class.getResourceAsStream(ENGLISH_SOUNDS)) {
            if (in == null) throw new IOException("missing " + ENGLISH_SOUNDS);
            BufferedReader lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                String[] parts = line.split(" ");
                for (int i = 1; i < parts.length; i++) {
                    if (!vocabulary.contains(parts[i])) continue;
                    wordBySound.putIfAbsent(parts[0], parts[i]);
                    soundByWord.putIfAbsent(parts[i], parts[0]);
                }
            }
        }
        if (wordBySound.size() < FEWEST_ENGLISH_SOUNDS) return derived(model);
        return new Lexicon(vocabulary, Pronouncer.ENGLISH_READER, wordBySound, soundByWord, false);
    }

    private static @Nullable Lexicon derived(Path model) throws IOException {
        Map<String, String> wordBySound = new HashMap<>(1 << 15);
        Map<String, String> soundByWord = new HashMap<>(1 << 15);
        Map<String, Float> best = new HashMap<>(1 << 15);
        ModelVocabulary vocabulary = ModelVocabulary.read(model, (word, rarity) -> {
            if (word.isEmpty() || word.length() > LONGEST_DERIVED_WORD || !allLetters(word)) return;
            String sound = Pronouncer.PLAIN_READER.read(Words.fold(word));
            if (sound.isEmpty() || sound.length() > LONGEST_DERIVED_SOUND) return;
            soundByWord.put(word, sound);
            Float rival = best.get(sound);
            if (rival != null && rival <= rarity) return;
            best.put(sound, rarity);
            wordBySound.put(sound, word);
        });
        return vocabulary == null || wordBySound.isEmpty() ? null
            : new Lexicon(vocabulary, Pronouncer.PLAIN_READER, wordBySound, soundByWord, true);
    }

    private static boolean allLetters(String word) {
        for (int i = 0; i < word.length(); i++) {
            if (!Character.isLetter(word.charAt(i))) return false;
        }
        return true;
    }

    public boolean isGuessed() {
        return guessed;
    }

    public boolean knows(String word) {
        return vocabulary.contains(word);
    }

    public List<String> chatter(int count) {
        return vocabulary.commonest(count);
    }

    public boolean isFamiliar(String word) {
        return vocabulary.isFamiliar(word);
    }

    public boolean isEveryday(String word) {
        return vocabulary.isEveryday(word);
    }

    public boolean isSmallTalk(String text) {
        int sounds = 0;
        for (String word : Words.split(text)) {
            if (!isEveryday(word)) return false;
            sounds += soundOf(word).length();
        }
        return sounds <= SMALL_TALK_SOUNDS;
    }

    public boolean hasSoundOf(String word) {
        return soundByWord.containsKey(word);
    }

    public String soundOf(String word) {
        String known = soundByWord.get(word);
        return known != null ? known : reader.read(Words.fold(word));
    }

    public List<String> readings(String word, int limit) {
        return reader.readings(Words.fold(word), limit);
    }

    public @Nullable String spell(String sounds, Set<String> avoid) {
        int n = sounds.length();
        float[] cost = new float[n + 1];
        String[] words = new String[n + 1];
        int[] from = new int[n + 1];
        Arrays.fill(cost, Float.MAX_VALUE);
        cost[0] = 0.0F;
        for (int i = 0; i < n; i++) {
            if (cost[i] == Float.MAX_VALUE) continue;
            for (int j = i + 1; j <= n && j - i <= longest; j++) {
                String span = sounds.substring(i, j);
                String word = wordBySound.get(span);
                if (word != null && avoid.contains(word)) word = null;
                float total = cost[i] + WORD_COST;
                if (word == null) {
                    if (total + SIMILAR_COST >= cost[j]) continue;
                    word = similar(span, avoid);
                    if (word == null) continue;
                    total += SIMILAR_COST;
                }
                if (total >= cost[j]) continue;
                cost[j] = total;
                words[j] = word;
                from[j] = i;
            }
        }
        if (cost[n] == Float.MAX_VALUE) return null;
        String out = null;
        for (int at = n; at > 0; at = from[at]) out = out == null ? words[at] : words[at] + " " + out;
        return out;
    }

    private @Nullable String similar(String span, Set<String> avoid) {
        for (int i = 0; i < span.length(); i++) {
            String options = SIMILAR.get(span.charAt(i));
            if (options == null) continue;
            for (int k = 0; k < options.length(); k++) {
                String word = wordBySound.get(span.substring(0, i) + options.charAt(k) + span.substring(i + 1));
                if (word != null && !avoid.contains(word)) return word;
            }
        }
        return null;
    }
}
