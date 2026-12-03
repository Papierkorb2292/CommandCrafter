package net.papierkorb2292.command_crafter.editor.processing.code_actions

import com.mojang.serialization.Codec
import com.mojang.serialization.MapCodec
import net.minecraft.resources.Identifier
import net.papierkorb2292.command_crafter.editor.MinecraftLanguageServer
import net.papierkorb2292.command_crafter.editor.VSCodeCommandLibrary
import net.papierkorb2292.command_crafter.editor.debugger.helper.removeExtension
import net.papierkorb2292.command_crafter.editor.files.FileType
import net.papierkorb2292.command_crafter.editor.processing.DiagnosticDataAdapter
import net.papierkorb2292.command_crafter.editor.processing.PackContentFileType
import net.papierkorb2292.command_crafter.editor.processing.symbols.WorkspacePackInfo
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.jsonrpc.messages.Either
import java.util.concurrent.CompletableFuture

private val unitCodec: Codec<Unit> = MapCodec.unitCodec(Unit)

/**
 * Provides code actions that try to create the missing file in the same pack, if the pack already contains the namespace
 */
object CreateFileSymbolInSamePackWithExistingNamespace : CodeActionProvider<Unit> {
    override val providerId: Identifier =
        Identifier.fromNamespaceAndPath("command_crafter", "create_symbol_in_same_pack_with_existing_namespace")
    override val extraDataCodec: Codec<Unit>
        get() = unitCodec

    override fun getAvailableCodeActions(
        collector: CodeActionCollector
    ): CompletableFuture<List<Either<Command, CodeAction>>> =
        getAvailableCreateSymbolActions(collector, ::findSameDatapackTargetUris)

    private fun findSameDatapackTargetUris(
        languageServer: MinecraftLanguageServer,
        packInfo: WorkspacePackInfo,
        diagnostic: Diagnostic,
        type: PackContentFileType,
        id: Identifier,
    ): CompletableFuture<CodeAction?> {
        if(packInfo.packType != null && packInfo.packType != type.packType)
            // Only pick the pack if it has the correct pack type, or (just in case) a pack type that couldn't be determined
            return CompletableFuture.completedFuture(null)
        val namespaceUri = packInfo.baseUri.resolve("${type.packType.folderName}/${id.namespace}")
        return languageServer.getFileAccess()!!.statFile(namespaceUri.toString()).thenApply { namespaceStat ->
            if(namespaceStat != null && namespaceStat.type.hasFlag(FileType.DIRECTORY))
                buildCodeAction(packInfo, type, id, diagnostic)
            else
                null
        }
    }

    override fun resolveCodeAction(
        codeAction: CodeAction,
        languageServer: MinecraftLanguageServer
    ): CompletableFuture<CodeAction> {
        return removeTextEditIfFileExists(codeAction, languageServer)
    }
}

/**
 * If the namespace wasn't found in the same pack, this provides code actions that try to create the missing file
 * in another pack that has the namespace
 */
object CreateFileSymbolInOtherPackWithExistingNamespace : CodeActionProvider<Unit> {
    override val providerId: Identifier =
        Identifier.fromNamespaceAndPath("command_crafter", "create_symbol_in_other_pack_with_existing_namespace")
    override val extraDataCodec: Codec<Unit>
        get() = unitCodec

    override fun getAvailableCodeActions(
        collector: CodeActionCollector
    ): CompletableFuture<List<Either<Command, CodeAction>>> =
        getAvailableCreateSymbolActions(collector, ::findOtherDatapackTargetUris)

