package net.papierkorb2292.command_crafter.mixin.editor.processing;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.util.parsing.packrat.commands.CommandParserState;
import net.minecraft.util.parsing.packrat.commands.Grammar;
import net.papierkorb2292.command_crafter.editor.processing.BranchBehaviorProvider;
import net.papierkorb2292.command_crafter.editor.processing.command_arguments.CompoundTagArgumentAnalyzer;
import net.papierkorb2292.command_crafter.editor.processing.helper.*;
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.DataObjectDecoding;
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.MalformedStringDecoderAnalyzing;
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.StringRangeTree;
import net.papierkorb2292.command_crafter.parser.helper.NodeAnalyzingExecutor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(TagParser.class)
public abstract class TagParserMixin<T> implements StringRangeTreeCreator<Tag>, AllowMalformedContainer, AnalyzingResultCreator {
    private @Nullable StringRangeTree.Builder<Tag> command_crafter$stringRangeTreeBuilder;
    private boolean command_crafter$allowMalformed = false;
    private @Nullable AnalyzingResult command_crafter$analyzingResult;

    @Override
    public void command_crafter$setAllowMalformed(boolean allowMalformed) {
        command_crafter$allowMalformed = allowMalformed;
    }

    @Override
    public boolean command_crafter$getAllowMalformed() {
        return command_crafter$allowMalformed;
    }

    @Override
    public void command_crafter$setStringRangeTreeBuilder(@NotNull StringRangeTree.Builder<Tag> builder) {
        command_crafter$stringRangeTreeBuilder = builder;
    }

    @Override
    public void command_crafter$setAnalyzingResult(AnalyzingResult analyzingResult) {
        this.command_crafter$analyzingResult = analyzingResult;
    }

    @WrapOperation(
            method = {"parseFully(Lnet/minecraft/util/parsing/packrat/commands/CommandParserState;)Ljava/lang/Object;","parseAsArgument"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/parsing/packrat/commands/Grammar;parseForCommands(Lnet/minecraft/util/parsing/packrat/commands/CommandParserState;)Ljava/lang/Object;"
            )
    )
    private T command_crafter$setAdditionalPackratParserArgs(Grammar<CommandParserState, T> instance, CommandParserState reader, Operation<T> op) {
        return PackratParserAdditionalArgs.INSTANCE.temporarilyClearArgs(() -> {
            final StringRangeTree.PartialBuilder<Tag> partialStringRangeTreeBuilder =
                    command_crafter$stringRangeTreeBuilder != null
                            ? new StringRangeTree.PartialBuilder<>()
                            : null;
            var carrier = ScopedValue.where(
                    PackratParserAdditionalArgs.INSTANCE.getAllowMalformed(),
                    command_crafter$allowMalformed
            );
            if (command_crafter$stringRangeTreeBuilder != null) {
                carrier = carrier.where(
                        PackratParserAdditionalArgs.INSTANCE.getNbtStringRangeTreeBuilder(),
                        new PackratParserAdditionalArgs.StringRangeTreeBranchingArgument<>(partialStringRangeTreeBuilder)
                );
            }
            if (command_crafter$analyzingResult != null) {
                carrier = carrier.where(
                        PackratParserAdditionalArgs.INSTANCE.getAnalyzingResult(),
                        new PackratParserAdditionalArgs.AnalyzingResultBranchingArgument(command_crafter$analyzingResult.copyInput())
                );
            }
            return carrier.call(() -> {
                final var tag = op.call(instance, reader);
                if (command_crafter$analyzingResult != null) {
                    PackratParserAdditionalArgs.INSTANCE.popAnalyzingResult(command_crafter$analyzingResult, null);
                }
                if (partialStringRangeTreeBuilder != null) {
                    partialStringRangeTreeBuilder.addToBasicBuilder(command_crafter$stringRangeTreeBuilder);
                }
                return tag;
            });
        });
    }

    private static MalformedStringDecoderAnalyzing<DataObjectDecoding.EmbeddedNbtDecoderData<?>> command_crafter$decoderAnalyzing;

    @ModifyExpressionValue(
            method = "<clinit>",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/serialization/codecs/PrimitiveCodec;comapFlatMap(Ljava/util/function/Function;Ljava/util/function/Function;)Lcom/mojang/serialization/Codec;"
            )
    )
    private static Codec<CompoundTag> command_crafter$storeFlattenedCodecInput(Codec<CompoundTag> codec) {
        command_crafter$decoderAnalyzing = new MalformedStringDecoderAnalyzing<>(
                (dynamic) -> DataObjectDecoding.Companion.getEmbeddedNbtDecoder(dynamic.getValue()),
                (decoderData, result, _, reader, _, _) -> {
                    CompoundTagArgumentAnalyzer.Companion.analyzeReader(
                            reader,
                            result,
                            decoderData != null ? decoderData.getBranchBehaviorModifier().apply(BranchBehaviorProvider.Decode.INSTANCE) : null,
                            decoderData != null ? decoderData.getDecoder() : null,
                            NodeAnalyzingExecutor.Immediate.INSTANCE
                    );
                }
        );
        return command_crafter$decoderAnalyzing.wrapCodec(codec);
    }

    @ModifyReturnValue(
            method = "<clinit> -> Ljava/util/function/Function;apply(Ljava/lang/String;)Lcom/mojang/serialization/DataResult;",  // Targets comapFlatMap for CODEC
            at = @At("RETURN:FIRST")
    )
    private static DataResult<?> command_crafter$finishFlattenedCodecAnalyzingResult(DataResult<?> result, String s) {
        command_crafter$decoderAnalyzing.onParsed(result.isSuccess() ? Integer.MAX_VALUE : s.length(), null);
        return result;
    }

    @ModifyReturnValue(
            method = "<clinit> -> Ljava/util/function/Function;apply(Ljava/lang/String;)Lcom/mojang/serialization/DataResult;",  // Targets comapFlatMap for CODEC
            at = @At("RETURN:LAST")
    )
    private static DataResult<?> command_crafter$markFlattenedCodecSyntaxError(DataResult<?> result, String s, @Local CommandSyntaxException exception) {
        command_crafter$decoderAnalyzing.onParsed(exception.getCursor(), exception.getMessage());
        return result;
    }
}