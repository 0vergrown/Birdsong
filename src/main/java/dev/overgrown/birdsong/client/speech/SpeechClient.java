package dev.overgrown.birdsong.client.speech;

import dev.overgrown.apoli.client.ApoliKeyMappings;
import dev.overgrown.apoli.power.PowerContainer;
import dev.overgrown.birdsong.client.BirdsongClientConfig;
import dev.overgrown.birdsong.client.ClientPlatform;
import dev.overgrown.birdsong.compat.VoiceMods;
import dev.overgrown.birdsong.speech.PhraseMatcher;
import dev.overgrown.birdsong.speech.SpeechLanguage;
import dev.overgrown.birdsong.speech.sound.PhraseBook;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SpeechClient {
    private static final int RETRY_TICKS = 100;
    private static final int FAILURE_RETRY_TICKS = 1200;
    private static final int IDLE_STOP_TICKS = 600;
    private static final int CONNECT_TICKS = 100;
    private static final int HANDOVER_TICKS = 10;
    private static final int REFRESH_TICKS = 20;
    private static final int LESSON_TICKS = 600;
    private static final int LONGEST_LESSON_WORDS = 8;
    private static final int PRONUNCIATIONS_PER_PHRASE = 6;
    private static final String MODELS_PAGE = "https://alphacephei.com/vosk/models";

    private static final Set<ResourceLocation> FIRED = new HashSet<>();
    private static final Set<ResourceLocation> FIRED_ONCE = new HashSet<>();
    private static final StringBuilder UTTERANCE = new StringBuilder();

    private record Lesson(String phrase, String heard) {
        boolean waiting() {
            return heard.isEmpty();
        }
    }

    private static final SpeechSession.Listener LISTENER = new SpeechSession.Listener() {
        @Override
        public void partial(String text) {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> onPartial(mc, text));
        }

        @Override
        public void heard(String words, PhraseBook.Outcome outcome, boolean bySound) {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> onHeard(mc, words, outcome, bySound));
        }

        @Override
        public void ended() {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> onEnded(mc));
        }
    };

    private static @Nullable VoskTranscriber transcriber;
    private static SpokenCommands commands = SpokenCommands.NONE;
    private static @Nullable Lesson lesson;
    private static @Nullable KeyMapping pushToTalk;
    private static @Nullable String language;
    private static @Nullable String lastReport;
    private static @Nullable String modelName;
    private static boolean prompted;
    private static int lessonTicks;
    private static int refresh;
    private static int retry;
    private static int idle;
    private static int unconnected;
    private static SpeechModels.Phase reportedPhase = SpeechModels.Phase.IDLE;
    private static int reportedPercent;

    private SpeechClient() {}

    public static void setPushToTalkKey(KeyMapping key) {
        pushToTalk = key;
    }

    public static void onJoin() {
        prompted = false;
        lastReport = null;
        retry = 0;
        idle = 0;
        refresh = 0;
        unconnected = 0;
        forgetUtterance();
    }

    public static void onLeave() {
        stop();
        commands = SpokenCommands.NONE;
        lesson = null;
    }

    public static void restart() {
        stop();
        retry = 0;
        lastReport = null;
    }

    private static void stop() {
        VoskTranscriber current = transcriber;
        transcriber = null;
        if (current != null) current.stop();
        forgetUtterance();
    }

    private static void forgetUtterance() {
        FIRED.clear();
        FIRED_ONCE.clear();
        UTTERANCE.setLength(0);
    }

    public static void clientTick(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null) return;
        reportDownload(mc);
        watchVoiceMods();
        if (awaitingLesson() && --lessonTicks <= 0) say(mc, cancelLesson(), ChatFormatting.YELLOW);
        if (--refresh <= 0) refreshCommands(player);
        if (commands.isEmpty()) {
            if (transcriber != null && ++idle >= IDLE_STOP_TICKS) stop();
            return;
        }
        idle = 0;
        BirdsongClientConfig config = BirdsongClientConfig.get();
        if (config.speech() == BirdsongClientConfig.Speech.OFF) {
            if (transcriber != null) stop();
            return;
        }
        if (config.speech() == BirdsongClientConfig.Speech.ASK) {
            if (!prompted) {
                prompted = true;
                prompt(mc);
            }
            return;
        }
        VoskTranscriber.Source source = source(config);
        VoskTranscriber current = transcriber;
        if (current == null) {
            if (source == null || SpeechModels.busy() || retry-- > 0) return;
            retry = RETRY_TICKS;
            start(mc, player, config, source);
            return;
        }
        if (source != null && source != current.source()) {
            stop();
            retry = HANDOVER_TICKS;
            return;
        }
        if (current.hasFailed()) {
            String reason = current.failure();
            stop();
            retry = FAILURE_RETRY_TICKS;
            say(mc, Component.translatable("birdsong.speech.failed", reason), ChatFormatting.RED);
            return;
        }
        if (current.consumeSilentCapture()) {
            say(mc, Component.translatable("birdsong.speech.silent"), ChatFormatting.YELLOW);
        }
        if (current.source() == VoskTranscriber.Source.VOICE_CHAT) return;
        if (mc.screen != null) {
            current.setListening(false);
            return;
        }
        if (!config.pushToTalk()) {
            current.setListening(true);
            return;
        }
        KeyMapping key = pushToTalk;
        current.setListening(key != null && !key.isUnbound() && ApoliKeyMappings.isDown(key));
    }

    private static void watchVoiceMods() {
        if (!VoiceMods.anyConnected()) {
            if (unconnected < CONNECT_TICKS) unconnected++;
        } else if (unconnected > 0) {
            unconnected = 0;
            retry = 0;
        }
    }

    private static @Nullable VoskTranscriber.Source source(BirdsongClientConfig config) {
        BirdsongClientConfig.Source chosen = config.source();
        if (chosen == BirdsongClientConfig.Source.MICROPHONE) return VoskTranscriber.Source.MICROPHONE;
        if (VoiceMods.anyConnected()) return VoskTranscriber.Source.VOICE_CHAT;
        if (VoiceMods.anyInstalled() && unconnected < CONNECT_TICKS) return null;
        return chosen == BirdsongClientConfig.Source.AUTO ? VoskTranscriber.Source.MICROPHONE : VoskTranscriber.Source.VOICE_CHAT;
    }

    private static void refreshCommands(LocalPlayer player) {
        refresh = REFRESH_TICKS;
        PowerContainer container = PowerContainer.of(player);
        SpokenCommands next = container == null ? SpokenCommands.NONE
            : SpokenCommands.of(container, language, BirdsongClientConfig.get().pronunciations(), commands);
        if (next == commands) return;
        commands = next;
        if (transcriber != null) transcriber.listenFor(next.phrases());
    }

    private static void start(Minecraft mc, LocalPlayer player, BirdsongClientConfig config, VoskTranscriber.Source source) {
        String minecraftLanguage = mc.options.languageCode;
        SpeechModels.Installed model = SpeechModels.find(config.model(), minecraftLanguage);
        if (model == null) {
            if (SpeechModels.progress().phase() == SpeechModels.Phase.IDLE) {
                say(mc, Component.translatable("birdsong.speech.download.start"), ChatFormatting.GRAY);
                SpeechModels.download(minecraftLanguage);
            }
            return;
        }
        boolean voiceChat = source == VoskTranscriber.Source.VOICE_CHAT;
        if (voiceChat && !VoiceMods.anyConnected()) {
            report(mc, "no-voicechat", VoiceMods.anyInstalled()
                ? Component.translatable("birdsong.speech.voicechat_offline", VoiceMods.names())
                : Component.translatable("birdsong.speech.no_voicechat"), ChatFormatting.YELLOW);
            return;
        }
        if (!voiceChat && config.pushToTalk() && (pushToTalk == null || pushToTalk.isUnbound())) {
            report(mc, "no-key", Component.translatable("birdsong.speech.no_key"), ChatFormatting.YELLOW);
            return;
        }
        language = SpeechModels.speaks(model.language(), minecraftLanguage)
            ? SpeechLanguage.toBcp47(minecraftLanguage) : model.language();
        modelName = model.name();
        refreshCommands(player);
        VoskTranscriber created = new VoskTranscriber(model.path(), language, config.inputDevice(), source,
            config.pushToTalk(), config.instant(), LISTENER);
        created.listenFor(commands.phrases());
        transcriber = created;
        created.start();
        if (voiceChat) {
            report(mc, "ready-voicechat", Component.translatable("birdsong.speech.ready.voicechat", VoiceMods.names()), ChatFormatting.GRAY);
        } else if (config.pushToTalk() && pushToTalk != null) {
            report(mc, "ready-push", Component.translatable("birdsong.speech.ready.push_to_talk",
                pushToTalk.getTranslatedKeyMessage()), ChatFormatting.GRAY);
        } else {
            report(mc, "ready-open", Component.translatable("birdsong.speech.ready.open"), ChatFormatting.GRAY);
        }
    }

    private static void reportDownload(Minecraft mc) {
        SpeechModels.Progress progress = SpeechModels.progress();
        SpeechModels.Phase phase = progress.phase();
        if (phase == SpeechModels.Phase.DOWNLOADING && progress.offer() != null) {
            int percent = progress.percent();
            if (reportedPhase != SpeechModels.Phase.DOWNLOADING) {
                reportedPercent = -1;
                say(mc, Component.translatable("birdsong.speech.download.offer", progress.offer().languageName(),
                    megabytes(progress.offer().size())), ChatFormatting.GRAY);
            }
            if (percent / 25 != reportedPercent / 25 && percent < 100) {
                reportedPercent = percent;
                mc.gui.setOverlayMessage(Component.translatable("birdsong.speech.download.progress", percent), false);
            }
        } else if (phase == SpeechModels.Phase.DONE) {
            say(mc, Component.translatable("birdsong.speech.download.done", progress.offer() == null ? "" : progress.offer().name()),
                ChatFormatting.GREEN);
            SpeechModels.acknowledge();
            retry = 0;
        } else if (phase == SpeechModels.Phase.FAILED) {
            say(mc, Component.translatable("birdsong.speech.download.failed", progress.error(), link(MODELS_PAGE),
                SpeechModels.directory().toAbsolutePath().toString()), ChatFormatting.RED);
            SpeechModels.acknowledge();
            retry = FAILURE_RETRY_TICKS;
        }
        reportedPhase = phase;
    }

    private static String megabytes(long bytes) {
        return bytes <= 0 ? "?" : Long.toString(Math.max(1L, bytes >> 20));
    }

    private static void prompt(Minecraft mc) {
        MutableComponent message = Component.translatable("birdsong.speech.prompt").withStyle(ChatFormatting.GRAY);
        if (SpeechModels.find(BirdsongClientConfig.get().model(), mc.options.languageCode) == null) {
            message.append(" ").append(Component.translatable("birdsong.speech.prompt.download").withStyle(ChatFormatting.GRAY));
        }
        message.append("\n")
            .append(button("birdsong.speech.prompt.on", "/birdsong speech on", ChatFormatting.GREEN))
            .append(" ")
            .append(button("birdsong.speech.prompt.later", "/birdsong speech later", ChatFormatting.YELLOW))
            .append(" ")
            .append(button("birdsong.speech.prompt.never", "/birdsong speech off", ChatFormatting.RED));
        say(mc, message, ChatFormatting.GRAY);
    }

    private static Component button(String key, String command, ChatFormatting colour) {
        return Component.translatable(key).withStyle(style -> style
            .withColor(colour)
            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.translatable(key + ".hover"))));
    }

    private static Component link(String url) {
        return Component.literal(url).withStyle(style -> style
            .withColor(ChatFormatting.AQUA)
            .withUnderlined(true)
            .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url)));
    }

    public static Component enable() {
        BirdsongClientConfig.get().setSpeech(BirdsongClientConfig.Speech.ON);
        restart();
        return Component.translatable("birdsong.speech.enabled");
    }

    public static Component disable() {
        BirdsongClientConfig.get().setSpeech(BirdsongClientConfig.Speech.OFF);
        stop();
        return Component.translatable("birdsong.speech.disabled");
    }

    public static Component later() {
        prompted = true;
        return Component.translatable("birdsong.speech.later");
    }

    public static Component status() {
        BirdsongClientConfig config = BirdsongClientConfig.get();
        VoskTranscriber current = transcriber;
        Component state = current == null
            ? Component.translatable("birdsong.speech.status.stopped")
            : current.source() == VoskTranscriber.Source.VOICE_CHAT
            ? Component.translatable("birdsong.speech.status.voicechat", VoiceMods.names())
            : Component.translatable("birdsong.speech.status.microphone");
        MutableComponent status = Component.translatable("birdsong.speech.status", config.speech().getSerializedName(), state,
            modelName == null ? "-" : modelName, language == null ? "-" : language);
        if (current == null) return status;
        return status.append("\n").append(Component.translatable(current.matchesBySound()
            ? "birdsong.speech.status.by_sound" : "birdsong.speech.status.by_spelling", commands.phrases().size()));
    }

    public static List<String> phrases() {
        return commands.phrases().stream().map(PhraseBook.Entry::text).toList();
    }

    public static List<String> taughtPhrases() {
        return List.copyOf(BirdsongClientConfig.get().pronunciations().keySet());
    }

    public static Component teach(String phrase) {
        if (transcriber == null) return Component.translatable("birdsong.speech.teach.not_listening");
        String key = PhraseMatcher.key(phrase);
        if (key.isEmpty() || !commands.listensFor(key)) return Component.translatable("birdsong.speech.teach.unknown", phrase);
        lesson = new Lesson(phrase, "");
        lessonTicks = LESSON_TICKS;
        forgetUtterance();
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ChatScreen) mc.setScreen(null);
        return Component.translatable("birdsong.speech.teach.say", phrase);
    }

    private static boolean awaitingLesson() {
        Lesson current = lesson;
        return current != null && current.waiting();
    }

    public static Component keepLesson() {
        Lesson learned = lesson;
        if (learned == null || learned.waiting()) return Component.translatable("birdsong.speech.teach.nothing");
        lesson = null;
        String key = PhraseMatcher.key(learned.phrase());
        List<String> spoken = new ArrayList<>(BirdsongClientConfig.get().pronunciations().getOrDefault(key, List.of()));
        if (!spoken.contains(learned.heard())) spoken.add(learned.heard());
        while (spoken.size() > PRONUNCIATIONS_PER_PHRASE) spoken.remove(0);
        BirdsongClientConfig.get().setPronunciations(key, spoken);
        refresh = 0;
        return Component.translatable("birdsong.speech.teach.kept", learned.heard(), learned.phrase());
    }

    public static Component cancelLesson() {
        lesson = null;
        return Component.translatable("birdsong.speech.teach.cancelled");
    }

    public static Component forget(String phrase) {
        String key = PhraseMatcher.key(phrase);
        if (!BirdsongClientConfig.get().pronunciations().containsKey(key)) {
            return Component.translatable("birdsong.speech.teach.not_taught", phrase);
        }
        BirdsongClientConfig.get().setPronunciations(key, List.of());
        refresh = 0;
        return Component.translatable("birdsong.speech.teach.forgotten", phrase);
    }

    public static Component taught() {
        Map<String, List<String>> all = BirdsongClientConfig.get().pronunciations();
        if (all.isEmpty()) return Component.translatable("birdsong.speech.teach.none");
        MutableComponent out = Component.translatable("birdsong.speech.teach.list");
        all.forEach((phrase, spoken) -> out.append("\n").append(Component.translatable("birdsong.speech.teach.entry",
            phrase, String.join(", ", spoken))));
        return out;
    }

    private static void onPartial(Minecraft mc, String text) {
        if (transcriber == null || awaitingLesson()) return;
        trigger(mc, text, UTTERANCE.isEmpty() ? text : UTTERANCE + " " + text, PhraseBook.Outcome.NOTHING, false, false);
    }

    private static void onHeard(Minecraft mc, String words, PhraseBook.Outcome outcome, boolean bySound) {
        if (transcriber == null) return;
        if (!UTTERANCE.isEmpty()) UTTERANCE.append(' ');
        UTTERANCE.append(words);
        if (awaitingLesson()) return;
        boolean matched = trigger(mc, words, UTTERANCE.toString(), outcome, true, !bySound);
        if (BirdsongClientConfig.get().echo()) echo(mc, words, outcome, matched);
        if (matched) UTTERANCE.setLength(0);
        FIRED.clear();
    }

    private static void onEnded(Minecraft mc) {
        Lesson current = lesson;
        if (current != null && current.waiting() && !UTTERANCE.isEmpty()) finishLesson(mc, current.phrase(), UTTERANCE.toString());
        forgetUtterance();
    }

    private static void finishLesson(Minecraft mc, String phrase, String spoken) {
        lessonTicks = LESSON_TICKS;
        if (spoken.split(" ").length > LONGEST_LESSON_WORDS) {
            say(mc, Component.translatable("birdsong.speech.teach.too_long", phrase), ChatFormatting.YELLOW);
            return;
        }
        if (transcriber != null && transcriber.isSmallTalk(spoken)) {
            say(mc, Component.translatable("birdsong.speech.teach.too_common", spoken, phrase), ChatFormatting.YELLOW);
            return;
        }
        lesson = new Lesson(phrase, spoken);
        say(mc, Component.translatable("birdsong.speech.teach.heard", spoken, phrase).append("\n")
            .append(button("birdsong.speech.teach.keep", "/birdsong speech keep", ChatFormatting.GREEN)).append(" ")
            .append(button("birdsong.speech.teach.again", "/birdsong speech teach " + phrase, ChatFormatting.YELLOW)).append(" ")
            .append(button("birdsong.speech.teach.cancel", "/birdsong speech cancel", ChatFormatting.RED)), ChatFormatting.GRAY);
    }

    private static boolean trigger(Minecraft mc, String words, String utterance, PhraseBook.Outcome outcome, boolean complete, boolean fuzzy) {
        LocalPlayer player = mc.player;
        PowerContainer container = player == null ? null : PowerContainer.of(player);
        if (container == null || container.isEmpty() || commands.isEmpty()) return false;
        if (!ClientPlatform.canSendTrigger()) {
            if (complete) report(mc, "no-server", Component.translatable("birdsong.speech.no_server"), ChatFormatting.YELLOW);
            return false;
        }
        boolean matched = false;
        for (SpokenCommands.Command command : commands.triggered(container, words, utterance, outcome, complete, fuzzy)) {
            if (command.hearsEverything()) {
                if (FIRED_ONCE.add(command.power())) ClientPlatform.sendTrigger(command.power());
                continue;
            }
            matched = true;
            if (FIRED.add(command.power())) ClientPlatform.sendTrigger(command.power());
        }
        return matched;
    }

    private static void echo(Minecraft mc, String words, PhraseBook.Outcome outcome, boolean matched) {
        List<String> names = matched ? commands.namesOf(outcome) : List.of();
        if (!names.isEmpty()) {
            say(mc, Component.translatable("birdsong.speech.heard_as", words, String.join("\", \"", names)), ChatFormatting.DARK_GRAY);
            return;
        }
        say(mc, Component.translatable("birdsong.speech.heard", words), ChatFormatting.DARK_GRAY);
        if (matched) return;
        PhraseBook.Match nearest = outcome.nearest();
        if (nearest == null) {
            say(mc, Component.translatable("birdsong.speech.no_match"), ChatFormatting.DARK_GRAY);
            return;
        }
        say(mc, Component.translatable("birdsong.speech.nearest", nearest.text()).append(" ")
            .append(button("birdsong.speech.nearest.teach", "/birdsong speech teach " + nearest.text(), ChatFormatting.AQUA)),
            ChatFormatting.DARK_GRAY);
    }

    private static void report(Minecraft mc, String id, Component message, ChatFormatting colour) {
        if (id.equals(lastReport)) return;
        lastReport = id;
        say(mc, message, colour);
    }

    private static void say(Minecraft mc, Component message, ChatFormatting colour) {
        if (mc.player == null) return;
        mc.player.displayClientMessage(Component.literal("[Birdsong] ").withStyle(colour)
            .append(message.copy().withStyle(style -> style.getColor() == null ? style.withColor(colour) : style)), false);
    }
}
