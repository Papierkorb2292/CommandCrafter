package net.papierkorb2292.command_crafter.editor.processing

import com.mojang.brigadier.suggestion.Suggestions
import java.util.concurrent.CompletableFuture

class ServersideSuggestionGetter(
    private val provider: () -> CompletableFuture<Suggestions>
) {
    private var hasRequestedSuggestions = false

    fun getSuggestions(): CompletableFuture<Suggestions> {
        if(!hasRequestedSuggestions) {
            // Only allow once per completion invocation to reduce unnecessary processing
            hasRequestedSuggestions = true
            return provider()
        }
        return Suggestions.empty()
    }
}