package net.papierkorb2292.command_crafter.mixin.editor.processing;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.arguments.ResourceOrIdArgument;
import net.papierkorb2292.command_crafter.editor.processing.*;
import net.papierkorb2292.command_crafter.editor.processing.command_arguments.ResourceOrIdArgumentAnalyzer;
import org.spongepowered.asm.mixin.Mixin;

import java.util.concurrent.CompletableFuture;

import static net.papierkorb2292.command_crafter.helper.UtilKt.getOrNull;
import static net.papierkorb2292.command_crafter.helper.UtilKt.getOrFalse;

@Mixin(ResourceOrIdArgument.class)
public class ResourceOrIdArgumentMixin {
    @WrapMethod(method = "listSuggestions")
    private CompletableFuture<Suggestions> command_crafter$skipVanillaSuggestions(CommandContext<?> context, SuggestionsBuilder suggestionsBuilder, Operation<CompletableFuture<Suggestions>> op) {
        var shouldSkip = getOrFalse(ResourceOrIdArgumentAnalyzer.Companion.getShouldSkipResourceOrIdSuggestions());
        if(shouldSkip)
            return suggestionsBuilder.buildFuture();
        return op.call(context, suggestionsBuilder);
    }
}