    private fun findOtherDatapackTargetUris(
        languageServer: MinecraftLanguageServer,
        packInfo: WorkspacePackInfo,
        diagnostic: Diagnostic,
        type: PackContentFileType,
        id: Identifier,
    ): CompletableFuture<CodeAction?> {
        val targetFutures = languageServer.workspaceManager.getWorkspacePackInfos().mapNotNull { otherPackInfo ->
            if(otherPackInfo.toString() == packInfo.baseUri.toString())
                return@mapNotNull null
            if(otherPackInfo.packType != null && otherPackInfo.packType != type.packType)
                return@mapNotNull null

            val namespaceUri = otherPackInfo.baseUri.resolve("${type.packType.folderName}/${id.namespace}")
            languageServer.getFileAccess()!!.statFile(namespaceUri.toString()).thenApply { namespaceStat ->
                if(namespaceStat == null)
                    return@thenApply null
                buildCodeAction(otherPackInfo, type, id, diagnostic)
            }
        }
        if(targetFutures.isEmpty())
            return CompletableFuture.completedFuture(null)
        return CompletableFuture.allOf(*targetFutures.toTypedArray()).thenApply {
            targetFutures.firstNotNullOfOrNull { it.join() }
        }
    }

    override fun resolveCodeAction(
        codeAction: CodeAction,
        languageServer: MinecraftLanguageServer
    ): CompletableFuture<CodeAction> {
        return removeTextEditIfFileExists(codeAction, languageServer)
    }
}

/**
 * If the namespace wasn't found in any pack, this provides code actions that try to create the missing file
 * in the same pack and also create the namespace folder
 */
object CreateFileSymbolAndNamespace : CodeActionProvider<Unit> {
    override val providerId: Identifier =
        Identifier.fromNamespaceAndPath("command_crafter", "create_symbol_and_namespace")
    override val extraDataCodec: Codec<Unit>
        get() = unitCodec

    override fun getAvailableCodeActions(
        collector: CodeActionCollector
    ): CompletableFuture<List<Either<Command, CodeAction>>> =
        getAvailableCreateSymbolActions(collector, ::findNewNamespaceTargetUris)

    private fun findNewNamespaceTargetUris(
        languageServer: MinecraftLanguageServer,
        packInfo: WorkspacePackInfo,
        diagnostic: Diagnostic,
        type: PackContentFileType,
        id: Identifier,
    ): CompletableFuture<CodeAction?> {
        if(packInfo.packType != null && packInfo.packType != type.packType) {
            // Can't use the pack that the file is in because it has the wrong pack type. Search for another pack that has the correct pack type
            val targetFutures = languageServer.workspaceManager.getWorkspacePackInfos().mapNotNull { otherPackInfo ->
                if(otherPackInfo.packType != null && otherPackInfo.packType != type.packType)
                    return@mapNotNull null
                val namespaceUri = otherPackInfo.baseUri.resolve("${type.packType.folderName}/${id.namespace}")
                languageServer.getFileAccess()!!.statFile(namespaceUri.toString()).thenApply { namespaceStat ->
                    if(namespaceStat == null)
                        return@thenApply null
                    buildCodeAction(otherPackInfo, type, id, diagnostic)
                }
            }
            if(targetFutures.isEmpty())
                return CompletableFuture.completedFuture(null)
            return CompletableFuture.allOf(*targetFutures.toTypedArray()).thenApply {
                targetFutures.firstNotNullOfOrNull { it.join() }
            }
        }
        val namespaceUri = packInfo.baseUri.resolve("${type.packType.folderName}/${id.namespace}")
        return languageServer.getFileAccess()!!.statFile(namespaceUri.toString()).thenApply { namespaceStat ->
            if(namespaceStat != null)
                return@thenApply null
            buildCodeAction(packInfo, type, id, diagnostic)
        }
    }

    override fun resolveCodeAction(
        codeAction: CodeAction,
        languageServer: MinecraftLanguageServer
    ): CompletableFuture<CodeAction> {
        return removeTextEditIfFileExists(codeAction, languageServer)
    }
}

