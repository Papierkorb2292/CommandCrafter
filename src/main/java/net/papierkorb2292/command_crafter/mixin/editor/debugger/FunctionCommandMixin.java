package net.papierkorb2292.command_crafter.mixin.editor.debugger;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import net.minecraft.commands.CommandResultCallback;
import net.minecraft.commands.ExecutionCommandSource;
import net.minecraft.commands.execution.EntryAction;
import net.minecraft.commands.execution.ExecutionControl;
import net.minecraft.commands.functions.CommandFunction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.commands.FunctionCommand;
import net.papierkorb2292.command_crafter.editor.debugger.server.functions.tags.FunctionTagDebugFrame;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import static net.papierkorb2292.command_crafter.helper.UtilKt.getOrNull;

@Mixin(FunctionCommand.class)
public class FunctionCommandMixin {

    private static final ScopedValue<Integer> command_crafter$tagEntryIndex = ScopedValue.newInstance();

    @ModifyArg(
            method = "instantiateAndQueueFunctions",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/commands/execution/ExecutionControl;queueNext(Lnet/minecraft/commands/execution/EntryAction;)V"
            )
    )
    private static <T extends ExecutionCommandSource<T>> EntryAction<T> command_crafter$addPauseToCommandFunctionAction(EntryAction<T> action) {
        var entryIndex = getOrNull(command_crafter$tagEntryIndex);

        return FunctionTagDebugFrame.Companion.wrapCommandActionWithTagPauseCheck(action, entryIndex == null ? 0 : entryIndex);
    }

    @WrapOperation(
            method = "queueFunctionsNoReturn",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/commands/FunctionCommand;instantiateAndQueueFunctions(Lnet/minecraft/nbt/CompoundTag;Lnet/minecraft/commands/execution/ExecutionControl;Lnet/minecraft/commands/ExecutionCommandSource;Lnet/minecraft/commands/functions/CommandFunction;Lnet/minecraft/resources/Identifier;Lnet/minecraft/commands/CommandResultCallback;Z)V"
            )
    )
    private static <T extends ExecutionCommandSource<T>> void command_crafter$countTagEntryIndex(@Nullable CompoundTag arguments, ExecutionControl<T> output, T noCallbackSource, CommandFunction<T> function, Identifier id, CommandResultCallback functionResultCollector, boolean returnParentFrame, Operation<Void> original, @Share("tagEntryIndex") LocalIntRef tagEntryIndexRef) {
        ScopedValue.where(command_crafter$tagEntryIndex, tagEntryIndexRef.get()).run(() -> {
            original.call(arguments, output, noCallbackSource, function, id, functionResultCollector, returnParentFrame);
        });
        tagEntryIndexRef.set(tagEntryIndexRef.get() + 1);
    }
}
