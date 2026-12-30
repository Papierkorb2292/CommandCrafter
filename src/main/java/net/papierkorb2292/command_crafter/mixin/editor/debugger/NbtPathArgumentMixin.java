package net.papierkorb2292.command_crafter.mixin.editor.debugger;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.brigadier.StringReader;
import net.minecraft.commands.arguments.NbtPathArgument;
import net.papierkorb2292.command_crafter.editor.debugger.server.functions.NodeEvaluator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(NbtPathArgument.class)
public class NbtPathArgumentMixin {

    @ModifyExpressionValue(
            method = "parse(Lcom/mojang/brigadier/StringReader;)Lnet/minecraft/commands/arguments/NbtPathArgument$NbtPath;",
            at = @At(
                    value = "INVOKE:FIRST",
                    target = "Lcom/mojang/brigadier/StringReader;canRead()Z"
            )
    )
    private boolean command_crafter$endHoverEvaluationPathAfterCursor(boolean original, StringReader reader) {
        var hoverCursor = NodeEvaluator.Companion.getNBT_PATH_HOVER_POSITION().orElse(-1);
        return original && (hoverCursor == -1 || hoverCursor >= reader.getCursor());
    }
}
