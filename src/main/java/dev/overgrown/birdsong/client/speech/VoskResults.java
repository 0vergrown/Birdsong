package dev.overgrown.birdsong.client.speech;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.JsonOps;
import dev.overgrown.birdsong.speech.sound.PhraseBook;

import java.util.List;

final class VoskResults {
    private VoskResults() {}

    static String partial(String json) {
        try {
            return read(json).get("partial").asString("");
        } catch (RuntimeException e) {
            return "";
        }
    }

    static void words(String json, float offset, List<PhraseBook.Heard> into) {
        try {
            read(json).get("result").asStream().forEach(word -> into.add(new PhraseBook.Heard(
                word.get("word").asString(""), word.get("conf").asFloat(0.0F),
                word.get("start").asFloat(0.0F) + offset, word.get("end").asFloat(0.0F) + offset)));
        } catch (RuntimeException ignored) {
        }
    }

    private static Dynamic<JsonElement> read(String json) {
        return new Dynamic<>(JsonOps.INSTANCE, JsonParser.parseString(json));
    }
}
