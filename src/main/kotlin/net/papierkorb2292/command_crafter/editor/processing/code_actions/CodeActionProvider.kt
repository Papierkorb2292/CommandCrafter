package net.papierkorb2292.command_crafter.editor.processing.code_actions

import com.mojang.serialization.Codec
import net.minecraft.resources.Identifier
import net.papierkorb2292.command_crafter.editor.MinecraftLanguageServer
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.Command
import org.eclipse.lsp4j.jsonrpc.messages.Either
import java.util.concurrent.CompletableFuture

interface CodeActionProvider<TExtraData : Any> {
    val providerId: Identifier
    /**
     * The codec used to encode/decode the [CodeAction.data] field if it isn't `null`.
     */
    val extraDataCodec: Codec<TExtraData>

    fun getAvailableCodeActions(
        collector: CodeActionCollector
    ): CompletableFuture<List<Either<Command, CodeAction>>>

    /**
     * Can add additional information to the code action that might be more expensive to compute, e.g. text edits.
     * The [CodeAction.data] that this method receives is the same that was provided by [getAvailableCodeActions]
     * (after being encoded and decoded using [extraDataCodec]).
     */
    fun resolveCodeAction(
        codeAction: CodeAction,
        languageServer: MinecraftLanguageServer
    ): CompletableFuture<CodeAction> {
        return CompletableFuture.completedFuture(codeAction)
    }
}