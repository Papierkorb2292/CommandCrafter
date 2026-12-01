package net.papierkorb2292.command_crafter.editor.processing.code_actions

/**
 * Instances of this interface can be used to mark that certain solutions for code actions have already been handled
 * by a [CodeActionProvider], such that other providers don't add the same kind of solution.
 *
 * For example: One provider might solve an unknown-symbol error by creating a file in the same datapack in a namespace that already exists.
 * It adds the [CreateMissingFileFlag] flag. Another provider with lower priority might also be able to solve
 * the same error by creating a file in a different datapack, which should be skipped.
 */
interface HandledCodeActionFlag {
    object CreateMissingFileFlag : HandledCodeActionFlag {
        override fun toString() = "CreateMissingFileFlag"
    }
}