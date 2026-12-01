package net.papierkorb2292.command_crafter.editor

import org.eclipse.lsp4j.Command

object VSCodeCommandLibrary {
    val moveCursorIntoNodeLeft = Command("Move cursor into node", "cursorLeft")
    fun openFile(uri: String): Command =
        Command("Open $uri", "vscode.open", listOf(uri))
}