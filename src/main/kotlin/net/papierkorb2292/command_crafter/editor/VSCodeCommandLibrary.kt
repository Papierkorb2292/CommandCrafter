package net.papierkorb2292.command_crafter.editor

import org.eclipse.lsp4j.Command
import org.eclipse.lsp4j.Range

object VSCodeCommandLibrary {
    val moveCursorIntoNodeLeft = Command("Move cursor into node", "cursorLeft")
    fun openFile(uri: String, selectionRange: Range? = null): Command {
        if(selectionRange == null)
            return Command("Open $uri", "vscode.open", listOf(uri))
        return Command("Open $uri", "vscode.open", listOf(
            uri,
            mapOf("selection" to selectionRange)
        ))
    }
}