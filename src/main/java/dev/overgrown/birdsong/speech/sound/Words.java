package dev.overgrown.birdsong.speech.sound;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class Words {
    private static final String[] NONE = new String[0];

    private static final Map<Character, String> LATIN = letters(
        "ßss", "æae", "œoe", "øo", "đd", "ðd", "łl", "þth", "ıi", "əe",
        "аa", "бb", "вv", "гg", "дd", "еe", "ёyo", "жzh", "зz", "иi", "йy", "кk", "лl", "мm", "нn", "оo", "пp", "рr", "сs",
        "тt", "уu", "фf", "хh", "цts", "чch", "шsh", "щsh", "ъ", "ыi", "ь", "эe", "юyu", "яya",
        "іi", "їyi", "єye", "ґg", "ўw", "әa", "ғg", "қk", "ңng", "өo", "ұu", "үu", "һh",
        "αa", "βv", "γg", "δd", "εe", "ζz", "ηi", "θth", "ιi", "κk", "λl", "μm", "νn", "ξx", "οo", "πp", "ρr", "σs", "ςs",
        "τt", "υi", "φf", "χh", "ψps", "ωo");

    private Words() {}

    private static Map<Character, String> letters(String... pairs) {
        Map<Character, String> out = new HashMap<>(pairs.length * 2);
        for (String pair : pairs) out.put(pair.charAt(0), pair.substring(1));
        return Map.copyOf(out);
    }

    public static String[] split(String text) {
        List<String> words = new ArrayList<>();
        String lower = text.toLowerCase(Locale.ROOT);
        int start = -1;
        for (int i = 0, n = lower.length(); i <= n; i++) {
            boolean inside = i < n && (isWordPart(lower.charAt(i)) || start >= 0 && isInnerApostrophe(lower, i));
            if (inside && start < 0) {
                start = i;
            } else if (!inside && start >= 0) {
                words.add(lower.substring(start, i).replace('’', '\''));
                start = -1;
            }
        }
        return words.isEmpty() ? NONE : words.toArray(NONE);
    }

    private static boolean isInnerApostrophe(String text, int at) {
        char c = text.charAt(at);
        return (c == '\'' || c == '’') && at + 1 < text.length() && isWordPart(text.charAt(at + 1));
    }

    private static boolean isWordPart(char c) {
        if (Character.isLetterOrDigit(c)) return true;
        int type = Character.getType(c);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK;
    }

    public static String fold(String word) {
        int plain = 0;
        while (plain < word.length() && isPlain(word.charAt(plain))) plain++;
        if (plain == word.length()) return word;
        String composed = Normalizer.normalize(word, Normalizer.Form.NFC);
        StringBuilder out = new StringBuilder(composed.length() + 4);
        for (int i = 0; i < composed.length(); i++) {
            char c = composed.charAt(i);
            if (isPlain(c)) {
                out.append(c);
                continue;
            }
            String latin = LATIN.get(c);
            if (latin != null) {
                out.append(latin);
                continue;
            }
            if (c < 128) continue;
            char base = Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD).charAt(0);
            out.append(base < 128 ? base : c);
        }
        return out.toString();
    }

    private static boolean isPlain(char c) {
        return c >= 'a' && c <= 'z' || c >= '0' && c <= '9';
    }
}
