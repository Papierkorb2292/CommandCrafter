package net.papierkorb2292.command_crafter.editor.processing.codecmod

import com.mojang.brigadier.context.StringRange
import com.mojang.datafixers.util.Pair
import com.mojang.serialization.*
import net.minecraft.core.RegistryAccess
import net.papierkorb2292.command_crafter.editor.processing.AnalyzingResourceCreator
import net.papierkorb2292.command_crafter.editor.processing.BranchBehaviorProvider
import net.papierkorb2292.command_crafter.editor.processing.helper.AnalyzingResult
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.ParentLinks
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.StringContent
import net.papierkorb2292.command_crafter.helper.getOrNull
import net.papierkorb2292.command_crafter.parser.DirectiveStringReader
import net.papierkorb2292.command_crafter.parser.FileMappingInfo
import org.apache.commons.lang3.mutable.MutableObject
import org.eclipse.lsp4j.CompletionItem
import java.util.stream.Stream

interface ExtraDecoderBehavior<TNode : Any> {
    companion object {
        private val CURRENT_EXTRA_DECODER_BEHAVIOR = ScopedValue.newInstance<RegisteredBehavior<*>>()
        val MAP_LIKE_NODE_GETTER = ScopedValue.newInstance<MutableObject<Any>>()
        val IDENTITY_LATE_ADDITION_RUNNER = object : LateAdditionRunner {
            override fun <T> acceptLateAddition(adder: () -> T): T = adder()
        }

        fun <TNode : Any> getCurrentBehavior(ops: DynamicOps<TNode>): ExtraDecoderBehavior<TNode>? {
            val behavior = CURRENT_EXTRA_DECODER_BEHAVIOR.getOrNull() ?: return null
            if(behavior.ops != ops)
                return null
            @Suppress("UNCHECKED_CAST") // We checked
            return behavior.callback as ExtraDecoderBehavior<TNode>
        }

        fun <TResult : Any, TNode : Any> decodeWithBehavior(
            decoder: Decoder<TResult>,
            ops: DynamicOps<TNode>,
            input: TNode,
            extraDecoderBehavior: ExtraDecoderBehavior<TNode>,
        ): DataResult<Pair<TResult, TNode>> =
            ScopedValue.where(CURRENT_EXTRA_DECODER_BEHAVIOR, RegisteredBehavior(extraDecoderBehavior, ops)).call<_, Nothing> {
                decoder.decode(ops, input)
            }

        fun <TResult : Any, TNode : Any> decodeWithBehavior(
            decoder: MapDecoder<TResult>,
            ops: DynamicOps<TNode>,
            input: MapLike<TNode>,
            extraDecoderBehavior: ExtraDecoderBehavior<TNode>,
        ): DataResult<TResult> =
            ScopedValue.where(CURRENT_EXTRA_DECODER_BEHAVIOR, RegisteredBehavior(extraDecoderBehavior, ops)).call<_, Nothing> {
                decoder.decode(ops, input)
            }

        fun <TResult : Any, TNode : Any> decodeWithoutBehavior(
            decoder: Decoder<TResult>,
            ops: DynamicOps<TNode>,
            input: TNode,
        ): DataResult<Pair<TResult, TNode>> =
            ScopedValue.where(CURRENT_EXTRA_DECODER_BEHAVIOR, null).call<_, Nothing> {
                decoder.decode(ops, input)
            }

        fun <TNode : Any> swapOps(oldOps: DynamicOps<TNode>, newOps: DynamicOps<TNode>, callback: () -> Unit) {
            val behavior = CURRENT_EXTRA_DECODER_BEHAVIOR.getOrNull()
            if(behavior?.ops != oldOps) {
                callback()
                return
            }
            @Suppress("UNCHECKED_CAST")
            ScopedValue.where(
                CURRENT_EXTRA_DECODER_BEHAVIOR,
                RegisteredBehavior(behavior.callback as ExtraDecoderBehavior<TNode>, newOps)
            ).call<_, Nothing> { callback() }
        }

        fun <TNode : Any> markCompletelyAccessed(input: Dynamic<TNode>) {
            getCurrentBehavior(input.ops)?.markCompletelyAccessed(input.value)
        }

        fun isPresent(): Boolean =
            CURRENT_EXTRA_DECODER_BEHAVIOR.isBound()
    }

    val branchBehavior: BranchBehavior
        get() = BranchBehavior.forType(BranchBehaviorType.SHORT_CIRCUIT)

    val reader: DirectiveStringReader<AnalyzingResourceCreator>?
        get() = null
    val registries: RegistryAccess?
        get() = reader?.resourceCreator?.registries

    val parentLinks: ParentLinks?
        get() = null

    val onlyContextOps: DynamicOps<TNode>?
        get() = null

    val macroParser: AnalyzingResourceCreator.MacroParser?
        get() = null

