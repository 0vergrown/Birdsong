package dev.overgrown.birdsong.speech.sound;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class PhraseBook {
    private static final String UNKNOWN = "[unk]";
    private static final int READINGS = 8;
    private static final int FEWEST_FORMS = 4;
    private static final int CHATTER = 200;
    private static final int LONGEST_WINDOW = 40;

    private static final float CLEAR_WORDS = 0.45F;
    private static final float CLEAR_FROM = 0.5F;
    private static final float RARE_WORDS = 0.7F;
    private static final float UNLIKE = 0.4F;
    private static final float KNOWN_PHRASE = 2.5F;
    private static final float OTHER_SPEECH = 0.14F;
    private static final float OTHER_SPEECH_SECONDS = 2.0F;
    private static final float LENGTH_CREDIT = 0.15F;
    private static final int SHORT_PHRASE = 6;
    private static final int LONG_PHRASE = 14;

    private static final float SHARED_SPEECH = 0.35F;
    private static final float SAME_SPOT = 0.2F;
    private static final float TIE = 0.001F;
    private static final float NEARLY = 0.35F;
    private static final float ABOUT_AS_GOOD = 0.15F;

    private static final float MOST_OF_MATCH = 0.5F;
    private static final float SAME_SOUNDS = 0.15F;
    private static final float HEARD_LONGER_WORD = 0.35F;
    private static final float HEARD_WORD_ENDING = 0.6F;
    private static final int SHORT_WORD = 5;

    public record Entry(String text, float tolerance, List<String> taught) {}

    public record Heard(String word, float confidence, float start, float end) {}

    public record Match(String text, float score, float start, float end) {}

    public record Outcome(List<Match> matches, @Nullable Match nearest) {
        public static final Outcome NOTHING = new Outcome(List.of(), null);
    }

    private record Phrase(String text, String words, float limit, float credit, float trust, boolean commonWord, String[] sounds) {}

    private record Choice(String form, String sound) {}

    private final Lexicon lexicon;
    private final Phrase[] phrases;
    private final Map<String, String> soundByWord;
    private final Map<String, Set<String>> longerByText;
    private final String grammar;
    private final int longestSound;

    private PhraseBook(Lexicon lexicon, List<Phrase> phrases, Map<String, String> soundByWord, String grammar) {
        this.lexicon = lexicon;
        this.phrases = phrases.toArray(new Phrase[0]);
        this.soundByWord = soundByWord;
        this.longerByText = longerByText(phrases);
        this.grammar = grammar;
        int longest = 0;
        for (Phrase phrase : phrases) {
            for (String sound : phrase.sounds()) longest = Math.max(longest, sound.length());
        }
        this.longestSound = longest;
    }

    private static Map<String, Set<String>> longerByText(List<Phrase> phrases) {
        Map<String, Set<String>> out = new HashMap<>();
        for (Phrase phrase : phrases) {
            String inside = " " + phrase.words() + " ";
            for (Phrase other : phrases) {
                if (other.words().length() > phrase.words().length() && (" " + other.words() + " ").contains(inside)) {
                    out.computeIfAbsent(phrase.text(), key -> new HashSet<>()).add(other.text());
                }
            }
        }
        return out;
    }

    public static @Nullable PhraseBook of(Lexicon lexicon, Collection<Entry> entries) {
        List<Phrase> phrases = new ArrayList<>(entries.size());
        Set<String> forms = new LinkedHashSet<>();
        Map<String, String> soundByWord = new HashMap<>();
        for (Entry entry : entries) {
            String[] words = Words.split(entry.text());
            if (words.length == 0 || entry.tolerance() <= 0.0F) continue;
            Phrase phrase = read(lexicon, entry, words, forms, soundByWord);
            if (phrase != null) phrases.add(phrase);
        }
        if (phrases.isEmpty()) return null;
        forms.addAll(lexicon.chatter(CHATTER));
        forms.add(UNKNOWN);
        return new PhraseBook(lexicon, phrases, soundByWord, grammar(forms));
    }

    private static @Nullable Phrase read(Lexicon lexicon, Entry entry, String[] words, Set<String> forms, Map<String, String> soundByWord) {
        List<List<Choice>> options = new ArrayList<>(words.length);
        int most = 0;
        boolean known = true;
        for (String word : words) {
            List<Choice> choices = choices(lexicon, word, soundByWord);
            if (choices.isEmpty()) return null;
            most = Math.max(most, choices.size());
            options.add(choices);
            known &= lexicon.isFamiliar(word);
        }
        Set<String> sounds = new LinkedHashSet<>();
        Set<String> written = new LinkedHashSet<>();
        for (int k = 0; k < most; k++) {
            StringBuilder form = new StringBuilder();
            StringBuilder sound = new StringBuilder();
            for (List<Choice> choices : options) {
                Choice choice = choices.get(k % choices.size());
                if (!form.isEmpty()) form.append(' ');
                form.append(choice.form());
                sound.append(choice.sound());
            }
            forms.add(form.toString());
            sounds.add(sound.toString());
            written.add(soundOf(lexicon, soundByWord, form.toString().split(" ")));
        }
        int size = sounds.iterator().next().length();
        sounds.addAll(written);
        for (String taught : entry.taught()) {
            String[] parts = Words.split(taught);
            if (parts.length == 0 || !Arrays.stream(parts).allMatch(lexicon::knows)) continue;
            forms.add(String.join(" ", parts));
            sounds.add(soundOf(lexicon, soundByWord, parts));
        }
        float credit = LENGTH_CREDIT * (Math.min(size, LONG_PHRASE) - SHORT_PHRASE) / (LONG_PHRASE - SHORT_PHRASE);
        return new Phrase(entry.text(), String.join(" ", words), entry.tolerance(), credit, known ? KNOWN_PHRASE : 1.0F,
            known && words.length == 1, sounds.toArray(new String[0]));
    }

    private static List<Choice> choices(Lexicon lexicon, String word, Map<String, String> soundByWord) {
        List<Choice> choices = new ArrayList<>(READINGS + 1);
        if (lexicon.knows(word)) {
            String sound = lexicon.soundOf(word);
            if (!sound.isEmpty()) {
                soundByWord.put(word, sound);
                choices.add(new Choice(word, sound));
            }
        }
        if (lexicon.hasSoundOf(word)) return choices;
        List<String> readings = lexicon.readings(word, READINGS);
        Set<String> forms = new HashSet<>();
        for (String sound : readings) {
            String spelled = lexicon.spell(sound, Set.of());
            if (spelled == null) continue;
            forms.add(spelled);
            choices.add(new Choice(spelled, sound));
        }
        if (forms.size() < FEWEST_FORMS) vary(lexicon, choices);
        if (!lexicon.isGuessed()) return choices;
        for (int i = 0, n = choices.size(); i < n && choices.size() <= READINGS; i++) {
            Choice first = choices.get(i);
            String spelled = lexicon.spell(first.sound(), Set.of(first.form().split(" ")));
            if (spelled != null) choices.add(new Choice(spelled, first.sound()));
        }
        return choices;
    }

    private static void vary(Lexicon lexicon, List<Choice> choices) {
        Set<String> used = new HashSet<>();
        for (int i = 0; i < choices.size(); i++) {
            Choice choice = choices.get(i);
            if (used.add(choice.form())) continue;
            String another = lexicon.spell(choice.sound(), Set.of(choice.form().split(" ")));
            if (another != null) choices.set(i, new Choice(another, choice.sound()));
        }
    }

    private static String soundOf(Lexicon lexicon, Map<String, String> soundByWord, String[] words) {
        StringBuilder out = new StringBuilder();
        for (String word : words) {
            String known = soundByWord.get(word);
            out.append(known != null ? known : lexicon.soundOf(word));
        }
        return out.toString();
    }

    private static String grammar(Collection<String> forms) {
        StringBuilder out = new StringBuilder(forms.size() * 14).append('[');
        for (String form : forms) {
            if (out.length() > 1) out.append(',');
            out.append('"').append(form).append('"');
        }
        return out.append(']').toString();
    }

    public String grammar() {
        return grammar;
    }

    public boolean continues(String text) {
        String start = String.join(" ", Words.split(text)) + " ";
        for (Phrase phrase : phrases) {
            if (phrase.words().startsWith(start)) return true;
        }
        return false;
    }

    private String soundOf(String word) {
        String known = soundByWord.get(word);
        return known != null ? known : lexicon.soundOf(word);
    }

    public Outcome find(List<Heard> constrained, List<Heard> free) {
        int n = constrained.size();
        if (n == 0) return Outcome.NOTHING;
        String[] sounds = new String[n];
        for (int i = 0; i < n; i++) {
            String word = constrained.get(i).word();
            sounds[i] = word.equals(UNKNOWN) ? null : soundOf(word);
        }
        float[] row = new float[longestSound + 1];
        StringBuilder window = new StringBuilder(longestSound + 16);
        StringBuilder other = new StringBuilder(LONGEST_WINDOW * 2);
        int widest = Math.min(LONGEST_WINDOW, longestSound + longestSound / 3 + 2);
        List<Match> found = new ArrayList<>(4);
        Match nearest = null;
        float missed = NEARLY;
        for (int i = 0; i < n; i++) {
            window.setLength(0);
            for (int j = i; j < n && sounds[j] != null; j++) {
                window.append(sounds[j]);
                if (window.length() > widest) break;
                float start = constrained.get(i).start();
                float end = constrained.get(j).end();
                float outside = -1.0F;
                float clear = 0.0F;
                for (Phrase phrase : phrases) {
                    float distance = nearest(window, phrase, row, true);
                    if (distance - phrase.credit() - phrase.limit() >= missed) continue;
                    if (outside < 0.0F) {
                        outside = outside(free, start, end);
                        clear = clear(free, start, end, other);
                    }
                    float score = distance - phrase.credit() + outside;
                    if (clear > 0.0F && !other.isEmpty()) {
                        score += clear * phrase.trust() * Math.min(1.0F, nearest(other, phrase, row, false) / UNLIKE);
                    }
                    if (score - phrase.limit() < missed) {
                        missed = score - phrase.limit();
                        nearest = new Match(phrase.text(), score, start, end);
                    }
                    if (score <= phrase.limit() && !(phrase.commonWord() && insideLongerWord(free, start, end, phrase, row))) {
                        found.add(new Match(phrase.text(), score, start, end));
                    }
                    missed = Math.max(missed, 0.0F);
                }
            }
        }
        return new Outcome(apart(found), nearest);
    }

    private static float nearest(StringBuilder heard, Phrase phrase, float[] row, boolean similarLength) {
        float best = 1.0F;
        int length = heard.length();
        for (String sound : phrase.sounds()) {
            if (similarLength && Math.abs(sound.length() - length) > Math.max(2, sound.length() / 3)) continue;
            best = Math.min(best, Sounds.distance(heard, sound, row));
            if (best == 0.0F) break;
        }
        return best;
    }

    private boolean insideLongerWord(List<Heard> free, float start, float end, Phrase phrase, float[] row) {
        for (Heard word : free) {
            if (word.confidence() < HEARD_LONGER_WORD) continue;
            if (Math.min(word.end(), end) - Math.max(word.start(), start) < MOST_OF_MATCH * (end - start)) continue;
            String longer = soundOf(word.word());
            if (Arrays.asList(phrase.sounds()).contains(longer)) continue;
            int at = word.word().indexOf(phrase.words());
            if (at >= 0 && isLonger(word, word.word().length() - phrase.words().length(), at, phrase)) return true;
            for (String sound : phrase.sounds()) {
                int extra = longer.length() - sound.length();
                for (int i = 0; i <= extra; i++) {
                    if (isLonger(word, extra, i, phrase) && Sounds.distance(longer.substring(i, i + sound.length()), sound, row) <= SAME_SOUNDS) return true;
                }
            }
        }
        return false;
    }

    private static boolean isLonger(Heard word, int extra, int at, Phrase phrase) {
        return extra > 1 || extra == 1 && at == 0 && phrase.words().length() < SHORT_WORD && word.confidence() >= HEARD_WORD_ENDING;
    }

    private static boolean shares(Heard word, float start, float end) {
        return Math.min(word.end(), end) - Math.max(word.start(), start) > SHARED_SPEECH * (word.end() - word.start());
    }

    private static float outside(List<Heard> free, float start, float end) {
        float seconds = 0.0F;
        for (Heard word : free) {
            if (!shares(word, start, end)) seconds += word.end() - word.start();
        }
        return OTHER_SPEECH * Math.min(seconds, OTHER_SPEECH_SECONDS);
    }

    private float clear(List<Heard> free, float start, float end, StringBuilder sounds) {
        float seconds = 0.0F;
        float clear = 0.0F;
        sounds.setLength(0);
        for (Heard word : free) {
            if (!shares(word, start, end)) continue;
            float length = word.end() - word.start();
            seconds += length;
            clear += length * word.confidence() * (lexicon.isEveryday(word.word()) ? 1.0F : RARE_WORDS);
            if (sounds.length() < LONGEST_WINDOW) sounds.append(soundOf(word.word()));
        }
        return seconds > 0.0F ? CLEAR_WORDS * Math.max(0.0F, clear / seconds - CLEAR_FROM) : 0.0F;
    }

    private List<Match> apart(List<Match> found) {
        if (found.size() < 2) return found;
        if (!longerByText.isEmpty()) found = withoutPartsOfLonger(found);
        found.sort(Comparator.comparingDouble(Match::score).thenComparing(Comparator.comparingDouble((Match m) -> m.end() - m.start()).reversed()));
        List<Match> kept = new ArrayList<>(2);
        for (Match match : found) {
            boolean beaten = false;
            for (Match other : kept) {
                if (!sameSpot(match, other)) continue;
                if (match.score() - other.score() > TIE || match.text().equals(other.text())) {
                    beaten = true;
                    break;
                }
            }
            if (!beaten) kept.add(match);
        }
        return kept;
    }

    private List<Match> withoutPartsOfLonger(List<Match> found) {
        List<Match> kept = new ArrayList<>(found.size());
        for (Match match : found) {
            Set<String> longer = longerByText.getOrDefault(match.text(), Set.of());
            boolean part = false;
            for (int i = 0, n = longer.isEmpty() ? 0 : found.size(); i < n && !part; i++) {
                Match other = found.get(i);
                part = longer.contains(other.text()) && other.score() - match.score() <= ABOUT_AS_GOOD && sameSpot(match, other);
            }
            if (!part) kept.add(match);
        }
        return kept;
    }

    private static boolean sameSpot(Match a, Match b) {
        float shared = Math.min(a.end(), b.end()) - Math.max(a.start(), b.start());
        return shared > SAME_SPOT * Math.min(a.end() - a.start(), b.end() - b.start());
    }
}