private fun getAvailableCreateSymbolActions(
    collector: CodeActionCollector,
    codeActionGetter: (
        MinecraftLanguageServer,
        WorkspacePackInfo,
        Diagnostic,
        PackContentFileType,
        Identifier,
    ) -> CompletableFuture<CodeAction?>,
): CompletableFuture<List<Either<Command, CodeAction>>> {
    val handleableDiagnostics = collector.params.context.diagnostics.mapNotNull { diagnostic ->
        if(collector.hasHandledFlag(diagnostic, HandledCodeActionFlag.CreateMissingFileFlag))
            return@mapNotNull null
        val missingSymbol = DiagnosticDataAdapter(diagnostic).getMissingSymbolInfo()
            ?: return@mapNotNull null
        val type = missingSymbol.type as? PackContentFileType ?: return@mapNotNull null

        if(MinecraftLanguageServer.fileSymbolInfos[type]?.codeActionCreationText == null)
            return@mapNotNull null // This PackContentFileType doesn't support code action creation

        val id = missingSymbol.key as Identifier
        Triple(diagnostic, type, id)
    }

    if(handleableDiagnostics.isEmpty())
        return CompletableFuture.completedFuture(emptyList())

    val languageServer = collector.languageServer
    val document = languageServer.getOpenFile(collector.params.textDocument.uri)
        ?: return CompletableFuture.completedFuture(emptyList())
    val packInfo = document.workspacePackInfo
        ?: return CompletableFuture.completedFuture(emptyList())

    val actionFutures = handleableDiagnostics.map { (diagnostic, type, id) ->
        codeActionGetter(languageServer, packInfo, diagnostic, type, id).thenApply { codeAction ->
            if(codeAction != null)
                collector.addHandledFlag(diagnostic, HandledCodeActionFlag.CreateMissingFileFlag)
            codeAction
        }
    }
    return CompletableFuture.allOf(*actionFutures.toTypedArray()).thenApply {
        actionFutures.mapNotNull { Either.forRight(it.join() ?: return@mapNotNull null) }
    }
}

private fun buildCodeAction(
    packInfo: WorkspacePackInfo,
    type: PackContentFileType,
    id: Identifier,
    diagnostic: Diagnostic
): CodeAction {
    val targetUri = packInfo.baseUri.resolve(
        "${type.packType.folderName}/${id.namespace}/${type.contentTypePath}/${id.path}"
    ).toString()
    val (content, selectionRange) = MinecraftLanguageServer.fileSymbolInfos[type]!!.codeActionCreationText!!
    val idWithoutExtension = id.removeExtension(".${MinecraftLanguageServer.fileSymbolInfos[type]!!.fileExtension}")
    return CodeAction("Create '$idWithoutExtension' in '${packInfo.packFolderName}'").apply {
        kind = CodeActionKind.QuickFix
        this.diagnostics = listOf(diagnostic)
        edit = WorkspaceEdit().apply {
            documentChanges = listOf(
                Either.forRight<TextDocumentEdit, ResourceOperation>(
                    // Note that vscode automatically creates parent folders
                    CreateFile(targetUri)
                ),
                Either.forLeft(
                    TextDocumentEdit(
                        VersionedTextDocumentIdentifier().apply { uri = targetUri },
                        listOf(TextEdit(Range(Position(), Position()), content))
                    )
                )
            )
        }
        command = VSCodeCommandLibrary.openFile(targetUri, selectionRange)
        isPreferred = true
    }
}

private fun removeTextEditIfFileExists(action: CodeAction, languageServer: MinecraftLanguageServer): CompletableFuture<CodeAction> {
    // Sanity check that the file still doesn't exist (or maybe it was created since code actions were requested). In that case it should not be edited.
    val uri = action.edit?.documentChanges?.firstNotNullOfOrNull { change ->
        if(change.isLeft)
            change.left.textDocument.uri
        else
            null
    } ?: return CompletableFuture.completedFuture(action)

    return languageServer.getFileAccess()!!.statFile(uri).thenApply { stat ->
        if(stat != null && stat.type.hasFlag(FileType.FILE)) {
            action.edit?.documentChanges = action.edit?.documentChanges?.filterNot { change ->
                change.isLeft && change.left.textDocument.uri == uri
            }
        }
        action
    }
}