    fun <TResult : Any> onError(error: DataResult.Error<TResult>, input: TNode) {}
    fun markStringParseError(input: TNode) {}
    fun <TResult : Any> onResult(result: TResult, isPartial: Boolean, input: TNode) {}
    fun onDecodeStart(input: TNode) {}
    fun <TResult> decodeWithBehavior(branchBehaviorModifier: BranchBehaviorProvider.BranchBehaviorModifier, convertToWarnings: Boolean, decodeCallback: () -> TResult): TResult = decodeCallback()
    fun <TResult> decodeWithBehaviorOptionallyConvertToWarnings(branchBehaviorModifier: BranchBehaviorProvider.BranchBehaviorModifier, decodeCallback: () -> kotlin.Pair<TResult, Boolean>) =
        decodeWithBehavior(branchBehaviorModifier, false, decodeCallback).first
    fun markErrorLateAddition(): LateAdditionRunner = IDENTITY_LATE_ADDITION_RUNNER

    fun markCompletelyAccessed(input: TNode) {}

    fun notePossibleValues(input: TNode, provider: PossibleValue.Provider<TNode>, shouldSuggest: Boolean = true) {}

    fun <TResult> decodeWithoutStringSuggestion(decodeCallback: () -> TResult): TResult = decodeCallback()

    fun hasMacro(node: TNode): Boolean = false

    val nodeAnalyzingTracker: NodeAnalyzingTracker<TNode>?
        get() = null

    interface NodeAnalyzingTracker<TNode : Any> {
        fun registerCallback(node: TNode, analyzingCallback: NodeAnalyzingCallback<TNode>)
    }

    fun interface NodeAnalyzingCallback<TNode : Any> {
        fun analyze(behavior: NodeAnalyzingBehavior<TNode>)
    }

    interface NodeAnalyzingBehavior<TNode : Any> {
        val stringContentGetter: () -> StringContent?
        val range: StringRange
        val baseMappingInfo: FileMappingInfo
        fun tryGetNodeRange(node: TNode): StringRange?
        fun createNodeAnalyzingResultOverlay(): AnalyzingResult
        fun createStringAnalyzingResultOverlay(stringContent: StringContent): AnalyzingResult
        fun finishNodeAnalyzingResultOverlay(analyzingResult: AnalyzingResult, unmappedCursor: Int = Int.MAX_VALUE, stringContent: StringContent? = null)
    }

    data class PossibleValue<out TNode>(val element: TNode, val isNumberABoolean: Boolean = false, val preferHex: Boolean = false, val completionModifier: ((CompletionItem) -> Unit)? = null) {
        fun withIsNumberABoolean() = copy(isNumberABoolean = true)
        fun withPreferHex() = copy(preferHex = true)
        fun withCompletionModifier(modifier: (CompletionItem) -> Unit) = copy(completionModifier = modifier)

        fun interface Provider<out TNode> {
            fun getValue(): Stream<out PossibleValue<TNode>>
        }
    }

    data class RegisteredBehavior<TNode : Any>(val callback: ExtraDecoderBehavior<TNode>, val ops: DynamicOps<TNode>) {}

    class BranchBehavior private constructor(val type: BranchBehaviorType, val nonCanonicalBehavior: NonCanonicalBehavior) {
        companion object {
            // SHORT_CIRCUIT and ALL_POSSIBLE_DECODED only allow NonCanonicalBehavior.KEEP_BRANCH_BEHAVIOR, because that's the behavior used for decoding
            fun forType(type: BranchBehaviorType) = BranchBehavior(type, NonCanonicalBehavior.KEEP_BRANCH_BEHAVIOR)
            fun forAllPossibleEncoded(nonCanonicalBehavior: NonCanonicalBehavior) = BranchBehavior(BranchBehaviorType.ALL_POSSIBLE_ENCODED, nonCanonicalBehavior)
        }

        fun isShortCircuit() = type == BranchBehaviorType.SHORT_CIRCUIT
        fun isAllPossibleDecoded() = type == BranchBehaviorType.ALL_POSSIBLE_DECODED
        fun isAllPossibleEncoded() = type == BranchBehaviorType.ALL_POSSIBLE_ENCODED
    }

    enum class BranchBehaviorType {
        /**
         * The vanilla behavior, using the first successful value
         */
        SHORT_CIRCUIT,

        /**
         * Try out all branches that should add suggestions (for example: try out both options in EitherCodec)
         */
        ALL_POSSIBLE_DECODED,

        /**
         * Try out all branches that could contribute to the encoded value. Useful for resolving nbt paths or analyzing `data merge`.
         * Different to [ALL_POSSIBLE_DECODED] in that [ALL_POSSIBLE_ENCODED] also tries out all options in a dispatch codec, if the type field is not present.
         * Additionally, map errors like missing keys are ignored.
         */
        ALL_POSSIBLE_ENCODED
    }

    enum class NonCanonicalBehavior {
        /**
         * Used inside nbt conditions / nbt paths, since Minecraft won't encode non-canonical values
         */
        IGNORE,
        /**
         * Used inside merge, where non-canonical values can be set, but there won't be anything to merge them with
         */
        DROP_DOWN_TO_DECODE,
        /**
         * Used when decoding data and inside custom data, which will stay untouched by the game, so accessing and merging is allowed. Treats non-canonical values
         * no different to canonical values.
         */
        KEEP_BRANCH_BEHAVIOR
    }

    interface LateAdditionRunner {
        fun <T> acceptLateAddition(adder: () -> T): T
    }
}