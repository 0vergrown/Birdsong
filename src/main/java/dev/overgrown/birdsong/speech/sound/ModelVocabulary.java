package dev.overgrown.birdsong.speech.sound;

import org.jetbrains.annotations.Nullable;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class ModelVocabulary {
    private static final int FST_MAGIC = 2125659606;
    private static final int SYMBOLS_MAGIC = 2125658996;
    private static final int SYMBOL_TABLES = 3;
    private static final int MAX_WORDS = 4_000_000;
    private static final int MAX_WORD_BYTES = 4096;
    private static final int EVERYDAY_WORDS = 1500;
    private static final int FAMILIAR_WORDS = 30_000;

    private final long[] hashes;
    private final long[] familiar;
    private final Set<String> everyday;
    private final List<String> commonest;

    private ModelVocabulary(long[] hashes, List<String> byFrequency) {
        this.hashes = hashes;
        this.familiar = byFrequency.stream().mapToLong(ModelVocabulary::hash).sorted().toArray();
        this.commonest = List.copyOf(byFrequency.subList(0, Math.min(EVERYDAY_WORDS, byFrequency.size())));
        this.everyday = new HashSet<>(commonest);
    }

    public interface Visitor {
        void word(String word, float rarity);
    }

    public boolean contains(String word) {
        return Arrays.binarySearch(hashes, hash(word)) >= 0;
    }

    public boolean isFamiliar(String word) {
        return Arrays.binarySearch(familiar, hash(word)) >= 0;
    }

    public boolean isEveryday(String word) {
        return everyday.contains(word);
    }

    public List<String> commonest(int count) {
        return commonest.subList(0, Math.min(count, commonest.size()));
    }

    public static @Nullable ModelVocabulary read(Path model, @Nullable Visitor visitor) throws IOException {
        Path graph = Files.isDirectory(model.resolve("graph")) ? model.resolve("graph") : model;
        Path grammar = graph.resolve("Gr.fst");
        if (!Files.isRegularFile(grammar) || !Files.isRegularFile(graph.resolve("HCLr.fst"))) return null;
        try (InputStream raw = Files.newInputStream(grammar)) {
            Reader in = new Reader(raw);
            if (in.readInt() != FST_MAGIC) return null;
            boolean counted = in.readText().equals("ngram");
            in.readText();
            in.readInt();
            int tables = Integer.bitCount(in.readInt() & SYMBOL_TABLES);
            in.skip(4 * Long.BYTES);
            if (tables == 0) return null;
            String[] words = readSymbols(in);
            for (int i = 1; i < tables; i++) readSymbols(in);
            float[] rarity = counted ? readRarity(in, words.length) : null;
            long[] hashes = new long[words.length];
            for (int i = 0; i < words.length; i++) {
                if (words[i] == null) continue;
                hashes[i] = hash(words[i]);
                if (visitor != null) visitor.word(words[i], rarity == null ? 0.0F : rarity[i]);
            }
            Arrays.sort(hashes);
            return new ModelVocabulary(hashes, rarity == null ? List.of() : commonest(words, rarity));
        }
    }

    private static String[] readSymbols(Reader in) throws IOException {
        if (in.readInt() != SYMBOLS_MAGIC) throw new IOException("the model has no word list");
        in.readText();
        in.readLong();
        long size = in.readLong();
        if (size <= 0 || size > MAX_WORDS) throw new IOException("unexpected word count " + size);
        String[] words = new String[(int) size];
        for (int i = 0; i < words.length; i++) {
            String word = in.readText();
            long key = in.readLong();
            if (key >= 0 && key < words.length) words[(int) key] = word;
        }
        return words;
    }

    private static float[] readRarity(Reader in, int size) throws IOException {
        long states = in.readLong();
        long futures = in.readLong();
        long finals = in.readLong();
        in.skip(bitmapBytes(2 * states + 1));
        long read = 0;
        int singles = 0;
        int zeros = 0;
        long total = bitmapBytes(futures + states + 1);
        while (zeros < 2 && read < total) {
            long bits = in.readLong();
            read += Long.BYTES;
            for (int i = 0; i < Long.SIZE && zeros < 2; i++) {
                if ((bits >>> i & 1L) == 0L) zeros++;
                else singles++;
            }
        }
        in.skip(total - read);
        in.skip(bitmapBytes(states));
        in.skip((states + 1) * Integer.BYTES);
        if (singles > futures || singles > size) throw new IOException("unexpected language model layout");
        int[] ids = new int[singles];
        for (int i = 0; i < singles; i++) ids[i] = in.readInt();
        in.skip((futures - singles) * Integer.BYTES);
        in.skip((states + 1) * Integer.BYTES);
        in.skip(finals * Integer.BYTES);
        float[] rarity = new float[size];
        Arrays.fill(rarity, Float.MAX_VALUE);
        for (int i = 0; i < singles; i++) {
            float cost = Float.intBitsToFloat(in.readInt());
            if (ids[i] >= 0 && ids[i] < size) rarity[ids[i]] = cost;
        }
        return rarity;
    }

    private static List<String> commonest(String[] words, float[] rarity) {
        List<Integer> order = new ArrayList<>(words.length);
        for (int i = 0; i < words.length; i++) {
            if (words[i] != null && rarity[i] < Float.MAX_VALUE && Character.isLetter(words[i].charAt(0))) order.add(i);
        }
        order.sort((a, b) -> Float.compare(rarity[a], rarity[b]));
        List<String> out = new ArrayList<>(FAMILIAR_WORDS);
        for (int i = 0; i < order.size() && out.size() < FAMILIAR_WORDS; i++) out.add(words[order.get(i)]);
        return out;
    }

    private static long bitmapBytes(long bits) {
        return (bits + 63) / 64 * Long.BYTES;
    }

    private static long hash(String word) {
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < word.length(); i++) {
            hash ^= word.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    private static final class Reader {
        private final InputStream in;
        private byte[] buffer = new byte[1 << 16];
        private int position;
        private int limit;

        private Reader(InputStream in) {
            this.in = in;
        }

        private void need(int bytes) throws IOException {
            if (limit - position >= bytes) return;
            System.arraycopy(buffer, position, buffer, 0, limit - position);
            limit -= position;
            position = 0;
            while (limit < bytes) {
                int read = in.read(buffer, limit, buffer.length - limit);
                if (read < 0) throw new EOFException();
                limit += read;
            }
        }

        private void skip(long bytes) throws IOException {
            int buffered = (int) Math.min(bytes, limit - position);
            position += buffered;
            if (bytes > buffered) in.skipNBytes(bytes - buffered);
        }

        private int readInt() throws IOException {
            need(Integer.BYTES);
            int value = 0;
            for (int i = 0; i < Integer.BYTES; i++) value |= (buffer[position++] & 0xFF) << (8 * i);
            return value;
        }

        private long readLong() throws IOException {
            long low = readInt() & 0xFFFFFFFFL;
            return low | (long) readInt() << 32;
        }

        private String readText() throws IOException {
            int length = readInt();
            if (length < 0 || length > MAX_WORD_BYTES) throw new IOException("unexpected word length " + length);
            need(length);
            String text = new String(buffer, position, length, StandardCharsets.UTF_8);
            position += length;
            return text;
        }
    }
}
