package net.papierkorb2292.command_crafter.mixin.editor.processing;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.Decoder;
import com.mojang.serialization.DynamicOps;
import net.papierkorb2292.command_crafter.editor.processing.BranchBehaviorProvider;
import net.papierkorb2292.command_crafter.editor.processing.codecmod.ExtraDecoderBehavior;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(targets = "com/mojang/serialization/Decoder$3")
public class DecoderPromotePartialMixin<A> {

    @Shadow
    @Final
    Decoder<A> this$0;

    @WrapMethod(method = "decode")
    private <T> DataResult<Pair<A, T>> command_crafter$addWarningsForDiscardedErrors(DynamicOps<T> ops, T input, Operation<DataResult<Pair<A, T>>> original) {
        final var behavior = ExtraDecoderBehavior.Companion.getCurrentBehavior(ops);
        if(behavior != null) {
            return behavior.decodeWithBehaviorOptionallyConvertToWarnings(
                    BranchBehaviorProvider.Companion.getDEFAULT_BEHAVIOR_MODIFIER(),
                    () -> {
                        final var decoded = this$0.decode(ops, input);
                        return new kotlin.Pair<>(decoded, decoded.resultOrPartial().isPresent());
                    }
            ).promotePartial(_ -> {}); // Don't call original consumer, because it likely produces log output
        };
        return original.call(ops, input);
    }
}
