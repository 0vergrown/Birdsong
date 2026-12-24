package dev.overgrown.birdsong.client;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.overgrown.birdsong.client.speech.SpeechClient;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

public final class SpeechCommands {
    private SpeechCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("birdsong").then(Commands.literal("speech")
            .then(Commands.literal("on").executes(ctx -> reply(ctx.getSource(), SpeechClient::enable)))
            .then(Commands.literal("off").executes(ctx -> reply(ctx.getSource(), SpeechClient::disable)))
            .then(Commands.literal("later").executes(ctx -> reply(ctx.getSource(), SpeechClient::later)))
            .then(Commands.literal("status").executes(ctx -> reply(ctx.getSource(), SpeechClient::status)))
            .then(Commands.literal("teach").then(Commands.argument("phrase", StringArgumentType.greedyString())
                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(SpeechClient.phrases(), builder))
                .executes(ctx -> reply(ctx.getSource(), () -> SpeechClient.teach(StringArgumentType.getString(ctx, "phrase"))))))
            .then(Commands.literal("keep").executes(ctx -> reply(ctx.getSource(), SpeechClient::keepLesson)))
            .then(Commands.literal("cancel").executes(ctx -> reply(ctx.getSource(), SpeechClient::cancelLesson)))
            .then(Commands.literal("forget").then(Commands.argument("phrase", StringArgumentType.greedyString())
                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(SpeechClient.taughtPhrases(), builder))
                .executes(ctx -> reply(ctx.getSource(), () -> SpeechClient.forget(StringArgumentType.getString(ctx, "phrase"))))))
            .then(Commands.literal("taught").executes(ctx -> reply(ctx.getSource(), SpeechClient::taught)))));
    }

    private static int reply(CommandSourceStack source, Supplier<Component> action) {
        Component message = Component.literal("[Birdsong] ").append(action.get());
        source.sendSuccess(() -> message, false);
        return 1;
    }
}
