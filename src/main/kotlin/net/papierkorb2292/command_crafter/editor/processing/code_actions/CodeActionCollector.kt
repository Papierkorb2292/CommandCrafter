package net.papierkorb2292.command_crafter.editor.processing.code_actions

import com.google.gson.JsonObject
import com.mojang.serialization.JsonOps
import net.minecraft.resources.Identifier
import net.papierkorb2292.command_crafter.editor.MinecraftLanguageServer
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.Command
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.jsonrpc.messages.Either
import java.util.*
import java.util.concurrent.CompletableFuture

class CodeActionCollector(
    val params: CodeActionParams,
    val languageServer: MinecraftLanguageServer,
) {
    companion object {
        const val DATA_KEY = "data"
        const val PROVIDER_ID_KEY = "providerId"

        fun resolveCodeAction(
            codeAction: CodeAction,
            providers: Map<Identifier, CodeActionProvider<*>>,
            languageServer: MinecraftLanguageServer,
        ): CompletableFuture<CodeAction> {
            val packedData = codeAction.data
            if(packedData !is JsonObject)
                return CompletableFuture.completedFuture(codeAction)
            val providerId = packedData.get(PROVIDER_ID_KEY)?.asString ?: return CompletableFuture.completedFuture(codeAction)
            val encodedData = packedData.get(DATA_KEY) ?: return CompletableFuture.completedFuture(codeAction)
            val provider = providers[Identifier.tryParse(providerId)]
                ?: return CompletableFuture.completedFuture(codeAction)
            val codec = provider.extraDataCodec.optionalFieldOf("data").codec()
            val extraData = codec.decode(JsonOps.INSTANCE, encodedData).result().orElse(null)?.first
                ?: return CompletableFuture.completedFuture(codeAction)
            codeAction.data = extraData.orElse(null)
            return provider.resolveCodeAction(codeAction, languageServer)
        }
    }

    private val handledFlags = IdentityHashMap<Diagnostic, MutableSet<HandledCodeActionFlag>>()

    fun hasHandledFlag(diagnostic: Diagnostic, flag: HandledCodeActionFlag): Boolean =
        handledFlags[diagnostic]?.contains(flag) ?: false

    fun addHandledFlag(diagnostic: Diagnostic, flag: HandledCodeActionFlag) {
        handledFlags.getOrPut(diagnostic) { mutableSetOf() }.add(flag)
    }

    /**
     * Collects code actions from all given providers. Providers earlier in the list have higher priority,
     * meaning they are called first, and they get to add handled flags first.
     */
    fun collect(providers: Iterable<CodeActionProvider<*>>): CompletableFuture<List<Either<Command, CodeAction>>> =
        providers.fold(CompletableFuture.completedFuture(emptyList())) { collected, provider ->
            collected.thenCompose { actions ->
                provider.getAvailableCodeActions(this).thenApply { providerActions ->
                    actions + encodeActions(provider, providerActions)
                }
            }
        }

    private fun <TExtraData : Any> encodeActions(
        provider: CodeActionProvider<TExtraData>,
        actions: List<Either<Command, CodeAction>>,
    ): List<Either<Command, CodeAction>> = actions.map { providerAction ->
        if(providerAction.isRight) {
            val codeAction = providerAction.right
            encodeData(provider, codeAction)
            Either.forRight(codeAction)
        } else providerAction
    }

    private fun <TExtraData : Any> encodeData(
        provider: CodeActionProvider<TExtraData>,
        codeAction: CodeAction,
    ) {
        val data = codeAction.data
        val codec = provider.extraDataCodec.optionalFieldOf("data").codec()
        @Suppress("UNCHECKED_CAST")
        val encodedData = codec.encodeStart(JsonOps.INSTANCE, Optional.ofNullable(data as TExtraData?)).orThrow
        codeAction.data = JsonObject().apply {
            addProperty(PROVIDER_ID_KEY, provider.providerId.toString())
            add(DATA_KEY, encodedData)
        }
    }
}