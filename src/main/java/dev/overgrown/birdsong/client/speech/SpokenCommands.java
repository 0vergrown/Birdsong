package dev.overgrown.birdsong.client.speech;

import dev.overgrown.apoli.power.ApoliPowers;
import dev.overgrown.apoli.power.Power;
import dev.overgrown.apoli.power.PowerContainer;
import dev.overgrown.birdsong.BirdsongIds;
import dev.overgrown.birdsong.speech.ActionOnSpeechPower;
import dev.overgrown.birdsong.speech.PhraseMatcher;
import dev.overgrown.birdsong.speech.sound.PhraseBook;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

final class SpokenCommands {
    record Command(ResourceLocation power, ActionOnSpeechPower.Config config) {
        boolean hearsEverything() {
            return config.phrases().isEmpty() && config.regex().isEmpty();
        }

        private boolean hearsAlike() {
            return config.tolerance() > 0.0F;
        }

        private PhraseMatcher taught(Map<String, List<String>> pronunciations) {
            List<String> spoken = new ArrayList<>();
            config.phrases().forEach((text, key) -> spoken.addAll(pronunciations.getOrDefault(key, List.of())));
            return PhraseMatcher.of(Optional.empty(), spoken);
        }
    }

    static final SpokenCommands NONE = new SpokenCommands(List.of(), null, Map.of());

    private final List<Command> commands;
    private final @Nullable String language;
    private final Map<String, List<String>> taught;
    private final List<PhraseBook.Entry> phrases;
    private final Set<String> insideLonger;

    private SpokenCommands(List<Command> commands, @Nullable String language, Map<String, List<String>> taught) {
        this.commands = commands;
        this.language = language;
        this.taught = taught;
        Map<String, Float> tolerances = new LinkedHashMap<>();
        Map<String, String> keys = new HashMap<>();
        for (Command command : commands) {
            if (!ActionOnSpeechPower.understands(command.config(), language)) continue;
            command.config().phrases().forEach((text, key) -> {
                tolerances.merge(text, command.config().tolerance(), Math::max);
                keys.put(text, key);
            });
        }
        List<PhraseBook.Entry> entries = new ArrayList<>(tolerances.size());
        tolerances.forEach((text, tolerance) ->
            entries.add(new PhraseBook.Entry(text, tolerance, taught.getOrDefault(keys.get(text), List.of()))));
        this.phrases = List.copyOf(entries);
        this.insideLonger = insideLonger(keys);
    }

    private static Set<String> insideLonger(Map<String, String> keys) {
        Set<String> all = new HashSet<>(keys.values());
        Set<String> out = new HashSet<>();
        for (String key : all) {
            for (String other : all) {
                if (other.length() > key.length() && other.contains(key)) {
                    out.add(key);
                    break;
                }
            }
        }
        return out;
    }

    static SpokenCommands of(PowerContainer container, @Nullable String language, Map<String, List<String>> taught, SpokenCommands previous) {
        List<ResourceLocation> powers = container.isEmpty() ? List.of() : container.powersOfType(BirdsongIds.ACTION_ON_SPEECH);
        List<Command> commands = new ArrayList<>(powers.size());
        for (int i = 0, n = powers.size(); i < n; i++) {
            Power power = ApoliPowers.get(powers.get(i));
            if (power != null && power.config() instanceof ActionOnSpeechPower.Config config) commands.add(new Command(powers.get(i), config));
        }
        if (previous.taught == taught && previous.holds(commands, language)) return previous;
        return commands.isEmpty() ? NONE : new SpokenCommands(List.copyOf(commands), language, taught);
    }

    private boolean holds(List<Command> others, @Nullable String spoken) {
        if (others.size() != commands.size() || !Objects.equals(language, spoken)) return false;
        for (int i = 0, n = others.size(); i < n; i++) {
            Command mine = commands.get(i);
            Command theirs = others.get(i);
            if (mine.config() != theirs.config() || !mine.power().equals(theirs.power())) return false;
        }
        return true;
    }

    boolean isEmpty() {
        return commands.isEmpty();
    }

    List<PhraseBook.Entry> phrases() {
        return phrases;
    }

    boolean listensFor(String key) {
        for (PhraseBook.Entry entry : phrases) {
            if (PhraseMatcher.key(entry.text()).equals(key)) return true;
        }
        return false;
    }

    List<Command> triggered(PowerContainer container, String words, String utterance, PhraseBook.Outcome outcome, boolean complete, boolean fuzzy) {
        PhraseMatcher.Transcript transcript = PhraseMatcher.transcript(utterance);
        List<Command> out = new ArrayList<>(2);
        Map<Command, ActionOnSpeechPower.Hit> read = new LinkedHashMap<>();
        for (int i = 0, n = commands.size(); i < n; i++) {
            Command command = commands.get(i);
            if (!ActionOnSpeechPower.understands(command.config(), language) || !container.hasPower(command.power())
                || container.isSuppressed(command.power())) continue;
            if (closest(command, outcome) != null) {
                out.add(command);
                continue;
            }
            ActionOnSpeechPower.Hit hit = ActionOnSpeechPower.listen(command.config(), transcript, fuzzy);
            if (hit == null) {
                boolean bySpelling = fuzzy || complete && !command.hearsAlike();
                if (matchesRegex(command, words) || bySpelling && command.taught(taught).find(transcript, 0.0F, false) != null) out.add(command);
                continue;
            }
            if (hit.phrase() == null) {
                out.add(command);
            } else if (complete ? !partOf(hit.phrase(), outcome) : !insideLonger.contains(hit.phrase().key())) {
                read.put(command, hit);
            }
        }
        if (fuzzy) ActionOnSpeechPower.dropBeaten(read);
        out.addAll(read.keySet());
        return out;
    }

    private static boolean matchesRegex(Command command, String words) {
        return command.config().regex().isPresent() && command.config().regex().get().matcher(words).find();
    }

    List<String> namesOf(PhraseBook.Outcome outcome) {
        List<String> out = new ArrayList<>(2);
        for (Command command : commands) {
            PhraseBook.Match match = closest(command, outcome);
            if (match != null && !out.contains(match.text())) out.add(match.text());
        }
        return out;
    }

    private static @Nullable PhraseBook.Match closest(Command command, PhraseBook.Outcome outcome) {
        if (!command.hearsAlike()) return null;
        PhraseBook.Match best = null;
        for (PhraseBook.Match match : outcome.matches()) {
            if (match.score() > command.config().tolerance() || !command.config().phrases().has(match.text())) continue;
            if (best == null || match.score() < best.score()) best = match;
        }
        return best;
    }

    private static boolean partOf(PhraseMatcher.Found found, PhraseBook.Outcome outcome) {
        for (PhraseBook.Match match : outcome.matches()) {
            String key = PhraseMatcher.key(match.text());
            if (key.length() > found.key().length() && key.contains(found.key())) return true;
        }
        return false;
    }
}
