package net.papierkorb2292.command_crafter.mixin.editor.processing;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.TreeOperations;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import static net.papierkorb2292.command_crafter.helper.UtilKt.getOrNull;
import static net.papierkorb2292.command_crafter.helper.UtilKt.getOrFalse;

@Mixin(targets = "com/mojang/serialization/JsonOps$1")
public class JsonOpsMapMixin {

    @WrapOperation(
            method = {
                    "get(Ljava/lang/String;)Lcom/google/gson/JsonElement;",
                    "get(Lcom/google/gson/JsonElement;)Lcom/google/gson/JsonElement;"
            },
            at = @At(
                    value = "CONSTANT",
                    args = "classValue=com/google/gson/JsonNull"
            )
    )
    private boolean command_crafter$allowJsonNullForStringRangeTree(Object element, Operation<Boolean> op) {
        final var isAnalyzingDecoder = getOrFalse(TreeOperations.Companion.getIS_ANALYZING_DECODER());
        if(isAnalyzingDecoder)
            return false;
        return op.call(element);
    }
}
