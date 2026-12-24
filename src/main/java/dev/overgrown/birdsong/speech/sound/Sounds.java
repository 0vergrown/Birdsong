package dev.overgrown.birdsong.speech.sound;

public final class Sounds {
    private static final String LETTERS = "iIeEAauOoUWQXqRpbtdkgfvszSZCJTDmnNlrwyh";
    private static final int COUNT = LETTERS.length();
    private static final int VOWELS = 15;
    private static final float VOWEL_TO_CONSONANT = 1.2F;
    private static final float DEFAULT_CONSONANT_GAP = 0.9F;
    private static final float DEFAULT_VOWEL_GAP = 0.55F;

    private static final float[][] VOWEL_PLACE = {
        {0.0F, 0.0F}, {0.35F, 0.3F}, {0.9F, 0.2F}, {1.2F, 0.4F}, {1.7F, 0.4F}, {2.0F, 1.5F}, {1.2F, 1.1F}, {1.5F, 2.0F},
        {1.0F, 2.0F}, {0.4F, 1.7F}, {0.0F, 2.0F}, {1.4F, 0.7F}, {1.6F, 1.6F}, {1.0F, 1.4F}, {1.0F, 1.2F}
    };

    private static final String[] NEAR = {
        "pb0.3", "td0.3", "kg0.3", "fv0.3", "sz0.2", "SZ0.2", "CJ0.3", "TD0.2", "sS0.35", "zZ0.4", "zJ0.4", "ZJ0.4", "CS0.3",
        "Ct0.45", "Jd0.45", "Tt0.35", "Dd0.3", "Ts0.35", "Dz0.35", "Tf0.35", "vw0.3", "vb0.35", "fp0.45", "mn0.35", "nN0.25",
        "mN0.45", "lr0.4", "rw0.45", "lw0.55", "ln0.6", "yJ0.5", "hk0.7", "tk0.7", "pt0.7", "pk0.7", "bd0.7", "dg0.7", "st0.7",
        "bm0.6", "dn0.6", "gN0.5", "Rr0.3", "yi0.25", "yI0.35", "wW0.25", "wU0.35"
    };

    private static final String[] GAPS = {
        "h0.3", "y0.35", "w0.5", "r0.5", "u0.35", "I0.45", "t0.6", "d0.6", "n0.7", "l0.7"
    };

    private static final byte[] INDEX = new byte[128];
    private static final float[] SWAP = new float[COUNT * COUNT];
    private static final float[] GAP = new float[COUNT];

    static {
        java.util.Arrays.fill(INDEX, (byte) -1);
        for (int i = 0; i < COUNT; i++) {
            INDEX[LETTERS.charAt(i)] = (byte) i;
            GAP[i] = i < VOWELS ? DEFAULT_VOWEL_GAP : DEFAULT_CONSONANT_GAP;
        }
        for (int a = 0; a < COUNT; a++) {
            for (int b = 0; b < COUNT; b++) SWAP[a * COUNT + b] = swapDefault(a, b);
        }
        for (String near : NEAR) {
            int a = INDEX[near.charAt(0)];
            int b = INDEX[near.charAt(1)];
            float cost = Float.parseFloat(near.substring(2));
            SWAP[a * COUNT + b] = cost;
            SWAP[b * COUNT + a] = cost;
        }
        for (String gap : GAPS) GAP[INDEX[gap.charAt(0)]] = Float.parseFloat(gap.substring(1));
    }

    private Sounds() {}

    private static float swapDefault(int a, int b) {
        if (a == b) return 0.0F;
        boolean vowelA = a < VOWELS;
        if (vowelA != b < VOWELS) return VOWEL_TO_CONSONANT;
        if (!vowelA) return 1.0F;
        float open = VOWEL_PLACE[a][0] - VOWEL_PLACE[b][0];
        float back = VOWEL_PLACE[a][1] - VOWEL_PLACE[b][1];
        return Math.min(0.6F, 0.12F + 0.22F * (float) Math.sqrt(open * open + back * back));
    }

    private static int index(char c) {
        return c < 128 ? INDEX[c] : -1;
    }

    private static float swap(char a, char b) {
        if (a == b) return 0.0F;
        int ia = index(a);
        int ib = index(b);
        return ia < 0 || ib < 0 ? 1.0F : SWAP[ia * COUNT + ib];
    }

    private static float gap(char c) {
        int i = index(c);
        return i < 0 ? 1.0F : GAP[i];
    }

    public static boolean isVowel(char c) {
        int i = index(c);
        return i >= 0 && i < VOWELS;
    }

    public static float distance(CharSequence heard, CharSequence wanted, float[] row) {
        int width = wanted.length();
        int height = heard.length();
        if (width == 0 || height == 0) return 1.0F;
        row[0] = 0.0F;
        for (int j = 0; j < width; j++) row[j + 1] = row[j] + gap(wanted.charAt(j));
        for (int i = 0; i < height; i++) {
            char h = heard.charAt(i);
            float drop = gap(h);
            float diagonal = row[0];
            row[0] += drop;
            for (int j = 0; j < width; j++) {
                char w = wanted.charAt(j);
                float above = row[j + 1];
                row[j + 1] = Math.min(diagonal + swap(h, w), Math.min(above + drop, row[j] + gap(w)));
                diagonal = above;
            }
        }
        return row[width] / Math.max(width, height);
    }

    public static float distance(CharSequence heard, CharSequence wanted) {
        return distance(heard, wanted, new float[wanted.length() + 1]);
    }
}
