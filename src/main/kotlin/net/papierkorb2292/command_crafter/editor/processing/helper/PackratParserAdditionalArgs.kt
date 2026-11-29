package net.papierkorb2292.command_crafter.editor.processing.helper

import com.mojang.brigadier.context.CommandContextBuilder
import com.mojang.brigadier.context.StringRange
import com.mojang.datafixers.util.Either
import com.mojang.serialization.Decoder
import com.mojang.serialization.DynamicOps
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.nbt.Tag
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.StringRangeTree
import net.papierkorb2292.command_crafter.helper.getOrFalse
import net.papierkorb2292.command_crafter.helper.getOrNull
import net.papierkorb2292.command_crafter.helper.runWithValueSwap
import net.papierkorb2292.command_crafter.parser.helper.RawResource
import org.apache.commons.lang3.mutable.MutableObject

object PackratParserAdditionalArgs {
    val analyzingResult = ScopedValue.newInstance<AnalyzingResultBranchingArgument>()
    val furthestAnalyzingResult = ScopedValue.newInstance<MutableObject<Pair<Int, AnalyzingResult?>>>()
    val stringifiedArgument = ScopedValue.newInstance<StringifiedBranchingArgument>()
    val nbtStringRangeTreeBuilder = ScopedValue.newInstance<StringRangeTreeBranchingArgument<Tag>>()
    val commandContextBuilder = ScopedValue.newInstance<CommandContextBuilderBranchingArgument>()
    val allowMalformed = ScopedValue.newInstance<Boolean>()

    val delayedDecodeNbtAnalyzeCallback = ThreadLocal<(DynamicOps<Tag>, Decoder<*>) -> Unit>()

    private val branchingArgs = listOf(
        BranchingArgumentContainer(analyzingResult, ::AnalyzingResultBranchingArgument),
        BranchingArgumentContainer(stringifiedArgument, ::StringifiedBranchingArgument),
        BranchingArgumentContainer(nbtStringRangeTreeBuilder, ::StringRangeTreeBranchingArgument),
        BranchingArgumentContainer(commandContextBuilder, ::CommandContextBuilderBranchingArgument)
    )

    fun hasArgs() = branchingArgs.any { it.argument.getOrNull() != null }

    fun <T> branchAllArgs(callback: () -> Pair<Boolean, T>): T {
        val branches = branchingArgs.mapNotNull { it.branchArg() }
        var carrier: ScopedValue.Carrier? = null
        for(branch in branches)
            carrier = branch.bind(carrier)
        val result = carrier?.call<Pair<Boolean, T>, RuntimeException> { callback() } ?: callback()
        branches.forEach { it.merge(result.first) }
        return result.second
    }

    fun <T> temporarilyClearArgs(callback: () -> T): T {
        return delayedDecodeNbtAnalyzeCallback.runWithValueSwap(null) {
            ScopedValue.where(analyzingResult, null)
                .where(stringifiedArgument, null)
                .where(nbtStringRangeTreeBuilder, null)
                .where(commandContextBuilder, null)
                .where(allowMalformed, null)
                .where(furthestAnalyzingResult, null)
                .call<_, Nothing> { callback() }
        }
    }

    fun shouldAllowMalformed() = allowMalformed.getOrFalse()

    fun storeFurthestAnalyzingResult(cursor: Int) {
        val analyzingResult = analyzingResult.getOrNull()?.analyzingResult ?: return
        val currentFurthest = furthestAnalyzingResult.getOrNull()?.get() ?: return
        if(cursor >= currentFurthest.first)
            furthestAnalyzingResult.get().value = cursor to analyzingResult
    }

    fun retrieveFurthestAnalyzingResult(): AnalyzingResult? {
        val resultHolder = furthestAnalyzingResult.getOrNull() ?: return null
        return resultHolder.get().second
    }

