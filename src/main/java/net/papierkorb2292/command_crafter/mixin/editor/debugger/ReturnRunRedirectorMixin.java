package net.papierkorb2292.command_crafter.mixin.editor.debugger;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.ContextChain;
import net.minecraft.commands.execution.ExecutionControl;
import net.minecraft.commands.execution.ChainModifiers;
import net.minecraft.commands.ExecutionCommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.papierkorb2292.command_crafter.editor.debugger.helper.ForkableNoPauseFlag;
import net.papierkorb2292.command_crafter.editor.debugger.server.PauseContext;
import net.papierkorb2292.command_crafter.editor.debugger.server.functions.FunctionDebugFrame;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

import static net.papierkorb2292.command_crafter.helper.UtilKt.getOrNull;

@Mixin(targets = "net.minecraft.server.commands.ReturnCommand$ReturnFromCommandCustomModifier")
public class ReturnRunRedirectorMixin<T extends ExecutionCommandSource<T>> implements ForkableNoPauseFlag {
    @Override
    public boolean command_crafter$cantPause() {
        return true;
    }

    @Inject(
            method = "apply(Lnet/minecraft/commands/ExecutionCommandSource;Ljava/util/List;Lcom/mojang/brigadier/context/ContextChain;Lnet/minecraft/commands/execution/ChainModifiers;Lnet/minecraft/commands/execution/ExecutionControl;)V",
            at = @At("HEAD")
    )
    private void command_crafter$passThroughFunctionFrameSectionSources(T abstractServerCommandSource, List<T> list, ContextChain<T> contextChain, ChainModifiers executionFlags, ExecutionControl<T> executionControl, CallbackInfo ci) {
        if(!(abstractServerCommandSource instanceof CommandSourceStack source)) return;
        var pauseContext = getOrNull(PauseContext.Companion.getCurrentPauseContext());
        if(pauseContext == null) return;
        var debugFrame = pauseContext.peekDebugFrame();
        if(!(debugFrame instanceof FunctionDebugFrame functionDebugFrame)) return;

        //noinspection unchecked
        var commandInfo = functionDebugFrame.getCommandInfo((CommandContext<CommandSourceStack>) contextChain.getTopContext());
        if(commandInfo == null) return;

        var absoluteSectionIndex = commandInfo.getSectionOffset() + 1;
        if (functionDebugFrame.getSectionSources().size() <= absoluteSectionIndex) {
            var sectionSources = functionDebugFrame.getSectionSources();
            var sectionSource = sectionSources.get(sectionSources.size() - 1);
            sectionSource.getParentSourceIndices().addAll(IntStream.range(0, sectionSource.getSources().size()).boxed().toList());
            sectionSources.add(0, new FunctionDebugFrame.SectionSources(new ArrayList<>(sectionSource.getSources()), Collections.emptyList(), sectionSource.getSources().size()));
            functionDebugFrame.setCurrentSectionIndex(functionDebugFrame.getCurrentSectionIndex() + 1);
        }
    }
}
