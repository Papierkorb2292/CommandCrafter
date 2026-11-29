package net.papierkorb2292.command_crafter.mixin.editor.processing;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.IdentifierException;
import net.minecraft.advancements.predicates.MinMaxBounds;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.commands.arguments.selector.options.EntitySelectorOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.papierkorb2292.command_crafter.editor.processing.*;
import net.papierkorb2292.command_crafter.editor.processing.helper.AllowMalformedContainer;
import net.papierkorb2292.command_crafter.editor.processing.helper.AnalyzingResultCreator;
import net.papierkorb2292.command_crafter.editor.processing.helper.AnalyzingResultDataContainer;
import net.papierkorb2292.command_crafter.editor.processing.helper.StringRangeTreeCreator;
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.DataObjectDecoding;
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.StringRangeTree;
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.TreeOperations;
import net.papierkorb2292.command_crafter.parser.DirectiveStringReader;
import net.papierkorb2292.command_crafter.parser.helper.AnalyzedRegistryEntryList;
import net.papierkorb2292.command_crafter.parser.languages.VanillaLanguage;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Slice;

import java.util.function.Predicate;

import static net.papierkorb2292.command_crafter.helper.UtilKt.getOrNull;

@SuppressWarnings("unused")
@Mixin(EntitySelectorOptions.class)
public class EntitySelectorOptionsMixin {

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=x"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightXOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getNUMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=y"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightYOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getNUMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=z"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightZOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getNUMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=dx"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightDXOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getNUMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=dy"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightDYOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getNUMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=dz"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightDZOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getNUMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=distance"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightDistanceOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getNUMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=level"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightLevelOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getNUMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=limit"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightLimitOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getNUMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=x_rotation"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightXRotationOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getNUMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=y_rotation"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightYRotationOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getNUMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=name"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightNameOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getSTRING());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=team"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightTeamOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getSTRING());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=tag"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightTagOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getSTRING());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=sort"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightSortOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getENUM_MEMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=gamemode"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightGamemodeOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getENUM_MEMBER());
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=type"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightTypeOption(EntitySelectorOptions.Modifier handler) {
        return selectorReader -> {
            var analyzingResult = ((AnalyzingResultDataContainer)selectorReader).command_crafter$getAnalyzingResult();
            var reader = selectorReader.getReader();
            if(analyzingResult == null || !(reader instanceof DirectiveStringReader<?> directiveReader) || !(directiveReader.getResourceCreator() instanceof AnalyzingResourceCreator)) {
                handler.handle(selectorReader);
                return;
            }
            var hasNegationChar = false;
            var maxEndCursor = reader.getCursor();
            if(reader.canRead()) {
                if(reader.peek() == '!') {
                    hasNegationChar = true;
                    reader.skip();
                }
                var startCursor = reader.getCursor();
                var isTag = reader.canRead() && reader.peek() == '#';
                if(isTag) reader.skip();
                try {
                    var tagId = Identifier.read(reader);
                    if(isTag) {
                        //noinspection unchecked
                        IdArgumentTypeAnalyzer.INSTANCE.analyzeForId(
                                tagId,
                                PackContentFileType.Companion.getOrCreateTypeForRegistryTag(Registries.ENTITY_TYPE),
                                new StringRange(startCursor, reader.getCursor()),
                                analyzingResult,
                                (DirectiveStringReader<AnalyzingResourceCreator>) reader,
                                null
                        );
                    } else {
                        if(tagId.equals(Identifier.withDefaultNamespace("player")))
                            selectorReader.setIncludesEntities(false);
                        analyzingResult.getSemanticTokens().addMultiline(
                                startCursor,
                                reader.getCursor() - startCursor,
                                TokenType.Companion.getPARAMETER(),
                                0
                        );
                    }
                } catch(IdentifierException ignored) { }
                maxEndCursor = reader.getCursor();
                reader.setCursor(startCursor);
            }
            if(VanillaLanguage.Companion.isReaderInlineResources(reader)) {
                var isInlineTag = reader.canRead() && reader.peek() == '[';
                //noinspection unchecked
                var parsed = VanillaLanguage.Companion.analyzeRegistryTagTuple((DirectiveStringReader<AnalyzingResourceCreator>) reader, BuiltInRegistries.ENTITY_TYPE, false, hasNegationChar, true);
                if(parsed instanceof AnalyzedRegistryEntryList<EntityType<?>> analyzed) {
                    if(!isInlineTag) {
                        parsed.getAnalyzingResult().getDiagnostics().removeIf(diagnostic -> diagnostic.getSeverity() == DiagnosticSeverity.Error);
                        parsed.getAnalyzingResult().getSemanticTokens().clear();
                    }
                    analyzingResult.combineWith(analyzed.getAnalyzingResult());
                }
                if(reader.getCursor() > maxEndCursor)
                    maxEndCursor = reader.getCursor();
            }
            reader.setCursor(maxEndCursor);
        };
    }

    @ModifyArg(
            method = "bootStrap",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions;register(Ljava/lang/String;Lnet/minecraft/commands/arguments/selector/options/EntitySelectorOptions$Modifier;Ljava/util/function/Predicate;Lnet/minecraft/network/chat/Component;)V",
                    ordinal = 0
            ),
            slice = @Slice(
                    from = @At(
                            value = "CONSTANT",
                            args = "stringValue=predicate"
                    )
            )
    )
    private static EntitySelectorOptions.Modifier command_crafter$highlightPredicateOption(EntitySelectorOptions.Modifier handler) {
        return command_crafter$highlightFullOption(handler, TokenType.Companion.getPARAMETER());
    }

    private static EntitySelectorOptions.Modifier command_crafter$highlightFullOption(EntitySelectorOptions.Modifier handler, TokenType tokenType) {
        return selectorReader -> {
            var cursor = selectorReader.getReader().getCursor();
            handler.handle(selectorReader);
            var analyzingResult = ((AnalyzingResultDataContainer)selectorReader).command_crafter$getAnalyzingResult();
            if(analyzingResult != null) {
                analyzingResult.getSemanticTokens().addMultiline(
                        cursor,
                        selectorReader.getReader().getCursor() - cursor,
                        tokenType,
                        0
                );
            }
        };
    }

    @WrapOperation(
            method = "bootStrap -> *", // Targets lambda passed to register for the nbt option
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/nbt/TagParser;parseCompoundAsArgument(Lcom/mojang/brigadier/StringReader;)Lnet/minecraft/nbt/CompoundTag;"
            )
    )
    private static CompoundTag command_crafter$highlightNbtOption(StringReader reader, Operation<CompoundTag> op, EntitySelectorParser selectorReader) throws CommandSyntaxException {
        var analyzingResult = ((AnalyzingResultDataContainer)selectorReader).command_crafter$getAnalyzingResult();
        if(analyzingResult == null)
            return op.call(reader);
        //noinspection unchecked
        var directiveReader = (DirectiveStringReader<AnalyzingResourceCreator>) selectorReader.getReader();
        var treeBuilder = new StringRangeTree.Builder<Tag>();
        var nbtReader = TagParser.create(NbtOps.INSTANCE);
        //noinspection unchecked
        ((StringRangeTreeCreator<Tag>)nbtReader).command_crafter$setStringRangeTreeBuilder(treeBuilder);
        ((AllowMalformedContainer)nbtReader).command_crafter$setAllowMalformed(true);
        ((AnalyzingResultCreator)nbtReader).command_crafter$setAnalyzingResult(analyzingResult);
        var nbt = nbtReader.parseAsArgument(directiveReader);
        var tree = treeBuilder.build(nbt);
        var decoder = getOrNull(DataObjectDecoding.Companion.getSELECTOR_NBT_DECODER());
        TreeOperations.Companion.forNbt(
                tree,
                directiveReader
        ).withBranchBehaviorProvider(BranchBehaviorProvider.Companion.getForPathLookup(null))
                .withDiagnosticSeverity(DiagnosticSeverity.Warning)
                .analyzeFull(analyzingResult, decoder);
        return nbt instanceof CompoundTag ? (CompoundTag)nbt : null;
    }

    @ModifyExpressionValue(
            method = "bootStrap -> *", // Targets lambda passed to register for the score option
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/brigadier/StringReader;readUnquotedString()Ljava/lang/String;"
            ),
            slice = @Slice(
                    to = @At(
                            value = "INVOKE",
                            target = "Lnet/minecraft/commands/arguments/selector/EntitySelectorParser;scoresOption()Lnet/minecraft/commands/arguments/selector/options/SetOnceOptionState;"
                    )
            )
    )
    private static String command_crafter$highlightScoreOptionScoreboardName(String name, EntitySelectorParser selectorReader) {
        var analyzingResult = ((AnalyzingResultDataContainer)selectorReader).command_crafter$getAnalyzingResult();
        if(analyzingResult != null) {
            analyzingResult.getSemanticTokens().addMultiline(
                    selectorReader.getReader().getCursor() - name.length(),
                    name.length(),
                    TokenType.Companion.getPROPERTY(),
                    0
            );
        }
        return name;
    }

    @WrapOperation(
            method = "bootStrap -> *", // Targets lambda passed to register for the score option
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/advancements/predicates/MinMaxBounds$Ints;fromReader(Lcom/mojang/brigadier/StringReader;)Lnet/minecraft/advancements/predicates/MinMaxBounds$Ints;"
            ),
            slice = @Slice(
                    to = @At(
                            value = "INVOKE",
                            target = "Lnet/minecraft/commands/arguments/selector/EntitySelectorParser;scoresOption()Lnet/minecraft/commands/arguments/selector/options/SetOnceOptionState;"
                    )
            )
    )
    private static MinMaxBounds.Ints command_crafter$highlightScoreOptionNumber(StringReader reader, Operation<MinMaxBounds.Ints> op, EntitySelectorParser selectorReader) {
        var analyzingResult = ((AnalyzingResultDataContainer)selectorReader).command_crafter$getAnalyzingResult();
        if (analyzingResult == null)
            return op.call(reader);

        var startCursor = reader.getCursor();
        var result = op.call(reader);
        analyzingResult.getSemanticTokens().addMultiline(
                startCursor,
                selectorReader.getReader().getCursor() - startCursor,
                TokenType.Companion.getNUMBER(),
                0
        );
        return result;
    }

    @WrapOperation(
            method = "bootStrap -> *", // Targets lambda passed to register for the advancements option
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/resources/Identifier;read(Lcom/mojang/brigadier/StringReader;)Lnet/minecraft/resources/Identifier;"
            ),
            slice = @Slice(
                    to = @At(
                            value = "INVOKE",
                            target = "Lnet/minecraft/commands/arguments/selector/EntitySelectorParser;advancementsOption()Lnet/minecraft/commands/arguments/selector/options/SetOnceOptionState;"
                    )
            )
    )
    private static Identifier command_crafter$highlightAdvancementOptionIdentifier(StringReader reader, Operation<Identifier> original, EntitySelectorParser selectorReader) {
        var analyzingResult = ((AnalyzingResultDataContainer)selectorReader).command_crafter$getAnalyzingResult();
        if (analyzingResult == null)
            return original.call(reader);
        var startCursor = reader.getCursor();
        var id = original.call(reader);
        analyzingResult.getSemanticTokens().addMultiline(
                startCursor,
                selectorReader.getReader().getCursor() - startCursor,
                TokenType.Companion.getPROPERTY(),
                0
        );
        return id;
    }

    @ModifyExpressionValue(
            method = "bootStrap -> *", // Targets lambda passed to register for the advancements option
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/brigadier/StringReader;readUnquotedString()Ljava/lang/String;"
            ),
            slice = @Slice(
                    to = @At(
                            value = "INVOKE",
                            target = "Lnet/minecraft/commands/arguments/selector/EntitySelectorParser;advancementsOption()Lnet/minecraft/commands/arguments/selector/options/SetOnceOptionState;"
                    )
            )
    )
    private static String command_crafter$highlightAdvancementOptionCriterionName(String name, EntitySelectorParser selectorReader) {
        var analyzingResult = ((AnalyzingResultDataContainer)selectorReader).command_crafter$getAnalyzingResult();
        if(analyzingResult != null) {
            analyzingResult.getSemanticTokens().addMultiline(
                    selectorReader.getReader().getCursor() - name.length(),
                    name.length(),
                    TokenType.Companion.getPROPERTY(),
                    0
            );
        }
        return name;
    }

    @ModifyExpressionValue(
            method = "bootStrap -> *", // Targets lambda passed to register for the advancements option
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/brigadier/StringReader;readBoolean()Z"
            ),
            slice = @Slice(
                    to = @At(
                            value = "INVOKE",
                            target = "Lnet/minecraft/commands/arguments/selector/EntitySelectorParser;advancementsOption()Lnet/minecraft/commands/arguments/selector/options/SetOnceOptionState;"
                    )
            )
    )
    private static boolean command_crafter$highlightAdvancementOptionBoolean(boolean value, EntitySelectorParser selectorReader) {
        var analyzingResult = ((AnalyzingResultDataContainer)selectorReader).command_crafter$getAnalyzingResult();
        if(analyzingResult != null) {
            var length = value ? 4 : 5;
            analyzingResult.getSemanticTokens().addMultiline(
                    selectorReader.getReader().getCursor() - length,
                    length,
                    TokenType.Companion.getENUM_MEMBER(),
                    0
            );
        }
        return value;
    }

    @WrapOperation(
            method = "bootStrap -> *", // Targets lambda passed to register for the type option
            at = @At(
                    value = "INVOKE:FIRST",
                    target = "Lnet/minecraft/commands/arguments/selector/EntitySelectorParser;addPredicate(Ljava/util/function/Predicate;)V"
            ),
            slice = @Slice(
                    from = @At(
                            value = "INVOKE",
                            target = "Lnet/minecraft/core/DefaultedRegistry;getOptional(Lnet/minecraft/resources/Identifier;)Ljava/util/Optional;"
                    )
            )
    )
    private static void command_crafter$trackIdTypePredicate(EntitySelectorParser parser, Predicate<Entity> predicate, Operation<Void> op) {
        final var tracker = getOrNull(DataObjectDecoding.Companion.getSELECTOR_TYPE_PREDICATE_TRACKER());
        if(tracker != null)
            tracker.add(predicate);
        op.call(parser, predicate);
    }

    @WrapOperation(
            method = "bootStrap -> *", // Targets lambda passed to register for the type option
            at = @At(
                    value = "INVOKE:FIRST",
                    target = "Lnet/minecraft/commands/arguments/selector/EntitySelectorParser;addPredicate(Ljava/util/function/Predicate;)V"
            ),
            slice = @Slice(
                    from = @At(
                            value = "INVOKE",
                            target = "Lnet/minecraft/tags/TagKey;create(Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/resources/Identifier;)Lnet/minecraft/tags/TagKey;"
                    )
            )
    )
    private static void command_crafter$trackTagTypePredicate(EntitySelectorParser parser, Predicate<Entity> predicate, Operation<Void> op, @Local(name = "key") TagKey<EntityType<?>> id) {
        final var tracker = getOrNull(DataObjectDecoding.Companion.getSELECTOR_TYPE_PREDICATE_TRACKER());
        if(tracker != null) {
            // Only add condition if tag is bound
            BuiltInRegistries.ENTITY_TYPE.get(id).ifPresent(tag -> {
                if(tag.isBound())
                    tracker.add(predicate);
            });
        }
        op.call(parser, predicate);
    }
}