    fun popAnalyzingResult(target: AnalyzingResult, potentialNodeRange: StringRange?) {
        val parsedAnalyzingResult = analyzingResult.get().analyzingResult
        val furthestAnalyzingResult = retrieveFurthestAnalyzingResult() ?: parsedAnalyzingResult
        target.combineWithActual(furthestAnalyzingResult)

        if(potentialNodeRange != null) {
            // Use parsedAnalyzingResult, because all potential syntax nodes have been merged into that one.
            // Make completions unique, because packrat parsing can result in duplicated completions.
            target.addContinuouslyMappedPotentialSyntaxNode(
                AnalyzingResult.LANGUAGE_COMPLETION_CHANNEL,
                potentialNodeRange,
                parsedAnalyzingResult.withUniqueCompletions()
            )
        }
    }

    interface BranchingArgument<TArg> {
        fun get(): TArg
        fun createBranch(): TArg
        fun mergeBranch(argument: TArg, success: Boolean)
    }

    private interface BranchState {
        fun bind(carrier: ScopedValue.Carrier?): ScopedValue.Carrier
        fun merge(success: Boolean)
    }

    private class BranchingArgumentContainer<TArg, TBranch : BranchingArgument<TArg>>(
        val argument: ScopedValue<TBranch>,
        val argumentWrapper: (TArg) -> TBranch,
    ) {
        fun branchArg(): BranchState? {
            val previousBranch = argument.getOrNull() ?: return null
            val newBranch = argumentWrapper(previousBranch.createBranch())
            return object : BranchState {
                override fun bind(carrier: ScopedValue.Carrier?): ScopedValue.Carrier =
                    if(carrier == null)
                        ScopedValue.where(argument, newBranch)
                    else
                        carrier.where(argument, newBranch)

                override fun merge(success: Boolean) {
                    // Read the branch value after parsing instead of the value `createBranch` returned, since nested branches may have merged into it.
                    previousBranch.mergeBranch(newBranch.get(), success)
                }
            }
        }
    }

    data class AnalyzingResultBranchingArgument(var analyzingResult: AnalyzingResult) : BranchingArgument<AnalyzingResult> {
        override fun get() = analyzingResult
        override fun createBranch() = analyzingResult.copyActual()
        override fun mergeBranch(argument: AnalyzingResult, success: Boolean) {
            if(success) {
                val prev = analyzingResult
                analyzingResult = argument.copyActual()
                analyzingResult.combineWithPotential(prev)
            }
            analyzingResult.combineWithPotentialFinished(argument)
        }
    }

    data class StringifiedBranchingArgument(var stringified: MutableList<Either<String, RawResource>>) : BranchingArgument<MutableList<Either<String, RawResource>>> {
        override fun get() = stringified
        override fun createBranch() = ArrayList(stringified)
        override fun mergeBranch(argument: MutableList<Either<String, RawResource>>, success: Boolean) {
            if(success)
                stringified = argument.toMutableList()
        }
    }

    data class StringRangeTreeBranchingArgument<TNode: Any>(val stringRangeTreeBuilder: StringRangeTree.PartialBuilder<TNode>) : BranchingArgument<StringRangeTree.PartialBuilder<TNode>> {
        override fun get() = stringRangeTreeBuilder
        override fun createBranch() = stringRangeTreeBuilder.pushBuilder()
        override fun mergeBranch(argument: StringRangeTree.PartialBuilder<TNode>, success: Boolean) {
            if(success)
                stringRangeTreeBuilder.popBuilder(argument)
        }
    }

    data class CommandContextBuilderBranchingArgument(var commandContextBuilder: CommandContextBuilder<SuggestionContext>): BranchingArgument<CommandContextBuilder<SuggestionContext>> {
        override fun get() = commandContextBuilder
        override fun createBranch(): CommandContextBuilder<SuggestionContext> = commandContextBuilder.copy()
        override fun mergeBranch(argument: CommandContextBuilder<SuggestionContext>, success: Boolean) {
            if(success)
                commandContextBuilder = argument
        }
    }
}