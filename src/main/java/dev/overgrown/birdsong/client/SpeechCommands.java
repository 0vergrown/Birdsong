package dev.overgrown.birdsong.client;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.overgrown.birdsong.client.speech.SpeechClient;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

@Environment(EnvType.CLIENT)
public final class SpeechCommands {
    private SpeechCommands() {}

    public static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(literal("birdsong").then(literal("speech")
            .then(literal("on").executes(ctx -> reply(ctx.getSource(), SpeechClient::enable)))
            .then(literal("off").executes(ctx -> reply(ctx.getSource(), SpeechClient::disable)))
            .then(literal("later").executes(ctx -> reply(ctx.getSource(), SpeechClient::later)))
            .then(literal("status").executes(ctx -> reply(ctx.getSource(), SpeechClient::status)))
            .then(literal("teach").then(argument("phrase", StringArgumentType.greedyString())
                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(SpeechClient.phrases(), builder))
                .executes(ctx -> reply(ctx.getSource(), () -> SpeechClient.teach(StringArgumentType.getString(ctx, "phrase"))))))
            .then(literal("keep").executes(ctx -> reply(ctx.getSource(), SpeechClient::keepLesson)))
            .then(literal("cancel").executes(ctx -> reply(ctx.getSource(), SpeechClient::cancelLesson)))
            .then(literal("forget").then(argument("phrase", StringArgumentType.greedyString())
                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(SpeechClient.taughtPhrases(), builder))
                .executes(ctx -> reply(ctx.getSource(), () -> SpeechClient.forget(StringArgumentType.getString(ctx, "phrase"))))))
            .then(literal("taught").executes(ctx -> reply(ctx.getSource(), SpeechClient::taught)))));
    }

    private static int reply(FabricClientCommandSource source, Supplier<Component> action) {
        source.sendFeedback(Component.literal("[Birdsong] ").append(action.get()));
        return 1;
    }
}
