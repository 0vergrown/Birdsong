package dev.overgrown.birdsong.speech.sound;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class Pronouncer {
    private static final int BEAM = 200;
    private static final int POOL = 48;
    private static final float VARIETY = 0.35F;

    private static final String[] ENGLISH_ENDINGS = {
        "iate=iet,iEt", "ious=ius,Su", "us=us", "um=um", "em=Em,um", "ate=et,Et", "ify=ufQ", "efy=ufQ", "ite=Qt,ite,iti", "yre=QR,Ir", "ire=QR,Ir",
        "a=u,a", "o=o", "i=i,Q", "y=i,Q", "e=,i,e", "ng=N"
    };

    private static final String[] ENGLISH = {
        "eau=o", "igh=Q", "sch=sk,S", "tch=C", "dge=J", "tio=Su,tio", "cio=sio,kio,Sio,Cio", "cia=Su,siu,kiu,Ciu",
        "cci=ki,ksi,Ci", "cce=ksE,CE,kE", "sce=sE,skE,SE", "sci=sI,ski,Si", "arr=Ar,R,ar", "err=Er,R", "irr=Ir", "orr=Or",
        "ch=C,k", "ck=k", "sh=S", "ph=f", "th=T,t", "wh=w", "rh=r", "gh=g,", "qu=kw,k", "ng=Ng,N,nJ", "cc=k", "ss=s", "ll=l",
        "zz=z,ts", "tt=t", "pp=p", "ff=f", "mm=m", "nn=n", "rr=r", "bb=b", "dd=d", "gg=g",
        "ai=e,Q", "ay=e,Q", "au=O,X", "aw=O", "ae=i,e,Q", "ea=i,E,iu", "ee=i", "ei=e,i,Q", "ey=e,i", "eu=W,yW", "ew=W,yW",
        "ia=iu,Qu", "ie=i,Q", "io=io,Qo", "iu=iu", "oa=o", "oe=o,i", "oi=q", "oy=q", "oo=W,U", "ou=X,W,o", "ow=o,X",
        "ua=wa,wu,Wu", "ue=W,wE", "ui=Wi,wi", "uo=wo", "ar=ar,R,Er", "er=R,Er", "ir=Ir,R", "or=Or,R", "ur=R,Ur",
        "a=A,u,a,e", "e=E,i,u,e", "i=I,i,Q", "o=o,a,u", "u=u,W,U", "y=i,I,Q", "b=b", "c=k", "d=d", "f=f", "g=g", "h=h,", "j=J,y",
        "k=k", "l=l", "m=m", "n=n", "p=p", "q=k", "r=r", "s=s", "t=t", "v=v", "w=w", "x=ks", "z=z"
    };

    private static final String[] BEFORE_FRONT = {"c=s,k,C", "g=J,g"};

    private static final String[] BEFORE_VOWEL = {
        "y=y", "ar=ar,Er,ur,Ar", "er=Ir,Er,R", "ir=Ir,Qr", "or=Or,or,R", "ur=Ur,R"
    };

    private static final String[] OPEN = {
        "a=a,e,u,A", "e=e,i,E,u", "i=i,I,Q,u", "o=o,u,a", "u=W,u,U,yW"
    };

    private static final String[] PLAIN = {
        "sch=S", "tch=C", "ch=C", "sh=S", "zh=Z", "ph=f", "th=t", "qu=kw,k", "ck=k", "ss=s", "ll=l", "tt=t", "pp=p", "ff=f",
        "mm=m", "nn=n", "rr=r", "bb=b", "dd=d", "gg=g", "zz=z", "cc=k", "a=a", "e=E", "i=i", "o=o", "u=W", "y=i", "b=b", "c=k",
        "d=d", "f=f", "g=g", "h=h,", "j=J,y", "k=k", "l=l", "m=m", "n=n", "p=p", "q=k", "r=r", "s=s", "t=t", "v=v,b", "w=w,v",
        "x=ks", "z=z"
    };

    private static final String[] PLAIN_BEFORE_FRONT = {"c=s,ts,C,k", "g=g,J", "cc=ks,k,kts,C"};

    private static final String[] PLAIN_ENDINGS = {"fy=fi,fai", "ate=atE,Eit"};

    private record Rule(String letters, String[] sounds) {}

    private record Candidate(String sounds, int cost) {}

    public static final Pronouncer ENGLISH_READER = new Pronouncer(ENGLISH, ENGLISH_ENDINGS, BEFORE_FRONT, BEFORE_VOWEL, OPEN);
    public static final Pronouncer PLAIN_READER = new Pronouncer(PLAIN, PLAIN_ENDINGS, PLAIN_BEFORE_FRONT, new String[0], new String[0]);

    private final Rule[][] anywhere;
    private final Rule[][] endings;
    private final Rule[][] beforeFront;
    private final Rule[][] beforeVowel;
    private final Rule[][] open;

    private Pronouncer(String[] anywhere, String[] endings, String[] beforeFront, String[] beforeVowel, String[] open) {
        this.anywhere = byLetter(anywhere);
        this.endings = byLetter(endings);
        this.beforeFront = byLetter(beforeFront);
        this.beforeVowel = byLetter(beforeVowel);
        this.open = byLetter(open);
    }

    private static Rule[][] byLetter(String[] source) {
        List<List<Rule>> grouped = new ArrayList<>(26);
        for (int i = 0; i < 26; i++) grouped.add(new ArrayList<>(4));
        for (String line : source) {
            int split = line.indexOf('=');
            String letters = line.substring(0, split);
            grouped.get(letters.charAt(0) - 'a').add(new Rule(letters, line.substring(split + 1).split(",", -1)));
        }
        Rule[][] out = new Rule[26][];
        for (int i = 0; i < 26; i++) {
            List<Rule> rules = grouped.get(i);
            rules.sort(Comparator.comparingInt((Rule rule) -> rule.letters().length()).reversed());
            out[i] = rules.toArray(new Rule[0]);
        }
        return out;
    }

    private static boolean isVowelLetter(String word, int at) {
        return at < word.length() && "aeiouy".indexOf(word.charAt(at)) >= 0;
    }

    private static boolean isFrontLetter(String word, int at) {
        return at < word.length() && "eiy".indexOf(word.charAt(at)) >= 0;
    }

    private Rule ruleAt(String word, int at) {
        char c = word.charAt(at);
        if (c < 'a' || c > 'z') return null;
        int key = c - 'a';
        for (Rule rule : endings[key]) {
            if (at + rule.letters().length() == word.length() && word.startsWith(rule.letters(), at)
                && (at > 0 || rule.letters().length() > 1)) return rule;
        }
        for (Rule rule : beforeVowel[key]) {
            if (word.startsWith(rule.letters(), at) && isVowelLetter(word, at + rule.letters().length())) return rule;
        }
        Rule general = null;
        for (Rule rule : anywhere[key]) {
            if (word.startsWith(rule.letters(), at)) {
                general = rule;
                break;
            }
        }
        for (Rule rule : beforeFront[key]) {
            if (general != null && rule.letters().length() < general.letters().length()) break;
            if (word.startsWith(rule.letters(), at) && isFrontLetter(word, at + rule.letters().length())) return rule;
        }
        if (general != null && general.letters().length() > 1) return general;
        if (at + 2 < word.length() && !isVowelLetter(word, at + 1) && word.charAt(at + 1) != 'x' && isVowelLetter(word, at + 2)) {
            if (open[key].length > 0) return open[key][0];
        }
        return general;
    }

    public String read(String word) {
        StringBuilder out = new StringBuilder(word.length() + 2);
        for (int i = 0; i < word.length(); ) {
            Rule rule = ruleAt(word, i);
            if (rule == null) {
                char c = word.charAt(i++);
                if (Character.isLetterOrDigit(c)) out.append(c);
                continue;
            }
            out.append(rule.sounds()[0]);
            i += rule.letters().length();
        }
        return out.toString();
    }

    public List<String> readings(String word, int limit) {
        List<Candidate> beam = List.of(new Candidate("", 0));
        for (int i = 0; i < word.length(); ) {
            Rule rule = ruleAt(word, i);
            if (rule == null && !Character.isLetterOrDigit(word.charAt(i))) {
                i++;
                continue;
            }
            String[] sounds = rule == null ? new String[]{word.substring(i, i + 1)} : rule.sounds();
            i += rule == null ? 1 : rule.letters().length();
            List<Candidate> grown = new ArrayList<>(beam.size() * sounds.length);
            for (Candidate candidate : beam) {
                for (int k = 0; k < sounds.length; k++) {
                    grown.add(new Candidate(candidate.sounds() + sounds[k], candidate.cost() + k));
                }
            }
            grown.sort(Comparator.comparingInt(Candidate::cost));
            beam = grown.size() > BEAM ? grown.subList(0, BEAM) : grown;
        }
        Set<String> distinct = new LinkedHashSet<>();
        for (Candidate candidate : beam) {
            if (!candidate.sounds().isEmpty()) distinct.add(candidate.sounds());
            if (distinct.size() >= POOL) break;
        }
        return varied(new ArrayList<>(distinct), limit);
    }

    private static List<String> varied(List<String> pool, int limit) {
        if (pool.size() <= limit) return pool;
        List<String> out = new ArrayList<>(limit);
        float[] nearest = new float[pool.size()];
        Arrays.fill(nearest, 1.0F);
        int pick = 0;
        while (out.size() < limit) {
            String chosen = pool.get(pick);
            out.add(chosen);
            nearest[pick] = -1.0F;
            float best = -1.0F;
            pick = -1;
            for (int i = 0; i < nearest.length; i++) {
                if (nearest[i] < 0.0F) continue;
                nearest[i] = Math.min(nearest[i], Sounds.distance(pool.get(i), chosen));
                float worth = nearest[i] - VARIETY * i / nearest.length;
                if (pick < 0 || worth > best) {
                    best = worth;
                    pick = i;
                }
            }
            if (pick < 0) break;
        }
        return out;
    }
}
