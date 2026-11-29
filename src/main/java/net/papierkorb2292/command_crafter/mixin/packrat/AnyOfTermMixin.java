package net.papierkorb2292.command_crafter.mixin.packrat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import net.minecraft.util.parsing.packrat.Control;
import net.minecraft.util.parsing.packrat.Scope;
import net.minecraft.util.parsing.packrat.ParseState;
import net.minecraft.util.parsing.packrat.Term;
import net.papierkorb2292.command_crafter.editor.processing.MalformedParseErrorList;
import net.papierkorb2292.command_crafter.editor.processing.helper.PackratParserAdditionalArgs;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Term.Alternative.class)
public class AnyOfTermMixin<S> {

    @Shadow @Final private Term<S>[] elements;

    @Inject(
            method = "parse",
            at = @At("HEAD")
    )
    private void command_crafter$saveMalformedEndCursor(ParseState<S> state, Scope scope, Control control, CallbackInfoReturnable<Boolean> cir, @Share("malformedEndCursor") LocalIntRef malformedEndCursor) {
        if(state.errorCollector() instanceof MalformedParseErrorList malformedParseErrorList)
            malformedEndCursor.set(malformedParseErrorList.getLastMalformedEndCursor());
    }

    @WrapOperation(
            method = "parse",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/parsing/packrat/Term;parse(Lnet/minecraft/util/parsing/packrat/ParseState;Lnet/minecraft/util/parsing/packrat/Scope;Lnet/minecraft/util/parsing/packrat/Control;)Z"
            )
    )
    private boolean command_crafter$branchAnalyzingResult(Term<S> term, ParseState<S> state, Scope parseResults, Control cut, Operation<Boolean> op, @Share("elementIndex") LocalIntRef elementIndex) {
        elementIndex.set(elementIndex.get() + 1);
        return PackratParserAdditionalArgs.INSTANCE.branchAllArgs(
                () -> {
                    boolean result = op.call(term, state, parseResults, cut);
                    return new kotlin.Pair<>(result, result);
                }
        );
    }

    @Inject(
            method = "parse",
            at = @At("RETURN")
    )
    private void command_crafter$createBranchesForRestTerms(ParseState<S> state, Scope results, Control cut, CallbackInfoReturnable<Boolean> cir, @Local(name = "mark") int startCursor, @Share("elementIndex") LocalIntRef elementIndex, @Share("malformedEndCursor") LocalIntRef malformedEndCursor) {
        // Since the term was successful, the following terms are not invoked. However, PackratParserAdditionalArgs should generate branches for them,
        // for example to generate all the command completions. Thus, the following terms are invoked here before continuing.
        var originalCursor = state.mark();
        for(int i = elementIndex.get(); i < elements.length; i++) {
            state.restore(startCursor);
            int prevLastMalformedEndCursor = -1;
            if(state.errorCollector() instanceof MalformedParseErrorList malformedParseErrorList) {
                // Save lastMalformedEndCursor such that it isn't reset, since later terms might be parsed after this
                prevLastMalformedEndCursor = malformedParseErrorList.swapLastMalformedEndCursor(malformedEndCursor.get());
            }
            var missedElement = elements[i];
            try {
                PackratParserAdditionalArgs.INSTANCE.branchAllArgs(() -> {
                    missedElement.parse(state, new Scope(), Control.UNBOUND);
                    return new kotlin.Pair<>(false, null);
                });
            } finally {
                if(prevLastMalformedEndCursor != -1)
                    ((MalformedParseErrorList)state.errorCollector())
                            .setLastMalformedEndCursor(prevLastMalformedEndCursor);
            }
        }
        state.restore(originalCursor);
    }
}
